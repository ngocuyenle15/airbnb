package com.bookingservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Transactional outbox for refunds (review finding A1).
 * <p>
 * Before: the Feign call to payment-service ran INSIDE the booking transaction that held the
 * booking row lock. If the call succeeded and the transaction then rolled back, the money was
 * gone but the booking was still active; a retry hit "refund already exists" (409).
 * Now the refund request is written in the same transaction as the cancellation, and
 * {@code RefundOutboxService} sends it after commit, retrying transient failures. payment-service
 * de-duplicates on (businessCause, businessCauseId), so a resend is safe.
 */
@Entity
@Table(name = "refund_outbox",
        uniqueConstraints = @UniqueConstraint(name = "uk_refund_outbox_cause",
                columnNames = {"business_cause", "business_cause_id"}),
        indexes = {
                @Index(name = "idx_refund_outbox_due", columnList = "status, next_attempt_at"),
                @Index(name = "idx_refund_outbox_booking", columnList = "booking_id")
        })
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RefundOutbox {

    public enum Status { PENDING, SENT, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "booking_id", nullable = false)
    private UUID bookingId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    /** Part of {@link #amount} that gives back the platform fee. Null on old rows means zero. */
    @Column(name = "platform_fee_refund_amount", precision = 19, scale = 2)
    private BigDecimal platformFeeRefundAmount;

    @Column(nullable = false, length = 64)
    private String reason;

    @Column(length = 1000)
    private String details;

    @Column(name = "business_cause", nullable = false, length = 64)
    private String businessCause;

    @Column(name = "business_cause_id", nullable = false)
    private UUID businessCauseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @Builder.Default
    private Status status = Status.PENDING;

    @Column(nullable = false)
    @Builder.Default
    private int attempts = 0;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }
}
