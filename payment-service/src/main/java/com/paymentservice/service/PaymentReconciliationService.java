package com.paymentservice.service;

import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.request.UpdateBookingStatusRequest;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.client.BookingClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciliationService {
    private final PaymentRepository paymentRepository;
    private final BookingClient bookingClient;
    private final ServiceTokenProvider serviceTokenProvider;
    private final VnpayService vnpayService;

    @Transactional
    public void reconcilePaymentIntents() {
        paymentRepository.findAll().forEach(this::reconcilePayment);
    }

    private void reconcilePayment(Payment payment) {
        if (isRefundLifecycleStatus(payment.getStatus())) {
            return;
        }

        if (!"VNPAY".equalsIgnoreCase(payment.getProvider())) {
            log.warn("Skipping unsupported payment provider paymentId={} provider={}",
                    payment.getId(), payment.getProvider());
            return;
        }
        reconcileVnpayPayment(payment);
    }

    private void reconcileVnpayPayment(Payment payment) {
        if (payment.getStatus() != PaymentStatus.PAYMENT_PENDING) return;
        try {
            String requestId = java.util.UUID.randomUUID().toString().replace("-", "");
            java.util.Map<String, Object> response = vnpayService.queryTransaction(
                    requestId, payment.getMerchantTransactionRef(),
                    payment.getProviderCreatedAt() == null ? payment.getCreatedAt() : payment.getProviderCreatedAt(),
                    "127.0.0.1");
            String responseCode = String.valueOf(response.getOrDefault("vnp_ResponseCode", "99"));
            String transactionStatus = String.valueOf(response.getOrDefault("vnp_TransactionStatus", ""));
            if ("00".equals(responseCode) && "00".equals(transactionStatus)) {
                payment.setStatus(PaymentStatus.PAID);
                payment.setSucceededAt(LocalDateTime.now());
                payment.setProviderResponseCode(responseCode);
                payment.setProviderTransactionStatus(transactionStatus);
                payment.setProviderTransactionId(String.valueOf(response.get("vnp_TransactionNo")));
                paymentRepository.save(payment);
                confirmBookingIfPending(payment);
            }
        } catch (RuntimeException exception) {
            log.error("VNPAY reconciliation failed paymentId={}", payment.getId(), exception);
        }
    }

    private boolean isRefundLifecycleStatus(PaymentStatus status) {
        return status == PaymentStatus.REFUND_PENDING
                || status == PaymentStatus.PARTIALLY_REFUNDED
                || status == PaymentStatus.REFUNDED
                || status == PaymentStatus.REFUND_FAILED;
    }

    private void confirmBookingIfPending(Payment payment) {
        BookingResponse booking = bookingClient.getBooking(serviceTokenProvider.bearerToken(), payment.getBookingId());
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            return;
        }
        if (booking.getStatus() != BookingStatus.PENDING_PAYMENT) {
            log.warn("Skipping booking confirmation during reconciliation bookingId={} status={}",
                    payment.getBookingId(), booking.getStatus());
            return;
        }

        bookingClient.updateBookingStatus(
                serviceTokenProvider.bearerToken(),
                payment.getBookingId(),
                UpdateBookingStatusRequest.builder()
                        .paymentIntentId(payment.getMerchantTransactionRef())
                        .status(BookingStatus.CONFIRMED)
                        .build());
    }
}
