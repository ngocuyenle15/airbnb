package com.paymentservice.service;

import com.paymentservice.dto.response.AdminPaymentOverviewResponse;
import com.paymentservice.dto.response.AdminRefundRecordResponse;
import com.paymentservice.dto.response.AdminTransactionRecordResponse;
import com.paymentservice.dto.response.AdminHostPayableResponse;
import com.paymentservice.dto.response.HostPayoutAccountResponse;
import com.paymentservice.dto.request.MarkPayoutSettledRequest;
import com.paymentservice.dto.request.ResolvePayoutAdjustmentRequest;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.event.PayoutCompletedEvent;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.UserClient;
import com.paymentservice.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@Slf4j
public class PaymentAdminService {
    private static final List<PayoutStatus> PENDING_PAYOUT_STATUSES = List.of(
            PayoutStatus.PENDING_CHECKIN,
            PayoutStatus.SCHEDULED,
            PayoutStatus.PROCESSING,
            PayoutStatus.RETRY,
            PayoutStatus.READY_FOR_SETTLEMENT,
            PayoutStatus.ON_HOLD
    );

    private static final Set<PaymentStatus> CAPTURED_PAYMENT_STATUSES = Set.of(
            PaymentStatus.PAID,
            PaymentStatus.REFUND_PENDING,
            PaymentStatus.PARTIALLY_REFUNDED,
            PaymentStatus.REFUNDED,
            PaymentStatus.REFUND_FAILED
    );

    private final PaymentRepository paymentRepository;
    private final TransactionRepository transactionRepository;
    private final RefundRepository refundRepository;
    private final PayoutRepository payoutRepository;
    private final UserClient userClient;
    private final ServiceTokenProvider serviceTokenProvider;
    private final PaymentEventPublisher eventPublisher;
    private final NotificationEventPublisher notificationEventPublisher;

    public PaymentAdminService(
            PaymentRepository paymentRepository,
            TransactionRepository transactionRepository,
            RefundRepository refundRepository,
            PayoutRepository payoutRepository,
            UserClient userClient,
            ServiceTokenProvider serviceTokenProvider
    ) {
        this(paymentRepository, transactionRepository, refundRepository, payoutRepository,
                userClient, serviceTokenProvider, null, null);
    }

    @Autowired
    public PaymentAdminService(
            PaymentRepository paymentRepository,
            TransactionRepository transactionRepository,
            RefundRepository refundRepository,
            PayoutRepository payoutRepository,
            UserClient userClient,
            ServiceTokenProvider serviceTokenProvider,
            PaymentEventPublisher eventPublisher,
            NotificationEventPublisher notificationEventPublisher
    ) {
        this.paymentRepository = paymentRepository;
        this.transactionRepository = transactionRepository;
        this.refundRepository = refundRepository;
        this.payoutRepository = payoutRepository;
        this.userClient = userClient;
        this.serviceTokenProvider = serviceTokenProvider;
        this.eventPublisher = eventPublisher;
        this.notificationEventPublisher = notificationEventPublisher;
    }

