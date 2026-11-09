package com.paymentservice.repository;

import com.paymentservice.entity.Payment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    /**
     * Tìm payment theo Booking ID
     */
    Optional<Payment> findByBookingId(UUID bookingId);

    Optional<Payment> findByMerchantTransactionRef(String merchantTransactionRef);

    Optional<Payment> findByGuestIdAndCheckoutIdempotencyKey(UUID guestId, String checkoutIdempotencyKey);

}
