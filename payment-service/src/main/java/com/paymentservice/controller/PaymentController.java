package com.paymentservice.controller;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.response.CheckoutResponse;
import com.paymentservice.service.PaymentService;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;
import java.util.Map;
import java.net.URI;
import com.paymentservice.dto.response.PaymentStatusResponse;

@RestController
@Slf4j
@RequiredArgsConstructor
public class PaymentController {
    private final PaymentService paymentService;
    private final VnpayConfig vnpayConfig;

    @PostMapping("/checkout")
    public ResponseEntity<CheckoutResponse> checkout(
            @Valid @RequestBody CheckoutRequest request,
                @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest servletRequest
    ) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Jwt jwt = (Jwt) authentication.getPrincipal();

        log.info("[API] POST /checkout roomId={} userId={} currency={}",
                request.getRoomId(), jwt.getSubject(), request.getCurrency());

        CheckoutResponse response = paymentService.checkout(request, idempotencyKey, servletRequest.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** B1: resume payment of an existing PENDING_PAYMENT booking without creating a new hold. */
    @PostMapping("/bookings/{bookingId}/resume")
    public ResponseEntity<CheckoutResponse> resumeCheckout(@PathVariable UUID bookingId) {
        return ResponseEntity.ok(paymentService.resumeCheckout(bookingId));
    }

    @GetMapping("/vnpay/ipn")
    public ResponseEntity<Map<String, String>> handleVnpayIpn(@RequestParam Map<String, String> params) {
        return ResponseEntity.ok(paymentService.handleVnpayIpn(params));
    }

    @GetMapping("/vnpay/return")
    public ResponseEntity<Void> handleVnpayReturn(@RequestParam Map<String, String> params) {
        UUID paymentId = paymentService.resolvePaymentIdFromVnpayReturn(params);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(vnpayConfig.getFrontendResultUrl() + "?paymentId=" + paymentId))
                .build();
    }

    @GetMapping("/{paymentId}/status")
    public ResponseEntity<PaymentStatusResponse> status(@PathVariable UUID paymentId) {
        return ResponseEntity.ok(paymentService.getPaymentStatus(paymentId));
    }

}
