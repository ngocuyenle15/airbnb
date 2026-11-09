package com.paymentservice.dto.response;

import com.paymentservice.entity.PaymentStatus;
import lombok.Builder;
import java.time.LocalDateTime;
import java.util.UUID;

@Builder
public record PaymentStatusResponse(
        UUID paymentId,
        UUID bookingId,
        String provider,
        String merchantTransactionRef,
        String providerTransactionId,
        PaymentStatus status,
        long amount,
        String currency,
        LocalDateTime paidAt
) {}
