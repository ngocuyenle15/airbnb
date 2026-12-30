package com.paymentservice.controller;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.BookingRefundSummaryResponse;
import com.paymentservice.dto.response.RefundResponse;
import com.paymentservice.security.CallerIdentity;
import com.paymentservice.service.RefundService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/refunds")
@RequiredArgsConstructor
public class RefundController {

    private final RefundService refundService;

    /**
     * Moves real money. Only booking-service (service account with realm role SERVICE_BOOKING)
     * may call it; booking-service decides the amount from its cancellation/complaint rules.
     * A guest/host/admin user token is rejected (review finding S2).
     */
    @PostMapping("/booking/{bookingId}")
    public ResponseEntity<RefundResponse> processBookingRefund(
            @PathVariable UUID bookingId,
            @Valid @RequestBody BookingRefundRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireRealmRole(jwt, CallerIdentity.SERVICE_BOOKING);
        RefundResponse response = refundService.processBookingRefund(bookingId, request);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    /**
     * C4: refund state of one booking, for booking-service and admins.
     * GET /payments/refunds/booking/{bookingId}/summary
     */
    @GetMapping("/booking/{bookingId}/summary")
    public ResponseEntity<BookingRefundSummaryResponse> getBookingRefundSummary(
            @PathVariable UUID bookingId,
            @AuthenticationPrincipal Jwt jwt) {
        if (!CallerIdentity.isAdmin(jwt)) {
            CallerIdentity.requireRealmRole(jwt, CallerIdentity.SERVICE_BOOKING);
        }
        return ResponseEntity.ok(refundService.getBookingRefundSummary(bookingId));
    }

    /**
     * Get refund by ID
     * GET /payments/refunds/{id}
     */
    @GetMapping("/{id}")
    public ResponseEntity<RefundResponse> getRefund(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        RefundResponse response = refundService.getRefund(id);
        return ResponseEntity.ok(response);
    }

    /**
     * Get all refunds for a transaction
     * GET /payments/refunds/transaction/{transactionId}
     */
    @GetMapping("/transaction/{transactionId}")
    public ResponseEntity<List<RefundResponse>> getTransactionRefunds(
            @PathVariable UUID transactionId,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireAdmin(jwt);
        List<RefundResponse> refunds = refundService.getTransactionRefunds(transactionId);
        return ResponseEntity.ok(refunds);
    }
}
