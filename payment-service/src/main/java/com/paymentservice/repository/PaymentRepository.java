package com.paymentservice.repository;

import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    /**
     * Tìm payment theo Booking ID
     */
    Optional<Payment> findByBookingId(UUID bookingId);

    Optional<Payment> findByMerchantTransactionRef(String merchantTransactionRef);

    Optional<Payment> findByGuestIdAndCheckoutIdempotencyKey(UUID guestId, String checkoutIdempotencyKey);

    /**
     * B3: SELECT ... FOR UPDATE. Every money-moving path (refund, IPN, reconciliation) loads the
     * payment through one of these locked finders so concurrent requests are serialised per payment
     * BEFORE VNPAY is called, instead of relying on @Version which only fails after the money moved.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.bookingId = :bookingId")
    Optional<Payment> findByBookingIdForUpdate(@Param("bookingId") UUID bookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.merchantTransactionRef = :ref")
    Optional<Payment> findByMerchantTransactionRefForUpdate(@Param("ref") String merchantTransactionRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Keyset page (id > :afterId, ordered by id) of payments of one provider in one status.
     * Used by the reconciliation job, which must not load the whole table at once (P-SCH).
     */
    @Query("""
            SELECT p FROM Payment p
            WHERE p.status = :status
            AND UPPER(p.provider) = UPPER(:provider)
            AND p.id > :afterId
            ORDER BY p.id
            """)
    List<Payment> findPageByStatusAndProvider(@Param("status") PaymentStatus status,
                                              @Param("provider") String provider,
                                              @Param("afterId") UUID afterId,
                                              Pageable pageable);
}
