package com.paymentservice.controller;

import com.paymentservice.dto.response.HostIncomeTransactionResponse;
import com.paymentservice.dto.response.TransactionResponse;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.security.CallerIdentity;
import com.paymentservice.service.PayoutService;
import com.paymentservice.service.TransactionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Read-only transaction endpoints.
 * Transactions are created only by the VNPay checkout/IPN flow; there is intentionally
 * no public POST endpoint (a client-created COMPLETED payment would be forged data).
 */
@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;
    private final PayoutService payoutService;

    /**
     * Get transaction by ID (payer, payee or admin)
     * GET /payments/transactions/{id}
     */
    @GetMapping("/{id}")
    public ResponseEntity<TransactionResponse> getTransaction(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireUserId(jwt);
        TransactionResponse response = transactionService.getTransaction(id);
        CallerIdentity.requireAnyPartyOrAdmin(jwt, response.getPayerId(), response.getPayeeId());
        return ResponseEntity.ok(response);
    }

    /**
     * Get transactions for a booking. Admin sees all; others only see rows where they are payer or payee.
     * GET /payments/transactions/booking/{bookingId}
     */
    @GetMapping("/booking/{bookingId}")
    public ResponseEntity<List<TransactionResponse>> getBookingTransactions(
            @PathVariable UUID bookingId,
            @AuthenticationPrincipal Jwt jwt) {
        UUID callerId = CallerIdentity.requireUserId(jwt);
        List<TransactionResponse> transactions = transactionService.getBookingTransactions(bookingId);
        if (CallerIdentity.isAdmin(jwt)) {
            return ResponseEntity.ok(transactions);
        }
        return ResponseEntity.ok(transactions.stream()
                .filter(tx -> callerId.equals(tx.getPayerId()) || callerId.equals(tx.getPayeeId()))
                .toList());
    }

    /**
     * Get all payment transactions for a user (payer)
     * GET /payments/transactions/user/payments/{userId}
     */
    @GetMapping("/user/payments/{userId}")
    public ResponseEntity<List<TransactionResponse>> getUserPaymentTransactions(
            @PathVariable UUID userId,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireSelfOrAdmin(jwt, userId);
        return ResponseEntity.ok(transactionService.getUserPaymentTransactions(userId));
    }

    /**
     * Get all payout transactions for a user (payee/host)
     * GET /payments/transactions/user/payouts/{userId}
     */
    @GetMapping("/user/payouts/{userId}")
    public ResponseEntity<List<TransactionResponse>> getUserPayoutTransactions(
            @PathVariable UUID userId,
            @AuthenticationPrincipal Jwt jwt) {
        CallerIdentity.requireSelfOrAdmin(jwt, userId);
        return ResponseEntity.ok(transactionService.getUserPayoutTransactions(userId));
    }

    /**
     * Get income payout records for the current host
     * GET /payments/transactions/host/{hostId}/income
     */
    @GetMapping("/host/{hostId}/income")
    public ResponseEntity<List<HostIncomeTransactionResponse>> getHostIncomeTransactions(
            @PathVariable UUID hostId,
            @AuthenticationPrincipal Jwt jwt
    ) {
        if (jwt == null || !hostId.toString().equals(jwt.getSubject())) {
            throw BusinessException.forbidden("You can only view your own host income");
        }

        return ResponseEntity.ok(payoutService.getHostIncomeTransactions(hostId));
    }
}
