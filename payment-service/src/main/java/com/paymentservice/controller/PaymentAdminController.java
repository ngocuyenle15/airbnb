package com.paymentservice.controller;

import com.paymentservice.dto.ApiResponse;
import com.paymentservice.dto.request.ManualRefundCompleteRequest;
import com.paymentservice.dto.request.MarkPayoutSettledRequest;
import com.paymentservice.dto.request.ResolvePayoutAdjustmentRequest;
import com.paymentservice.dto.response.AdminPaymentOverviewResponse;
import com.paymentservice.dto.response.AdminRefundRecordResponse;
import com.paymentservice.dto.response.AdminTransactionPageResponse;
import com.paymentservice.dto.response.AdminTransactionRecordResponse;
import com.paymentservice.dto.response.AdminHostPayableResponse;
import com.paymentservice.dto.response.RefundResponse;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.security.CallerIdentity;
import com.paymentservice.service.PaymentAdminService;
import com.paymentservice.service.RefundService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class PaymentAdminController {
    private final PaymentAdminService paymentAdminService;
    private final RefundService refundService;

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<AdminPaymentOverviewResponse>> overview(@AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<AdminPaymentOverviewResponse>builder()
                .success(true)
                .message("Get payment admin overview success")
                .data(paymentAdminService.getOverview())
                .build());
    }

    @GetMapping("/refunds")
    public ResponseEntity<ApiResponse<List<AdminRefundRecordResponse>>> refunds(@AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<List<AdminRefundRecordResponse>>builder()
                .success(true)
                .message("Get admin refunds success")
                .data(paymentAdminService.getRefunds())
                .build());
    }

    @PostMapping("/refunds/{refundId}/retry")
    public ResponseEntity<ApiResponse<RefundResponse>> retryRefund(
            @PathVariable UUID refundId,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<RefundResponse>builder()
                .success(true)
                .message("Refund retry processed")
                .data(refundService.retryFailedRefund(refundId))
                .build());
    }

    @PostMapping("/refunds/{refundId}/mark-completed")
    public ResponseEntity<ApiResponse<RefundResponse>> markRefundCompleted(
            @PathVariable UUID refundId,
            @Valid @RequestBody ManualRefundCompleteRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        UUID adminId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(ApiResponse.<RefundResponse>builder()
                .success(true)
                .message("Refund marked as completed manually")
                .data(refundService.markRefundCompletedManually(
                        refundId, adminId, request.externalReference(), request.note()))
                .build());
    }

    @GetMapping("/transactions")
    public ResponseEntity<ApiResponse<List<AdminTransactionRecordResponse>>> transactions(@AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<List<AdminTransactionRecordResponse>>builder()
                .success(true)
                .message("Get admin transactions success")
                .data(paymentAdminService.getTransactions())
                .build());
    }

    @GetMapping("/transactions/page")
    public ResponseEntity<ApiResponse<AdminTransactionPageResponse>> transactionsPage(
            @RequestParam(defaultValue = "PAYMENT") String type,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<AdminTransactionPageResponse>builder()
                .success(true)
                .message("Get admin transactions success")
                .data(paymentAdminService.getTransactionsPage(type, status, search, page, size))
                .build());
    }

    @GetMapping("/host-payables")
    public ResponseEntity<ApiResponse<List<AdminHostPayableResponse>>> hostPayables(
            @RequestParam(required = false) PayoutStatus status,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        return ResponseEntity.ok(ApiResponse.<List<AdminHostPayableResponse>>builder()
                .success(true).message("Get host payables success")
                .data(paymentAdminService.getHostPayables(status)).build());
    }

    @PostMapping("/host-payables/{payoutId}/mark-settled")
    public ResponseEntity<ApiResponse<AdminHostPayableResponse>> markSettled(
            @PathVariable UUID payoutId,
            @Valid @RequestBody MarkPayoutSettledRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        UUID adminId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(ApiResponse.<AdminHostPayableResponse>builder()
                .success(true).message("Host payable marked as settled")
                .data(paymentAdminService.markSettled(payoutId, adminId, request)).build());
    }

    @PostMapping("/host-payables/{payoutId}/resolve-adjustment")
    public ResponseEntity<ApiResponse<AdminHostPayableResponse>> resolveAdjustment(
            @PathVariable UUID payoutId,
            @Valid @RequestBody ResolvePayoutAdjustmentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        UUID adminId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(ApiResponse.<AdminHostPayableResponse>builder()
                .success(true).message("Host payable adjustment resolved")
                .data(paymentAdminService.resolveAdjustment(payoutId, adminId, request)).build());
    }
}
