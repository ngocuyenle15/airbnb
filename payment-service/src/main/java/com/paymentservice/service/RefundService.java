package com.paymentservice.service;

import com.paymentservice.config.ClockConfig;
import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.BookingRefundSummaryResponse;
import com.paymentservice.dto.response.RefundResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.event.RefundCompletedEvent;
import com.paymentservice.event.RefundFailedEvent;
import com.paymentservice.event.RefundQueuedEvent;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.exception.VnpayRequestNotSentException;
import com.paymentservice.mapper.RefundMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Every refund that reaches VNPAY follows the same three steps (PAY-02):
 * <ol>
 *   <li>short transaction: lock the payment, check the balance, persist the refund as PROCESSING;</li>
 *   <li>call VNPAY with no transaction, lock or connection held;</li>
 *   <li>short transaction: lock again, re-read, apply the result only if this attempt is still
 *       PROCESSING.</li>
 * </ol>
 * A crash or error after step 1 leaves a PROCESSING row that is never re-sent automatically; querydr
 * reconciliation settles it or raises it to an admin. Automatic refunds are created inside somebody
 * else's transaction, so step 1 is split: they are stored PENDING (never sent) and move to
 * PROCESSING after the commit ({@link QueuedRefundDispatcher}, or the reconciliation job).
 *
 * <p>Step 3 must read fresh rows, so each step needs its own persistence context:
 * spring.jpa.open-in-view has to stay false.
 */
@Service
@Slf4j
public class RefundService {
    public static final String AUTO_REFUND_REASON = "AUTO_REFUND_BOOKING_NOT_CONFIRMABLE";

    private static final int APPLY_RESULT_ATTEMPTS = 3;
    private static final List<RefundStatus> IN_FLIGHT_REFUND_STATUSES =
            List.of(RefundStatus.PENDING, RefundStatus.PROCESSING);
    /** A refund the guest is still owed: the host must not be paid while one exists (C3). */
    static final List<RefundStatus> UNRESOLVED_REFUND_STATUSES =
            List.of(RefundStatus.PENDING, RefundStatus.PROCESSING, RefundStatus.FAILED);

    private final RefundRepository refundRepository;
    private final TransactionRepository transactionRepository;
    private final PaymentRepository paymentRepository;
    private final PayoutRepository payoutRepository;
    private final TransactionService transactionService;
    private final RefundMapper refundMapper;
    private final PaymentEventPublisher eventPublisher;
    private final NotificationEventPublisher notificationEventPublisher;
    private final VnpayService vnpayService;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Value("${payment.refund.stuck-after-minutes:60}")
    private long stuckAfterMinutes = 60;

    /** Unit tests only: no transactions and no in-process events. */
    RefundService(
            RefundRepository refundRepository,
            TransactionRepository transactionRepository,
            PaymentRepository paymentRepository,
            PayoutRepository payoutRepository,
            TransactionService transactionService,
            RefundMapper refundMapper,
            PaymentEventPublisher eventPublisher,
            NotificationEventPublisher notificationEventPublisher,
            VnpayService vnpayService
    ) {
        this(refundRepository, transactionRepository, paymentRepository, payoutRepository, transactionService,
                refundMapper, eventPublisher, notificationEventPublisher, vnpayService, null, null);
    }

