package com.bookingservice.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.UUID;

/** Refund state of a booking as payment-service sees it. Status: NONE, PENDING, COMPLETED or FAILED. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RefundSummaryResponse(
        UUID bookingId,
        String status,
        BigDecimal requestedAmount,
        BigDecimal refundedAmount
) {
}
