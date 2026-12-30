package com.userservice.controller;

import com.userservice.service.PublicProfileService;
import com.userservice.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private UserService userService;

    @Mock
    private PublicProfileService publicProfileService;

    @InjectMocks
    private UserController controller;

    @Test
    void getMeUsesSubjectFromVerifiedJwtPrincipal() {
        Jwt jwt = org.mockito.Mockito.mock(Jwt.class);
        when(jwt.getSubject()).thenReturn("verified-keycloak-user");

        controller.getMe(jwt);

        verify(userService).getMe("verified-keycloak-user");
    }

    /** USER-02: a signed-in user without a profile is healed instead of getting 404 forever. */
    @Test
    void getMeCreatesTheProfileWhenRegistrationNeverSavedIt() {
        Jwt jwt = org.mockito.Mockito.mock(Jwt.class);
        when(jwt.getSubject()).thenReturn("kc-orphan");
        when(userService.getMe("kc-orphan"))
                .thenThrow(new com.userservice.exception.ResourceNotFoundException("User not found"));

        controller.getMe(jwt);

        verify(userService).provisionMissingProfile(jwt);
    }

    @Test
    void logoutRevokesRefreshTokenAndExpiresCookie() {
        ReflectionTestUtils.setField(controller, "refreshCookieSecure", true);
        ReflectionTestUtils.setField(controller, "refreshCookieSameSite", "Lax");
        ReflectionTestUtils.setField(controller, "refreshCookiePath", "/api/v1/users/auth");

        var response = controller.logout("refresh-secret");

        verify(userService).logout("refresh-secret");
        String setCookie = response.getHeaders().getFirst("Set-Cookie");
        org.assertj.core.api.Assertions.assertThat(setCookie)
                .contains("refresh_token=")
                .contains("Max-Age=0")
                .contains("Path=/api/v1/users/auth")
                .contains("HttpOnly")
                .contains("Secure");
    }
}
