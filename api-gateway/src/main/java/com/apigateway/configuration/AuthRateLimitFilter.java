package com.apigateway.configuration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Fixed-window rate limit per client IP for public auth endpoints
 * ({@code {prefix}/users/auth/login}, {@code /register}, {@code /refresh})
 * (each registration sends an e-mail; login is a password-guessing target).
 * <p>
 * Keyed on TCP remote address by default (ignoring client-spoofable X-Forwarded-For unless
 * {@code gateway.rate-limit.trust-forwarded-headers=true} is explicitly enabled behind a trusted proxy).
 */
@Component
@Order(0)
public class AuthRateLimitFilter implements WebFilter {

    private static final long WINDOW_MILLIS = 60_000;
    private static final byte[] TOO_MANY_REQUESTS_BODY =
            "{\"code\":4290,\"message\":\"Too many requests. Please try again later.\"}"
                    .getBytes(StandardCharsets.UTF_8);

    private final List<PathPattern> rateLimitedPaths;
    private final int limitPerWindow;
    private final Clock clock;
    private final boolean trustForwardedHeaders;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    private record Window(long startMillis, AtomicInteger count) {
    }

    @Autowired
    public AuthRateLimitFilter(
            @Value("${app.api-prefix}") String prefix,
            @Value("${gateway.rate-limit.auth-requests-per-minute:20}") int limitPerWindow,
            @Value("${gateway.rate-limit.trust-forwarded-headers:false}") boolean trustForwardedHeaders) {
        this(prefix, limitPerWindow, Clock.systemUTC(), trustForwardedHeaders);
    }

    AuthRateLimitFilter(String prefix, int limitPerWindow, Clock clock) {
        this(prefix, limitPerWindow, clock, false);
    }

    AuthRateLimitFilter(String prefix, int limitPerWindow, Clock clock, boolean trustForwardedHeaders) {
        if (limitPerWindow < 1) {
            throw new IllegalArgumentException("gateway.rate-limit.auth-requests-per-minute must be >= 1");
        }
        // Same matching as the gateway routes and downstream controllers: percent-encoded letters
        // ("%6Cogin") and matrix parameters must not slip past the limit.
        this.rateLimitedPaths = Stream.of("/users/auth/login", "/users/auth/register", "/users/auth/refresh")
                .map(path -> PathPatternParser.defaultInstance.parse(prefix + path))
                .toList();
        this.limitPerWindow = limitPerWindow;
        this.clock = clock;
        this.trustForwardedHeaders = trustForwardedHeaders;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS) {
            return chain.filter(exchange);
        }
        PathContainer path = exchange.getRequest().getPath().pathWithinApplication();
        if (rateLimitedPaths.stream().noneMatch(pattern -> pattern.matches(path))) {
            return chain.filter(exchange);
        }
        if (!tryAcquire(clientKey(exchange))) {
            var response = exchange.getResponse();
            response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            response.getHeaders().set("Retry-After", "60");
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            DataBuffer buffer = response.bufferFactory().wrap(TOO_MANY_REQUESTS_BODY);
            return response.writeWith(Mono.just(buffer));
        }
        return chain.filter(exchange);
    }

    boolean tryAcquire(String key) {
        long now = clock.millis();
        if (windows.size() > 10_000) {
            windows.values().removeIf(w -> now - w.startMillis() >= WINDOW_MILLIS);
        }
        Window window = windows.compute(key, (k, current) ->
                current == null || now - current.startMillis() >= WINDOW_MILLIS
                        ? new Window(now, new AtomicInteger())
                        : current);
        return window.count().incrementAndGet() <= limitPerWindow;
    }

    private String clientKey(ServerWebExchange exchange) {
        if (trustForwardedHeaders) {
            String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",")[0].trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }
}
