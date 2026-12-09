package com.bookingservice.security;

import com.bookingservice.repository.client.IdentityClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceTokenProviderTest {

    @SuppressWarnings("unchecked")
    @Test
    void requestsClientCredentialsInFormBodyAndCachesUntilExpiry() {
        IdentityClient client = mock(IdentityClient.class);
        when(client.exchangeClientToken(any())).thenReturn(new ServiceTokenResponse("abc", 300L));
        Clock t0 = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC);
        ServiceTokenProvider provider = new ServiceTokenProvider(client, "booking_service", "s3cr3t", t0);

        assertThat(provider.bearerToken()).isEqualTo("Bearer abc");
        assertThat(provider.bearerToken()).isEqualTo("Bearer abc");
        ArgumentCaptor<MultiValueMap<String, String>> form = ArgumentCaptor.forClass(MultiValueMap.class);
        verify(client, times(1)).exchangeClientToken(form.capture());
        assertThat(form.getValue().getFirst("grant_type")).isEqualTo("client_credentials");
        assertThat(form.getValue().getFirst("client_id")).isEqualTo("booking_service");
        assertThat(form.getValue().getFirst("client_secret")).isEqualTo("s3cr3t");
    }

    @Test
    void refreshesShortlyBeforeExpiry() {
        IdentityClient client = mock(IdentityClient.class);
        when(client.exchangeClientToken(any()))
                .thenReturn(new ServiceTokenResponse("first", 60L))
                .thenReturn(new ServiceTokenResponse("second", 60L));
        Instant start = Instant.parse("2026-11-21T00:00:00Z");
        Clock[] clock = {Clock.fixed(start, ZoneOffset.UTC)};
        ServiceTokenProvider provider = new ServiceTokenProvider(client, "booking_service", "s", new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return clock[0].instant(); }
        });
        assertThat(provider.bearerToken()).isEqualTo("Bearer first");
        clock[0] = Clock.fixed(start.plusSeconds(31), ZoneOffset.UTC);
        assertThat(provider.bearerToken()).isEqualTo("Bearer second");
    }

    @Test
    void rejectsMissingSecretAndEmptyToken() {
        IdentityClient client = mock(IdentityClient.class);
        assertThatThrownBy(() -> new ServiceTokenProvider(client, "booking_service", " ", Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
        when(client.exchangeClientToken(any())).thenReturn(new ServiceTokenResponse(null, 60L));
        ServiceTokenProvider provider = new ServiceTokenProvider(client, "booking_service", "s", Clock.systemUTC());
        assertThatThrownBy(provider::bearerToken).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void serviceRoleIsExactAndNotDerivedFromAzp() {
        Jwt azpOnly = Jwt.withTokenValue("t").header("alg", "none").claim("azp", "payment_service")
                .claim("realm_access", Map.of("roles", List.of())).build();
        Jwt lower = Jwt.withTokenValue("t").header("alg", "none")
                .claim("realm_access", Map.of("roles", List.of("service_payment"))).build();
        Jwt ok = Jwt.withTokenValue("t").header("alg", "none")
                .claim("realm_access", Map.of("roles", List.of("SERVICE_PAYMENT"))).build();
        assertThat(ServiceRoles.hasRealmRole(azpOnly, ServiceRoles.SERVICE_PAYMENT)).isFalse();
        assertThat(ServiceRoles.hasRealmRole(lower, ServiceRoles.SERVICE_PAYMENT)).isFalse();
        assertThat(ServiceRoles.hasRealmRole(null, ServiceRoles.SERVICE_PAYMENT)).isFalse();
        assertThat(ServiceRoles.hasRealmRole(ok, ServiceRoles.SERVICE_PAYMENT)).isTrue();
    }

    private static Jwt withRoles(String... roles) {
        return Jwt.withTokenValue("t").header("alg", "none").claim("realm_access", Map.of("roles", List.of(roles))).build();
    }

    @Test
    void adminRuleIsOneExactRuleForTheWholeService() {
        assertThat(ServiceRoles.isAdmin(withRoles("ADMIN"))).isTrue();
        assertThat(ServiceRoles.isAdmin(withRoles("ROLE_ADMIN"))).isTrue();
        assertThat(ServiceRoles.isAdmin(withRoles("admin"))).isFalse();
        assertThat(ServiceRoles.isAdmin(withRoles("Admin", "USER"))).isFalse();
        assertThat(ServiceRoles.isAdmin(withRoles("SERVICE_PAYMENT"))).isFalse();
        assertThat(ServiceRoles.isAdmin(null)).isFalse();
    }
}
