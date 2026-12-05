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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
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
            if (!matchesReconciledRefundAmount(response, refund, payment)) {
                log.warn("Skipping querydr refund completion for refundId={} due to vnp_Amount mismatch (responseAmount={})",
                        refund.getRefundId(), response.get("vnp_Amount"));
                return false;
            }
            completeReconciledRefund(refund, payment);
            return true;
        }
        if ("09".equals(transactionStatus)) {
            failReconciledRefund(refund, payment, "VNPAY refund was rejected");
            return true;
        }
        return false;
    }

    private boolean matchesReconciledRefundAmount(java.util.Map<String, Object> response, Refund refund, Payment payment) {
        Object rawAmount = response.get("vnp_Amount");
        if (rawAmount == null || String.valueOf(rawAmount).isBlank()) {
            return true;
        }
        try {
            long queryAmountMinor = Long.parseLong(String.valueOf(rawAmount));
            long expectedRefundMinor = Math.multiplyExact(refund.getRefundAmount().longValue(), 100L);
            long expectedPaymentMinor = Math.multiplyExact(payment.getAmount(), 100L);
            return queryAmountMinor == expectedRefundMinor || queryAmountMinor == expectedPaymentMinor;
        } catch (NumberFormatException | ArithmeticException ex) {
            return false;
        }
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
        restorePaymentStatusAfterRefundFailure(payment);
        paymentRepository.save(payment);
        refundRepository.save(refund);
        releasePayoutHoldIfNoInFlightRefunds(payment);
        eventPublisher.refundFailed(payment.getBookingId().toString(), new RefundFailedEvent(
                refund.getRefundId(), payment.getBookingId(), payment.getId(),
                refund.getRefundAmount().longValue(), payment.getCurrency(), reason, LocalDateTime.now()));
        publishRefundNotification("REFUND_FAILED", payment, refund, refund.getRefundAmount().longValue(), reason);
    }

    private void restorePaymentStatusAfterRefundFailure(Payment payment) {
        if (payment.getRefundedAmount() != null && payment.getRefundedAmount() > 0L) {
            payment.setStatus(payment.getRefundedAmount().equals(payment.getAmount())
                    ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        } else {
            payment.setStatus(PaymentStatus.REFUND_FAILED);
        }
    }

    private void releasePayoutHoldIfNoInFlightRefunds(Payment payment) {
        if (sumRefunds(payment.getBookingId(), IN_FLIGHT_REFUND_STATUSES) > 0L) {
            return;
        }
        payoutRepository.findByBookingId(payment.getBookingId()).forEach(payout -> {
            if (payout.getStatus() == PayoutStatus.ON_HOLD) {
                payout.setStatus(PayoutStatus.PENDING_CHECKIN);
                payout.setFailureReason(null);
                payoutRepository.save(payout);
            }
        });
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
        Optional<Refund> existingOpt = refundRepository.findByBusinessCauseAndBusinessCauseId(businessCause, businessCauseId);
        if (existingOpt.isPresent()) {
            Refund existing = existingOpt.get();
            if (existing.getStatus() != RefundStatus.FAILED) {
                throw BusinessException.conflict("Refund already exists for business cause");
            }
            return retryExistingFailedRefund(payment, originalTransaction, existing);
        }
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
                .transactionType("REFUND")
                .amount(BigDecimal.valueOf(refundAmount))
                .currency(originalTransaction.getCurrency())
                .status(RefundStatus.PENDING.name())
                .description("Refund for transaction: " + originalTransaction.getTransactionId())
                .initiatedAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build());

        Refund refund;
        try {
            refund = refundRepository.save(Refund.builder()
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
        } catch (DataIntegrityViolationException duplicate) {
            throw BusinessException.conflict("Refund already exists for business cause");
        }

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
                restorePaymentStatusAfterRefundFailure(payment);
                releasePayoutHoldIfNoInFlightRefunds(payment);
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
        } catch (ResourceAccessException transportException) {
            // Ambiguous network/timeout outcome: keep PROCESSING so reconciliation resolves via querydr
            // without risking a double refund.
            log.warn("VNPAY refund transport/timeout error for refundId={}; keeping PROCESSING for reconciliation",
                    refund.getRefundId(), transportException);
            refund.setStatus(RefundStatus.PROCESSING);
            refund.setFailureReason("Pending reconciliation after transport error: " + transportException.getMessage());
            refundTransaction.setStatus(RefundStatus.PROCESSING.name());
            adjustManualPayableAfterRefund(payment, refundAmount, false);
            paymentRepository.save(payment);
            transactionRepository.save(refundTransaction);
            return refundMapper.toResponse(refundRepository.save(refund));
        } catch (RuntimeException exception) {
            String reason = exception.getMessage() == null ? "VNPAY refund failed" : exception.getMessage();
            refund.setStatus(RefundStatus.FAILED);
            refund.setFailureReason(reason);
            refund.setCompletedAt(LocalDateTime.now());
            refundTransaction.setStatus(RefundStatus.FAILED.name());
            refundTransaction.setFailureReason(reason);
            restorePaymentStatusAfterRefundFailure(payment);
            releasePayoutHoldIfNoInFlightRefunds(payment);
            paymentRepository.save(payment);
            transactionRepository.save(refundTransaction);
            eventPublisher.refundFailed(payment.getBookingId().toString(), new RefundFailedEvent(
                    refund.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                    payment.getCurrency(), reason, LocalDateTime.now()));
            publishRefundNotification("REFUND_FAILED", payment, refund, refundAmount, reason);
            return refundMapper.toResponse(refundRepository.save(refund));
        }
    }

    private void adjustManualPayableAfterRefund(Payment payment, long refundAmount, boolean completed) {
        payoutRepository.findByBookingId(payment.getBookingId()).forEach(payout -> {
            if (payout.getStatus() == PayoutStatus.SETTLED_EXTERNALLY
                    || payout.getStatus() == PayoutStatus.COMPLETED) {
                payout.setStatus(PayoutStatus.ADJUSTMENT_REQUIRED);
            } else if (!completed) {
                payout.setStatus(PayoutStatus.ON_HOLD);
            } else if (payment.getRefundedAmount().equals(payment.getAmount())) {
                payout.setStatus(PayoutStatus.CANCELLED);
                payout.setHostEarnings(BigDecimal.ZERO);
                payout.setPlatformFee(BigDecimal.ZERO);
                payout.setFailureReason("Payment was fully refunded");
            } else {
                // Pro-rata recomputation from payment totals guarantees:
                // payment.refundedAmount + payout.platformFee + payout.hostEarnings == payment.amount
                long paidAmount = payment.getAmount();
                long remainingAmount = Math.max(0L, paidAmount - payment.getRefundedAmount());
                long originalPlatformFee = payment.getPlatformFeeAmount() != null
                        ? payment.getPlatformFeeAmount()
                        : (payout.getPlatformFee() != null ? payout.getPlatformFee().longValue() : 0L);
                BigDecimal newPlatformFee = paidAmount <= 0L
                        ? BigDecimal.ZERO
                        : BigDecimal.valueOf(originalPlatformFee)
                                .multiply(BigDecimal.valueOf(remainingAmount))
                                .divide(BigDecimal.valueOf(paidAmount), 0, RoundingMode.HALF_UP);
                BigDecimal newHostEarnings = BigDecimal.valueOf(remainingAmount)
                        .subtract(newPlatformFee)
                        .max(BigDecimal.ZERO);
                payout.setPlatformFee(newPlatformFee);
                payout.setHostEarnings(newHostEarnings);
                if (newHostEarnings.signum() <= 0) {
                    payout.setStatus(PayoutStatus.CANCELLED);
                    payout.setFailureReason("No remaining host earnings after partial refund");
                } else {
                    payout.setStatus(PayoutStatus.PENDING_CHECKIN);
                }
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

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse retryFailedRefund(UUID refundId) {
        Refund existing = refundRepository.findById(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        if (existing.getStatus() != RefundStatus.FAILED) {
            throw BusinessException.conflict("Only FAILED refunds can be retried");
        }
        Transaction original = existing.getOriginalTransaction();
        Payment payment = paymentRepository.findByBookingIdForUpdate(original.getBookingId())
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        return retryExistingFailedRefund(payment, original, existing);
    }

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse markRefundCompletedManually(UUID refundId, UUID adminId, String externalReference, String note) {
        Refund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        if (refund.getStatus() == RefundStatus.COMPLETED) {
            return refundMapper.toResponse(refund);
        }
        if (refund.getStatus() != RefundStatus.FAILED && refund.getStatus() != RefundStatus.PROCESSING) {
            throw BusinessException.conflict("Only FAILED or PROCESSING refunds can be manually completed");
        }
        Transaction original = refund.getOriginalTransaction();
        Payment payment = paymentRepository.findByBookingIdForUpdate(original.getBookingId())
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        long refundAmount = refund.getRefundAmount().longValue();
        long remainingRefundable = payment.getAmount() - Math.max(payment.getRefundedAmount(),
                sumRefunds(payment.getBookingId(), List.of(RefundStatus.COMPLETED)));
        if (refundAmount > remainingRefundable) {
            throw BusinessException.unprocessable("Manual refund amount exceeds remaining refundable paid amount");
        }
        String trimmedRef = externalReference.trim();
        refund.setStatus(RefundStatus.COMPLETED);
        refund.setGatewayRefundId(trimmedRef);
        refund.setFailureReason(null);
        refund.setCompletedAt(LocalDateTime.now());
        String manualDetail = "Manually completed by admin " + adminId + " (ref=" + trimmedRef + ")"
                + (note != null && !note.isBlank() ? ": " + note.trim() : "");
        refund.setRefundDetails(appendDetail(refund.getRefundDetails(), manualDetail));
        if (refund.getRefundTransaction() != null) {
            refund.getRefundTransaction().setStatus(RefundStatus.COMPLETED.name());
            refund.getRefundTransaction().setGatewayTransactionId(trimmedRef);
            refund.getRefundTransaction().setFailureReason(null);
            refund.getRefundTransaction().setCompletedAt(LocalDateTime.now());
            transactionRepository.save(refund.getRefundTransaction());
        }
        payment.setRefundedAmount(payment.getRefundedAmount() + refundAmount);
        payment.setStatus(payment.getRefundedAmount().equals(payment.getAmount())
                ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        paymentRepository.save(payment);
        adjustManualPayableAfterRefund(payment, refundAmount, true);
        Refund saved = refundRepository.save(refund);
        eventPublisher.refundCompleted(payment.getBookingId().toString(), new RefundCompletedEvent(
                saved.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                payment.getCurrency(), trimmedRef, LocalDateTime.now()));
        publishRefundNotification("REFUND_COMPLETED", payment, saved, refundAmount, null);
        return refundMapper.toResponse(saved);
    }

    private RefundResponse retryExistingFailedRefund(Payment payment, Transaction originalTransaction, Refund existing) {
        long refundAmount = existing.getRefundAmount().longValue();
        long remainingRefundable = payment.getAmount() - committedRefundAmount(payment);
        if (refundAmount <= 0 || refundAmount > remainingRefundable) {
            throw BusinessException.unprocessable("Refund amount exceeds remaining refundable paid amount");
        }
        Transaction refundTx = existing.getRefundTransaction();
        if (refundTx == null) {
            refundTx = transactionRepository.save(Transaction.builder()
                    .bookingId(originalTransaction.getBookingId())
                    .payerId(originalTransaction.getPayeeId())
                    .payeeId(originalTransaction.getPayerId())
                    .transactionType("REFUND")
                    .amount(BigDecimal.valueOf(refundAmount))
                    .currency(originalTransaction.getCurrency())
                    .status(RefundStatus.PENDING.name())
                    .description("Refund retry for transaction: " + originalTransaction.getTransactionId())
                    .initiatedAt(LocalDateTime.now())
                    .createdAt(LocalDateTime.now())
                    .build());
            existing.setRefundTransaction(refundTx);
        }
        existing.setFailureReason(null);
        existing.setCompletedAt(null);
        refundTx.setFailureReason(null);
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        paymentRepository.save(payment);
        return processVnpayRefund(payment, originalTransaction, refundTx, existing, refundAmount, payment.getRefundedAmount());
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
