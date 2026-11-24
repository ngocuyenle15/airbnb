package com.apigateway.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.OrServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Value("${app.api-prefix}")
    String prefix;

    @Value("${app.cors.allowed-origin-patterns:http://localhost:5173,http://localhost:3000,http://localhost:3001}")
    String allowedOriginPatterns;

    // =========================
    // 1. ADMIN LISTING API (JWT REQUIRED)
    // =========================
    @Bean
    @Order(1)
    public SecurityWebFilterChain listingAdminChain(ServerHttpSecurity http) {

        return http
                .securityMatcher(ServerWebExchangeMatchers.pathMatchers(
                        prefix + "/listings/admin",
                        prefix + "/listings/admin/**"
                ))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(ex -> ex.anyExchange().authenticated())
                .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                .build();
    }

    // =========================
    // 2. PUBLIC API (NO JWT)
    // =========================
    @Bean
    @Order(2)
    public SecurityWebFilterChain publicChain(ServerHttpSecurity http) {

        return http
                .securityMatcher(publicEndpoints(prefix))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }

    /**
     * Requests the gateway forwards WITHOUT requiring a JWT. Method-specific on purpose:
     * previously every method on /listings/** and /ratings/** skipped gateway authentication.
     * Mirrors the anonymous rules of listing-service and rating-service; everything else falls
     * through to the secure chain.
     */
    static ServerWebExchangeMatcher publicEndpoints(String prefix) {
        return new OrServerWebExchangeMatcher(
                ServerWebExchangeMatchers.pathMatchers(prefix + "/users/auth/**"),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET,
                        prefix + "/listings",
                        prefix + "/listings/**",
                        prefix + "/bookings/availability/**",
                        prefix + "/ratings/**",
                        prefix + "/profile/**",
                        prefix + "/payments/vnpay/ipn",
                        prefix + "/payments/vnpay/return"),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.POST,
                        prefix + "/listings/batch",
                        prefix + "/listings/search/filter",
                        prefix + "/ratings/listings/summary")
        );
    }

    // =========================
    // 3. SECURE API (JWT REQUIRED)
    // =========================
    @Bean
    @Order(3)
    public SecurityWebFilterChain secureChain(ServerHttpSecurity http) {

        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth ->
                        oauth
                                .jwt(Customizer.withDefaults())
                )
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOriginPatterns(splitCsv(allowedOriginPatterns));

        configuration.setAllowedMethods(List.of("*"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", configuration);

        return source;
    }

    private List<String> splitCsv(String value) {
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isBlank())
                .toList();
    }

}
