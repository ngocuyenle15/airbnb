package com.userservice.controller;

import com.userservice.service.PublicProfileService;
import com.userservice.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;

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
}
