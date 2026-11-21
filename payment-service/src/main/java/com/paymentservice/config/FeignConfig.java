package com.paymentservice.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.exception.ErrorResponse;
import feign.Request;
import feign.Response;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.codec.ErrorDecoder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Configuration
@Slf4j
public class FeignConfig {
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Value("${feign.client.config.default.connect-timeout-seconds:3}")
    private long connectTimeoutSeconds;

    @Value("${feign.client.config.default.read-timeout-seconds:15}")
    private long readTimeoutSeconds;

    @Bean
    public RequestInterceptor requestInterceptor() {
        return requestTemplate -> {
            if (requestTemplate.url().contains("/protocol/openid-connect/token")) {
                return;
            }
            boolean hasAuthHeader = requestTemplate.headers().keySet().stream()
                    .anyMatch(key -> key.equalsIgnoreCase("Authorization"));
            if (hasAuthHeader) {
                return;
            }

            ServletRequestAttributes attrs =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();

            if (attrs != null) {
                String token = attrs.getRequest().getHeader("Authorization");
                if (token != null && !token.isBlank()) {
                    requestTemplate.header("Authorization", token);
                }
            }
        };
    }

    @Bean
    public ErrorDecoder feignErrorDecoder() {
        return (methodKey, response) -> {
            HttpStatus status = resolveStatus(response.status());
            ErrorResponse error = readErrorResponse(response, status);

            if (status != null && status.is4xxClientError()) {
                String errorCode = error != null && error.errorCode() != null && !error.errorCode().isBlank()
                        ? error.errorCode()
                        : defaultErrorCode(status);
                String message = error != null && error.message() != null && !error.message().isBlank()
                        ? error.message()
                        : status.getReasonPhrase();
                return new BusinessException(status, errorCode, message);
            }

            log.error("Downstream service failure methodKey={} status={} message={}",
                    methodKey, response.status(), error != null ? error.message() : "-");
            return BusinessException.downstream("A dependent service is currently unavailable. Please try again later.");
        };
    }

    @Bean
    public Request.Options feignRequestOptions() {
        return new Request.Options(connectTimeoutSeconds, TimeUnit.SECONDS, readTimeoutSeconds, TimeUnit.SECONDS, true);
    }

    @Bean
    public Retryer feignRetryer() {
        return Retryer.NEVER_RETRY;
    }

    private ErrorResponse readErrorResponse(Response response, HttpStatus status) {
        if (response.body() == null) {
            return null;
        }
        try (InputStream inputStream = response.body().asInputStream()) {
            JsonNode root = objectMapper.readTree(inputStream);
            if (root == null || root.isNull()) {
                return null;
            }
            String message = textOrNull(root, "message");
            if (message == null) {
                message = textOrNull(root, "error_description");
            }
            String errorCode = textOrNull(root, "errorCode");
            if (errorCode == null && status != null) {
                errorCode = defaultErrorCode(status);
            }
            String path = textOrNull(root, "path");
            return new ErrorResponse(
                    message,
                    errorCode,
                    response.status(),
                    path,
                    Instant.now()
            );
        } catch (IOException exception) {
            log.warn("Failed to parse downstream error response status={}", response.status(), exception);
            return null;
        }
    }

    private String textOrNull(JsonNode node, String fieldName) {
        JsonNode field = node.get(fieldName);
        if (field == null || field.isNull()) {
            return null;
        }
        String text = field.asText();
        return text == null || text.isBlank() ? null : text;
    }

    private String defaultErrorCode(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "INVALID_REQUEST";
            case UNAUTHORIZED -> "UNAUTHENTICATED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "CONFLICT";
            case UNPROCESSABLE_ENTITY -> "BUSINESS_RULE_VIOLATION";
            default -> "HTTP_ERROR";
        };
    }

    private HttpStatus resolveStatus(int statusCode) {
        try {
            return HttpStatus.valueOf(statusCode);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
