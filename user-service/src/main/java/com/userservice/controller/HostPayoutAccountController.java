package com.userservice.controller;

import com.userservice.dto.ApiResponse;
import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.dto.response.HostPayoutAccountResponse;
import com.userservice.entity.HostPayoutAccountStatus;
import com.userservice.service.HostPayoutAccountService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/host-payout-accounts")
@RequiredArgsConstructor
public class HostPayoutAccountController {
    private final HostPayoutAccountService service;

    @PostMapping
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> create(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody HostPayoutAccountRequest request) {
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).message("Payout account submitted for admin verification")
                .data(service.create(jwt.getSubject(), request)).build());
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<List<HostPayoutAccountResponse>>> mine(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(ApiResponse.<List<HostPayoutAccountResponse>>builder()
                .success(true).data(service.listMine(jwt.getSubject())).build());
    }

    @PutMapping("/{accountId}/default")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> setDefault(
            @PathVariable UUID accountId,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).message("Default payout account updated")
                .data(service.setDefault(jwt.getSubject(), accountId)).build());
    }

    @DeleteMapping("/{accountId}")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> deactivate(
            @PathVariable UUID accountId,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).message("Payout account deactivated")
                .data(service.deactivate(jwt.getSubject(), accountId)).build());
    }

    @GetMapping("/{hostId}/default")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> defaultAccount(
            @PathVariable UUID hostId, @AuthenticationPrincipal Jwt jwt) {
        requirePaymentServiceOrAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).data(service.getDefault(hostId)).build());
    }

    @GetMapping("/account/{accountId}")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> account(
            @PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        requirePaymentServiceOrAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).data(service.getById(accountId)).build());
    }

    /** Admin review queue; defaults to accounts awaiting verification. Masked numbers only. */
    @GetMapping("/admin")
    public ResponseEntity<ApiResponse<List<HostPayoutAccountResponse>>> adminList(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "PENDING_VERIFICATION") HostPayoutAccountStatus status) {
        requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<List<HostPayoutAccountResponse>>builder()
                .success(true).data(service.listByStatus(status)).build());
    }

    /** Admin verifies bank details; this is the step that grants the HOST role (finding U1). */
    @PutMapping("/admin/{accountId}/verify")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> verify(
            @PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).message("Payout account verified")
                .data(service.verify(accountId)).build());
    }

    @PutMapping("/admin/{accountId}/reject")
    public ResponseEntity<ApiResponse<HostPayoutAccountResponse>> reject(
            @PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<HostPayoutAccountResponse>builder()
                .success(true).message("Payout account rejected")
                .data(service.reject(accountId)).build());
    }

    static void requireAdmin(Jwt jwt) {
        java.util.Collection<?> roles = realmRoles(jwt);
        if (!roles.contains("ADMIN") && !roles.contains("ROLE_ADMIN")) {
            throw new org.springframework.security.access.AccessDeniedException("Admin access required");
        }
    }

    private static java.util.Collection<?> realmRoles(Jwt jwt) {
        if (jwt == null) {
            return List.of();
        }
        Object realmAccess = jwt.getClaim("realm_access");
        return realmAccess instanceof java.util.Map<?, ?> map
                && map.get("roles") instanceof java.util.Collection<?> c ? c : List.of();
    }

    /**
     * Returns DECRYPTED bank account numbers, so the caller must be the payment_service
     * service account (realm role SERVICE_PAYMENT) or an admin. The previous azp string check
     * accepted anyone holding the leaked payment_service secret (review finding N7).
     */
    static void requirePaymentServiceOrAdmin(Jwt jwt) {
        if (jwt == null) {
            throw new org.springframework.security.access.AccessDeniedException("Service or admin access required");
        }
        Object realmAccess = jwt.getClaim("realm_access");
        java.util.Collection<?> roles = realmAccess instanceof java.util.Map<?, ?> map
                && map.get("roles") instanceof java.util.Collection<?> c ? c : java.util.List.of();
        boolean admin = roles.contains("ADMIN") || roles.contains("ROLE_ADMIN");
        boolean paymentService = roles.contains("SERVICE_PAYMENT");
        if (!paymentService && !admin) {
            throw new org.springframework.security.access.AccessDeniedException("Service or admin access required");
        }
    }
}
