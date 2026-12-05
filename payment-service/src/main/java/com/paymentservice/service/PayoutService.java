package com.paymentservice.service;

import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.dto.response.HostIncomeTransactionResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.client.BookingClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PayoutService {
    private final PayoutRepository payoutRepository;
    private final PaymentRepository paymentRepository;
    private final BookingClient bookingClient;
    private final ServiceTokenProvider serviceTokenProvider;

    @Transactional(readOnly = true)
    public List<HostIncomeTransactionResponse> getHostIncomeTransactions(UUID hostId) {
        return payoutRepository.findByHostId(hostId).stream()
                .sorted(Comparator.comparing(
                        payout -> firstPresent(payout.getProcessedAt(), payout.getScheduledAt(), payout.getCreatedAt()),
                        Comparator.nullsLast(Comparator.reverseOrder())
                ))
                .map(payout -> HostIncomeTransactionResponse.builder()
                        .id(payout.getPayoutId())
                        .type("PAYOUT")
                        .bookingId(payout.getBookingId())
                        .status(payout.getStatus().name())
                        .amount(payout.getHostEarnings())
                        .currency(payout.getCurrency() == null ? "VND" : payout.getCurrency().toUpperCase())
                        .payoutMethod(payout.getPayoutMethod())
                        .description("Income for booking #" + payout.getBookingId())
                        .providerId(payout.getBankTransactionReference())
                        .failureReason(payout.getFailureReason())
                        .scheduledAt(payout.getScheduledAt())
                        .processedAt(payout.getProcessedAt())
                        .createdAt(firstPresent(payout.getProcessedAt(), payout.getScheduledAt(), payout.getCreatedAt()))
                        .build())
                .toList();
    }

    @org.springframework.beans.factory.annotation.Value("${payout.scheduler-batch-size:50}")
    private int batchSize = 50;

    /**
     * P-SCH: processes one bounded batch per run. Rows are claimed with FOR UPDATE SKIP LOCKED,
     * so concurrent instances work on disjoint rows. The booking lookup stays inside this
     * transaction (it decides the new row state), but the batch is bounded so locks are short.
     * A failing booking lookup no longer rolls back the whole batch: that payout is pushed back
     * via nextRetryAt and the others proceed.
     */
    @Transactional
    public void processDuePayouts() {
        LocalDateTime now = LocalDateTime.now();
        payoutRepository.findDueForProcessing(now, org.springframework.data.domain.PageRequest.of(0, batchSize))
                .forEach(payout -> {
                    try {
                        processSinglePayout(payout, now);
                    } catch (RuntimeException exception) {
                        log.warn("Payout {} processing failed, retrying later: {}",
                                payout.getPayoutId(), exception.getMessage());
                        payout.setNextRetryAt(now.plusMinutes(5));
                        payoutRepository.save(payout);
                    }
                });
    }

    private void processSinglePayout(Payout payout, LocalDateTime now) {
        BookingResponse booking = bookingClient.getBooking(
                serviceTokenProvider.bearerToken(), payout.getBookingId());

        if (isAlwaysCancelledStatus(booking.getStatus())) {
            payout.setStatus(PayoutStatus.CANCELLED);
            payout.setFailureReason("Booking is not payable: " + booking.getStatus());
            payoutRepository.save(payout);
            return;
        }
        if (booking.getStatus() == BookingStatus.CANCELLED_BY_GUEST
                && (payout.getHostEarnings() == null || payout.getHostEarnings().signum() <= 0)) {
            payout.setStatus(PayoutStatus.CANCELLED);
            payout.setFailureReason("Booking was cancelled by guest with no remaining host earnings");
            payoutRepository.save(payout);
            return;
        }
        if (!isPaymentEligibleForPayout(payout, now)) {
            return;
        }
        if (booking.isHasOpenComplaint()) {
            payout.setStatus(PayoutStatus.ON_HOLD);
            payout.setScheduledAt(now.plusMinutes(30));
            payout.setFailureReason("Payout held due to open guest complaint");
            payoutRepository.save(payout);
            return;
        }
        if (!isPayableBookingStatus(booking.getStatus())) {
            payout.setStatus(PayoutStatus.PENDING_CHECKIN);
            payout.setScheduledAt(now.plusMinutes(30));
            payout.setFailureReason("Booking is not ready for payout: " + booking.getStatus());
            payoutRepository.save(payout);
            return;
        }

        LocalDateTime eligibleAt = resolvePayoutEligibilityAt(booking);
        if (now.isBefore(eligibleAt)) {
            payout.setStatus(PayoutStatus.SCHEDULED);
            payout.setScheduledAt(eligibleAt);
            payout.setFailureReason(null);
            payoutRepository.save(payout);
            return;
        }

        // Guest payments are collected through VNPAY; host settlement is performed
        // by an administrator using the verified bank payout account.
        payout.setStatus(PayoutStatus.READY_FOR_SETTLEMENT);
        payout.setFailureReason(null);
        payoutRepository.save(payout);
    }

    private boolean isPaymentEligibleForPayout(Payout payout, LocalDateTime now) {
        Payment payment = payout.getPaymentId() != null
                ? paymentRepository.findById(payout.getPaymentId()).orElse(null)
                : paymentRepository.findByBookingId(payout.getBookingId()).orElse(null);
        if (payment == null) {
            payout.setStatus(PayoutStatus.FAILED);
            payout.setFailureReason("Payment record not found for payout");
            payoutRepository.save(payout);
            return false;
        }
        if (payment.getStatus() == PaymentStatus.PAID) {
            return true;
        }
        if (payment.getStatus() == PaymentStatus.PARTIALLY_REFUNDED) {
            if (payout.getHostEarnings() == null || payout.getHostEarnings().signum() <= 0) {
                payout.setStatus(PayoutStatus.CANCELLED);
                payout.setFailureReason("No remaining host earnings after partial refund");
                payoutRepository.save(payout);
                return false;
            }
            return true;
        }
        if (payment.getStatus() == PaymentStatus.PAYMENT_FAILED
                || payment.getStatus() == PaymentStatus.PAYMENT_CANCELLED
                || payment.getStatus() == PaymentStatus.REFUNDED) {
            payout.setStatus(PayoutStatus.CANCELLED);
            payout.setFailureReason("Payment is not payable: " + payment.getStatus());
            payoutRepository.save(payout);
            return false;
        }

        payout.setStatus(PayoutStatus.PENDING_CHECKIN);
        payout.setFailureReason("Payment is not ready for payout: " + payment.getStatus());
        payout.setScheduledAt(now.plusMinutes(30));
        payoutRepository.save(payout);
        return false;
    }

    private boolean isAlwaysCancelledStatus(BookingStatus status) {
        return status == BookingStatus.CANCELLED_BY_HOST
                || status == BookingStatus.CANCELLED_BY_ADMIN
                || status == BookingStatus.EXPIRED;
    }

    private boolean isPayableBookingStatus(BookingStatus status) {
        return status == BookingStatus.CONFIRMED
                || status == BookingStatus.CHECKED_IN
                || status == BookingStatus.CHECKED_OUT
                || status == BookingStatus.COMPLETED
                || status == BookingStatus.CANCELLED_BY_GUEST;
    }

    private LocalDateTime firstPresent(LocalDateTime... values) {
        for (LocalDateTime value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private LocalDateTime resolvePayoutEligibilityAt(BookingResponse booking) {
        LocalDateTime scheduledCheckInAt = booking.getScheduledCheckInAt() != null
                ? booking.getScheduledCheckInAt()
                : booking.getCheckInDate().atStartOfDay();
        return scheduledCheckInAt.plusHours(24);
    }
}
