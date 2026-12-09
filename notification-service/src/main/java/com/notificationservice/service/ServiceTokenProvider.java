package com.notificationservice.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;

@Service
@Slf4j
public class ServiceTokenProvider {
    private static final long EXPIRY_SKEW_SECONDS = 30;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient restClient;
    private final String tokenUrl;
    private final String clientId;
    private final String clientSecret;

    private volatile String cachedToken;
    private volatile Instant expiresAt = Instant.EPOCH;

    public ServiceTokenProvider(
            @Value("${idp.url:http://localhost:8080}") String idpUrl,
            @Value("${idp.client-id:booking_service}") String clientId,
            @Value("${idp.client-secret:}") String clientSecret
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.tokenUrl = idpUrl.replaceAll("/+$", "") + "/realms/airbnb/protocol/openid-connect/token";
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    public String bearerToken() {
        String token = cachedToken;
        if (token != null && Instant.now().isBefore(expiresAt)) {
            return "Bearer " + token;
        }
        synchronized (this) {
            if (cachedToken != null && Instant.now().isBefore(expiresAt)) {
                return "Bearer " + cachedToken;
            }
            if (clientSecret == null || clientSecret.isBlank()) {
                log.warn("Service client secret is not configured; cannot acquire token for notification-service");
                return null;
            }
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("client_id", clientId);
            form.add("client_secret", clientSecret);

            TokenResponse response = restClient.post()
                    .uri(tokenUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                throw new IllegalStateException("Keycloak returned an empty access token");
            }
            long ttlSeconds = response.expiresIn() != null && response.expiresIn() > EXPIRY_SKEW_SECONDS
                    ? response.expiresIn() - EXPIRY_SKEW_SECONDS
                    : 60L;
            this.cachedToken = response.accessToken();
            this.expiresAt = Instant.now().plusSeconds(ttlSeconds);
            return "Bearer " + cachedToken;
        }
    }

    private record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn
    ) {
    }
}
