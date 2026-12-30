package com.userservice.service;

import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.dto.response.HostPayoutAccountResponse;
import com.userservice.entity.*;
import com.userservice.exception.BusinessConflictException;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.repository.HostPayoutAccountRepository;
import com.userservice.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.UUID;

@Service
public class HostPayoutAccountService {
    static final int MAX_PENDING_ACCOUNTS_PER_HOST = 2;

    private final HostPayoutAccountRepository repository;
    private final UserRepository userRepository;
    private final PayoutAccountCrypto crypto;
    private final UserService userService;
    private final TransactionTemplate transactionTemplate;

    public HostPayoutAccountService(
            HostPayoutAccountRepository repository,
            UserRepository userRepository,
            PayoutAccountCrypto crypto,
            UserService userService
    ) {
        this(repository, userRepository, crypto, userService, null);
    }

    @Autowired
    public HostPayoutAccountService(
            HostPayoutAccountRepository repository,
            UserRepository userRepository,
            PayoutAccountCrypto crypto,
            UserService userService,
            TransactionTemplate transactionTemplate
    ) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.crypto = crypto;
        this.userService = userService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Saves bank details only. A new account starts PENDING_VERIFICATION and the user does NOT become a
     * HOST here (review finding U1): an admin must verify the account first, see {@link #verify}.
     * An already VERIFIED default account is never demoted by a new, unverified one, so payment checkout
     * keeps working while the new account waits for review.
     */
    @Transactional
    public HostPayoutAccountResponse create(String keycloakUserId, HostPayoutAccountRequest request) {
        lockOrFindUser(keycloakUserId);
        UUID hostId = UUID.fromString(keycloakUserId);
        List<HostPayoutAccount> existing = repository.findByHostIdOrderByCreatedAtDesc(hostId);
        long pendingCount = existing.stream()
                .filter(account -> account.getStatus() == HostPayoutAccountStatus.PENDING_VERIFICATION)
                .count();
        if (pendingCount >= MAX_PENDING_ACCOUNTS_PER_HOST) {
            throw new BusinessConflictException("You already have pending payout accounts awaiting verification");
        }
        boolean hasVerifiedDefault = existing.stream().anyMatch(HostPayoutAccountService::isVerifiedDefault);
        boolean makeDefault = existing.isEmpty() || (Boolean.TRUE.equals(request.isDefault()) && !hasVerifiedDefault);
        if (makeDefault) {
            existing.forEach(account -> account.setDefaultAccount(false));
            repository.saveAll(existing);
            // Flush UPDATEs before INSERTing the new default row so uq_host_payout_accounts_default is never violated.
            repository.flush();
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

    @Transactional
    public HostPayoutAccountResponse setDefault(String keycloakUserId, UUID accountId) {
        lockOrFindUser(keycloakUserId);
        UUID hostId = UUID.fromString(keycloakUserId);
        HostPayoutAccount target = findAccount(accountId);
        if (!hostId.equals(target.getHostId())) {
            throw new ResourceNotFoundException("Payout account not found");
        }
        if (target.getStatus() != HostPayoutAccountStatus.VERIFIED) {
            throw new BusinessConflictException("Only VERIFIED payout accounts can be set as default");
        }
        if (target.isDefaultAccount()) {
            return toResponse(target, false);
        }
        List<HostPayoutAccount> all = repository.findByHostIdOrderByCreatedAtDesc(hostId);
        for (HostPayoutAccount account : all) {
            if (account.isDefaultAccount() && !account.getId().equals(target.getId())) {
                account.setDefaultAccount(false);
                repository.save(account);
            }
        }
        repository.flush();
        target.setDefaultAccount(true);
        return toResponse(repository.save(target), false);
    }

    /**
     * Soft-deactivates a host payout account (status = INACTIVE) without hard-deleting,
     * preserving historical references from payment_db.payouts.payout_account_id.
     */
    @Transactional
    public HostPayoutAccountResponse deactivate(String keycloakUserId, UUID accountId) {
        User user = lockOrFindUser(keycloakUserId);
        UUID hostId = UUID.fromString(keycloakUserId);
        HostPayoutAccount target = findAccount(accountId);
        if (!hostId.equals(target.getHostId())) {
            throw new ResourceNotFoundException("Payout account not found");
        }
        if (target.getStatus() == HostPayoutAccountStatus.INACTIVE) {
            return toResponse(target, false);
        }
        List<HostPayoutAccount> all = repository.findByHostIdOrderByCreatedAtDesc(hostId);
        List<HostPayoutAccount> otherVerified = all.stream()
                .filter(other -> !other.getId().equals(target.getId()))
                .filter(other -> other.getStatus() == HostPayoutAccountStatus.VERIFIED)
                .toList();
        if (target.getStatus() == HostPayoutAccountStatus.VERIFIED
                && otherVerified.isEmpty()
                && user.getAccountRole() == UserRole.HOST) {
            throw new BusinessConflictException(
                    "Hosts must keep at least one verified payout account. Verify another bank account before deactivating this one.");
        }
        boolean wasDefault = target.isDefaultAccount();
        target.setStatus(HostPayoutAccountStatus.INACTIVE);
        target.setDefaultAccount(false);
        HostPayoutAccount saved = repository.save(target);
        repository.flush();
        if (wasDefault && !otherVerified.isEmpty()) {
            HostPayoutAccount replacement = otherVerified.getFirst();
            replacement.setDefaultAccount(true);
            repository.save(replacement);
        }
        return toResponse(saved, false);
    }

    /** Admin review queue (masked account numbers only). */
    @Transactional(readOnly = true)
    public List<HostPayoutAccountResponse> listByStatus(HostPayoutAccountStatus status) {
        return repository.findByStatusOrderByCreatedAtAsc(status).stream()
                .map(account -> toResponse(account, false)).toList();
    }

    /**
     * Admin verification. Persists VERIFIED + default status inside a short DB transaction (holding
     * the host user row lock only for DB writes), then grants the HOST realm role in Keycloak
     * OUTSIDE the DB transaction so Hikari connections are never held across Keycloak HTTP calls.
     * If the grant fails the account goes back to PENDING_VERIFICATION, so it stays in the admin queue and
     * can be verified again. An account left VERIFIED without the HOST role (crash between both steps, or
     * failed compensation) only repeats the grant, which is idempotent in Keycloak.
     */
    public HostPayoutAccountResponse verify(UUID accountId) {
        record VerifyResult(HostPayoutAccount saved, String keycloakUserId, boolean needsHostRole) {}

        java.util.function.Supplier<VerifyResult> dbStep = () -> {
            HostPayoutAccount lookup = findAccount(accountId);
            String keycloakUserId = lookup.getHostId().toString();
            User user = lockOrFindUser(keycloakUserId);
            // Reload after acquiring the user row lock so status check never reads stale L1 state.
            HostPayoutAccount account = findAccount(accountId);
            boolean needsHostRole = user.getAccountRole() != UserRole.HOST && user.getAccountRole() != UserRole.ADMIN;
            if (account.getStatus() == HostPayoutAccountStatus.VERIFIED && needsHostRole) {
                return new VerifyResult(account, keycloakUserId, true);
            }
            if (account.getStatus() != HostPayoutAccountStatus.PENDING_VERIFICATION) {
                throw new BusinessConflictException("Only accounts pending verification can be verified");
            }
            List<HostPayoutAccount> others = repository.findByHostIdOrderByCreatedAtDesc(account.getHostId()).stream()
                    .filter(other -> !other.getId().equals(account.getId()))
                    .toList();
            if (others.stream().noneMatch(HostPayoutAccountService::isVerifiedDefault)) {
                others.forEach(other -> other.setDefaultAccount(false));
                repository.saveAll(others);
                repository.flush();
                account.setDefaultAccount(true);
            }
            account.setStatus(HostPayoutAccountStatus.VERIFIED);
            HostPayoutAccount saved = repository.save(account);
            repository.flush();
            return new VerifyResult(saved, keycloakUserId, needsHostRole);
        };

        VerifyResult result = transactionTemplate != null
                ? transactionTemplate.execute(status -> dbStep.get())
                : dbStep.get();
        if (result == null) {
            throw new IllegalStateException("Payout account verification transaction returned no result");
        }
        if (result.needsHostRole()) {
            try {
                userService.becomeHost(result.keycloakUserId());
            } catch (RuntimeException grantFailure) {
                returnToPendingAfterFailedGrant(accountId, result.keycloakUserId(), grantFailure);
                throw grantFailure;
            }
        }
        return toResponse(result.saved(), false);
    }

    private void returnToPendingAfterFailedGrant(UUID accountId, String keycloakUserId, RuntimeException grantFailure) {
        Runnable revert = () -> {
            User user = lockOrFindUser(keycloakUserId);
            HostPayoutAccount account = findAccount(accountId);
            // A concurrent retry may have granted the role meanwhile; never demote a real host's account.
            if (account.getStatus() == HostPayoutAccountStatus.VERIFIED
                    && user.getAccountRole() != UserRole.HOST && user.getAccountRole() != UserRole.ADMIN) {
                account.setStatus(HostPayoutAccountStatus.PENDING_VERIFICATION);
                repository.save(account);
            }
        };
        try {
            if (transactionTemplate != null) {
                transactionTemplate.executeWithoutResult(status -> revert.run());
            } else {
                revert.run();
            }
        } catch (RuntimeException revertFailure) {
            grantFailure.addSuppressed(revertFailure);
        }
    }

    @Transactional
    public HostPayoutAccountResponse reject(UUID accountId) {
        HostPayoutAccount lookup = findAccount(accountId);
        lockOrFindUser(lookup.getHostId().toString());
        HostPayoutAccount account = findAccount(accountId);
        if (account.getStatus() != HostPayoutAccountStatus.PENDING_VERIFICATION) {
            throw new BusinessConflictException("Only accounts pending verification can be rejected");
        }
        account.setStatus(HostPayoutAccountStatus.REJECTED);
        account.setDefaultAccount(false);
        return toResponse(repository.save(account), false);
    }

    private User lockOrFindUser(String keycloakUserId) {
        return userRepository.findByKeycloakUserIdForUpdate(keycloakUserId)
                .or(() -> userRepository.findByKeycloakUserId(keycloakUserId))
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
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
