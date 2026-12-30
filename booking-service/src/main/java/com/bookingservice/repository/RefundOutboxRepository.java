package com.bookingservice.repository;

import com.bookingservice.entity.RefundOutbox;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundOutboxRepository extends JpaRepository<RefundOutbox, UUID> {

    /** Rows are locked with SKIP LOCKED so concurrent replicas work on disjoint rows. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            SELECT r FROM RefundOutbox r
            WHERE r.status = com.bookingservice.entity.RefundOutbox.Status.PENDING
            AND r.nextAttemptAt <= :now
            ORDER BY r.nextAttemptAt
            """)
    List<RefundOutbox> findDueForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    boolean existsByBusinessCauseAndBusinessCauseId(String businessCause, UUID businessCauseId);

    List<RefundOutbox> findByBookingIdOrderByCreatedAtDesc(UUID bookingId);

    @Query("""
            SELECT COALESCE(SUM(r.amount), 0) FROM RefundOutbox r
            WHERE r.bookingId = :bookingId
            AND r.status IN (
                com.bookingservice.entity.RefundOutbox.Status.PENDING,
                com.bookingservice.entity.RefundOutbox.Status.SENT
            )
            """)
    java.math.BigDecimal sumActiveRefundAmountByBookingId(@Param("bookingId") UUID bookingId);

    @Query("""
            SELECT COALESCE(SUM(r.platformFeeRefundAmount), 0) FROM RefundOutbox r
            WHERE r.bookingId = :bookingId
            AND r.status IN (
                com.bookingservice.entity.RefundOutbox.Status.PENDING,
                com.bookingservice.entity.RefundOutbox.Status.SENT
            )
            """)
    java.math.BigDecimal sumActivePlatformFeeRefundByBookingId(@Param("bookingId") UUID bookingId);

    boolean existsByBookingIdAndStatusIn(UUID bookingId, List<RefundOutbox.Status> statuses);

    List<RefundOutbox> findByStatusOrderByCreatedAtDescIdDesc(RefundOutbox.Status status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RefundOutbox r WHERE r.id = :id")
    Optional<RefundOutbox> findByIdForUpdate(@Param("id") UUID id);
}
