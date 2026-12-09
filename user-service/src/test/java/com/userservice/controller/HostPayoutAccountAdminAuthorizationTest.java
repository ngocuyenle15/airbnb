package com.userservice.controller;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** U1: payout-account verification (which grants HOST) is admin-only. */
class HostPayoutAccountAdminAuthorizationTest {

    private static Jwt jwt(String... roles) {
        return Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .claim("realm_access", Map.of("roles", List.of(roles))).build();
    }

    @Test
    void onlyAdminsMayVerifyPayoutAccounts() {
        assertThatCode(() -> HostPayoutAccountController.requireAdmin(jwt("ADMIN"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> HostPayoutAccountController.requireAdmin(jwt("USER", "HOST")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> HostPayoutAccountController.requireAdmin(jwt("SERVICE_PAYMENT")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> HostPayoutAccountController.requireAdmin(null))
                .isInstanceOf(AccessDeniedException.class);
    }
}
