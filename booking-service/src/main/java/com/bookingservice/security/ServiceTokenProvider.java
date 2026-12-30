package com.bookingservice.security;

import com.bookingservice.repository.client.IdentityClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.time.Clock;
import java.time.Instant;

/**
 * Client-credentials token of booking-service itself (Keycloak client {@code booking_service},
 * realm role {@code SERVICE_BOOKING}). Used for service-to-service calls that must NOT run with
 * the end user's JWT, e.g. creating a refund in payment-service (review finding S2).
 */
@Component
public class ServiceTokenProvider {

    private final IdentityClient identityClient;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;

    private String cachedBearerToken;
    private Instant expiresAt = Instant.EPOCH;

    @org.springframework.beans.factory.annotation.Autowired
    public ServiceTokenProvider(
            IdentityClient identityClient,
            @Value("${idp.client-id}") String clientId,
            @Value("${idp.client-secret}") String clientSecret) {
        this(identityClient, clientId, clientSecret, Clock.systemUTC());
    }

    ServiceTokenProvider(IdentityClient identityClient, String clientId, String clientSecret, Clock clock) {
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("BOOKING_SERVICE_IDP_CLIENT_SECRET must be set");
        }
        this.identityClient = identityClient;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
    }

    public synchronized String bearerToken() {
        Instant now = clock.instant();
        if (cachedBearerToken != null && now.isBefore(expiresAt.minusSeconds(30))) {
            return cachedBearerToken;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        ServiceTokenResponse token = identityClient.exchangeClientToken(form);
        if (token == null || token.accessToken() == null || token.accessToken().isBlank()) {
            throw new IllegalStateException("Identity provider returned no access token for " + clientId);
        }
        long lifetime = token.expiresIn() == null ? 60 : token.expiresIn();
        cachedBearerToken = "Bearer " + token.accessToken();
        expiresAt = now.plusSeconds(lifetime);
        return cachedBearerToken;
    }

    /** Drops the cached token after a 401, unless another thread has already replaced it. */
    public synchronized void invalidate(String rejectedBearerToken) {
        if (rejectedBearerToken != null && rejectedBearerToken.equals(cachedBearerToken)) {
            cachedBearerToken = null;
            expiresAt = Instant.EPOCH;
        }
    }
}
