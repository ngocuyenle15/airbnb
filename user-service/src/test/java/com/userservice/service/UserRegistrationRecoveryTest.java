package com.userservice.service;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.userservice.dto.identity.ClientTokenExchangeResponse;
import com.userservice.dto.identity.KeycloakUserResponse;
import com.userservice.dto.identity.TokenExchangeResponse;
import com.userservice.dto.request.RegistrationRequest;
import com.userservice.entity.User;
import com.userservice.entity.UserRole;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.mapper.UserMapper;
import com.userservice.repository.HostProfileRepository;
import com.userservice.repository.IdentityClient;
import com.userservice.repository.UserRepository;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** USER-02: an interrupted registration must be recoverable by its owner and by nobody else. */
class UserRegistrationRecoveryTest {

    private static final String KC_ID = "kc-orphan";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final IdentityClient identityClient = mock(IdentityClient.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, byte[]> kafkaTemplate = mock(KafkaTemplate.class);
    private final RegistrationRequest request = RegistrationRequest.builder()
            .username("guest-one").password("password123").email("guest@example.com")
            .firstName("Guest").lastName("One").dateOfBirth(LocalDate.of(1990, 1, 1)).build();
    private UserService service;

    @BeforeEach
    void setUp() {
        service = new UserService(userRepository, mock(HostProfileRepository.class), identityClient, userMapper,
                mock(CloudinaryService.class), kafkaTemplate, new ObjectMapper());
        service.clientId = "client";
        service.clientSecret = "secret";
        service.frontendUrl = "http://localhost:3000";
        when(identityClient.exchangeClientToken(any()))
                .thenReturn(ClientTokenExchangeResponse.builder().accessToken("client-token").build());
        when(userMapper.toUser(request)).thenAnswer(inv -> {
            User user = new User();
            user.setFirstName("Guest");
            user.setLastName("One");
            return user;
        });
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private void createUserFailsWith(int status) {
        FeignException failure = mock(FeignException.class);
        when(failure.status()).thenReturn(status);
        when(identityClient.createUser(anyString(), any())).thenThrow(failure);
    }

    private KeycloakUserResponse identity(String email) {
        KeycloakUserResponse identity = new KeycloakUserResponse();
        identity.setId(KC_ID);
        identity.setUsername("Guest-One");
        identity.setEmail(email);
        identity.setFirstName("Guest");
        identity.setLastName("One");
        identity.setEnabled(true);
        return identity;
    }

    private void orphanExists(String email) {
        when(identityClient.findUsersByUsername("Bearer client-token", "guest-one", true))
                .thenReturn(List.of(identity(email)));
    }

    private void passwordAuthenticates(String subject) {
        TokenExchangeResponse proof = mock(TokenExchangeResponse.class);
        when(proof.getAccessToken()).thenReturn(
                new PlainJWT(new JWTClaimsSet.Builder().subject(subject).build()).serialize());
        when(identityClient.exchangeToken(any())).thenReturn(proof);
    }

    @Test
    void timedOutCreationIsCompletedForItsOwner() {
        createUserFailsWith(-1);
        orphanExists("guest@example.com");
        passwordAuthenticates(KC_ID);

        assertThat(service.register(request).firstName()).isEqualTo("Guest");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getKeycloakUserId()).isEqualTo(KC_ID);
        assertThat(saved.getValue().getAccountRole()).isEqualTo(UserRole.USER);
        assertThat(saved.getValue().getDateOfBirth()).isEqualTo(LocalDate.of(1990, 1, 1));
        verify(identityClient, never()).deleteUser(anyString(), anyString());
    }

    @Test
    void registeringAgainAfterATimeoutCompletesInsteadOfConflicting() {
        createUserFailsWith(409);
        orphanExists("guest@example.com");
        passwordAuthenticates(KC_ID);

        service.register(request);

        verify(userRepository).save(any(User.class));
    }

    @Test
    void existingAccountIsNeverRecoveredNorPasswordChecked() {
        createUserFailsWith(409);
        orphanExists("guest@example.com");
        passwordAuthenticates(KC_ID);
        when(userRepository.findByKeycloakUserId(KC_ID)).thenReturn(Optional.of(new User()));

        assertThatThrownBy(() -> service.register(request)).isInstanceOf(FeignException.class);

        verify(identityClient, never()).exchangeToken(any());
        verify(userRepository, never()).save(any(User.class));
        verify(identityClient, never()).deleteUser(anyString(), anyString());
    }

    @Test
    void orphanIsRefusedWithoutItsPassword() {
        createUserFailsWith(409);
        orphanExists("guest@example.com");
        when(identityClient.exchangeToken(any())).thenThrow(mock(FeignException.class));

        assertThatThrownBy(() -> service.register(request)).isInstanceOf(FeignException.class);
        verify(userRepository, never()).save(any(User.class));
        verify(identityClient, never()).deleteUser(anyString(), anyString());
    }

    @Test
    void orphanIsRefusedWhenEmailDiffersOrPasswordBelongsToSomeoneElse() {
        createUserFailsWith(409);
        orphanExists("other@example.com");
        passwordAuthenticates(KC_ID);
        assertThatThrownBy(() -> service.register(request)).isInstanceOf(FeignException.class);

        orphanExists("guest@example.com");
        passwordAuthenticates("kc-someone-else");
        assertThatThrownBy(() -> service.register(request)).isInstanceOf(FeignException.class);
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void rejectedRequestIsNotTreatedAsAnOrphan() {
        createUserFailsWith(400);

        assertThatThrownBy(() -> service.register(request)).isInstanceOf(FeignException.class);

        verify(identityClient, never()).findUsersByUsername(anyString(), anyString(), anyBoolean());
    }

    @Test
    void doesNotDeleteTheIdentityWhenAConcurrentRequestSavedItsProfile() {
        when(identityClient.createUser(anyString(), any())).thenReturn(
                ResponseEntity.created(URI.create("http://keycloak/admin/realms/airbnb/users/" + KC_ID)).build());
        when(userRepository.save(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate"));
        User existing = new User();
        existing.setFirstName("Guest");
        when(userRepository.findByKeycloakUserId(KC_ID)).thenReturn(Optional.of(existing));

        assertThat(service.register(request).firstName()).isEqualTo("Guest");

        verify(identityClient, never()).deleteUser(anyString(), anyString());
    }

    @Test
    void missingProfileIsCreatedFromTheVerifiedIdentity() {
        when(identityClient.getUser("Bearer client-token", KC_ID)).thenReturn(identity("guest@example.com"));

        var profile = service.provisionMissingProfile(jwt("HOST"));

        assertThat(profile.firstName()).isEqualTo("Guest");
        assertThat(profile.isHost()).isTrue();
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getKeycloakUserId()).isEqualTo(KC_ID);
    }

    @Test
    void disabledOrServiceIdentitiesGetNoProfile() {
        KeycloakUserResponse disabled = identity("guest@example.com");
        disabled.setEnabled(false);
        KeycloakUserResponse serviceAccount = identity(null);
        serviceAccount.setUsername("service-account-booking_service");
        when(identityClient.getUser(anyString(), eq(KC_ID))).thenReturn(disabled, serviceAccount);

        assertThatThrownBy(() -> service.provisionMissingProfile(jwt("USER")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.provisionMissingProfile(jwt("USER")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(userRepository, never()).save(any(User.class));
    }

    /** C10: the welcome e-mail event carries a stable id the consumer can dedupe on. */
    @Test
    void welcomeEmailEventHasAStableEventId() {
        when(identityClient.createUser(anyString(), any())).thenReturn(
                ResponseEntity.created(URI.create("http://keycloak/admin/realms/airbnb/users/" + KC_ID)).build());

        service.register(request);

        ArgumentCaptor<byte[]> payload = ArgumentCaptor.forClass(byte[].class);
        verify(kafkaTemplate, timeout(5000)).send(eq("user.notification.email"), payload.capture());
        assertThat(new String(payload.getValue(), StandardCharsets.UTF_8))
                .contains("\"eventId\":\"USER_REGISTERED:" + KC_ID + "\"");
    }

    private static Jwt jwt(String role) {
        return Jwt.withTokenValue("token").header("alg", "none").subject(KC_ID)
                .claim("realm_access", Map.of("roles", List.of(role))).build();
    }
}
