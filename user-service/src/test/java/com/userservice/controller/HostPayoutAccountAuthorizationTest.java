package com.userservice.controller;

import com.userservice.dto.identity.TokenExchangeParam;
import com.userservice.repository.IdentityClient;
import com.userservice.service.PayoutAccountCrypto;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * N7: decrypted bank account numbers were returned to any token with azp == payment_service.
 * Also covers credentials in the token-request query string and the payout key default.
 */
class HostPayoutAccountAuthorizationTest {

    private static Jwt jwt(String azp, String... roles) {
        return Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .claim("azp", azp)
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .build();
    }

    @Test
    void onlyPaymentServiceRoleOrAdminMayReadFullAccountNumbers() {
        assertThatCode(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(jwt("payment_service", "SERVICE_PAYMENT")))
                .doesNotThrowAnyException();
        assertThatCode(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(jwt("web", "ADMIN")))
                .doesNotThrowAnyException();

        // old trust model: azp string alone
        assertThatThrownBy(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(jwt("payment_service")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(jwt("web", "HOST", "USER")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(jwt("web", "service_payment")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> HostPayoutAccountController.requirePaymentServiceOrAdmin(null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void identityClientNeverPutsCredentialsInQueryString() {
        for (Method method : IdentityClient.class.getDeclaredMethods()) {
            for (Parameter parameter : method.getParameters()) {
                assertThat(parameter.isAnnotationPresent(feign.QueryMap.class))
                        .as(method.getName() + " must send credentials in the form body")
                        .isFalse();
            }
        }
    }

    @Test
    void loginFormCarriesPasswordInBodyAndToStringHidesIt() {
        TokenExchangeParam param = TokenExchangeParam.builder()
                .grant_type("password").client_id("user_service").client_secret("client-s3cr3t")
                .username("alice").password("p@ssw0rd").scope("openid").build();
        assertThat(param.toForm().getFirst("password")).isEqualTo("p@ssw0rd");
        assertThat(param.toForm().getFirst("username")).isEqualTo("alice");
        assertThat(param.toString()).doesNotContain("p@ssw0rd").doesNotContain("client-s3cr3t");
    }

    @Test
    void payoutEncryptionKeyIsMandatory() {
        assertThatThrownBy(() -> new PayoutAccountCrypto(""))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new PayoutAccountCrypto(null))
                .isInstanceOf(IllegalStateException.class);
    }
}
