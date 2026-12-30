package com.userservice.service;

import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.entity.HostPayoutAccount;
import com.userservice.entity.HostPayoutAccountStatus;
import com.userservice.entity.User;
import com.userservice.entity.UserRole;
import com.userservice.exception.BusinessConflictException;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.repository.HostPayoutAccountRepository;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** U1: saving bank details must not self-verify the account nor grant the HOST role. */
class HostPayoutAccountServiceTest {

    private static final String KC_ID = "11111111-2222-3333-4444-555555555555";
    private static final UUID HOST_ID = UUID.fromString(KC_ID);

    private HostPayoutAccountRepository repository;
    private UserRepository userRepository;
    private UserService userService;
    private HostPayoutAccountService service;
    private final List<HostPayoutAccount> store = new ArrayList<>();
    private User user;

    @BeforeEach
    void setUp() {
        repository = mock(HostPayoutAccountRepository.class);
        userRepository = mock(UserRepository.class);
        userService = mock(UserService.class);
        service = new HostPayoutAccountService(repository, userRepository,
                new PayoutAccountCrypto("unit-test-key"), userService);
        user = new User();
        user.setKeycloakUserId(KC_ID);
        user.setAccountRole(UserRole.USER);
        when(userRepository.findByKeycloakUserId(KC_ID)).thenReturn(Optional.of(user));
        when(repository.findByHostIdOrderByCreatedAtDesc(HOST_ID)).thenAnswer(inv -> new ArrayList<>(store));
        when(repository.save(any())).thenAnswer(inv -> {
            HostPayoutAccount account = inv.getArgument(0);
            if (account.getId() == null) {
                account.setId(UUID.randomUUID());
                store.add(account);
            }
            return account;
        });
        when(repository.findById(any())).thenAnswer(inv -> store.stream()
                .filter(a -> a.getId().equals(inv.getArgument(0))).findFirst());
    }

    private static HostPayoutAccountRequest request(boolean isDefault) {
        return new HostPayoutAccountRequest("vcb", "Vietcombank", "0123456789", "nguyen van a", isDefault);
    }

    @Test
    void newAccountIsPendingAndDoesNotGrantHostRole() {
        var response = service.create(KC_ID, request(true));

        assertThat(response.status()).isEqualTo(HostPayoutAccountStatus.PENDING_VERIFICATION);
        assertThat(store.getFirst().getStatus()).isEqualTo(HostPayoutAccountStatus.PENDING_VERIFICATION);
        assertThat(response.isDefault()).isTrue();
        verify(userService, never()).becomeHost(anyString());
    }

    @Test
    void newUnverifiedAccountNeverDemotesTheVerifiedDefault() {
        service.create(KC_ID, request(true));
        HostPayoutAccount first = store.getFirst();
        service.verify(first.getId());

        var second = service.create(KC_ID, request(true));

        assertThat(second.isDefault()).isFalse();
        assertThat(first.isDefaultAccount()).isTrue();
    }

    @Test
    void adminVerificationMarksVerifiedMakesDefaultAndGrantsHost() {
        var created = service.create(KC_ID, request(true));

        var verified = service.verify(created.id());

        assertThat(verified.status()).isEqualTo(HostPayoutAccountStatus.VERIFIED);
        assertThat(verified.isDefault()).isTrue();
        verify(userService).becomeHost(KC_ID);
    }

    @Test
    void verifyingAnExistingHostDoesNotReassignRole() {
        user.setAccountRole(UserRole.HOST);
        var created = service.create(KC_ID, request(true));

        service.verify(created.id());

        verify(userService, never()).becomeHost(anyString());
    }

    @Test
    void failedRoleAssignmentPropagatesSoTheTransactionRollsBack() {
        var created = service.create(KC_ID, request(true));
        doThrow(new RuntimeException("keycloak down")).when(userService).becomeHost(KC_ID);

        assertThatThrownBy(() -> service.verify(created.id())).hasMessage("keycloak down");
        assertThat(store.getFirst().getStatus()).isEqualTo(HostPayoutAccountStatus.PENDING_VERIFICATION);
    }

    /** USER-01: the admin must be able to press Verify again after Keycloak failed. */
    @Test
    void verifyCanBeRetriedAfterTheRoleGrantFailed() {
        var created = service.create(KC_ID, request(true));
        doThrow(new RuntimeException("keycloak down")).doNothing().when(userService).becomeHost(KC_ID);
        assertThatThrownBy(() -> service.verify(created.id())).hasMessage("keycloak down");

        assertThat(service.verify(created.id()).status()).isEqualTo(HostPayoutAccountStatus.VERIFIED);

        verify(userService, times(2)).becomeHost(KC_ID);
    }

    /** USER-01: accounts already stuck as VERIFIED without the HOST role are repairable, real hosts still conflict. */
    @Test
    void verifyingAStuckVerifiedAccountOnlyRepeatsTheGrant() {
        var created = service.create(KC_ID, request(true));
        store.getFirst().setStatus(HostPayoutAccountStatus.VERIFIED);

        assertThat(service.verify(created.id()).status()).isEqualTo(HostPayoutAccountStatus.VERIFIED);
        verify(userService).becomeHost(KC_ID);

        user.setAccountRole(UserRole.HOST);
        assertThatThrownBy(() -> service.verify(created.id())).isInstanceOf(BusinessConflictException.class);
    }

    @Test
    void onlyPendingAccountsCanBeVerifiedOrRejected() {
        var created = service.create(KC_ID, request(true));
        service.reject(created.id());

        assertThat(store.getFirst().getStatus()).isEqualTo(HostPayoutAccountStatus.REJECTED);
        assertThat(store.getFirst().isDefaultAccount()).isFalse();
        assertThatThrownBy(() -> service.verify(created.id())).isInstanceOf(BusinessConflictException.class);
        assertThatThrownBy(() -> service.reject(created.id())).isInstanceOf(BusinessConflictException.class);
        verify(userService, never()).becomeHost(anyString());
    }

    @Test
    void setDefaultSwitchesToAnotherVerifiedAccountAndDeactivateProtectsLastVerifiedHostAccount() {
        var first = service.create(KC_ID, request(true));
        service.verify(first.id());
        user.setAccountRole(UserRole.HOST);

        // Cannot deactivate sole verified account of an active HOST
        assertThatThrownBy(() -> service.deactivate(KC_ID, first.id()))
                .isInstanceOf(BusinessConflictException.class);

        var second = service.create(KC_ID, request(true));
        service.verify(second.id());

        var switched = service.setDefault(KC_ID, second.id());
        assertThat(switched.isDefault()).isTrue();
        assertThat(store.stream().filter(a -> a.getId().equals(first.id())).findFirst().orElseThrow().isDefaultAccount())
                .isFalse();

        // Deactivating default promotes the remaining verified account automatically
        var deactivated = service.deactivate(KC_ID, second.id());
        assertThat(deactivated.status()).isEqualTo(HostPayoutAccountStatus.INACTIVE);
        assertThat(deactivated.isDefault()).isFalse();
        assertThat(store.stream().filter(a -> a.getId().equals(first.id())).findFirst().orElseThrow().isDefaultAccount())
                .isTrue();
    }

    @Test
    void missingDefaultAccountIsNotFound() {
        when(repository.findFirstByHostIdAndDefaultAccountTrueAndStatus(HOST_ID, HostPayoutAccountStatus.VERIFIED))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getDefault(HOST_ID)).isInstanceOf(ResourceNotFoundException.class);
    }
}
