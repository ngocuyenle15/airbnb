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
