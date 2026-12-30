package com.paymentservice.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "refunds",
    uniqueConstraints = {
        @UniqueConstraint(name = "uq_refunds_business_cause", columnNames = {"business_cause", "business_cause_id"})
    },
    indexes = {
        @Index(name = "idx_refunds_original", columnList = "original_transaction_id"),
        @Index(name = "idx_refunds_status", columnList = "status")
    })
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Refund {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID refundId;

    // DB default so ddl-auto=update can add the column to a populated table.
    @Version
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "original_transaction_id", nullable = false)
    private Transaction originalTransaction;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "refund_transaction_id")
    private Transaction refundTransaction;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal refundAmount;

    @Column(nullable = false, length = 50)
    private String refundType; // FULL, PARTIAL

    @Column(nullable = false, length = 100)
    private String refundReason;

    @Column(columnDefinition = "TEXT")
    private String refundDetails;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private RefundStatus status; // PENDING, PROCESSING, COMPLETED, FAILED

    @Enumerated(EnumType.STRING)
    @Column(name = "business_cause", nullable = false, length = 50)
    private RefundBusinessCause businessCause;

    @Column(name = "business_cause_id", nullable = false)
    private UUID businessCauseId;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @Column(length = 255)
    private String gatewayRefundId;

    @Column(nullable = false, updatable = false)
    private LocalDateTime initiatedAt;

    private LocalDateTime completedAt;

    /** Part of refundAmount taken from the platform fee (C1); null on old rows = 0. */
    @Column(name = "platform_fee_refund_amount", precision = 19, scale = 2)
    private BigDecimal platformFeeRefundAmount;

    /**
     * vnp_RequestId of the current attempt. On a PENDING refund it marks "queued by this service and
     * never sent", i.e. safe to dispatch automatically; legacy PENDING rows have null.
     */
    @Column(name = "provider_request_id", length = 64)
    private String providerRequestId;

    /** When the current attempt was handed to VNPAY (start of PROCESSING). */
    @Column(name = "dispatched_at")
    private LocalDateTime dispatchedAt;

    /** Set once when VNPAY shows no refund long after dispatch; the admin was alerted and may retry. */
    @Column(name = "stuck_alerted_at")
    private LocalDateTime stuckAlertedAt;

    @PrePersist
    protected void onCreate() {
        if (initiatedAt == null) {
            initiatedAt = LocalDateTime.now();
        }
    }
}
