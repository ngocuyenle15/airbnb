package com.paymentservice.repository;

import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface PayoutRepository extends JpaRepository<Payout, UUID> {
    /** Hibernate's LockOptions.SKIP_LOCKED: renders FOR UPDATE SKIP LOCKED on PostgreSQL. */
    String SKIP_LOCKED = "-2";

    List<Payout> findByHostId(UUID hostId);
    List<Payout> findByBookingId(UUID bookingId);
    List<Payout> findByStatus(PayoutStatus status);
    List<Payout> findByScheduledAtBefore(LocalDateTime dateTime);
    boolean existsByBankTransactionReference(String bankTransactionReference);

    /**
     * P-SCH: one bounded batch of due payouts, locked with FOR UPDATE SKIP LOCKED so a second
     * service instance running the scheduler at the same time skips these rows instead of
     * processing them again (or blocking on them).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED))
    @Query("""
            SELECT p FROM Payout p
            WHERE p.status IN (
                com.paymentservice.entity.PayoutStatus.PENDING_CHECKIN,
                com.paymentservice.entity.PayoutStatus.SCHEDULED,
                com.paymentservice.entity.PayoutStatus.RETRY,
                com.paymentservice.entity.PayoutStatus.ON_HOLD
            )
            AND p.scheduledAt <= :now
            AND (p.nextRetryAt IS NULL OR p.nextRetryAt <= :now)
            ORDER BY p.scheduledAt
            """)
    List<Payout> findDueForProcessing(@Param("now") LocalDateTime now, Pageable pageable);

    /** Admin list (C11). search is a lower-case LIKE pattern with '!' as escape character. */
    @Query("""
            SELECT p FROM Payout p
            WHERE p.status IN :statuses
            AND (LOWER(CAST(p.payoutId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(p.bookingId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(p.bankTransactionReference) LIKE :search ESCAPE '!')
            ORDER BY COALESCE(p.processedAt, p.scheduledAt, p.createdAt) DESC, p.payoutId DESC
            """)
    List<Payout> searchForAdmin(@Param("statuses") Collection<PayoutStatus> statuses,
                                @Param("search") String search, Pageable pageable);

    /** Rows of [PayoutStatus, Long count, BigDecimal sum] for the same search. */
    @Query("""
            SELECT p.status, COUNT(p), SUM(p.hostEarnings) FROM Payout p
            WHERE LOWER(CAST(p.payoutId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(p.bookingId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(p.bankTransactionReference) LIKE :search ESCAPE '!'
            GROUP BY p.status
            """)
    List<Object[]> summarizeForAdmin(@Param("search") String search);
}
