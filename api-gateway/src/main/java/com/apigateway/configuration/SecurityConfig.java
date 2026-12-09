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

    private final GatewayAuthenticationHandlers authenticationHandlers;

    public SecurityConfig(GatewayAuthenticationHandlers authenticationHandlers) {
        this.authenticationHandlers = authenticationHandlers;
    }

    @Value("${app.api-prefix}")
    String prefix;

    @Value("${app.cors.allowed-origin-patterns:http://localhost:5173,http://localhost:3000,http://localhost:3001}")
    String allowedOriginPatterns;

    // =========================
    // 1. PROTECTED SUBPATHS UNDER PUBLIC PREFIXES (JWT REQUIRED)
    // =========================
    @Bean
    @Order(1)
    public SecurityWebFilterChain protectedOverrideChain(ServerHttpSecurity http) {

        return http
                .securityMatcher(protectedOverrideEndpoints(prefix))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationHandlers)
                        .accessDeniedHandler(authenticationHandlers)
                )
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth -> oauth
                        .authenticationEntryPoint(authenticationHandlers)
                        .accessDeniedHandler(authenticationHandlers)
                        .jwt(Customizer.withDefaults())
                )
                .build();
    }

    static ServerWebExchangeMatcher protectedOverrideEndpoints(String prefix) {
        return new OrServerWebExchangeMatcher(
                ServerWebExchangeMatchers.pathMatchers(
                        prefix + "/listings/admin",
                        prefix + "/listings/admin/**"
                ),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET,
                        prefix + "/listings/*/access-info",
                        prefix + "/ratings/bookings/**"
                )
        );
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
     * mirrors the anonymous rules of downstream services; everything else falls
     * through to the secure chain.
     */
    static ServerWebExchangeMatcher publicEndpoints(String prefix) {
        return new OrServerWebExchangeMatcher(
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET,
                        prefix + "/listings",
                        prefix + "/listings/**",
                        prefix + "/amenities",
                        prefix + "/amenities/**",
                        prefix + "/bookings/availability",
                        prefix + "/bookings/availability/**",
                        prefix + "/ratings/**",
                        prefix + "/profile/**",
                        prefix + "/users/public/**",
                        prefix + "/payments/vnpay/ipn",
                        prefix + "/payments/vnpay/return"),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.POST,
                        prefix + "/users/auth/register",
                        prefix + "/users/auth/login",
                        prefix + "/users/auth/refresh",
                        prefix + "/users/auth/logout",
                        prefix + "/users/public/batch",
                        prefix + "/listings/batch",
                        prefix + "/listings/search/filter",
                        prefix + "/bookings/availability/batch",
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
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationHandlers)
                        .accessDeniedHandler(authenticationHandlers)
                )
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .anyExchange().authenticated()
                )
                .oauth2ResourceServer(oauth ->
                        oauth
                                .authenticationEntryPoint(authenticationHandlers)
                                .accessDeniedHandler(authenticationHandlers)
                                .jwt(Customizer.withDefaults())
                )
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOriginPatterns(splitCsv(allowedOriginPatterns));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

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
