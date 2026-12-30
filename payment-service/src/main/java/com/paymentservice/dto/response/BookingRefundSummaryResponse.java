package com.paymentservice.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

/** status: NONE | PENDING | COMPLETED | FAILED (contract with booking-service). */
public record BookingRefundSummaryResponse(
        UUID bookingId,
        String status,
        BigDecimal requestedAmount,
        BigDecimal refundedAmount
) {
}
