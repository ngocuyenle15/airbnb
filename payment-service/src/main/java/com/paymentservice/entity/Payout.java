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
@Table(name = "payouts", indexes = {
    @Index(name = "idx_payouts_host", columnList = "host_id"),
    @Index(name = "idx_payouts_booking", columnList = "booking_id"),
    @Index(name = "idx_payouts_status", columnList = "status"),
    @Index(name = "idx_payouts_scheduled", columnList = "scheduled_at")
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Payout {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID payoutId;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(nullable = false)
    private UUID hostId;

    @Column(nullable = false)
    private UUID bookingId;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "payout_account_id")
    private UUID payoutAccountId;

    @Column(name = "settled_by")
    private UUID settledBy;

    @Column(name = "bank_transaction_reference", unique = true)
    private String bankTransactionReference;

    @Column(name = "settlement_note", columnDefinition = "TEXT")
    private String settlementNote;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal platformFee;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal hostEarnings;

    @Column(length = 3, nullable = false)
    private String currency = "VND";

    @Column(nullable = false, length = 50)
    private String payoutMethod; // BANK_TRANSFER, PAYPAL

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PayoutStatus status; // Vòng đời payout được chuẩn hóa trong PayoutStatus.

    @Column(columnDefinition = "TEXT")
    private String failureReason;

    private LocalDateTime nextRetryAt;

    @Column(nullable = false)
    private LocalDateTime scheduledAt;

    private LocalDateTime processedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
