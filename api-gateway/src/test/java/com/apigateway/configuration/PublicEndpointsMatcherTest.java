package com.apigateway.configuration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;

import static org.assertj.core.api.Assertions.assertThat;

/** Review finding G1: the public (no-JWT) chain used to match every HTTP method. */
class PublicEndpointsMatcherTest {

    private static final ServerWebExchangeMatcher MATCHER = SecurityConfig.publicEndpoints("/api/v1");
    private static final ServerWebExchangeMatcher PROTECTED_OVERRIDE_MATCHER =
            SecurityConfig.protectedOverrideEndpoints("/api/v1");

    private static boolean isPublic(String method, String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.valueOf(method), path).build());
        return Boolean.TRUE.equals(MATCHER.matches(exchange).map(ServerWebExchangeMatcher.MatchResult::isMatch).block());
    }

    private static boolean isProtectedOverride(String method, String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.valueOf(method), path).build());
        return Boolean.TRUE.equals(
                PROTECTED_OVERRIDE_MATCHER.matches(exchange).map(ServerWebExchangeMatcher.MatchResult::isMatch).block());
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/listings",
            "GET, /api/v1/listings/123",
            "GET, /api/v1/amenities",
            "GET, /api/v1/amenities/123",
            "GET, /api/v1/amenities/category/ESSENTIALS",
            "GET, /api/v1/ratings/listings/abc",
            "GET, /api/v1/profile/abc",
            "GET, /api/v1/users/public/abc",
            "GET, /api/v1/users/public/by-user-id/123",
            "GET, /api/v1/bookings/availability",
            "GET, /api/v1/bookings/availability/abc",
            "POST, /api/v1/bookings/availability/batch",
            "POST, /api/v1/listings/search/filter",
            "POST, /api/v1/listings/batch",
            "POST, /api/v1/ratings/listings/summary",
            "POST, /api/v1/users/public/batch",
            "POST, /api/v1/users/auth/login",
            "POST, /api/v1/users/auth/register",
            "POST, /api/v1/users/auth/refresh",
            "POST, /api/v1/users/auth/logout",
            "GET, /api/v1/payments/vnpay/ipn",
            "GET, /api/v1/payments/vnpay/return",
    })
    void anonymousEndpointsStayPublic(String method, String path) {
        assertThat(isPublic(method, path)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "POST, /api/v1/listings",
            "PUT, /api/v1/listings/123",
            "PATCH, /api/v1/listings/123/activate",
            "DELETE, /api/v1/listings/123",
            "DELETE, /api/v1/listings/123/photos/456",
            "POST, /api/v1/amenities",
            "PUT, /api/v1/amenities/123",
            "DELETE, /api/v1/amenities/123",
            "POST, /api/v1/ratings",
            "PUT, /api/v1/ratings/1",
            "DELETE, /api/v1/ratings/1",
            "PUT, /api/v1/profile/abc",
            "GET, /api/v1/users/auth/me",
            "PUT, /api/v1/users/auth/me",
            "POST, /api/v1/users/auth/me/avatar",
            "GET, /api/v1/users/auth/login",
            "POST, /api/v1/activities",
            "GET, /api/v1/recommendations/users/abc",
            "POST, /api/v1/payments/vnpay/ipn",
            "POST, /api/v1/listings/batch/../../payments/refunds/booking/1",
            "GET, /api/v1/payments/refunds/1",
    })
    void writesAndPrivatePathsRequireJwt(String method, String path) {
        assertThat(isPublic(method, path)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /api/v1/listings/admin",
            "GET, /api/v1/listings/admin/items",
            "GET, /api/v1/listings/123/access-info",
            "GET, /api/v1/ratings/bookings/123",
    })
    void protectedSubpathsUnderPublicPrefixesRequireJwt(String method, String path) {
        assertThat(isProtectedOverride(method, path)).isTrue();
    }
}
