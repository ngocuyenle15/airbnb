package com.userservice.service;

import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.dto.response.HostPayoutAccountResponse;
import com.userservice.entity.*;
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

    @Transactional
    public HostPayoutAccountResponse create(String keycloakUserId, HostPayoutAccountRequest request) {
        User user = userRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
        UUID hostId = UUID.fromString(keycloakUserId);
        List<HostPayoutAccount> existing = repository.findByHostIdOrderByCreatedAtDesc(hostId);
        boolean makeDefault = existing.isEmpty() || Boolean.TRUE.equals(request.isDefault());
        if (makeDefault) existing.forEach(account -> account.setDefaultAccount(false));
        repository.saveAll(existing);

        String accountNumber = request.accountNumber().trim();
        HostPayoutAccount saved = repository.save(HostPayoutAccount.builder()
                .hostId(hostId)
                .bankCode(request.bankCode().trim().toUpperCase())
                .bankName(request.bankName().trim())
                .accountNumberEncrypted(crypto.encrypt(accountNumber))
                .accountNumberLast4(accountNumber.substring(accountNumber.length() - 4))
                .accountHolderName(request.accountHolderName().trim().toUpperCase())
                .defaultAccount(makeDefault)
                // Sandbox flow: verification is manual later; account is usable immediately for testing.
                .status(HostPayoutAccountStatus.VERIFIED)
                .build());

        if (user.getAccountRole() != UserRole.HOST) userService.becomeHost(keycloakUserId);
        return toResponse(saved, false);
    }

    @Transactional(readOnly = true)
    public List<HostPayoutAccountResponse> listMine(String keycloakUserId) {
        User user = userRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
        return repository.findByHostIdOrderByCreatedAtDesc(UUID.fromString(user.getKeycloakUserId())).stream()
                .map(account -> toResponse(account, false)).toList();
    }

    @Transactional(readOnly = true)
    public HostPayoutAccountResponse getDefault(UUID hostId) {
        HostPayoutAccount account = repository
                .findFirstByHostIdAndDefaultAccountTrueAndStatus(hostId, HostPayoutAccountStatus.VERIFIED)
                .orElseThrow(() -> new IllegalStateException("Host does not have a verified payout account"));
        return toResponse(account, true);
    }

    @Transactional(readOnly = true)
    public HostPayoutAccountResponse getById(UUID accountId) {
        return toResponse(repository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Payout account not found")), true);
    }

    private HostPayoutAccountResponse toResponse(HostPayoutAccount account, boolean includeFullNumber) {
        return new HostPayoutAccountResponse(
                account.getId(), account.getHostId(), account.getBankCode(), account.getBankName(),
                "******" + account.getAccountNumberLast4(),
                includeFullNumber ? crypto.decrypt(account.getAccountNumberEncrypted()) : null,
                account.getAccountHolderName(), account.isDefaultAccount(), account.getStatus());
    }
}
