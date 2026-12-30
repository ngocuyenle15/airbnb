package com.paymentservice.service;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.AdminTransactionPageResponse;
import com.paymentservice.dto.response.BookingRefundSummaryResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.exception.VnpayRequestNotSentException;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PAY-01..PAY-05 on a real database: reserve (commit) - call VNPAY without a transaction - apply. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:refunddispatch;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;LOCK_TIMEOUT=20000",
        "payout.scheduler-delay-ms=86400000"})
@ActiveProfiles("test")
class RefundDispatchTest {
    private static final Map<String, Object> COMPLETED =
            Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "VNP1");
    private static final Map<String, Object> ACCEPTED =
            Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "05", "vnp_TransactionNo", "VNP1");
    private static final Map<String, Object> ONLY_PAYMENT_KNOWN =
            Map.of("vnp_ResponseCode", "00", "vnp_TransactionType", "01", "vnp_TransactionStatus", "00");

    @Autowired RefundService refundService;
    @Autowired PaymentReconciliationService reconciliationService;
    @Autowired PaymentAdminService adminService;
    @Autowired PaymentRepository paymentRepository;
    @Autowired PayoutRepository payoutRepository;
    @Autowired RefundRepository refundRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired TransactionTemplate transactionTemplate;
    @Autowired Environment environment;
    @MockitoBean VnpayService vnpayService;
    @MockitoBean PaymentEventPublisher paymentEventPublisher;
    @MockitoBean NotificationEventPublisher notificationEventPublisher;

    UUID bookingId;
    Payment payment;
    Transaction paymentTx;
    UUID payoutId;

    @BeforeEach
    void setUp() {
        bookingId = UUID.randomUUID();
        payment = paymentRepository.save(Payment.builder().bookingId(bookingId).guestId(UUID.randomUUID())
                .hostId(UUID.randomUUID()).provider("VNPAY").merchantTransactionRef(UUID.randomUUID().toString())
                .amount(1_150_000L).platformFeeAmount(150_000L).hostAmount(1_000_000L).currency("VND")
                .status(PaymentStatus.PAID).providerCreatedAt(LocalDateTime.now()).build());
        paymentTx = transactionRepository.save(Transaction.builder().bookingId(bookingId).payerId(payment.getGuestId())
                .payeeId(payment.getHostId()).transactionType("PAYMENT").amount(BigDecimal.valueOf(1_150_000))
                .currency("VND").status("COMPLETED").build());
        payoutId = payoutRepository.save(Payout.builder().hostId(payment.getHostId()).bookingId(bookingId)
                .paymentId(payment.getId()).platformFee(BigDecimal.valueOf(150_000))
                .hostEarnings(BigDecimal.valueOf(1_000_000)).currency("VND").payoutMethod("MANUAL_BANK_TRANSFER")
                .status(PayoutStatus.READY_FOR_SETTLEMENT).scheduledAt(LocalDateTime.now().plusDays(9)).build()).getPayoutId();
        vnpayAnswers(ACCEPTED);
    }

    private void vnpayAnswers(Map<String, Object> response) {
        org.mockito.Mockito.doReturn(response).when(vnpayService).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString());
    }

    private void vnpayThrows(RuntimeException exception) {
        org.mockito.Mockito.doThrow(exception).when(vnpayService).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString());
    }

    private void verifyVnpayCalls(int count) {
        verify(vnpayService, times(count)).requestRefund(anyString(), anyString(),
                eq(payment.getMerchantTransactionRef()), anyLong(), any(), any(), anyString(), anyString(), anyString());
    }

    private static BookingRefundRequest request(long amount, Long feePart) {
        BookingRefundRequest request = new BookingRefundRequest();
        request.setRefundAmount(BigDecimal.valueOf(amount));
        request.setPlatformFeeRefundAmount(feePart == null ? null : BigDecimal.valueOf(feePart));
        request.setRefundReason("cancel");
        request.setBusinessCause("CANCELLATION_QUOTE");
        request.setBusinessCauseId(UUID.randomUUID());
        return request;
    }

    private Refund storedRefund(BookingRefundRequest request) {
        return refundRepository.findByBusinessCauseAndBusinessCauseId(
                RefundBusinessCause.valueOf(request.getBusinessCause()), request.getBusinessCauseId()).orElseThrow();
    }

    private Refund refund(UUID id) {
        return refundRepository.findById(id).orElseThrow();
    }

    private Payment payment() {
        return paymentRepository.findById(payment.getId()).orElseThrow();
    }

    private Payout payout() {
        return payoutRepository.findById(payoutId).orElseThrow();
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class).hasMessageContaining(message)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus().value()).isEqualTo(409));
    }

    private static int runConcurrently(Callable<?> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return call.call();
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<?> result : results) {
            try {
                result.get(30, TimeUnit.SECONDS);
                succeeded++;
            } catch (ExecutionException expected) {
                // the loser is rejected
            }
        }
        pool.shutdown();
        return succeeded;
    }

    private UUID failedRefund(long amount) {
        vnpayAnswers(Map.of("vnp_ResponseCode", "02"));
        BookingRefundRequest request = request(amount, 0L);
        refundService.processBookingRefund(bookingId, request);
        Refund failed = storedRefund(request);
        assertThat(failed.getStatus()).isEqualTo(RefundStatus.FAILED);
        return failed.getRefundId();
    }

    // ---------- PAY-02 ----------

    @Test
    void refundIsCommittedAsProcessingBeforeVnpayIsCalledOutsideAnyTransaction() {
        BookingRefundRequest request = request(300_000, 0L);
        AtomicReference<RefundStatus> seenByOthers = new AtomicReference<>();
        AtomicReference<Boolean> inTransaction = new AtomicReference<>();
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            // Another connection reads the committed row and can take the payment lock.
            seenByOthers.set(Executors.newSingleThreadExecutor().submit(() -> transactionTemplate.execute(status -> {
                paymentRepository.findByBookingIdForUpdate(bookingId);
                return storedRefund(request).getStatus();
            })).get(5, TimeUnit.SECONDS));
            assertThat(payout().getStatus()).isEqualTo(PayoutStatus.ON_HOLD);
            return COMPLETED;
        });

        refundService.processBookingRefund(bookingId, request);

        assertThat(inTransaction.get()).isFalse();
        assertThat(seenByOthers.get()).isEqualTo(RefundStatus.PROCESSING);
        assertThat(storedRefund(request).getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(payment().getRefundedAmount()).isEqualTo(300_000L);
        // Step 3 may only see fresh rows when the web request does not share one persistence context.
        assertThat(environment.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
    }

    @Test
    void resultIsIgnoredWhenTheRefundWasResolvedWhileVnpayWasAnswering() {
        BookingRefundRequest request = request(300_000, 0L);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            refundService.markRefundCompletedManually(storedRefund(request).getRefundId(), UUID.randomUUID(), "BANK-1", null);
            return COMPLETED;
        });

        refundService.processBookingRefund(bookingId, request);

        assertThat(payment().getRefundedAmount()).isEqualTo(300_000L);
        assertThat(storedRefund(request).getGatewayRefundId()).isEqualTo("BANK-1");
    }

    @Test
    void refundsRefuseToRunInsideACallersTransaction() {
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(
                status -> refundService.processBookingRefund(bookingId, request(1_000, 0L))))
                .isInstanceOf(IllegalStateException.class);
        verifyVnpayCalls(0);
    }

    // ---------- PAY-01 ----------

    @Test
    void concurrentAdminRetriesSendOneRefund() throws Exception {
        UUID refundId = failedRefund(300_000);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Thread.sleep(500);
            return COMPLETED;
        });

        int succeeded = runConcurrently(() -> refundService.retryFailedRefund(refundId));

        assertThat(succeeded).isEqualTo(1);
        verifyVnpayCalls(2); // the rejected attempt + one retry
        assertThat(payment().getRefundedAmount()).isEqualTo(300_000L);
    }

    @Test
    void concurrentManualCompletionsAreCountedOnce() throws Exception {
        UUID refundId = failedRefund(300_000);

        runConcurrently(() -> refundService.markRefundCompletedManually(refundId, UUID.randomUUID(), "BANK", null));

        assertThat(payment().getRefundedAmount()).isEqualTo(300_000L);
        assertThat(payout().getHostEarnings()).isEqualByComparingTo("700000");
    }

    // ---------- PAY-03 ----------

    @Test
    void ambiguousOutcomesStayProcessingAndAreNeverSentAgain() {
        for (RuntimeException ambiguous : List.of(
                BusinessException.downstream("VNPAY refund response missing signature"),
                new ResourceAccessException("Read timed out"),
                new IllegalStateException("unreadable body"))) {
            vnpayThrows(ambiguous);
            BookingRefundRequest request = request(100_000, 0L);

            refundService.processBookingRefund(bookingId, request);

            assertThat(storedRefund(request).getStatus()).isEqualTo(RefundStatus.PROCESSING);
            assertConflict(() -> refundService.processBookingRefund(bookingId, request), "already exists");
            assertConflict(() -> refundService.retryFailedRefund(storedRefund(request).getRefundId()), "cannot be retried yet");
        }
        verifyVnpayCalls(3);
        for (String code : List.of("94", "99")) {
            vnpayAnswers(Map.of("vnp_ResponseCode", code));
            BookingRefundRequest request = request(100_000, 0L);
            refundService.processBookingRefund(bookingId, request);
            assertThat(storedRefund(request).getStatus()).as(code).isEqualTo(RefundStatus.PROCESSING);
        }
    }

    @Test
    void certainlyUnsentRefundFailsHoldsThePayoutAndCanBeResentByBookingService() {
        vnpayThrows(new VnpayRequestNotSentException("VNPAY is unreachable", null));
        BookingRefundRequest request = request(300_000, 0L);

        assertThat(refundService.processBookingRefund(bookingId, request).getStatus()).isEqualTo("FAILED");
        assertThat(payment().getStatus()).isEqualTo(PaymentStatus.REFUND_FAILED);
        assertThat(payout().getStatus()).as("PAY-08: guest is still owed").isEqualTo(PayoutStatus.ON_HOLD);

        vnpayAnswers(COMPLETED);
        assertThat(refundService.processBookingRefund(bookingId, request).getStatus()).isEqualTo("COMPLETED");
        assertThat(payout().getStatus()).isEqualTo(PayoutStatus.PENDING_CHECKIN);
    }

    // ---------- PAY-04 ----------

    @Test
    void refundUnknownToVnpayAlertsAdminOnceAndBecomesRetryable() {
        BookingRefundRequest request = request(300_000, 0L);
        refundService.processBookingRefund(bookingId, request);
        UUID refundId = storedRefund(request).getRefundId();

        refundService.applyReconciledVnpayRefund(refundId, bookingId, ONLY_PAYMENT_KNOWN);
        assertThat(refund(refundId).getStuckAlertedAt()).as("too early").isNull();

        Refund old = refund(refundId);
        old.setDispatchedAt(LocalDateTime.now().minusHours(3));
        refundRepository.save(old);
        refundService.applyReconciledVnpayRefund(refundId, bookingId, Map.of("vnp_ResponseCode", "99"));
        assertThat(refund(refundId).getStuckAlertedAt()).as("a failed query proves nothing").isNull();

        refundService.applyReconciledVnpayRefund(refundId, bookingId, ONLY_PAYMENT_KNOWN);
        refundService.applyReconciledVnpayRefund(refundId, bookingId, ONLY_PAYMENT_KNOWN);

        verify(notificationEventPublisher, times(1)).publishAdminAlert(eq("REFUND_FAILED"), anyString(), anyString(), any());
        assertThat(refund(refundId).getStatus()).isEqualTo(RefundStatus.PROCESSING);
        verifyVnpayCalls(1);

        vnpayAnswers(COMPLETED);
        assertThat(refundService.retryFailedRefund(refundId).getStatus()).isEqualTo("COMPLETED");
        assertThat(payment().getRefundedAmount()).isEqualTo(300_000L);
    }

    @Test
    void refundVnpayIsStillProcessingIsNotReportedAsStuck() {
        BookingRefundRequest request = request(300_000, 0L);
        refundService.processBookingRefund(bookingId, request);
        Refund old = storedRefund(request);
        old.setDispatchedAt(LocalDateTime.now().minusHours(3));
        refundRepository.save(old);

        refundService.applyReconciledVnpayRefund(old.getRefundId(), bookingId, Map.of("vnp_ResponseCode", "00",
                "vnp_TransactionType", "03", "vnp_TransactionStatus", "05", "vnp_Amount", "30000000"));

        verify(notificationEventPublisher, never()).publishAdminAlert(any(), any(), any(), any());
    }

    // ---------- automatic refunds (IPN, reconciliation) ----------

    private UUID queueAutoRefund(boolean rollback) {
        transactionTemplate.executeWithoutResult(status -> {
            refundService.refundUnconfirmableBookingPayment(
                    transactionRepository.findById(paymentTx.getTransactionId()).orElseThrow(), "hold expired");
            verifyVnpayCalls(0);
            if (rollback) {
                status.setRollbackOnly();
            }
        });
        return refundRepository.findByBusinessCauseAndBusinessCauseId(
                RefundBusinessCause.ADMIN_FORCE_CANCELLATION, payment.getId()).map(Refund::getRefundId).orElse(null);
    }

    @Test
    void automaticRefundIsSentAfterTheCallersCommit() throws Exception {
        vnpayAnswers(COMPLETED);

        UUID refundId = queueAutoRefund(false);

        verify(vnpayService, timeout(5_000)).requestRefund(anyString(), eq("02"),
                eq(payment.getMerchantTransactionRef()), eq(1_150_000L), any(), any(), anyString(), anyString(), anyString());
        for (int i = 0; i < 50 && refund(refundId).getStatus() != RefundStatus.COMPLETED; i++) {
            Thread.sleep(100);
        }
        assertThat(refund(refundId).getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(payment().getStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void automaticRefundIsNotSentWhenTheCallerRollsBack() throws Exception {
        assertThat(queueAutoRefund(true)).isNull();
        Thread.sleep(300);
        verifyVnpayCalls(0);
    }

    @Test
    void recoveryJobSendsQueuedRefundsOnceAndIgnoresLegacyPendingRows() {
        // As left behind by a process that died between the commit and the dispatch.
        Refund lost = refundRepository.save(Refund.builder().originalTransaction(paymentTx)
                .refundAmount(BigDecimal.valueOf(500_000)).refundType("PARTIAL").refundReason("r")
                .status(RefundStatus.PENDING).businessCause(RefundBusinessCause.ADMIN_FORCE_CANCELLATION)
                .businessCauseId(UUID.randomUUID()).providerRequestId("queued1").build());
        Refund legacy = refundRepository.save(Refund.builder().originalTransaction(paymentTx)
                .refundAmount(BigDecimal.valueOf(100_000)).refundType("PARTIAL").refundReason("r")
                .status(RefundStatus.PENDING).businessCause(RefundBusinessCause.CANCELLATION_QUOTE)
                .businessCauseId(UUID.randomUUID()).build());

        reconciliationService.dispatchQueuedRefunds();
        reconciliationService.dispatchQueuedRefunds();

        verifyVnpayCalls(1);
        verify(vnpayService).requestRefund(eq("queued1"), eq("03"), anyString(), eq(500_000L), any(), any(),
                anyString(), anyString(), anyString());
        assertThat(refund(lost.getRefundId()).getStatus()).isEqualTo(RefundStatus.PROCESSING);
        assertThat(refund(legacy.getRefundId()).getStatus()).isEqualTo(RefundStatus.PENDING);
    }

    // ---------- PAY-05 / C1 ----------

    private void assertLedger(long fee, long host) {
        assertThat(payout().getPlatformFee()).isEqualByComparingTo(BigDecimal.valueOf(fee));
        assertThat(payout().getHostEarnings()).isEqualByComparingTo(BigDecimal.valueOf(host));
        assertThat(payment().getRefundedAmount() + fee + host).isEqualTo(1_150_000L);
    }

    @Test
    void platformFeeFollowsTheFeePartOfEachRefund() {
        vnpayAnswers(COMPLETED);
        refundService.processBookingRefund(bookingId, request(500_000, null));
        assertLedger(150_000, 500_000);

        refundService.processBookingRefund(bookingId, request(100_000, 50_000L));
        assertLedger(100_000, 450_000);

        // More than the host part: the shortfall comes out of the platform fee.
        refundService.processBookingRefund(bookingId, request(500_000, 0L));
        assertLedger(50_000, 0);
        assertThat(payout().getStatus()).isEqualTo(PayoutStatus.CANCELLED);
    }

    // ---------- C4 ----------

    @Test
    void bookingRefundSummary() {
        assertThat(refundService.getBookingRefundSummary(bookingId).status()).isEqualTo("NONE");
        vnpayAnswers(COMPLETED);
        refundService.processBookingRefund(bookingId, request(100_000, 0L));
        assertThat(refundService.getBookingRefundSummary(bookingId).status()).isEqualTo("COMPLETED");
        vnpayAnswers(ACCEPTED);
        refundService.processBookingRefund(bookingId, request(200_000, 0L));
        assertThat(refundService.getBookingRefundSummary(bookingId).status()).isEqualTo("PENDING");
        failedRefund(50_000);

        BookingRefundSummaryResponse summary = refundService.getBookingRefundSummary(bookingId);
        assertThat(summary.status()).isEqualTo("FAILED");
        assertThat(summary.requestedAmount()).isEqualByComparingTo("350000");
        assertThat(summary.refundedAmount()).isEqualByComparingTo("100000");
    }

    // ---------- C11 ----------

    @Test
    void adminTransactionPagesAreFilteredAndCountedInSql() {
        vnpayAnswers(COMPLETED);
        refundService.processBookingRefund(bookingId, request(100_000, 0L));
        refundService.processBookingRefund(bookingId, request(200_000, 0L));
        failedRefund(50_000);
        String search = bookingId.toString().toUpperCase();

        AdminTransactionPageResponse page = adminService.getTransactionsPage("REFUND", "COMPLETED", search, 0, 1);
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.getAmount()).as("newest first").isEqualByComparingTo("200000");
            assertThat(item.getBookingId()).isEqualTo(bookingId);
        });
        assertThat(page.totalElements()).isEqualTo(2);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.totalAmount()).isEqualByComparingTo("350000");
        assertThat(page.statusCounts()).containsExactlyInAnyOrderEntriesOf(Map.of("COMPLETED", 2L, "FAILED", 1L));
        assertThat(adminService.getTransactionsPage("REFUND", null, search, 0, 1000).size()).isEqualTo(100);
        assertThat(adminService.getTransactionsPage("REFUND", null, search, 9, 20).items()).isEmpty();

        assertThat(adminService.getTransactionsPage("PAYMENT", null, payment.getMerchantTransactionRef(), 0, 20).items())
                .singleElement().satisfies(item -> assertThat(item.getId()).isEqualTo(payment.getId()));
        assertThat(adminService.getTransactionsPage("PAYOUT", null, payoutId.toString().substring(0, 20), 0, 20).items())
                .singleElement().satisfies(item -> assertThat(item.getId()).isEqualTo(payoutId));
        assertThat(adminService.getTransactionsPage("PAYMENT", null, "%", 0, 20).items()).as("wildcards are literal").isEmpty();
        assertThat(adminService.getTransactionsPage("PAYMENT", null, null, 0, 20).items()).isNotEmpty();
        assertThatThrownBy(() -> adminService.getTransactionsPage("REFUND", "PAID", null, 0, 20))
                .isInstanceOf(BusinessException.class);

        var summary = adminService.getOverview().getSummary();
        assertThat(summary.getRefundFailedCount()).isPositive();
        assertThat(summary.getRefundCompletedCount()).isGreaterThanOrEqualTo(2);
        assertThat(summary.getRefundQueueCount()).isGreaterThanOrEqualTo(summary.getRefundFailedCount());
    }
}
