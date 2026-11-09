package com.paymentservice.dto.response;

import com.paymentservice.entity.PaymentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CheckoutResponse {
    private UUID bookingId;
    private UUID paymentId;
    private String provider;
    private String merchantTransactionRef;
    private String paymentUrl;
    private long totalAmount;
    private String currency;
    private PaymentStatus paymentStatus;
    private LocalDateTime expiresAt;
    private String message;
}
