package com.paymentservice.service;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.RefundResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.event.RefundCompletedEvent;
import com.paymentservice.event.RefundFailedEvent;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.RefundMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class RefundService {

    private final RefundRepository refundRepository;
    private final TransactionRepository transactionRepository;
    private final PaymentRepository paymentRepository;
    private final PayoutRepository payoutRepository;
    private final TransactionService transactionService;
    private final RefundMapper refundMapper;
    private final PaymentEventPublisher eventPublisher;
    private final NotificationEventPublisher notificationEventPublisher;
    private final VnpayService vnpayService;

    /**
     * Applies one VNPAY querydr result to a PROCESSING refund (P-SCH). The VNPAY call is made by
     * {@link PaymentReconciliationService} outside any DB transaction; this method only runs the
     * short write transaction. The payment row is locked first (same lock order as processRefund)
     * and the refund status is re-checked, so two scheduler instances, or a scheduler racing a
     * manual update, cannot complete the same refund twice.
     *
     * @return true when the refund changed state
     */
    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public boolean applyReconciledVnpayRefund(UUID refundId, UUID bookingId, java.util.Map<String, Object> response) {
        Payment payment = paymentRepository.findByBookingIdForUpdate(bookingId).orElse(null);
        if (payment == null || !"VNPAY".equalsIgnoreCase(payment.getProvider())) return false;
        Refund refund = refundRepository.findById(refundId).orElse(null);
        if (refund == null || refund.getStatus() != RefundStatus.PROCESSING) {
            return false;
        }
        String responseCode = String.valueOf(response.getOrDefault("vnp_ResponseCode", "99"));
        String transactionType = String.valueOf(response.getOrDefault("vnp_TransactionType", "01"));
        String transactionStatus = String.valueOf(response.getOrDefault("vnp_TransactionStatus", ""));
        if ("00".equals(responseCode)
                && ("02".equals(transactionType) || "03".equals(transactionType))
                && "00".equals(transactionStatus)) {
            completeReconciledRefund(refund, payment);
            return true;
        }
        if ("09".equals(transactionStatus)) {
            failReconciledRefund(refund, payment, "VNPAY refund was rejected");
            return true;
        }
        return false;
    }

    /**
     * B2: a VNPAY payment succeeded but the booking can no longer be confirmed (hold expired,
     * booking cancelled, ...). The guest's money must not stay stuck: refund the full amount
     * automatically. Runs inside the caller's transaction, which already holds the payment lock.
     *
     * <p>Business cause: there is no dedicated enum constant because adding one would violate the
     * CHECK constraint Hibernate generated for refunds.business_cause on existing databases
     * (ddl-auto=update never rewrites it). ADMIN_FORCE_CANCELLATION (a system-forced cancellation)
     * is reused, keyed by the payment id so the refund is created at most once per payment.
     *
     * <p>Deliberately NOT @Transactional: it always joins the caller's transaction, and an
     * exception crossing a transactional proxy would mark the caller's transaction rollback-only
     * and lose the PAID/transaction records the caller just wrote.
     *
     * @return the refund, or null when nothing is left to refund / it already exists
     */
    public RefundResponse refundUnconfirmableBookingPayment(Transaction paymentTransaction, String reason) {
        Payment payment = paymentRepository.findByBookingIdForUpdate(paymentTransaction.getBookingId())
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        if (refundRepository.existsByBusinessCauseAndBusinessCauseId(
                RefundBusinessCause.ADMIN_FORCE_CANCELLATION, payment.getId())) {
            return null;
        }
        long remaining = payment.getAmount() - committedRefundAmount(payment);
        if (remaining <= 0) {
            return null;
        }
        return processRefund(
                paymentTransaction,
                BigDecimal.valueOf(remaining),
                AUTO_REFUND_REASON,
                reason,
                RefundBusinessCause.ADMIN_FORCE_CANCELLATION,
                payment.getId());
    }

    public static final String AUTO_REFUND_REASON = "AUTO_REFUND_BOOKING_NOT_CONFIRMABLE";

    private static final List<RefundStatus> IN_FLIGHT_REFUND_STATUSES =
            List.of(RefundStatus.PENDING, RefundStatus.PROCESSING);

    /**
     * B3: money already promised back to the guest = completed refunds (payment.refundedAmount,
     * or the refund rows if they say more) + refunds still PENDING/PROCESSING at VNPAY.
     */
    private long committedRefundAmount(Payment payment) {
        long completed = Math.max(payment.getRefundedAmount(), sumRefunds(payment.getBookingId(),
                List.of(RefundStatus.COMPLETED)));
        return completed + sumRefunds(payment.getBookingId(), IN_FLIGHT_REFUND_STATUSES);
    }

    private long sumRefunds(UUID bookingId, List<RefundStatus> statuses) {
        BigDecimal sum = refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId, statuses);
        return sum == null ? 0L : sum.longValue();
    }

    private void completeReconciledRefund(Refund refund, Payment payment) {
        long refundAmount = refund.getRefundAmount().longValue();
        refund.setStatus(RefundStatus.COMPLETED);
        refund.setCompletedAt(LocalDateTime.now());
        if (refund.getRefundTransaction() != null) {
            refund.getRefundTransaction().setStatus(RefundStatus.COMPLETED.name());
            refund.getRefundTransaction().setCompletedAt(LocalDateTime.now());
            transactionRepository.save(refund.getRefundTransaction());
        }
        payment.setRefundedAmount(payment.getRefundedAmount() + refundAmount);
        payment.setStatus(payment.getRefundedAmount().equals(payment.getAmount())
                ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        paymentRepository.save(payment);
        adjustManualPayableAfterRefund(payment, refundAmount, true);
        refundRepository.save(refund);
        eventPublisher.refundCompleted(payment.getBookingId().toString(), new RefundCompletedEvent(
                refund.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                payment.getCurrency(), refund.getGatewayRefundId(), LocalDateTime.now()));
        publishRefundNotification("REFUND_COMPLETED", payment, refund, refundAmount, null);
    }

    private void failReconciledRefund(Refund refund, Payment payment, String reason) {
        refund.setStatus(RefundStatus.FAILED);
        refund.setFailureReason(reason);
        refund.setCompletedAt(LocalDateTime.now());
        if (refund.getRefundTransaction() != null) {
            refund.getRefundTransaction().setStatus(RefundStatus.FAILED.name());
            refund.getRefundTransaction().setFailureReason(reason);
            transactionRepository.save(refund.getRefundTransaction());
        }
        payment.setStatus(PaymentStatus.REFUND_FAILED);
        paymentRepository.save(payment);
        refundRepository.save(refund);
        eventPublisher.refundFailed(payment.getBookingId().toString(), new RefundFailedEvent(
                refund.getRefundId(), payment.getBookingId(), payment.getId(),
                refund.getRefundAmount().longValue(), payment.getCurrency(), reason, LocalDateTime.now()));
        publishRefundNotification("REFUND_FAILED", payment, refund, refund.getRefundAmount().longValue(), reason);
    }

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse processBookingRefund(UUID bookingId, BookingRefundRequest request) {
        Transaction originalTransaction = transactionRepository.findByBookingId(bookingId).stream()
                .filter(transaction -> "PAYMENT".equals(transaction.getTransactionType()))
                .filter(transaction -> "COMPLETED".equals(transaction.getStatus()))
                .findFirst()
                .orElseThrow(() -> BusinessException.notFound("Completed payment transaction not found for booking"));
        return processRefund(
                originalTransaction,
                request.getRefundAmount(),
                request.getRefundReason(),
                request.getRefundDetails(),
                resolveBusinessCause(request.getBusinessCause()),
                request.getBusinessCauseId()
        );
    }

    private RefundResponse processRefund(
            Transaction originalTransaction,
            BigDecimal requestedRefundAmount,
            String refundReason,
            String refundDetails,
            RefundBusinessCause businessCause,
            UUID businessCauseId
    ) {
        // B3: lock the payment row (SELECT ... FOR UPDATE) so concurrent refunds for the same
        // booking are serialised before VNPAY is called.
        Payment payment = paymentRepository.findByBookingIdForUpdate(originalTransaction.getBookingId())
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        if (refundRepository.existsByBusinessCauseAndBusinessCauseId(businessCause, businessCauseId)) {
            throw BusinessException.conflict("Refund already exists for business cause");
        }

        long refundAmount = toMinorUnitAmount(requestedRefundAmount);
        long alreadyRefunded = payment.getRefundedAmount();
        long remainingRefundable = payment.getAmount() - committedRefundAmount(payment);
        if (refundAmount <= 0 || refundAmount > remainingRefundable) {
            log.error("refundAmount" + refundAmount + " remainingRefundable" + remainingRefundable);
            throw BusinessException.unprocessable("Refund amount exceeds remaining refundable paid amount");
        }

        Transaction refundTransaction = transactionRepository.save(Transaction.builder()
                .bookingId(originalTransaction.getBookingId())
                .payerId(originalTransaction.getPayeeId())
                .payeeId(originalTransaction.getPayerId())
                .paymentMethod(originalTransaction.getPaymentMethod())
                .transactionType("REFUND")
                .amount(BigDecimal.valueOf(refundAmount))
                .currency(originalTransaction.getCurrency())
                .status(RefundStatus.PENDING.name())
                .description("Refund for transaction: " + originalTransaction.getTransactionId())
                .initiatedAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build());

        Refund refund = refundRepository.save(Refund.builder()
                .originalTransaction(originalTransaction)
                .refundTransaction(refundTransaction)
                .refundAmount(BigDecimal.valueOf(refundAmount))
                .refundType(refundAmount == payment.getAmount() ? "FULL" : "PARTIAL")
                .refundReason(refundReason)
                .refundDetails(refundDetails)
                .status(RefundStatus.PENDING)
                .businessCause(businessCause)
                .businessCauseId(businessCauseId)
                .initiatedAt(LocalDateTime.now())
                .build());

        payment.setStatus(PaymentStatus.REFUND_PENDING);
        paymentRepository.save(payment);

        if (!"VNPAY".equalsIgnoreCase(payment.getProvider())) {
            throw BusinessException.unprocessable("Refund provider is no longer supported");
        }
        return processVnpayRefund(payment, originalTransaction, refundTransaction, refund,
                refundAmount, alreadyRefunded);
    }

    private RefundResponse processVnpayRefund(
            Payment payment,
            Transaction originalTransaction,
            Transaction refundTransaction,
            Refund refund,
            long refundAmount,
            long alreadyRefunded
    ) {
        try {
            refund.setStatus(RefundStatus.PROCESSING);
            refundTransaction.setStatus(RefundStatus.PROCESSING.name());
            transactionRepository.save(refundTransaction);
            refundRepository.save(refund);

            String requestId = refund.getRefundId().toString().replace("-", "");
            String transactionType = refundAmount == payment.getAmount() ? "02" : "03";
            java.util.Map<String, Object> response = vnpayService.requestRefund(
                    requestId, transactionType, payment.getMerchantTransactionRef(), refundAmount,
                    payment.getProviderTransactionId(),
                    payment.getProviderCreatedAt() == null ? payment.getCreatedAt() : payment.getProviderCreatedAt(),
                    "payment-service",
                    "127.0.0.1", "Hoan tien booking " + payment.getBookingId());

            String responseCode = String.valueOf(response.getOrDefault("vnp_ResponseCode", "99"));
            String providerRefundId = String.valueOf(response.getOrDefault("vnp_TransactionNo", requestId));
            refund.setGatewayRefundId(providerRefundId);
            refundTransaction.setGatewayTransactionId(providerRefundId);

            if (!"00".equals(responseCode) && !"94".equals(responseCode)) {
                String reason = "VNPAY refund rejected: " + responseCode + " "
                        + response.getOrDefault("vnp_Message", "Unknown error");
                refund.setStatus(RefundStatus.FAILED);
                refund.setFailureReason(reason);
                refund.setCompletedAt(LocalDateTime.now());
                refundTransaction.setStatus(RefundStatus.FAILED.name());
                refundTransaction.setFailureReason(reason);
                payment.setStatus(PaymentStatus.REFUND_FAILED);
                eventPublisher.refundFailed(payment.getBookingId().toString(), new RefundFailedEvent(
                        refund.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                        payment.getCurrency(), reason, LocalDateTime.now()));
                publishRefundNotification("REFUND_FAILED", payment, refund, refundAmount, reason);
            } else {
                String transactionStatus = String.valueOf(
                        response.getOrDefault("vnp_TransactionStatus", "05"));
                if ("00".equals(transactionStatus)) {
                    refund.setStatus(RefundStatus.COMPLETED);
                    refund.setCompletedAt(LocalDateTime.now());
                    refundTransaction.setStatus(RefundStatus.COMPLETED.name());
                    refundTransaction.setCompletedAt(LocalDateTime.now());
                    payment.setRefundedAmount(alreadyRefunded + refundAmount);
                    payment.setStatus(payment.getRefundedAmount().equals(payment.getAmount())
                            ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
                    adjustManualPayableAfterRefund(payment, refundAmount, true);
                    eventPublisher.refundCompleted(payment.getBookingId().toString(), new RefundCompletedEvent(
                            refund.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                            payment.getCurrency(), providerRefundId, LocalDateTime.now()));
                    publishRefundNotification("REFUND_COMPLETED", payment, refund, refundAmount, null);
                } else {
                    // VNPAY accepted the request. Reconciliation keeps tracking it.
                    refund.setStatus(RefundStatus.PROCESSING);
                    refundTransaction.setStatus(RefundStatus.PROCESSING.name());
                    adjustManualPayableAfterRefund(payment, refundAmount, false);
                }
            }
            paymentRepository.save(payment);
            transactionRepository.save(refundTransaction);
            return refundMapper.toResponse(refundRepository.save(refund));
        } catch (RuntimeException exception) {
            refund.setStatus(RefundStatus.FAILED);
            refund.setFailureReason(exception.getMessage());
            refund.setCompletedAt(LocalDateTime.now());
            refundTransaction.setStatus(RefundStatus.FAILED.name());
            refundTransaction.setFailureReason(exception.getMessage());
            payment.setStatus(PaymentStatus.REFUND_FAILED);
            paymentRepository.save(payment);
            transactionRepository.save(refundTransaction);
            return refundMapper.toResponse(refundRepository.save(refund));
        }
    }

    private void adjustManualPayableAfterRefund(Payment payment, long refundAmount, boolean completed) {
        payoutRepository.findByBookingId(payment.getBookingId()).forEach(payout -> {
            if (payout.getStatus() == PayoutStatus.SETTLED_EXTERNALLY) {
                payout.setStatus(PayoutStatus.ADJUSTMENT_REQUIRED);
            } else if (!completed) {
                payout.setStatus(PayoutStatus.ON_HOLD);
            } else if (payment.getRefundedAmount().equals(payment.getAmount())) {
                payout.setStatus(PayoutStatus.CANCELLED);
                payout.setFailureReason("Payment was fully refunded");
            } else {
                BigDecimal remaining = payout.getHostEarnings()
                        .subtract(BigDecimal.valueOf(refundAmount)).max(BigDecimal.ZERO);
                payout.setHostEarnings(remaining);
                payout.setPayoutAmount(remaining);
                payout.setStatus(PayoutStatus.PENDING_CHECKIN);
            }
            payoutRepository.save(payout);
        });
    }

    private void publishRefundNotification(
            String eventType,
            Payment payment,
            Refund refund,
            long amount,
            String failureReason
    ) {
        java.util.Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("refundId", refund.getRefundId().toString());
        payload.put("bookingId", payment.getBookingId().toString());
        payload.put("paymentId", payment.getId().toString());
        payload.put("amount", amount);
        payload.put("currency", payment.getCurrency());
        payload.put("status", refund.getStatus().name());
        if (failureReason != null && !failureReason.isBlank()) {
            payload.put("failureReason", failureReason);
        }

        notificationEventPublisher.publish(eventType, payment.getGuestId(), "GUEST", payload);
        if ("REFUND_FAILED".equals(eventType)) {
            notificationEventPublisher.publishToRole(eventType, "ADMIN", payload);
        }
    }

    public void updateRefundStatus(UUID refundId, String newStatus) {
        Refund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));

        RefundStatus status = RefundStatus.valueOf(newStatus);
        refund.setStatus(status);
        if (status == RefundStatus.COMPLETED || status == RefundStatus.FAILED) {
            refund.setCompletedAt(LocalDateTime.now());
            if (refund.getRefundTransaction() != null) {
                transactionService.updateTransactionStatus(refund.getRefundTransaction().getTransactionId(), status.name());
            }
        }

        refundRepository.save(refund);
    }

    @Transactional(readOnly = true)
    public RefundResponse getRefund(UUID refundId) {
        Refund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        return refundMapper.toResponse(refund);
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> getTransactionRefunds(UUID transactionId) {
        return refundRepository.findByOriginalTransactionId(transactionId)
                .stream()
                .map(refundMapper::toResponse)
                .collect(Collectors.toList());
    }

    private String appendDetail(String current, String detail) {
        if (current == null || current.isBlank()) {
            return detail;
        }
        return current + "\n" + detail;
    }

    private RefundBusinessCause resolveBusinessCause(String businessCause) {
        try {
            return RefundBusinessCause.valueOf(businessCause);
        } catch (IllegalArgumentException ex) {
            throw BusinessException.badRequest("Unsupported refund business cause: " + businessCause);
        }
    }

    private long toMinorUnitAmount(BigDecimal requestedRefundAmount) {
        try {
            return requestedRefundAmount.longValueExact();
        } catch (ArithmeticException ex) {
            throw BusinessException.badRequest("Refund amount must be an exact minor-unit amount");
        }
    }
}
