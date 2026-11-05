package com.userservice.service;

import com.userservice.dto.identity.ClientTokenExchangeResponse;
import com.userservice.dto.request.RegistrationRequest;
import com.userservice.entity.User;
import com.userservice.mapper.UserMapper;
import com.userservice.repository.EmergencyContactRepository;
import com.userservice.repository.HostProfileRepository;
import com.userservice.repository.IdentityClient;
import com.userservice.repository.UserAddressRepository;
import com.userservice.repository.UserPreferenceRepository;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserRegistrationCompensationTest {

    @Test
    void deletesTheKeycloakAccountWhenLocalRegistrationFails() {
        UserRepository userRepository = mock(UserRepository.class);
        IdentityClient identityClient = mock(IdentityClient.class);
        UserMapper userMapper = mock(UserMapper.class);
        UserService service = new UserService(
                userRepository,
                mock(UserPreferenceRepository.class),
                mock(HostProfileRepository.class),
                mock(UserAddressRepository.class),
                mock(EmergencyContactRepository.class),
                identityClient,
                userMapper,
                mock(CloudinaryService.class),
                mock(KafkaTemplate.class),
                mock(ObjectMapper.class)
        );
        service.clientId = "client";
        service.clientSecret = "secret";
        service.frontendUrl = "http://localhost:3000";
        RegistrationRequest request = RegistrationRequest.builder()
                .username("guest-one")
                .password("password123")
                .email("guest@example.com")
                .firstName("Guest")
                .lastName("One")
                .dateOfBirth(LocalDate.of(1990, 1, 1))
                .build();
        User mappedUser = new User();
        when(identityClient.exchangeClientToken(any()))
                .thenReturn(ClientTokenExchangeResponse.builder().accessToken("client-token").build());
        when(identityClient.createUser(eq("Bearer client-token"), any()))
                .thenReturn(ResponseEntity.created(URI.create("http://keycloak/admin/realms/airbnb/users/kc-user-1")).build());
        when(userMapper.toUser(request)).thenReturn(mappedUser);
        when(userRepository.save(mappedUser)).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> service.register(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("database unavailable");

        verify(identityClient).deleteUser("Bearer client-token", "kc-user-1");
    }
}
