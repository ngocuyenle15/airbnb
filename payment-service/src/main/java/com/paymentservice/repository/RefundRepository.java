package com.paymentservice.repository;

import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RefundRepository extends JpaRepository<Refund, UUID> {

    @Query("SELECT r FROM Refund r WHERE r.originalTransaction.transactionId = :transactionId")
    List<Refund> findByOriginalTransactionId(@Param("transactionId") UUID transactionId);

    List<Refund> findByStatus(RefundStatus status);
    Optional<Refund> findByGatewayRefundId(String gatewayRefundId);
    boolean existsByBusinessCauseAndBusinessCauseId(RefundBusinessCause businessCause, UUID businessCauseId);
    Optional<Refund> findByBusinessCauseAndBusinessCauseId(RefundBusinessCause businessCause, UUID businessCauseId);

    /**
     * B3: total amount of the booking's refunds in the given statuses (in-flight ones included),
     * so a new refund cannot be approved on top of refunds VNPAY is still processing.
     */
    @Query("""
            SELECT COALESCE(SUM(r.refundAmount), 0) FROM Refund r
            WHERE r.originalTransaction.bookingId = :bookingId
            AND r.status IN :statuses
            """)
    BigDecimal sumRefundAmountByBookingIdAndStatusIn(@Param("bookingId") UUID bookingId,
                                                     @Param("statuses") Collection<RefundStatus> statuses);

    @Query("""
            SELECT COUNT(r) FROM Refund r
            WHERE r.originalTransaction.bookingId = :bookingId
            """)
    long countByBookingId(@Param("bookingId") UUID bookingId);

    @Query("""
            SELECT COUNT(r) FROM Refund r
            WHERE r.originalTransaction.bookingId = :bookingId
            AND r.status IN :statuses
            """)
    long countByBookingIdAndStatusIn(@Param("bookingId") UUID bookingId,
                                     @Param("statuses") Collection<RefundStatus> statuses);

    /** Booking of a refund WITHOUT loading the refund, so it can be read fresh after the payment is locked. */
    @Query("SELECT r.originalTransaction.bookingId FROM Refund r WHERE r.refundId = :refundId")
    Optional<UUID> findBookingIdByRefundId(@Param("refundId") UUID refundId);

    @Query("""
            SELECT COALESCE(SUM(r.platformFeeRefundAmount), 0) FROM Refund r
            WHERE r.originalTransaction.bookingId = :bookingId
            AND r.status = :status
            """)
    BigDecimal sumPlatformFeeRefundByBookingIdAndStatus(@Param("bookingId") UUID bookingId,
                                                        @Param("status") RefundStatus status);

    /** Rows of [RefundStatus, BigDecimal sum]. */
    @Query("""
            SELECT r.status, SUM(r.refundAmount) FROM Refund r
            WHERE r.originalTransaction.bookingId = :bookingId
            GROUP BY r.status
            """)
    List<Object[]> sumAmountsByStatusForBooking(@Param("bookingId") UUID bookingId);

    /**
     * Keyset page of automatic refunds that were queued but never sent (PENDING with a request id).
     * Legacy PENDING rows have no request id and are never sent automatically.
     */
    @Query("""
            SELECT r.refundId FROM Refund r
            WHERE r.status = com.paymentservice.entity.RefundStatus.PENDING
            AND r.providerRequestId IS NOT NULL
            AND r.refundId > :afterId
            ORDER BY r.refundId
            """)
    List<UUID> findQueuedRefundIds(@Param("afterId") UUID afterId, Pageable pageable);

    /** Admin list (C11). search is a lower-case LIKE pattern with '!' as escape character. */
    @Query("""
            SELECT r FROM Refund r JOIN FETCH r.originalTransaction t
            WHERE r.status IN :statuses
            AND (LOWER(CAST(r.refundId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(t.bookingId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(t.transactionId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(r.gatewayRefundId) LIKE :search ESCAPE '!'
                OR LOWER(r.providerRequestId) LIKE :search ESCAPE '!')
            ORDER BY COALESCE(r.completedAt, r.initiatedAt) DESC, r.refundId DESC
            """)
    List<Refund> searchForAdmin(@Param("statuses") Collection<RefundStatus> statuses,
                                @Param("search") String search, Pageable pageable);

    /** Rows of [RefundStatus, Long count, BigDecimal sum] for the same search. */
    @Query("""
            SELECT r.status, COUNT(r), SUM(r.refundAmount) FROM Refund r JOIN r.originalTransaction t
            WHERE LOWER(CAST(r.refundId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(t.bookingId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(CAST(t.transactionId AS String)) LIKE :search ESCAPE '!'
                OR LOWER(r.gatewayRefundId) LIKE :search ESCAPE '!'
                OR LOWER(r.providerRequestId) LIKE :search ESCAPE '!'
            GROUP BY r.status
            """)
    List<Object[]> summarizeForAdmin(@Param("search") String search);

    /** Keyset page of refunds in one status, original transaction fetched (used outside a transaction). */
    @Query("""
            SELECT r FROM Refund r JOIN FETCH r.originalTransaction
            WHERE r.status = :status
            AND r.refundId > :afterId
            ORDER BY r.refundId
            """)
    List<Refund> findPageByStatus(@Param("status") RefundStatus status,
                                  @Param("afterId") UUID afterId,
                                  Pageable pageable);
}
