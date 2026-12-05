package com.userservice.exception;

import com.userservice.dto.ApiResponse;
import feign.FeignException;
import jakarta.persistence.OptimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.stream.Collectors;

/**
 * Review finding U3: without an advice every RuntimeException surfaced as HTTP 500. Errors are returned in the
 * same {@link ApiResponse} envelope the controllers use ({@code success=false, message=...}). Messages of
 * 5xx responses and of downstream (Keycloak/Feign) failures are never echoed to the client.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .distinct()
                .collect(Collectors.joining("; "));
        return body(HttpStatus.BAD_REQUEST, message.isBlank() ? "Request validation failed" : message);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException exception) {
        String message = exception.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .collect(Collectors.joining("; "));
        return body(HttpStatus.BAD_REQUEST, message.isBlank() ? "Request validation failed" : message);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformed(Exception exception, HttpServletRequest request) {
        log.debug("Malformed request path={} type={}", request.getRequestURI(), exception.getClass().getName());
        return body(HttpStatus.BAD_REQUEST, "Malformed or invalid request");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(IllegalArgumentException exception) {
        return body(HttpStatus.BAD_REQUEST, messageOr(exception, "Invalid request"));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException exception) {
        return body(HttpStatus.NOT_FOUND, messageOr(exception, "Resource not found"));
    }

    @ExceptionHandler(BusinessConflictException.class)
    public ResponseEntity<ApiResponse<Void>> handleConflict(BusinessConflictException exception) {
        return body(HttpStatus.CONFLICT, messageOr(exception, "Request conflicts with current state"));
    }

    @ExceptionHandler({
            ObjectOptimisticLockingFailureException.class,
            OptimisticLockException.class,
            DataIntegrityViolationException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleDataConflict(Exception exception, HttpServletRequest request) {
        log.warn("Data conflict path={} message={}", request.getRequestURI(), exception.getMessage());
        return body(HttpStatus.CONFLICT, "Resource was modified concurrently or violates a uniqueness constraint. Please retry.");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuthentication(AuthenticationException exception) {
        return body(HttpStatus.UNAUTHORIZED, "Authentication is required");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException exception) {
        return body(HttpStatus.FORBIDDEN, messageOr(exception, "Access denied"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Void>> handleResponseStatus(ResponseStatusException exception,
                                                                  HttpServletRequest request) {
        HttpStatusCode status = exception.getStatusCode();
        if (status.is5xxServerError()) {
            log.error("Request failed path={} status={}", request.getRequestURI(), status.value(), exception);
            return body(status, "An unexpected error occurred");
        }
        String reason = exception.getReason();
        return body(status, reason == null || reason.isBlank() ? reasonPhrase(status) : reason);
    }

    /**
     * Keycloak (and other Feign) errors. Client-side outcomes keep a meaningful status (e.g. 409 on duplicate
     * username/email at registration, 401 on bad credentials) with a generic message; everything else is a
     * 502 because the failure is in a dependency, not in this request.
     */
    @ExceptionHandler(FeignException.class)
    public ResponseEntity<ApiResponse<Void>> handleFeign(FeignException exception, HttpServletRequest request) {
        int status = exception.status();
        switch (status) {
            case 400 -> {
                log.warn("Downstream rejected request path={} status=400", request.getRequestURI(), exception);
                return body(HttpStatus.BAD_REQUEST, "Request was rejected by the identity provider");
            }
            case 401 -> {
                log.warn("Downstream authentication failed path={}", request.getRequestURI(), exception);
                return body(HttpStatus.UNAUTHORIZED, "Invalid credentials or session expired");
            }
            case 403 -> {
                log.warn("Downstream forbade request path={}", request.getRequestURI(), exception);
                return body(HttpStatus.FORBIDDEN, "Access denied");
            }
            case 404 -> {
                log.warn("Downstream resource not found path={}", request.getRequestURI(), exception);
                return body(HttpStatus.NOT_FOUND, "Resource not found");
            }
            case 409 -> {
                log.warn("Downstream conflict path={}", request.getRequestURI(), exception);
                return body(HttpStatus.CONFLICT, "An account with the same username or email already exists");
            }
            default -> {
                log.error("Downstream service failure path={} status={}", request.getRequestURI(), status, exception);
                return body(HttpStatus.BAD_GATEWAY, "A dependent service is currently unavailable. Please try again later.");
            }
        }
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception exception, HttpServletRequest request) {
        // Spring MVC's own exceptions (missing cookie/param, 405, 404 no handler, upload too large, ...)
        // carry their status; a catch-all must not turn them into 500.
        if (exception instanceof ErrorResponse errorResponse && !errorResponse.getStatusCode().is5xxServerError()) {
            log.debug("Request rejected path={} status={} type={}", request.getRequestURI(),
                    errorResponse.getStatusCode().value(), exception.getClass().getName());
            return body(errorResponse.getStatusCode(), reasonPhrase(errorResponse.getStatusCode()));
        }
        log.error("Unexpected error path={}", request.getRequestURI(), exception);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }

    private static ResponseEntity<ApiResponse<Void>> body(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).body(ApiResponse.<Void>builder()
                .success(false)
                .message(message)
                .build());
    }

    private static String messageOr(Exception exception, String fallback) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? fallback : message;
    }

    private static String reasonPhrase(HttpStatusCode status) {
        HttpStatus resolved = HttpStatus.resolve(status.value());
        return resolved != null ? resolved.getReasonPhrase() : "Request failed";
    }
}
