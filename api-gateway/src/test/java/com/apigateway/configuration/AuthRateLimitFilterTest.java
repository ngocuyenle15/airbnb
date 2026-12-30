package com.apigateway.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** Review finding: no rate limit at the gateway, /auth/register sends one e-mail per call. */
class AuthRateLimitFilterTest {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now.get());
        }
    };
    private final AuthRateLimitFilter filter = new AuthRateLimitFilter("/api/v1", 3, clock);
    private final AtomicInteger passed = new AtomicInteger();

    private HttpStatusCode call(String path, String ip, String forwardedFor) {
        MockServerHttpRequest.BodyBuilder request = MockServerHttpRequest.method(HttpMethod.POST, URI.create(path))
                .remoteAddress(new InetSocketAddress(ip, 5555));
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        filter.filter(exchange, ex -> {
            passed.incrementAndGet();
            return Mono.empty();
        }).block();
        return exchange.getResponse().getStatusCode();
    }

    @Test
    void blocksAfterLimitPerIpAndWindow() {
        for (int i = 0; i < 3; i++) {
            assertThat(call("/api/v1/users/auth/register", "10.0.0.1", null)).isNull();
        }
        assertThat(call("/api/v1/users/auth/register", "10.0.0.1", null).value()).isEqualTo(429);
        assertThat(call("/api/v1/users/auth/login", "10.0.0.1", null).value()).isEqualTo(429);
        assertThat(passed).hasValue(3);
    }

    @Test
    void spoofedForwardedForDoesNotResetTheLimit() {
        for (int i = 0; i < 3; i++) {
            call("/api/v1/users/auth/register", "10.0.0.2", "1.1.1." + i);
        }
        assertThat(call("/api/v1/users/auth/register", "10.0.0.2", "9.9.9.9").value()).isEqualTo(429);
    }

    /** INFRA-06: encoded spellings reach the same endpoint, so they share the same quota. */
    @Test
    void percentEncodedPathsAreLimitedToo() {
        String[] spellings = {
                "/api/v1/users/auth/%6Cogin", "/api/v1/users/auth/log%69n", "/api/v1/users/%61uth/%72egister",
                "/%61pi/v1/users/auth/refres%68", "/api/v1/users/auth/login;x=1"};
        for (int i = 0; i < spellings.length; i++) {
            String ip = "10.0.1." + i;
            for (int n = 0; n < 3; n++) {
                assertThat(call(spellings[i], ip, null)).isNull();
            }
            assertThat(call(spellings[i], ip, null).value()).as(spellings[i]).isEqualTo(429);
            assertThat(call("/api/v1/users/auth/login", ip, null).value()).isEqualTo(429);
        }
    }

    @Test
    void otherIpsAndNextWindowAreIndependent() {
        for (int i = 0; i < 4; i++) {
            call("/api/v1/users/auth/login", "10.0.0.3", null);
        }
        assertThat(call("/api/v1/users/auth/login", "10.0.0.4", null)).isNull();
        now.addAndGet(60_000);
        assertThat(call("/api/v1/users/auth/login", "10.0.0.3", null)).isNull();
    }

    @Test
    void optionsPreflightRequestsDoNotConsumeQuota() {
        for (int i = 0; i < 10; i++) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.options("/api/v1/users/auth/login")
                            .remoteAddress(new InetSocketAddress("10.0.0.9", 5555)));
            filter.filter(exchange, ex -> Mono.empty()).block();
            assertThat(exchange.getResponse().getStatusCode()).isNull();
        }
        assertThat(call("/api/v1/users/auth/login", "10.0.0.9", null)).isNull();
    }

    @Test
    void nonAuthPathsAreNotLimited() {
        for (int i = 0; i < 10; i++) {
            assertThat(call("/api/v1/listings/search/filter", "10.0.0.5", null)).isNull();
            assertThat(call("/api/v1/users/auth/me", "10.0.0.5", null)).isNull();
        }
    }
}
