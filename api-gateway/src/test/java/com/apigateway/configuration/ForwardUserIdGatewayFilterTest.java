package com.apigateway.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ForwardUserIdGatewayFilterTest {

    private final ForwardUserIdGatewayFilter filter = new ForwardUserIdGatewayFilter();

    @Test
    void stripsClientSuppliedIdentityHeadersFromAnonymousRequests() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/listings")
                        .header(ForwardUserIdGatewayFilter.KEYCLOAK_USER_ID_HEADER, "forged-user")
                        .header(ForwardUserIdGatewayFilter.USER_ID_HEADER, "forged-user")
                        .header(ForwardUserIdGatewayFilter.GATEWAY_AUTH_HEADER, "true")
                        .build()
        );
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

        StepVerifier.create(filter.filter(exchange, current -> {
                    forwarded.set(current);
                    return Mono.empty();
                }))
                .verifyComplete();

        HttpHeaders headers = forwarded.get().getRequest().getHeaders();
        assertThat(headers.containsHeader(ForwardUserIdGatewayFilter.KEYCLOAK_USER_ID_HEADER)).isFalse();
        assertThat(headers.containsHeader(ForwardUserIdGatewayFilter.USER_ID_HEADER)).isFalse();
        assertThat(headers.containsHeader(ForwardUserIdGatewayFilter.GATEWAY_AUTH_HEADER)).isFalse();
    }

    @Test
    void replacesClientSuppliedIdentityHeadersWithVerifiedJwtSubject() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/bookings")
                        .header(ForwardUserIdGatewayFilter.KEYCLOAK_USER_ID_HEADER, "forged-user")
                        .header(ForwardUserIdGatewayFilter.USER_ID_HEADER, "forged-user")
                        .build()
        );
        Jwt jwt = new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", "verified-user")
        );
        TestingAuthenticationToken authentication = new TestingAuthenticationToken(jwt, null);
        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

        Mono<Void> result = filter.filter(exchange, current -> {
                    forwarded.set(current);
                    return Mono.empty();
                })
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));

        StepVerifier.create(result).verifyComplete();

        HttpHeaders headers = forwarded.get().getRequest().getHeaders();
        assertThat(headers.getFirst(ForwardUserIdGatewayFilter.KEYCLOAK_USER_ID_HEADER))
                .isEqualTo("verified-user");
        assertThat(headers.getFirst(ForwardUserIdGatewayFilter.USER_ID_HEADER))
                .isEqualTo("verified-user");
        assertThat(headers.getFirst(ForwardUserIdGatewayFilter.GATEWAY_AUTH_HEADER))
                .isEqualTo("true");
    }
}
