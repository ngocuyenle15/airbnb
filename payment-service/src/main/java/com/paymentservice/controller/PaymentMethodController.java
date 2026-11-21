package com.paymentservice.controller;

import com.paymentservice.dto.request.CreatePaymentMethodRequest;
import com.paymentservice.dto.response.PaymentMethodResponse;
import com.paymentservice.security.CallerIdentity;
import com.paymentservice.service.PaymentMethodService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Payment methods of the current user. The owner is always the JWT subject,
 * never a request parameter.
 */
@RestController
@RequestMapping("/payment-methods")
@RequiredArgsConstructor
public class PaymentMethodController {

    private final PaymentMethodService paymentMethodService;

    /**
     * Create new payment method for the current user
     * POST /payments/payment-methods
     */
    @PostMapping
    public ResponseEntity<PaymentMethodResponse> createPaymentMethod(
        @AuthenticationPrincipal Jwt jwt,
        @Valid @RequestBody CreatePaymentMethodRequest request) {
        UUID userId = CallerIdentity.requireUserId(jwt);
        PaymentMethodResponse response = paymentMethodService.createPaymentMethod(userId, request);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    /**
     * Get all payment methods of the current user
     * GET /payments/payment-methods
     */
    @GetMapping
    public ResponseEntity<List<PaymentMethodResponse>> getUserPaymentMethods(@AuthenticationPrincipal Jwt jwt) {
        UUID userId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(paymentMethodService.getUserPaymentMethods(userId));
    }

    /**
     * Get one payment method of the current user
     * GET /payments/payment-methods/{id}
     */
    @GetMapping("/{id}")
    public ResponseEntity<PaymentMethodResponse> getPaymentMethod(
        @PathVariable UUID id,
        @AuthenticationPrincipal Jwt jwt) {
        UUID userId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(paymentMethodService.getPaymentMethod(userId, id));
    }

    /**
     * Delete a payment method of the current user
     * DELETE /payments/payment-methods/{id}
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletePaymentMethod(
        @PathVariable UUID id,
        @AuthenticationPrincipal Jwt jwt) {
        UUID userId = CallerIdentity.requireUserId(jwt);
        paymentMethodService.deletePaymentMethod(userId, id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Set a payment method of the current user as default
     * PUT /payments/payment-methods/{id}/set-default
     */
    @PutMapping("/{id}/set-default")
    public ResponseEntity<PaymentMethodResponse> setAsDefault(
        @PathVariable UUID id,
        @AuthenticationPrincipal Jwt jwt) {
        UUID userId = CallerIdentity.requireUserId(jwt);
        return ResponseEntity.ok(paymentMethodService.setAsDefault(userId, id));
    }
}
