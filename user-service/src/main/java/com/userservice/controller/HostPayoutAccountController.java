package com.userservice.controller;

import com.userservice.dto.ApiResponse;
import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.dto.response.HostPayoutAccountResponse;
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
                .success(true).message("Payout account saved")
                .data(service.create(jwt.getSubject(), request)).build());
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<List<HostPayoutAccountResponse>>> mine(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(ApiResponse.<List<HostPayoutAccountResponse>>builder()
                .success(true).data(service.listMine(jwt.getSubject())).build());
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

    private void requirePaymentServiceOrAdmin(Jwt jwt) {
        String client = jwt.getClaimAsString("azp");
        if (client == null) client = jwt.getClaimAsString("client_id");
        Object realmAccess = jwt.getClaim("realm_access");
        boolean admin = realmAccess instanceof java.util.Map<?, ?> map
                && map.get("roles") instanceof java.util.Collection<?> roles
                && roles.stream().map(String::valueOf)
                .anyMatch(role -> role.equals("ADMIN") || role.equals("ROLE_ADMIN"));
        if (!"payment_service".equals(client) && !admin) {
            throw new org.springframework.security.access.AccessDeniedException("Service or admin access required");
        }
    }
}
