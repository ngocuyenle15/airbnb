package com.userservice.service;

import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.dto.response.HostPayoutAccountResponse;
import com.userservice.entity.*;
import com.userservice.exception.BusinessConflictException;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.repository.HostPayoutAccountRepository;
import com.userservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class HostPayoutAccountService {
    private final HostPayoutAccountRepository repository;
    private final UserRepository userRepository;
    private final PayoutAccountCrypto crypto;
    private final UserService userService;

    /**
     * Saves bank details only. A new account starts PENDING_VERIFICATION and the user does NOT become a
     * HOST here (review finding U1): an admin must verify the account first, see {@link #verify}.
     * An already VERIFIED default account is never demoted by a new, unverified one, so payment checkout
     * keeps working while the new account waits for review.
     */
    @Transactional
    public HostPayoutAccountResponse create(String keycloakUserId, HostPayoutAccountRequest request) {
        userRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        UUID hostId = UUID.fromString(keycloakUserId);
        List<HostPayoutAccount> existing = repository.findByHostIdOrderByCreatedAtDesc(hostId);
        boolean hasVerifiedDefault = existing.stream().anyMatch(HostPayoutAccountService::isVerifiedDefault);
        boolean makeDefault = existing.isEmpty() || (Boolean.TRUE.equals(request.isDefault()) && !hasVerifiedDefault);
        if (makeDefault) {
            existing.forEach(account -> account.setDefaultAccount(false));
            repository.saveAll(existing);
        }

        String accountNumber = request.accountNumber().trim();
        HostPayoutAccount saved = repository.save(HostPayoutAccount.builder()
                .hostId(hostId)
                .bankCode(request.bankCode().trim().toUpperCase())
                .bankName(request.bankName().trim())
                .accountNumberEncrypted(crypto.encrypt(accountNumber))
                .accountNumberLast4(accountNumber.substring(accountNumber.length() - 4))
                .accountHolderName(request.accountHolderName().trim().toUpperCase())
                .defaultAccount(makeDefault)
                .status(HostPayoutAccountStatus.PENDING_VERIFICATION)
                .build());
        return toResponse(saved, false);
    }

    @Transactional(readOnly = true)
    public List<HostPayoutAccountResponse> listMine(String keycloakUserId) {
        User user = userRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return repository.findByHostIdOrderByCreatedAtDesc(UUID.fromString(user.getKeycloakUserId())).stream()
                .map(account -> toResponse(account, false)).toList();
    }

    /** Admin review queue (masked account numbers only). */
    @Transactional(readOnly = true)
    public List<HostPayoutAccountResponse> listByStatus(HostPayoutAccountStatus status) {
        return repository.findByStatusOrderByCreatedAtAsc(status).stream()
                .map(account -> toResponse(account, false)).toList();
    }

    /**
     * Admin verification. Marks the account VERIFIED, makes it the default when the host has no verified
     * default yet, and only then grants the HOST realm role. If the Keycloak role assignment fails the
     * transaction rolls back, so the account stays pending and the admin can retry.
     */
    @Transactional
    public HostPayoutAccountResponse verify(UUID accountId) {
        HostPayoutAccount account = findAccount(accountId);
        if (account.getStatus() != HostPayoutAccountStatus.PENDING_VERIFICATION) {
            throw new BusinessConflictException("Only accounts pending verification can be verified");
        }
        List<HostPayoutAccount> others = repository.findByHostIdOrderByCreatedAtDesc(account.getHostId()).stream()
                .filter(other -> !other.getId().equals(account.getId()))
                .toList();
        if (others.stream().noneMatch(HostPayoutAccountService::isVerifiedDefault)) {
            others.forEach(other -> other.setDefaultAccount(false));
            repository.saveAll(others);
            account.setDefaultAccount(true);
        }
        account.setStatus(HostPayoutAccountStatus.VERIFIED);
        HostPayoutAccount saved = repository.save(account);

        String keycloakUserId = account.getHostId().toString();
        User user = userRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (user.getAccountRole() != UserRole.HOST && user.getAccountRole() != UserRole.ADMIN) {
            userService.becomeHost(keycloakUserId);
        }
        return toResponse(saved, false);
    }

    @Transactional
    public HostPayoutAccountResponse reject(UUID accountId) {
        HostPayoutAccount account = findAccount(accountId);
        if (account.getStatus() != HostPayoutAccountStatus.PENDING_VERIFICATION) {
            throw new BusinessConflictException("Only accounts pending verification can be rejected");
        }
        account.setStatus(HostPayoutAccountStatus.REJECTED);
        account.setDefaultAccount(false);
        return toResponse(repository.save(account), false);
    }

    @Transactional(readOnly = true)
    public HostPayoutAccountResponse getDefault(UUID hostId) {
        HostPayoutAccount account = repository
                .findFirstByHostIdAndDefaultAccountTrueAndStatus(hostId, HostPayoutAccountStatus.VERIFIED)
                .orElseThrow(() -> new ResourceNotFoundException("Host does not have a verified payout account"));
        return toResponse(account, true);
    }

    @Transactional(readOnly = true)
    public HostPayoutAccountResponse getById(UUID accountId) {
        return toResponse(findAccount(accountId), true);
    }

    private static boolean isVerifiedDefault(HostPayoutAccount account) {
        return account.isDefaultAccount() && account.getStatus() == HostPayoutAccountStatus.VERIFIED;
    }

    private HostPayoutAccount findAccount(UUID accountId) {
        return repository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Payout account not found"));
    }

    private HostPayoutAccountResponse toResponse(HostPayoutAccount account, boolean includeFullNumber) {
        return new HostPayoutAccountResponse(
                account.getId(), account.getHostId(), account.getBankCode(), account.getBankName(),
                "******" + account.getAccountNumberLast4(),
                includeFullNumber ? crypto.decrypt(account.getAccountNumberEncrypted()) : null,
                account.getAccountHolderName(), account.isDefaultAccount(), account.getStatus());
    }
}
