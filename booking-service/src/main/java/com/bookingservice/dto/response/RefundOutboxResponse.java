package com.bookingservice.dto.response;

import com.bookingservice.entity.RefundOutbox;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Admin view of a refund request that booking-service sends to payment-service. */
public record RefundOutboxResponse(
        UUID id,
        UUID bookingId,
        BigDecimal amount,
        String reason,
        String details,
        String businessCause,
        String status,
        int attempts,
        String lastError,
        LocalDateTime createdAt,
        LocalDateTime nextAttemptAt,
        LocalDateTime sentAt
) {
    public static RefundOutboxResponse from(RefundOutbox row) {
        return new RefundOutboxResponse(
                row.getId(),
                row.getBookingId(),
                row.getAmount(),
                row.getReason(),
                row.getDetails(),
                row.getBusinessCause(),
                row.getStatus().name(),
                row.getAttempts(),
                row.getLastError(),
                row.getCreatedAt(),
                row.getNextAttemptAt(),
                row.getSentAt()
        );
    }
}