    @Transactional(readOnly = true)
    public List<AdminHostPayableResponse> getHostPayables(PayoutStatus status) {
        List<Payout> payouts = status == null ? payoutRepository.findAll() : payoutRepository.findByStatus(status);
        return payouts.stream()
                .sorted(Comparator.comparing(Payout::getScheduledAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::toHostPayableResponse)
                .toList();
    }

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public AdminHostPayableResponse markSettled(UUID payoutId, UUID adminId, MarkPayoutSettledRequest request) {
        Payout payout = payoutRepository.findById(payoutId)
                .orElseThrow(() -> BusinessException.notFound("Host payable not found"));
        if (payout.getStatus() == PayoutStatus.SETTLED_EXTERNALLY) return toHostPayableResponse(payout);
        if (payout.getStatus() != PayoutStatus.READY_FOR_SETTLEMENT) {
            throw BusinessException.conflict("Host payable is not ready for settlement");
        }
        String bankReference = request.bankTransactionReference().trim();
        if (payoutRepository.existsByBankTransactionReference(bankReference)) {
            throw BusinessException.conflict("Bank transaction reference is already in use");
        }
        LocalDateTime settledAt = request.settledAt() == null ? LocalDateTime.now() : request.settledAt();
        payout.setStatus(PayoutStatus.SETTLED_EXTERNALLY);
        payout.setSettledBy(adminId);
        payout.setProcessedAt(settledAt);
        payout.setBankTransactionReference(bankReference);
        payout.setSettlementNote(request.note());
        Payout saved = payoutRepository.save(payout);

        transactionRepository.save(Transaction.builder()
                .bookingId(saved.getBookingId())
                .payerId(adminId)
                .payeeId(saved.getHostId())
                .transactionType("PAYOUT")
                .amount(saved.getHostEarnings())
                .currency(normalizeCurrency(saved.getCurrency()))
                .status("COMPLETED")
                .gatewayTransactionId(bankReference)
                .description("Host payout settled for booking " + saved.getBookingId())
                .initiatedAt(settledAt)
                .completedAt(settledAt)
                .createdAt(settledAt)
                .build());

        if (eventPublisher != null) {
            eventPublisher.payoutCompleted(saved.getBookingId().toString(), new PayoutCompletedEvent(
                    saved.getPayoutId(),
                    saved.getBookingId(),
                    saved.getHostId(),
                    bankReference,
                    saved.getHostEarnings() == null ? 0L : saved.getHostEarnings().longValue(),
                    normalizeCurrency(saved.getCurrency()),
                    settledAt
            ));
        }
        if (notificationEventPublisher != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("payoutId", saved.getPayoutId().toString());
            payload.put("bookingId", saved.getBookingId().toString());
            payload.put("amount", saved.getHostEarnings() == null ? 0L : saved.getHostEarnings().longValue());
            payload.put("currency", normalizeCurrency(saved.getCurrency()));
            payload.put("bankTransactionReference", bankReference);
            notificationEventPublisher.publish("PAYOUT_COMPLETED", saved.getHostId(), "HOST", payload);
        }
        return toHostPayableResponse(saved);
    }

    @Transactional
    public AdminHostPayableResponse resolveAdjustment(UUID payoutId, UUID adminId, ResolvePayoutAdjustmentRequest request) {
        Payout payout = payoutRepository.findById(payoutId)
                .orElseThrow(() -> BusinessException.notFound("Host payable not found"));
        if (payout.getStatus() != PayoutStatus.ADJUSTMENT_REQUIRED) {
            throw BusinessException.conflict("Only ADJUSTMENT_REQUIRED payables can be resolved");
        }
        String existingNote = payout.getSettlementNote();
        String resolution = "Adjustment resolved by admin " + adminId + " at " + LocalDateTime.now() + ": " + request.note().trim();
        payout.setSettlementNote(existingNote == null || existingNote.isBlank()
                ? resolution : existingNote + "\n" + resolution);
        payout.setStatus(PayoutStatus.SETTLED_EXTERNALLY);
        payout.setFailureReason(null);
        return toHostPayableResponse(payoutRepository.save(payout));
    }

    private AdminHostPayableResponse toHostPayableResponse(Payout payout) {
        HostPayoutAccountResponse account = resolvePayoutAccount(payout);
        return AdminHostPayableResponse.builder()
                .id(payout.getPayoutId()).bookingId(payout.getBookingId()).paymentId(payout.getPaymentId())
                .hostId(payout.getHostId()).payoutAccountId(payout.getPayoutAccountId())
                .status(payout.getStatus().name()).hostAmount(payout.getHostEarnings())
                .platformFee(payout.getPlatformFee()).currency(payout.getCurrency())
                .eligibleAt(payout.getScheduledAt()).settledAt(payout.getProcessedAt())
                .bankTransactionReference(payout.getBankTransactionReference())
                .bankCode(account == null ? null : account.getBankCode())
                .bankName(account == null ? null : account.getBankName())
                .accountNumber(account == null ? null : account.getAccountNumber())
                .accountNumberMasked(account == null ? null : account.getAccountNumberMasked())
                .accountHolderName(account == null ? null : account.getAccountHolderName())
                .build();
    }

    private HostPayoutAccountResponse resolvePayoutAccount(Payout payout) {
        try {
            var response = payout.getPayoutAccountId() == null
                    ? userClient.getDefaultPayoutAccount(serviceTokenProvider.bearerToken(), payout.getHostId())
                    : userClient.getPayoutAccount(serviceTokenProvider.bearerToken(), payout.getPayoutAccountId());
            return response == null ? null : response.getData();
        } catch (Exception ex) {
            log.warn("Could not resolve host payout account for payoutId={} hostId={} payoutAccountId={}",
                    payout.getPayoutId(), payout.getHostId(), payout.getPayoutAccountId(), ex);
            return null;
        }
    }

    @Transactional(readOnly = true)
    public AdminPaymentOverviewResponse getOverview() {
        List<Payment> payments = paymentRepository.findAll();
        List<Transaction> transactions = transactionRepository.findAll();
        List<Refund> refunds = refundRepository.findAll();
        List<Payout> payouts = payoutRepository.findAll();

        String currency = resolveCurrency(payments, transactions, refunds, payouts);

        return AdminPaymentOverviewResponse.builder()
                .summary(buildSummary(payments, refunds, payouts, currency))
                .paymentFlow(buildPaymentFlow(payments, refunds, payouts))
                .transactionStatus(buildTransactionStatus(transactions))
                .payoutAging(buildPayoutAging(payouts))
                .queue(buildQueue(transactions, refunds, payouts))
                .build();
    }

    @Transactional(readOnly = true)
    public List<AdminRefundRecordResponse> getRefunds() {
        Map<UUID, Payment> paymentsByBookingId = new HashMap<>();
        for (Payment payment : paymentRepository.findAll()) {
            if (payment.getBookingId() != null) {
                paymentsByBookingId.put(payment.getBookingId(), payment);
            }
        }
        return refundRepository.findAll().stream()
                .sorted(Comparator.comparing(
                        Refund::getInitiatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                ))
                .map(refund -> {
                    Transaction original = refund.getOriginalTransaction();
                    Payment payment = original == null ? null : paymentsByBookingId.get(original.getBookingId());
                    return AdminRefundRecordResponse.builder()
                            .refundId(refund.getRefundId())
                            .bookingId(original == null ? null : original.getBookingId())
                            .paymentId(payment != null ? payment.getId()
                                    : (original == null ? null : original.getTransactionId()))
                            .guestId(original == null ? null : original.getPayerId())
                            .amount(refund.getRefundAmount())
                            .currency(normalizeCurrency(original == null ? null : original.getCurrency()))
                            .status(refund.getStatus().name())
                            .businessCause(refund.getBusinessCause().name())
                            .paymentStatus(payment != null ? payment.getStatus().name()
                                    : (original == null ? null : original.getStatus()))
                            .providerRefundId(refund.getGatewayRefundId())
                            .createdAt(refund.getInitiatedAt())
                            .updatedAt(refund.getCompletedAt())
                            .build();
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AdminTransactionRecordResponse> getTransactions() {
        List<AdminTransactionRecordResponse> paymentRecords = paymentRepository.findAll().stream()
                .map(payment -> AdminTransactionRecordResponse.builder()
                        .id(payment.getId())
                        .type("PAYMENT")
                        .bookingId(payment.getBookingId())
                        .customerId(payment.getGuestId())
                        .counterpartyId(payment.getHostId())
                        .status(payment.getStatus().name())
                        .amount(toMajorAmount(payment.getAmount()))
                        .currency(normalizeCurrency(payment.getCurrency()))
                        .paymentMethod(payment.getProvider() == null ? "UNKNOWN" : payment.getProvider())
                        .description("Booking #" + payment.getBookingId())
                        .providerId(payment.getProviderTransactionId() != null
                                ? payment.getProviderTransactionId() : payment.getMerchantTransactionRef())
                        .createdAt(firstPresent(payment.getSucceededAt(), payment.getUpdatedAt(), payment.getCreatedAt()))
                        .build())
                .toList();

        List<AdminTransactionRecordResponse> payoutRecords = payoutRepository.findAll().stream()
                .map(payout -> AdminTransactionRecordResponse.builder()
                        .id(payout.getPayoutId())
                        .type("PAYOUT")
                        .bookingId(payout.getBookingId())
                        .customerId(payout.getHostId())
                        .counterpartyId(null)
                        .status(payout.getStatus().name())
                        .amount(payout.getHostEarnings())
                        .currency(normalizeCurrency(payout.getCurrency()))
                        .paymentMethod(payout.getPayoutMethod())
                        .description("Payout for booking #" + payout.getBookingId())
                        .providerId(payout.getBankTransactionReference())
                        .createdAt(firstPresent(payout.getProcessedAt(), payout.getScheduledAt(), payout.getCreatedAt()))
                        .build())
                .toList();

        List<AdminTransactionRecordResponse> refundRecords = refundRepository.findAll().stream()
                .map(refund -> {
                    Transaction original = refund.getOriginalTransaction();
                    return AdminTransactionRecordResponse.builder()
                            .id(refund.getRefundId())
                            .type("REFUND")
                            .bookingId(original == null ? null : original.getBookingId())
                            .customerId(original == null ? null : original.getPayerId())
                            .counterpartyId(original == null ? null : original.getPayeeId())
                            .status(refund.getStatus().name())
                            .amount(refund.getRefundAmount())
                            .currency(normalizeCurrency(original == null ? null : original.getCurrency()))
                            .paymentMethod("REFUND")
                            .description(original == null
                                    ? "Refund #" + refund.getRefundId()
                                    : "Refund for booking #" + original.getBookingId())
                            .providerId(refund.getGatewayRefundId())
                            .createdAt(firstPresent(refund.getCompletedAt(), refund.getInitiatedAt()))
                            .build();
                })
                .toList();

        return java.util.stream.Stream.of(paymentRecords, payoutRecords, refundRecords)
                .flatMap(List::stream)
                .sorted(Comparator.comparing(
                        AdminTransactionRecordResponse::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                ))
                .limit(100)
                .toList();
    }

    private AdminPaymentOverviewResponse.Summary buildSummary(
            List<Payment> payments,
            List<Refund> refunds,
            List<Payout> payouts,
            String currency
    ) {
        List<Payment> capturedPayments = payments.stream()
                .filter(this::isCapturedPayment)
                .toList();
        List<Refund> activeRefunds = refunds.stream()
                .filter(refund -> refund.getStatus() != RefundStatus.FAILED)
                .toList();
        List<Payout> pendingPayouts = payouts.stream()
                .filter(payout -> PENDING_PAYOUT_STATUSES.contains(payout.getStatus()))
                .toList();

        return AdminPaymentOverviewResponse.Summary.builder()
                .paymentCount(capturedPayments.size())
                .capturedAmount(capturedPayments.stream()
                        .map(payment -> toMajorAmount(payment.getAmount()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .refundCount(activeRefunds.size())
                .refundedAmount(activeRefunds.stream()
                        .map(Refund::getRefundAmount)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .pendingPayoutCount(pendingPayouts.size())
                .pendingPayoutAmount(pendingPayouts.stream()
                        .map(Payout::getHostEarnings)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .currency(currency)
                .build();
    }

    private List<AdminPaymentOverviewResponse.PaymentFlowPoint> buildPaymentFlow(
            List<Payment> payments,
            List<Refund> refunds,
            List<Payout> payouts
    ) {
        LocalDate today = LocalDate.now();
        Map<LocalDate, FlowAccumulator> byDate = new LinkedHashMap<>();
        for (int offset = 6; offset >= 0; offset--) {
            byDate.put(today.minusDays(offset), new FlowAccumulator());
        }

        payments.stream()
                .filter(this::isCapturedPayment)
                .forEach(payment -> {
                    LocalDate date = toDate(payment.getSucceededAt(), payment.getCreatedAt());
                    FlowAccumulator bucket = byDate.get(date);
                    if (bucket != null) {
                        bucket.captured = bucket.captured.add(toMajorAmount(payment.getAmount()));
                    }
                });

        refunds.stream()
                .filter(refund -> refund.getStatus() != RefundStatus.FAILED)
                .forEach(refund -> {
                    LocalDate date = toDate(refund.getCompletedAt(), refund.getInitiatedAt());
                    FlowAccumulator bucket = byDate.get(date);
                    if (bucket != null && refund.getRefundAmount() != null) {
                        bucket.refunded = bucket.refunded.add(refund.getRefundAmount());
                    }
                });

        payouts.stream()
                .filter(payout -> payout.getStatus() == PayoutStatus.COMPLETED
                        || payout.getStatus() == PayoutStatus.SETTLED_EXTERNALLY)
                .forEach(payout -> {
                    LocalDate date = toDate(payout.getProcessedAt(), payout.getCreatedAt());
                    FlowAccumulator bucket = byDate.get(date);
                    if (bucket != null && payout.getHostEarnings() != null) {
                        bucket.payout = bucket.payout.add(payout.getHostEarnings());
                    }
                });

        return byDate.entrySet().stream()
                .map(entry -> AdminPaymentOverviewResponse.PaymentFlowPoint.builder()
                        .date(entry.getKey())
                        .captured(entry.getValue().captured)
                        .refunded(entry.getValue().refunded)
                        .payout(entry.getValue().payout)
                        .build())
                .toList();
    }

    private List<AdminPaymentOverviewResponse.StatusCount> buildTransactionStatus(List<Transaction> transactions) {
        return transactions.stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        Transaction::getStatus,
                        LinkedHashMap::new,
                        java.util.stream.Collectors.counting()
                ))
                .entrySet()
                .stream()
                .map(entry -> AdminPaymentOverviewResponse.StatusCount.builder()
                        .status(entry.getKey())
                        .count(entry.getValue())
                        .build())
                .toList();
    }

    private List<AdminPaymentOverviewResponse.PayoutAgingBucket> buildPayoutAging(List<Payout> payouts) {
        LocalDate today = LocalDate.now();
        Map<String, BigDecimal> buckets = new LinkedHashMap<>();
        buckets.put("0-1d", BigDecimal.ZERO);
        buckets.put("2-3d", BigDecimal.ZERO);
        buckets.put("4-7d", BigDecimal.ZERO);
        buckets.put("7d+", BigDecimal.ZERO);

        payouts.stream()
                .filter(payout -> PENDING_PAYOUT_STATUSES.contains(payout.getStatus()))
                .forEach(payout -> {
                    long age = ChronoUnit.DAYS.between(payout.getCreatedAt().toLocalDate(), today);
                    String bucket = age <= 1 ? "0-1d" : age <= 3 ? "2-3d" : age <= 7 ? "4-7d" : "7d+";
                    BigDecimal amount = payout.getHostEarnings() == null ? BigDecimal.ZERO : payout.getHostEarnings();
                    buckets.put(bucket, buckets.get(bucket).add(amount));
                });

        return buckets.entrySet().stream()
                .map(entry -> AdminPaymentOverviewResponse.PayoutAgingBucket.builder()
                        .bucket(entry.getKey())
                        .amount(entry.getValue())
                        .build())
                .toList();
    }

    private List<AdminPaymentOverviewResponse.PaymentQueueItem> buildQueue(
            List<Transaction> transactions,
            List<Refund> refunds,
            List<Payout> payouts
    ) {
        List<AdminPaymentOverviewResponse.PaymentQueueItem> transactionItems = transactions.stream()
                .filter(transaction -> !"COMPLETED".equalsIgnoreCase(transaction.getStatus()))
                .map(transaction -> AdminPaymentOverviewResponse.PaymentQueueItem.builder()
                        .id(transaction.getTransactionId())
                        .type(transaction.getTransactionType())
                        .bookingId(transaction.getBookingId())
                        .status(transaction.getStatus())
                        .amount(transaction.getAmount())
                        .currency(transaction.getCurrency())
                        .owner("payment-service")
                        .createdAt(transaction.getInitiatedAt())
                        .build())
                .toList();

        List<AdminPaymentOverviewResponse.PaymentQueueItem> refundItems = refunds.stream()
                .filter(refund -> refund.getStatus() == RefundStatus.PENDING || refund.getStatus() == RefundStatus.PROCESSING)
                .map(refund -> AdminPaymentOverviewResponse.PaymentQueueItem.builder()
                        .id(refund.getRefundId())
                        .type("REFUND")
                        .bookingId(refund.getOriginalTransaction().getBookingId())
                        .status(refund.getStatus().name())
                        .amount(refund.getRefundAmount())
                        .currency(refund.getOriginalTransaction().getCurrency())
                        .owner("payment-service")
                        .createdAt(refund.getInitiatedAt())
                        .build())
                .toList();

        List<AdminPaymentOverviewResponse.PaymentQueueItem> payoutItems = payouts.stream()
                .filter(payout -> PENDING_PAYOUT_STATUSES.contains(payout.getStatus()))
                .map(payout -> AdminPaymentOverviewResponse.PaymentQueueItem.builder()
                        .id(payout.getPayoutId())
                        .type("PAYOUT")
                        .bookingId(payout.getBookingId())
                        .status(payout.getStatus().name())
                        .amount(payout.getHostEarnings())
                        .currency(payout.getCurrency())
                        .owner("payment-service")
                        .createdAt(payout.getCreatedAt())
                        .build())
                .toList();

        return java.util.stream.Stream.of(transactionItems, refundItems, payoutItems)
                .flatMap(List::stream)
                .sorted(Comparator.comparing(
                        AdminPaymentOverviewResponse.PaymentQueueItem::getCreatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                ))
                .limit(25)
                .toList();
    }

    private String resolveCurrency(
            List<Payment> payments,
            List<Transaction> transactions,
            List<Refund> refunds,
            List<Payout> payouts
    ) {
        return payments.stream().map(Payment::getCurrency).filter(Objects::nonNull).findFirst()
                .or(() -> transactions.stream().map(Transaction::getCurrency).filter(Objects::nonNull).findFirst())
                .or(() -> refunds.stream()
                        .map(Refund::getOriginalTransaction)
                        .filter(Objects::nonNull)
                        .map(Transaction::getCurrency)
                        .filter(Objects::nonNull)
                        .findFirst())
                .or(() -> payouts.stream().map(Payout::getCurrency).filter(Objects::nonNull).findFirst())
                .orElse("VND")
                .toUpperCase();
    }

    private boolean isCapturedPayment(Payment payment) {
        return payment.getSucceededAt() != null
                || (payment.getStatus() != null && CAPTURED_PAYMENT_STATUSES.contains(payment.getStatus()));
    }

    private LocalDate toDate(LocalDateTime preferred, LocalDateTime fallback) {
        LocalDateTime value = preferred != null ? preferred : fallback;
        return value == null ? null : value.toLocalDate();
    }

    private BigDecimal toMajorAmount(Long amount) {
        return amount == null ? BigDecimal.ZERO : BigDecimal.valueOf(amount);
    }

    private LocalDateTime firstPresent(LocalDateTime... values) {
        for (LocalDateTime value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String normalizeCurrency(String currency) {
        return currency == null || currency.isBlank() ? "VND" : currency.toUpperCase();
    }

    private static class FlowAccumulator {
        private BigDecimal captured = BigDecimal.ZERO;
        private BigDecimal refunded = BigDecimal.ZERO;
        private BigDecimal payout = BigDecimal.ZERO;
    }
}