    @Autowired
    public RefundService(
            RefundRepository refundRepository,
            TransactionRepository transactionRepository,
            PaymentRepository paymentRepository,
            PayoutRepository payoutRepository,
            TransactionService transactionService,
            RefundMapper refundMapper,
            PaymentEventPublisher eventPublisher,
            NotificationEventPublisher notificationEventPublisher,
            VnpayService vnpayService,
            TransactionTemplate transactionTemplate,
            ApplicationEventPublisher applicationEventPublisher
    ) {
        this.refundRepository = refundRepository;
        this.transactionRepository = transactionRepository;
        this.paymentRepository = paymentRepository;
        this.payoutRepository = payoutRepository;
        this.transactionService = transactionService;
        this.refundMapper = refundMapper;
        this.eventPublisher = eventPublisher;
        this.notificationEventPublisher = notificationEventPublisher;
        this.vnpayService = vnpayService;
        this.transactionTemplate = transactionTemplate;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /** Everything step 2 needs, copied out of step 1's transaction. */
    private record Dispatch(
            UUID refundId,
            UUID bookingId,
            String requestId,
            String transactionType,
            String merchantTransactionRef,
            long amount,
            String providerTransactionId,
            LocalDateTime originalTransactionDate
    ) {
    }

    private enum OutcomeType { COMPLETED, REJECTED, ACCEPTED, UNKNOWN }

    private record Outcome(OutcomeType type, String providerRefundId, String reason) {
    }

    // ---------------------------------------------------------------- entry points

    /**
     * Refund requested by booking-service. Its RefundOutboxService relies on the answer: status
     * FAILED means "retry later" (only used when VNPAY certainly did not refund), a 409 containing
     * "already exists" means "already handed over".
     */
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse processBookingRefund(UUID bookingId, BookingRefundRequest request) {
        requireNoActiveTransaction();
        RefundBusinessCause businessCause = resolveBusinessCause(request.getBusinessCause());
        Dispatch dispatch;
        try {
            dispatch = inTransaction(() -> reserveBookingRefund(bookingId, businessCause, request));
        } catch (DataIntegrityViolationException exception) {
            // Only a duplicate business cause may be reported as "already exists": booking-service
            // treats that answer as success and would drop the refund.
            if (refundRepository.existsByBusinessCauseAndBusinessCauseId(businessCause, request.getBusinessCauseId())) {
                throw refundAlreadyExists();
            }
            throw exception;
        }
        return send(dispatch);
    }

    /**
     * Admin retry of a refund that VNPAY rejected, or of a PROCESSING one that querydr could not find
     * after the threshold (stuckAlertedAt set). The latter is never re-sent without this decision.
     */
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse retryFailedRefund(UUID refundId) {
        requireNoActiveTransaction();
        return send(inTransaction(() -> {
            Payment payment = lockPaymentOfRefund(refundId);
            Refund refund = refundRepository.findById(refundId)
                    .orElseThrow(() -> BusinessException.notFound("Refund not found"));
            boolean retryable = refund.getStatus() == RefundStatus.FAILED
                    || refund.getStatus() == RefundStatus.PENDING
                    || (refund.getStatus() == RefundStatus.PROCESSING && refund.getStuckAlertedAt() != null);
            if (!retryable) {
                throw BusinessException.conflict(refund.getStatus() == RefundStatus.PROCESSING
                        ? "Refund is still being processed by VNPAY and cannot be retried yet"
                        : "Only FAILED refunds can be retried");
            }
            return reserveRetry(payment, refund);
        }));
    }

    /**
     * Sends one automatic refund queued by {@link #refundUnconfirmableBookingPayment}. Claiming it
     * (PENDING to PROCESSING under the payment lock) happens at most once, so the after-commit
     * dispatcher and the recovery job may race safely.
     *
     * @return null when there is nothing (left) to send
     */
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse dispatchQueuedRefund(UUID refundId) {
        requireNoActiveTransaction();
        Dispatch dispatch = inTransaction(() -> {
            Payment payment = lockPaymentOfRefund(refundId);
            Refund refund = refundRepository.findById(refundId).orElse(null);
            if (refund == null || refund.getStatus() != RefundStatus.PENDING || refund.getProviderRequestId() == null) {
                return null;
            }
            return startAttempt(payment, refund, refund.getProviderRequestId());
        });
        return dispatch == null ? null : send(dispatch);
    }

    /**
     * B2: a VNPAY payment succeeded but the booking can no longer be confirmed (hold expired,
     * booking cancelled, ...). The guest's money must not stay stuck: refund the full amount
     * automatically. Only queues the refund (PENDING) inside the caller's transaction, which already
     * holds the payment lock; VNPAY is called after that transaction commits.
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
     * @return the queued refund, or null when nothing is left to refund / it already exists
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
        Refund refund = createRefund(payment, paymentTransaction, remaining, AUTO_REFUND_REASON, reason,
                RefundBusinessCause.ADMIN_FORCE_CANCELLATION, payment.getId(),
                payment.getPlatformFeeAmount() == null ? null : BigDecimal.valueOf(payment.getPlatformFeeAmount()));
        refund.setProviderRequestId(newRequestId());
        refundRepository.save(refund);
        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new RefundQueuedEvent(refund.getRefundId()));
        }
        return refundMapper.toResponse(refund);
    }

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public RefundResponse markRefundCompletedManually(UUID refundId, UUID adminId, String externalReference, String note) {
        Payment payment = lockPaymentOfRefund(refundId);
        Refund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        if (refund.getStatus() == RefundStatus.COMPLETED) {
            return refundMapper.toResponse(refund);
        }
        long refundAmount = refund.getRefundAmount().longValue();
        if (refundAmount > remainingRefundableExcluding(payment, refund)) {
            throw BusinessException.unprocessable("Manual refund amount exceeds remaining refundable paid amount");
        }
        String trimmedRef = externalReference.trim();
        String manualDetail = "Manually completed by admin " + adminId + " (ref=" + trimmedRef + ")"
                + (note != null && !note.isBlank() ? ": " + note.trim() : "");
        refund.setRefundDetails(appendDetail(refund.getRefundDetails(), manualDetail));
        completeRefund(refund, payment, trimmedRef);
        return refundMapper.toResponse(refund);
    }

    /**
     * Applies one VNPAY querydr result to a PROCESSING refund (P-SCH). The VNPAY call is made by
     * {@link PaymentReconciliationService} outside any DB transaction; this method only runs the
     * short write transaction. The payment row is locked first (same lock order as every other
     * refund path) and the refund status is re-checked, so two scheduler instances, or a scheduler
     * racing a manual update, cannot complete the same refund twice.
     *
     * @return true when the refund changed state
     */
    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public boolean applyReconciledVnpayRefund(UUID refundId, UUID bookingId, Map<String, Object> response) {
        Payment payment = paymentRepository.findByBookingIdForUpdate(bookingId).orElse(null);
        if (payment == null || !"VNPAY".equalsIgnoreCase(payment.getProvider())) return false;
        Refund refund = refundRepository.findById(refundId).orElse(null);
        if (refund == null || refund.getStatus() != RefundStatus.PROCESSING) {
            return false;
        }
        String responseCode = String.valueOf(response.getOrDefault("vnp_ResponseCode", "99"));
        String transactionType = String.valueOf(response.getOrDefault("vnp_TransactionType", "01"));
        String transactionStatus = String.valueOf(response.getOrDefault("vnp_TransactionStatus", ""));
        boolean describesARefund = "00".equals(responseCode)
                && ("02".equals(transactionType) || "03".equals(transactionType));
        if (describesARefund && matchesReconciledRefundAmount(response, refund, payment)) {
            if ("00".equals(transactionStatus)) {
                completeRefund(refund, payment, null);
                return true;
            }
            if ("09".equals(transactionStatus)) {
                failRefund(refund, payment, "VNPAY refund was rejected");
                return true;
            }
            return false; // VNPAY has the refund and is still working on it
        }
        if (describesARefund) {
            log.warn("querydr for refundId={} describes a refund of another amount (responseAmount={}); not applied",
                    refund.getRefundId(), response.get("vnp_Amount"));
        }
        // 00 = VNPAY knows the payment but shows no refund of ours, 91 = nothing found.
        // Any other code is a failed query and proves nothing.
        if ("00".equals(responseCode) || "91".equals(responseCode)) {
            alertIfStuck(refund, payment);
        }
        return false;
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

    /** C4: FAILED if any refund failed, else PENDING if any is in flight, else COMPLETED, else NONE. */
    @Transactional(readOnly = true)
    public BookingRefundSummaryResponse getBookingRefundSummary(UUID bookingId) {
        Map<RefundStatus, BigDecimal> amounts = new EnumMap<>(RefundStatus.class);
        for (Object[] row : refundRepository.sumAmountsByStatusForBooking(bookingId)) {
            amounts.put((RefundStatus) row[0], (BigDecimal) row[1]);
        }
        String status = amounts.containsKey(RefundStatus.FAILED) ? "FAILED"
                : amounts.containsKey(RefundStatus.PENDING) || amounts.containsKey(RefundStatus.PROCESSING) ? "PENDING"
                : amounts.containsKey(RefundStatus.COMPLETED) ? "COMPLETED"
                : "NONE";
        return new BookingRefundSummaryResponse(
                bookingId,
                status,
                amounts.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                amounts.getOrDefault(RefundStatus.COMPLETED, BigDecimal.ZERO));
    }

    // ---------------------------------------------------------------- step 1: reserve

    private Dispatch reserveBookingRefund(UUID bookingId, RefundBusinessCause businessCause, BookingRefundRequest request) {
        // B3: lock the payment row (SELECT ... FOR UPDATE) before reading anything else, so
        // concurrent refunds of one booking are serialised and see each other's rows.
        Payment payment = paymentRepository.findByBookingIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        Optional<Refund> existing = refundRepository.findByBusinessCauseAndBusinessCauseId(
                businessCause, request.getBusinessCauseId());
        if (existing.isPresent()) {
            Refund refund = existing.get();
            if (refund.getStatus() != RefundStatus.FAILED) {
                throw refundAlreadyExists();
            }
            if (refund.getPlatformFeeRefundAmount() == null) {
                refund.setPlatformFeeRefundAmount(request.getPlatformFeeRefundAmount());
            }
            return reserveRetry(payment, refund);
        }
        Transaction originalTransaction = transactionRepository.findByBookingId(bookingId).stream()
                .filter(transaction -> "PAYMENT".equals(transaction.getTransactionType()))
                .filter(transaction -> "COMPLETED".equals(transaction.getStatus()))
                .findFirst()
                .orElseThrow(() -> BusinessException.notFound("Completed payment transaction not found for booking"));

        long refundAmount = toMinorUnitAmount(request.getRefundAmount());
        long remainingRefundable = payment.getAmount() - committedRefundAmount(payment);
        if (refundAmount <= 0 || refundAmount > remainingRefundable) {
            log.error("Refund rejected bookingId={} refundAmount={} remainingRefundable={}",
                    bookingId, refundAmount, remainingRefundable);
            throw BusinessException.unprocessable("Refund amount exceeds remaining refundable paid amount");
        }
        Refund refund = createRefund(payment, originalTransaction, refundAmount, request.getRefundReason(),
                request.getRefundDetails(), businessCause, request.getBusinessCauseId(),
                request.getPlatformFeeRefundAmount());
        return startAttempt(payment, refund, newRequestId());
    }

    /** Saves the refund and its ledger transaction as PENDING. */
    private Refund createRefund(Payment payment, Transaction originalTransaction, long refundAmount,
                                String refundReason, String refundDetails,
                                RefundBusinessCause businessCause, UUID businessCauseId,
                                BigDecimal platformFeeRefundAmount) {
        requireVnpay(payment);
        Transaction refundTransaction = createRefundTransaction(originalTransaction, refundAmount);
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        paymentRepository.save(payment);
        return refundRepository.save(Refund.builder()
                .originalTransaction(originalTransaction)
                .refundTransaction(refundTransaction)
                .refundAmount(BigDecimal.valueOf(refundAmount))
                .platformFeeRefundAmount(platformFeeRefundAmount)
                .refundType(refundAmount == payment.getAmount() ? "FULL" : "PARTIAL")
                .refundReason(refundReason)
                .refundDetails(refundDetails)
                .status(RefundStatus.PENDING)
                .businessCause(businessCause)
                .businessCauseId(businessCauseId)
                .initiatedAt(nowBusiness())
                .build());
    }

    private Transaction createRefundTransaction(Transaction originalTransaction, long refundAmount) {
        LocalDateTime now = nowBusiness();
        return transactionRepository.save(Transaction.builder()
                .bookingId(originalTransaction.getBookingId())
                .payerId(originalTransaction.getPayeeId())
                .payeeId(originalTransaction.getPayerId())
                .transactionType("REFUND")
                .amount(BigDecimal.valueOf(refundAmount))
                .currency(originalTransaction.getCurrency())
                .status(RefundStatus.PENDING.name())
                .description("Refund for transaction: " + originalTransaction.getTransactionId())
                .initiatedAt(now)
                .createdAt(now)
                .build());
    }

    private Dispatch reserveRetry(Payment payment, Refund refund) {
        requireVnpay(payment);
        long refundAmount = refund.getRefundAmount().longValue();
        if (refundAmount <= 0 || refundAmount > remainingRefundableExcluding(payment, refund)) {
            throw BusinessException.unprocessable("Refund amount exceeds remaining refundable paid amount");
        }
        if (refund.getRefundTransaction() == null) {
            refund.setRefundTransaction(createRefundTransaction(refund.getOriginalTransaction(), refundAmount));
        }
        // A fresh vnp_RequestId per attempt: VNPAY answers 94 to a repeated one.
        return startAttempt(payment, refund, newRequestId());
    }

    /** From the commit of this change on, the refund may have reached VNPAY. */
    private Dispatch startAttempt(Payment payment, Refund refund, String requestId) {
        long refundAmount = refund.getRefundAmount().longValue();
        refund.setStatus(RefundStatus.PROCESSING);
        refund.setProviderRequestId(requestId);
        refund.setDispatchedAt(nowBusiness());
        refund.setStuckAlertedAt(null);
        refund.setGatewayRefundId(null);
        refund.setFailureReason(null);
        refund.setCompletedAt(null);
        updateRefundTransaction(refund, RefundStatus.PROCESSING, null);
        refundRepository.save(refund);
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        paymentRepository.save(payment);
        holdPayouts(payment, "Payout held while refund is in flight");
        return new Dispatch(
                refund.getRefundId(), payment.getBookingId(), requestId,
                refundAmount == payment.getAmount() ? "02" : "03",
                payment.getMerchantTransactionRef(), refundAmount, payment.getProviderTransactionId(),
                payment.getProviderCreatedAt() == null ? payment.getCreatedAt() : payment.getProviderCreatedAt());
    }

    // ---------------------------------------------------------------- steps 2 and 3: call, apply

    private RefundResponse send(Dispatch dispatch) {
        Outcome outcome;
        try {
            outcome = classify(vnpayService.requestRefund(
                    dispatch.requestId(), dispatch.transactionType(), dispatch.merchantTransactionRef(),
                    dispatch.amount(), dispatch.providerTransactionId(), dispatch.originalTransactionDate(),
                    "payment-service", "127.0.0.1", "Hoan tien booking " + dispatch.bookingId()));
        } catch (VnpayRequestNotSentException exception) {
            outcome = new Outcome(OutcomeType.REJECTED, null, exception.getMessage());
        } catch (RuntimeException exception) {
            log.warn("VNPAY refund outcome unknown for refundId={}; keeping PROCESSING for reconciliation",
                    dispatch.refundId(), exception);
            outcome = new Outcome(OutcomeType.UNKNOWN, null, exception.getMessage());
        }
        return applyOutcome(dispatch, outcome);
    }

    /** {@link VnpayService#requestRefund} only returns responses whose signature was verified. */
    private static Outcome classify(Map<String, Object> response) {
        String responseCode = text(response, "vnp_ResponseCode");
        String transactionStatus = text(response, "vnp_TransactionStatus");
        String providerRefundId = text(response, "vnp_TransactionNo");
        String answer = "VNPAY refund answered " + responseCode + " " + text(response, "vnp_Message");
        if ("00".equals(responseCode)) {
            if ("00".equals(transactionStatus)) {
                return new Outcome(OutcomeType.COMPLETED, providerRefundId, null);
            }
            if ("09".equals(transactionStatus)) {
                return new Outcome(OutcomeType.REJECTED, providerRefundId, "VNPAY refund was rejected");
            }
            return new Outcome(OutcomeType.ACCEPTED, providerRefundId, null);
        }
        // 94 = a refund request for this payment is already being processed. 99 = unspecified error.
        // Neither proves that no money moved.
        if (responseCode.isEmpty() || "94".equals(responseCode) || "99".equals(responseCode)) {
            return new Outcome(OutcomeType.UNKNOWN, providerRefundId, answer);
        }
        return new Outcome(OutcomeType.REJECTED, providerRefundId, "VNPAY refund rejected: " + responseCode + " "
                + text(response, "vnp_Message"));
    }

    private RefundResponse applyOutcome(Dispatch dispatch, Outcome outcome) {
        for (int attempt = 1; ; attempt++) {
            try {
                return inTransaction(() -> applyOutcomeLocked(dispatch, outcome));
            } catch (ConcurrencyFailureException exception) {
                // The payout scheduler updates payouts without the payment lock. The answer is in
                // hand, so storing it again is safe (it is VNPAY that must not be called again).
                if (attempt >= APPLY_RESULT_ATTEMPTS) {
                    log.error("Could not store the VNPAY result {} of refund {}; it stays PROCESSING",
                            outcome, dispatch.refundId(), exception);
                    throw exception;
                }
            }
        }
    }

    private RefundResponse applyOutcomeLocked(Dispatch dispatch, Outcome outcome) {
        Payment payment = paymentRepository.findByBookingIdForUpdate(dispatch.bookingId())
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
        Refund refund = refundRepository.findById(dispatch.refundId())
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        if (refund.getStatus() != RefundStatus.PROCESSING
                || !dispatch.requestId().equals(refund.getProviderRequestId())) {
            log.warn("Refund {} was resolved while VNPAY was answering (now {}); ignoring outcome {}",
                    refund.getRefundId(), refund.getStatus(), outcome);
            return refundMapper.toResponse(refund);
        }
        switch (outcome.type()) {
            case COMPLETED -> completeRefund(refund, payment,
                    blankToDefault(outcome.providerRefundId(), dispatch.requestId()));
            case REJECTED -> failRefund(refund, payment, outcome.reason());
            case ACCEPTED -> {
                String providerRefundId = blankToDefault(outcome.providerRefundId(), dispatch.requestId());
                refund.setGatewayRefundId(providerRefundId);
                if (refund.getRefundTransaction() != null) {
                    refund.getRefundTransaction().setGatewayTransactionId(providerRefundId);
                    transactionRepository.save(refund.getRefundTransaction());
                }
                refundRepository.save(refund);
            }
            case UNKNOWN -> {
                refund.setFailureReason("Pending reconciliation, VNPAY outcome unknown: " + outcome.reason());
                refundRepository.save(refund);
            }
        }
        return refundMapper.toResponse(refund);
    }

    // ---------------------------------------------------------------- state changes (payment locked)

    private void completeRefund(Refund refund, Payment payment, String providerRefundId) {
        LocalDateTime now = nowBusiness();
        long refundAmount = refund.getRefundAmount().longValue();
        refund.setStatus(RefundStatus.COMPLETED);
        refund.setCompletedAt(now);
        refund.setFailureReason(null);
        if (providerRefundId != null) {
            refund.setGatewayRefundId(providerRefundId);
        }
        if (refund.getRefundTransaction() != null) {
            refund.getRefundTransaction().setCompletedAt(now);
            if (providerRefundId != null) {
                refund.getRefundTransaction().setGatewayTransactionId(providerRefundId);
            }
        }
        updateRefundTransaction(refund, RefundStatus.COMPLETED, null);
        refundRepository.save(refund);
        payment.setRefundedAmount(payment.getRefundedAmount() + refundAmount);
        payment.setStatus(resolvePaymentStatusAfterRefund(payment));
        paymentRepository.save(payment);
        adjustPayoutsAfterRefund(payment);
        eventPublisher.refundCompleted(payment.getBookingId().toString(), new RefundCompletedEvent(
                refund.getRefundId(), payment.getBookingId(), payment.getId(), refundAmount,
                payment.getCurrency(), refund.getGatewayRefundId(), now));
        publishRefundNotification("REFUND_COMPLETED", payment, refund, refundAmount, null);
    }

    /** Only for refunds that certainly did not happen: booking-service re-sends FAILED ones. */
    private void failRefund(Refund refund, Payment payment, String rawReason) {
        LocalDateTime now = nowBusiness();
        String reason = blankToDefault(rawReason, "VNPAY refund failed");
        refund.setStatus(RefundStatus.FAILED);
        refund.setFailureReason(reason);
        refund.setCompletedAt(now);
        updateRefundTransaction(refund, RefundStatus.FAILED, reason);
        refundRepository.save(refund);
        restorePaymentStatusAfterRefundFailure(payment);
        paymentRepository.save(payment);
        // The guest is still owed this money, so the host payout stays on hold (PAY-08).
        holdPayouts(payment, "Payout held: a guest refund failed and is not resolved yet");
        eventPublisher.refundFailed(payment.getBookingId().toString(), new RefundFailedEvent(
                refund.getRefundId(), payment.getBookingId(), payment.getId(),
                refund.getRefundAmount().longValue(), payment.getCurrency(), reason, now));
        publishRefundNotification("REFUND_FAILED", payment, refund, refund.getRefundAmount().longValue(), reason);
    }

    /** PAY-04: raises a refund VNPAY does not know about, once per attempt. */
    private void alertIfStuck(Refund refund, Payment payment) {
        LocalDateTime since = refund.getDispatchedAt() != null ? refund.getDispatchedAt() : refund.getInitiatedAt();
        LocalDateTime now = nowBusiness();
        if (refund.getStuckAlertedAt() != null || since == null || since.isAfter(now.minusMinutes(stuckAfterMinutes))) {
            return;
        }
        String reason = "Manual action required: VNPAY shows no such refund more than " + stuckAfterMinutes
                + " minutes after it was sent. Check the VNPAY portal, then retry or mark it completed.";
        refund.setStuckAlertedAt(now);
        refund.setFailureReason(reason);
        refundRepository.save(refund);
        log.error("Refund {} of booking {} is stuck in PROCESSING since {}",
                refund.getRefundId(), payment.getBookingId(), since);
        notificationEventPublisher.publishAdminAlert("REFUND_FAILED", "Refund needs manual action", reason,
                refundPayload(payment, refund, refund.getRefundAmount().longValue(), reason));
    }

    private void updateRefundTransaction(Refund refund, RefundStatus status, String failureReason) {
        Transaction refundTransaction = refund.getRefundTransaction();
        if (refundTransaction == null) {
            return;
        }
        refundTransaction.setStatus(status.name());
        refundTransaction.setFailureReason(failureReason);
        transactionRepository.save(refundTransaction);
    }

    private void restorePaymentStatusAfterRefundFailure(Payment payment) {
        if (hasInFlightRefunds(payment.getBookingId())) {
            payment.setStatus(PaymentStatus.REFUND_PENDING);
            return;
        }
        if (payment.getRefundedAmount() != null && payment.getRefundedAmount() > 0L) {
            payment.setStatus(payment.getRefundedAmount() >= payment.getAmount()
                    ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        } else {
            payment.setStatus(PaymentStatus.REFUND_FAILED);
        }
    }

    private PaymentStatus resolvePaymentStatusAfterRefund(Payment payment) {
        if (payment.getRefundedAmount() >= payment.getAmount()) {
            return PaymentStatus.REFUNDED;
        }
        return hasInFlightRefunds(payment.getBookingId())
                ? PaymentStatus.REFUND_PENDING : PaymentStatus.PARTIALLY_REFUNDED;
    }

    private static boolean isSettled(PayoutStatus status) {
        return status == PayoutStatus.SETTLED_EXTERNALLY
                || status == PayoutStatus.COMPLETED
                || status == PayoutStatus.ADJUSTMENT_REQUIRED
                || status == PayoutStatus.REVERSED;
    }

    private void holdPayouts(Payment payment, String reason) {
        payoutRepository.findByBookingId(payment.getBookingId()).forEach(payout -> {
            if (!isSettled(payout.getStatus()) && payout.getStatus() != PayoutStatus.CANCELLED) {
                payout.setStatus(PayoutStatus.ON_HOLD);
                payout.setFailureReason(reason);
                payoutRepository.save(payout);
            }
        });
    }

    private void adjustPayoutsAfterRefund(Payment payment) {
        boolean unresolvedRefunds = sumRefunds(payment.getBookingId(), UNRESOLVED_REFUND_STATUSES) > 0L;
        payoutRepository.findByBookingId(payment.getBookingId()).forEach(payout -> {
            if (isSettled(payout.getStatus())) {
                // Never resurrect an already-settled or adjustment-pending payout back to PENDING_CHECKIN
                // on a subsequent partial refund (prevents double payout).
                payout.setStatus(PayoutStatus.ADJUSTMENT_REQUIRED);
            } else if (payment.getRefundedAmount() >= payment.getAmount()) {
                payout.setStatus(PayoutStatus.CANCELLED);
                payout.setHostEarnings(BigDecimal.ZERO);
                payout.setPlatformFee(BigDecimal.ZERO);
                payout.setFailureReason("Payment was fully refunded");
            } else if (unresolvedRefunds) {
                // Amounts are recomputed from the totals when the last refund of the booking completes.
                payout.setStatus(PayoutStatus.ON_HOLD);
                payout.setFailureReason("Payout held while another refund is unresolved");
            } else {
                // PAY-05: booking-service decides how much of a refund comes out of the platform fee.
                // Invariant: payment.refundedAmount + payout.platformFee + payout.hostEarnings == payment.amount
                long remainingAmount = Math.max(0L, payment.getAmount() - payment.getRefundedAmount());
                long originalPlatformFee = payment.getPlatformFeeAmount() != null
                        ? payment.getPlatformFeeAmount()
                        : (payout.getPlatformFee() != null ? payout.getPlatformFee().longValue() : 0L);
                BigDecimal refundedFee = refundRepository.sumPlatformFeeRefundByBookingIdAndStatus(
                        payment.getBookingId(), RefundStatus.COMPLETED);
                long newPlatformFee = Math.max(0L,
                        originalPlatformFee - (refundedFee == null ? 0L : refundedFee.longValue()));
                // A shortfall (the host part went below 0) is taken from the platform fee.
                newPlatformFee = Math.min(newPlatformFee, remainingAmount);
                long newHostEarnings = remainingAmount - newPlatformFee;
                payout.setPlatformFee(BigDecimal.valueOf(newPlatformFee));
                payout.setHostEarnings(BigDecimal.valueOf(newHostEarnings));
                if (newHostEarnings <= 0L) {
                    payout.setStatus(PayoutStatus.CANCELLED);
                    payout.setFailureReason("No remaining host earnings after partial refund");
                } else {
                    payout.setStatus(PayoutStatus.PENDING_CHECKIN);
                    payout.setFailureReason(null);
                }
            }
            payoutRepository.save(payout);
        });
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Locks the payment BEFORE the refund is loaded: Hibernate returns an already loaded entity
     * unchanged, so loading the refund first would re-use its status from before the lock (PAY-01).
     */
    private Payment lockPaymentOfRefund(UUID refundId) {
        UUID bookingId = refundRepository.findBookingIdByRefundId(refundId)
                .orElseThrow(() -> BusinessException.notFound("Refund not found"));
        return paymentRepository.findByBookingIdForUpdate(bookingId)
                .orElseThrow(() -> BusinessException.notFound("Payment not found for booking"));
    }

    private boolean matchesReconciledRefundAmount(Map<String, Object> response, Refund refund, Payment payment) {
        long bookingRefundCount = refundRepository.countByBookingId(payment.getBookingId());
        boolean multiRefundBooking = bookingRefundCount > 1;
        Object rawAmount = response.get("vnp_Amount");
        if (rawAmount == null || String.valueOf(rawAmount).isBlank()) {
            // Single-refund legacy querydr mocks may omit vnp_Amount, but multi-partial-refund bookings
            // must explicitly prove the reconciled amount to avoid completing refund #2 from refund #1's status.
            return !multiRefundBooking;
        }
        try {
            long queryAmountMinor = Long.parseLong(String.valueOf(rawAmount).trim());
            long expectedRefundMinor = Math.multiplyExact(refund.getRefundAmount().longValue(), 100L);
            if (multiRefundBooking) {
                return queryAmountMinor == expectedRefundMinor;
            }
            long expectedPaymentMinor = Math.multiplyExact(payment.getAmount(), 100L);
            return queryAmountMinor == expectedRefundMinor || queryAmountMinor == expectedPaymentMinor;
        } catch (NumberFormatException | ArithmeticException ex) {
            return false;
        }
    }

    /**
     * B3: money already promised back to the guest = completed refunds (payment.refundedAmount,
     * or the refund rows if they say more) + refunds still PENDING/PROCESSING at VNPAY.
     */
    private long committedRefundAmount(Payment payment) {
        long completed = Math.max(payment.getRefundedAmount(), sumRefunds(payment.getBookingId(),
                List.of(RefundStatus.COMPLETED)));
        return completed + sumRefunds(payment.getBookingId(), IN_FLIGHT_REFUND_STATUSES);
    }

    /** What may still be refunded, not counting the given refund's own reservation. */
    private long remainingRefundableExcluding(Payment payment, Refund refund) {
        long own = IN_FLIGHT_REFUND_STATUSES.contains(refund.getStatus()) ? refund.getRefundAmount().longValue() : 0L;
        return payment.getAmount() - Math.max(0L, committedRefundAmount(payment) - own);
    }

    private long sumRefunds(UUID bookingId, List<RefundStatus> statuses) {
        BigDecimal sum = refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId, statuses);
        return sum == null ? 0L : sum.longValue();
    }

    private boolean hasInFlightRefunds(UUID bookingId) {
        return sumRefunds(bookingId, IN_FLIGHT_REFUND_STATUSES) > 0L;
    }

    private void publishRefundNotification(
            String eventType,
            Payment payment,
            Refund refund,
            long amount,
            String failureReason
    ) {
        Map<String, Object> payload = refundPayload(payment, refund, amount, failureReason);
        notificationEventPublisher.publish(eventType, payment.getGuestId(), "GUEST", payload);
        if ("REFUND_FAILED".equals(eventType)) {
            notificationEventPublisher.publishToRole(eventType, "ADMIN", payload);
        }
    }

    private static Map<String, Object> refundPayload(Payment payment, Refund refund, long amount, String failureReason) {
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("refundId", refund.getRefundId().toString());
        payload.put("bookingId", payment.getBookingId().toString());
        payload.put("paymentId", payment.getId().toString());
        payload.put("amount", amount);
        payload.put("refundAmount", amount);
        payload.put("currency", payment.getCurrency());
        payload.put("status", refund.getStatus().name());
        if (failureReason != null && !failureReason.isBlank()) {
            payload.put("failureReason", failureReason);
        }
        return payload;
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transactionTemplate == null ? work.get() : transactionTemplate.execute(status -> work.get());
    }

    /** Joining a caller's transaction would hold locks during the VNPAY call and undo step 1 on rollback. */
    private static void requireNoActiveTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("VNPAY refunds must not be sent inside a database transaction");
        }
    }

    private static void requireVnpay(Payment payment) {
        if (!"VNPAY".equalsIgnoreCase(payment.getProvider())) {
            throw BusinessException.unprocessable("Refund provider is no longer supported");
        }
    }

    private static BusinessException refundAlreadyExists() {
        // The wording is part of the contract with booking-service's RefundOutboxService.
        return BusinessException.conflict("Refund already exists for business cause");
    }

    private static String newRequestId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static LocalDateTime nowBusiness() {
        return LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE);
    }

    private static String text(Map<String, Object> response, String key) {
        Object value = response == null ? null : response.get(key);
        String text = value == null ? "" : String.valueOf(value).trim();
        return "null".equalsIgnoreCase(text) ? "" : text;
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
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
