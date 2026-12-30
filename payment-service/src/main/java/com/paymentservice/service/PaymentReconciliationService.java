package com.paymentservice.service;

import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.RefundRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * VNPAY reconciliation (P-SCH). Deliberately NOT @Transactional:
 * <ul>
 *   <li>candidates are read in bounded keyset pages instead of {@code findAll()};</li>
 *   <li>the VNPAY querydr HTTP call runs outside any DB transaction (it is a read, so two
 *       instances querying the same row is harmless);</li>
 *   <li>the state change runs in a short per-row transaction
 *       ({@link PaymentService#applyReconciledVnpayPayment}, {@link RefundService#applyReconciledVnpayRefund})
 *       that takes {@code SELECT ... FOR UPDATE} on the payment row and re-checks the status, so two
 *       instances (or an instance racing the IPN) can never apply the same result twice.</li>
 * </ul>
 * No ShedLock: it would need its own table, which ddl-auto cannot create (it is not an entity),
 * and the row lock + status re-check already make concurrent runs safe; the only cost of running
 * on N instances is duplicated read-only querydr calls.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciliationService {
    // 00000000-0000-0000-0000-000000000000: smallest value in PostgreSQL's (unsigned) uuid ordering.
    static final UUID MIN_UUID = new UUID(0L, 0L);

    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentService paymentService;
    private final RefundService refundService;
    private final VnpayService vnpayService;

    @Value("${payment.reconciliation.batch-size:50}")
    private int batchSize = 50;

    public void reconcilePaymentIntents() {
        UUID after = MIN_UUID;
        while (true) {
            List<Payment> page = paymentRepository.findPageByStatusAndProvider(
                    PaymentStatus.PAYMENT_PENDING, "VNPAY", after, PageRequest.of(0, batchSize));
            if (page.isEmpty()) {
                return;
            }
            page.forEach(this::reconcileVnpayPayment);
            if (page.size() < batchSize) {
                return;
            }
            after = page.getLast().getId();
        }
    }

    /**
     * Recovery for automatic refunds whose after-commit dispatch never ran (crash, full queue).
     * They are PENDING, i.e. certainly never sent, and claiming one happens at most once.
     */
    public void dispatchQueuedRefunds() {
        UUID after = MIN_UUID;
        while (true) {
            List<UUID> page = refundRepository.findQueuedRefundIds(after, PageRequest.of(0, batchSize));
            for (UUID refundId : page) {
                try {
                    refundService.dispatchQueuedRefund(refundId);
                } catch (RuntimeException exception) {
                    log.error("Queued refund dispatch failed refundId={}", refundId, exception);
                }
            }
            if (page.size() < batchSize) {
                return;
            }
            after = page.getLast();
        }
    }

    public void reconcileRefunds() {
        UUID after = MIN_UUID;
        while (true) {
            List<Refund> page = refundRepository.findPageByStatus(
                    RefundStatus.PROCESSING, after, PageRequest.of(0, batchSize));
            if (page.isEmpty()) {
                return;
            }
            page.forEach(this::reconcileVnpayRefund);
            if (page.size() < batchSize) {
                return;
            }
            after = page.getLast().getRefundId();
        }
    }

    private void reconcileVnpayPayment(Payment payment) {
        try {
            Map<String, Object> response = vnpayService.queryTransaction(
                    newRequestId(), payment.getMerchantTransactionRef(), originalTransactionDate(payment),
                    "127.0.0.1");
            String responseCode = String.valueOf(response.getOrDefault("vnp_ResponseCode", "99"));
            String transactionStatus = String.valueOf(response.getOrDefault("vnp_TransactionStatus", ""));
            if ("00".equals(responseCode) && "00".equals(transactionStatus)) {
                Object rawTxnNo = response.get("vnp_TransactionNo");
                String txnNo = rawTxnNo == null ? null : String.valueOf(rawTxnNo).trim();
                if (txnNo != null && (txnNo.isBlank() || "null".equalsIgnoreCase(txnNo))) {
                    txnNo = null;
                }
                paymentService.applyReconciledVnpayPayment(payment.getId(), responseCode, transactionStatus, txnNo);
                return;
            }
            if ("00".equals(responseCode) && VnpayService.isUnverifiedCharge(null, transactionStatus)) {
                paymentService.flagPaymentForVerification(payment.getId(), responseCode, transactionStatus);
                return;
            }
            if (isExpiredBeyondGrace(payment) && isDefinitiveUnpaidResponse(responseCode, transactionStatus)) {
                paymentService.expireStalePendingPayment(
                        payment.getId(),
                        "Expired unpaid checkout (querydr responseCode=" + responseCode
                                + ", transactionStatus=" + transactionStatus + ")");
            }
        } catch (RuntimeException exception) {
            log.error("VNPAY reconciliation failed paymentId={}", payment.getId(), exception);
        }
    }

    private static boolean isExpiredBeyondGrace(Payment payment) {
        java.time.LocalDateTime cutoff = java.time.LocalDateTime.now(
                com.paymentservice.config.ClockConfig.DEFAULT_BUSINESS_ZONE).minusMinutes(30);
        if (payment.getExpiresAt() != null) {
            return payment.getExpiresAt().isBefore(cutoff);
        }
        return payment.getCreatedAt() != null && payment.getCreatedAt().isBefore(cutoff.minusMinutes(15));
    }

    private static boolean isDefinitiveUnpaidResponse(String responseCode, String transactionStatus) {
        // 91 = Transaction not found at VNPAY; 00 with non-00/non-01 status = failed/cancelled/expired.
        if ("91".equals(responseCode)) {
            return true;
        }
        return "00".equals(responseCode) && !"00".equals(transactionStatus) && !"01".equals(transactionStatus);
    }

    private void reconcileVnpayRefund(Refund refund) {
        try {
            UUID bookingId = refund.getOriginalTransaction().getBookingId();
            Payment payment = paymentRepository.findByBookingId(bookingId).orElse(null);
            if (payment == null || !"VNPAY".equalsIgnoreCase(payment.getProvider())) {
                return;
            }
            Map<String, Object> response = vnpayService.queryTransaction(
                    newRequestId(), payment.getMerchantTransactionRef(), originalTransactionDate(payment),
                    "127.0.0.1");
            refundService.applyReconciledVnpayRefund(refund.getRefundId(), bookingId, response);
        } catch (RuntimeException exception) {
            log.error("VNPAY refund reconciliation failed refundId={}", refund.getRefundId(), exception);
        }
    }

    private static java.time.LocalDateTime originalTransactionDate(Payment payment) {
        return payment.getProviderCreatedAt() == null ? payment.getCreatedAt() : payment.getProviderCreatedAt();
    }

    private static String newRequestId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
