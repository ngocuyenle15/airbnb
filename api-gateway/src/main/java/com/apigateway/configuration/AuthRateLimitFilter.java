package com.apigateway.configuration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fixed-window rate limit per client IP for public auth endpoints
 * ({@code {prefix}/users/auth/login}, {@code /register}, {@code /refresh})
 * (each registration sends an e-mail; login is a password-guessing target).
 * <p>
 * Keyed on the TCP remote address, NOT on X-Forwarded-For (which the client controls).
 * In-memory: limits are per gateway instance. With several instances behind a load balancer,
 * switch to Spring Cloud Gateway RequestRateLimiter + Redis.
 */
@Component
@Order(0)
public class AuthRateLimitFilter implements WebFilter {

    private static final long WINDOW_MILLIS = 60_000;

    private final Set<String> rateLimitedPaths;
    private final int limitPerWindow;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    private record Window(long startMillis, AtomicInteger count) {
    }

    @Autowired
    public AuthRateLimitFilter(
            @Value("${app.api-prefix}") String prefix,
            @Value("${gateway.rate-limit.auth-requests-per-minute:20}") int limitPerWindow) {
        this(prefix, limitPerWindow, Clock.systemUTC());
    }

    AuthRateLimitFilter(String prefix, int limitPerWindow, Clock clock) {
        if (limitPerWindow < 1) {
            throw new IllegalArgumentException("gateway.rate-limit.auth-requests-per-minute must be >= 1");
        }
        this.rateLimitedPaths = Set.of(
                prefix + "/users/auth/login",
                prefix + "/users/auth/register",
                prefix + "/users/auth/refresh"
        );
        this.limitPerWindow = limitPerWindow;
        this.clock = clock;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getMethod() == HttpMethod.OPTIONS) {
            return chain.filter(exchange);
        }
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        if (!rateLimitedPaths.contains(path)) {
            return chain.filter(exchange);
        }
        if (!tryAcquire(clientKey(exchange))) {
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            exchange.getResponse().getHeaders().set("Retry-After", "60");
            return exchange.getResponse().setComplete();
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

    private static String clientKey(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }
}
