package com.userservice.service;

import com.userservice.dto.identity.ClientTokenExchangeResponse;
import com.userservice.dto.identity.KeycloakUserUpdateRequest;
import com.userservice.dto.request.UserUpdateRequestDTO;
import com.userservice.entity.User;
import com.userservice.entity.UserRole;
import com.userservice.mapper.UserMapper;
import com.userservice.repository.HostProfileRepository;
import com.userservice.repository.IdentityClient;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserProfileIdentitySyncTest {

    /** U3: an unknown user must surface as 404 (ResourceNotFoundException), not a generic 500. */
    @Test
    void unknownUserIsNotFoundAndDoesNotEchoTheId() {
        UserRepository userRepository = mock(UserRepository.class);
        UserService service = new UserService(userRepository,
                mock(HostProfileRepository.class), mock(IdentityClient.class), mock(UserMapper.class),
                mock(CloudinaryService.class), mock(KafkaTemplate.class), mock(ObjectMapper.class));
        when(userRepository.findByKeycloakUserId("missing-kc")).thenReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getMe("missing-kc"))
                .isInstanceOf(com.userservice.exception.ResourceNotFoundException.class)
                .message().doesNotContain("missing-kc");
    }

    @Test
    void synchronizesUpdatedNamesToKeycloak() {
        UserRepository userRepository = mock(UserRepository.class);
        IdentityClient identityClient = mock(IdentityClient.class);
        UserService service = new UserService(
                userRepository,
                mock(HostProfileRepository.class),
                identityClient,
                mock(UserMapper.class),
                mock(CloudinaryService.class),
                mock(KafkaTemplate.class),
                mock(ObjectMapper.class)
        );
        service.clientId = "client";
        service.clientSecret = "secret";
        User user = new User();
        user.setKeycloakUserId("kc-user-1");
        user.setFirstName("Old");
        user.setLastName("Name");
        when(userRepository.findByKeycloakUserId("kc-user-1")).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);
        when(identityClient.exchangeClientToken(any()))
                .thenReturn(ClientTokenExchangeResponse.builder().accessToken("client-token").build());

        service.updateMe("kc-user-1", new UserUpdateRequestDTO("New", "Person", null, null, null));

        ArgumentCaptor<KeycloakUserUpdateRequest> update = ArgumentCaptor.forClass(KeycloakUserUpdateRequest.class);
        verify(identityClient).updateUser(eq("Bearer client-token"), eq("kc-user-1"), update.capture());
        assertThat(update.getValue().getFirstName()).isEqualTo("New");
        assertThat(update.getValue().getLastName()).isEqualTo("Person");
        verify(userRepository).save(user);
    }

    @Test
    void getMeDerivesIsHostFromAccountRole() {
        UserRepository userRepository = mock(UserRepository.class);
        UserService service = new UserService(userRepository,
                mock(HostProfileRepository.class), mock(IdentityClient.class), mock(UserMapper.class),
                mock(CloudinaryService.class), mock(KafkaTemplate.class), mock(ObjectMapper.class));

        User hostUser = new User();
        hostUser.setKeycloakUserId("kc-host");
        hostUser.setFirstName("Host");
        hostUser.setLastName("One");
        hostUser.setAccountRole(UserRole.HOST);
        when(userRepository.findByKeycloakUserId("kc-host")).thenReturn(Optional.of(hostUser));

        User regularUser = new User();
        regularUser.setKeycloakUserId("kc-guest");
        regularUser.setFirstName("Guest");
        regularUser.setLastName("One");
        regularUser.setAccountRole(UserRole.USER);
        when(userRepository.findByKeycloakUserId("kc-guest")).thenReturn(Optional.of(regularUser));

        assertThat(service.getMe("kc-host").isHost()).isTrue();
        assertThat(service.getMe("kc-guest").isHost()).isFalse();
    }
}
