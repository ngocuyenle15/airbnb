package com.paymentservice.service;

import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.client.BookingClient;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** P-SCH: schedulers must be bounded, row-locked and keep VNPAY calls out of DB transactions. */
class ReconciliationSchedulingTest {
    PaymentRepository paymentRepository = mock(PaymentRepository.class);
    RefundRepository refundRepository = mock(RefundRepository.class);
    PaymentService paymentService = mock(PaymentService.class);
    RefundService refundService = mock(RefundService.class);
    VnpayService vnpayService = mock(VnpayService.class);

    private PaymentReconciliationService reconciliation(int batchSize) {
        PaymentReconciliationService service = new PaymentReconciliationService(
                paymentRepository, refundRepository, paymentService, refundService, vnpayService);
        ReflectionTestUtils.setField(service, "batchSize", batchSize);
        return service;
    }

    private static Payment pending(UUID id) {
        return Payment.builder().id(id).bookingId(UUID.randomUUID()).provider("VNPAY")
                .merchantTransactionRef("ref-" + id).amount(100_000L).status(PaymentStatus.PAYMENT_PENDING)
                .createdAt(LocalDateTime.now()).build();
    }

    @Test
    void paymentReconciliationWalksBoundedKeysetPagesAndAppliesPerRow() {
        Payment p1 = pending(new UUID(0, 1));
        Payment p2 = pending(new UUID(0, 2));
        Payment p3 = pending(new UUID(0, 3));
        when(paymentRepository.findPageByStatusAndProvider(PaymentStatus.PAYMENT_PENDING, "VNPAY",
                PaymentReconciliationService.MIN_UUID, PageRequest.of(0, 2))).thenReturn(List.of(p1, p2));
        when(paymentRepository.findPageByStatusAndProvider(PaymentStatus.PAYMENT_PENDING, "VNPAY",
                p2.getId(), PageRequest.of(0, 2))).thenReturn(List.of(p3));
        when(vnpayService.queryTransaction(anyString(), anyString(), any(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "01"));
        when(vnpayService.queryTransaction(anyString(), eq("ref-" + p3.getId()), any(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "9"));

        reconciliation(2).reconcilePaymentIntents();

        verify(paymentRepository, never()).findAll();
        verify(vnpayService).queryTransaction(anyString(), eq("ref-" + p1.getId()), any(), anyString());
        verify(vnpayService).queryTransaction(anyString(), eq("ref-" + p2.getId()), any(), anyString());
        verify(paymentService).applyReconciledVnpayPayment(p3.getId(), "00", "00", "9");
        verify(paymentService, never()).applyReconciledVnpayPayment(eq(p1.getId()), any(), any(), any());
    }

    @Test
    void oneFailingVnpayQueryDoesNotStopTheRun() {
        Payment p1 = pending(new UUID(0, 1));
        Payment p2 = pending(new UUID(0, 2));
        when(paymentRepository.findPageByStatusAndProvider(any(), any(), any(), any())).thenReturn(List.of(p1, p2));
        when(vnpayService.queryTransaction(anyString(), eq("ref-" + p1.getId()), any(), anyString()))
                .thenThrow(new IllegalStateException("timeout"));
        when(vnpayService.queryTransaction(anyString(), eq("ref-" + p2.getId()), any(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "9"));

        reconciliation(50).reconcilePaymentIntents();

        verify(paymentService).applyReconciledVnpayPayment(p2.getId(), "00", "00", "9");
    }

    @Test
    void refundReconciliationQueriesOutsideTransactionThenAppliesPerRefund() {
        Transaction original = Transaction.builder().bookingId(UUID.randomUUID()).build();
        Refund refund = Refund.builder().refundId(new UUID(0, 5)).status(RefundStatus.PROCESSING)
                .originalTransaction(original).build();
        Payment payment = pending(UUID.randomUUID());
        Map<String, Object> vnpay = Map.of("vnp_ResponseCode", "00");
        when(refundRepository.findPageByStatus(RefundStatus.PROCESSING, PaymentReconciliationService.MIN_UUID,
                PageRequest.of(0, 50))).thenReturn(List.of(refund));
        when(paymentRepository.findByBookingId(original.getBookingId())).thenReturn(Optional.of(payment));
        when(vnpayService.queryTransaction(anyString(), eq(payment.getMerchantTransactionRef()), any(), anyString()))
                .thenReturn(vnpay);

        reconciliation(50).reconcileRefunds();

        verify(refundService).applyReconciledVnpayRefund(refund.getRefundId(), original.getBookingId(), vnpay);
        verify(refundRepository, never()).findByStatus(any());
    }

    @Test
    void reconciliationEntryPointsAreNotTransactional() {
        assertThat(PaymentReconciliationService.class.isAnnotationPresent(Transactional.class)).isFalse();
        for (String name : List.of("reconcilePaymentIntents", "reconcileRefunds")) {
            Method method = Arrays.stream(PaymentReconciliationService.class.getMethods())
                    .filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            assertThat(method.isAnnotationPresent(Transactional.class))
                    .as("%s must not hold a DB transaction across VNPAY HTTP calls", name).isFalse();
        }
    }

    // ---------- payouts ----------

    @Test
    void payoutBatchQueryIsBoundedAndSkipsLockedRows() throws Exception {
        Method method = PayoutRepository.class.getMethod("findDueForProcessing", LocalDateTime.class, Pageable.class);
        assertThat(method.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(method.getAnnotation(QueryHints.class)).as("SKIP LOCKED hint").isNotNull();
        QueryHint[] hints = method.getAnnotation(QueryHints.class).value();
        assertThat(hints).anySatisfy(hint -> {
            assertThat(hint.name()).isEqualTo("jakarta.persistence.lock.timeout");
            assertThat(hint.value()).isEqualTo("-2"); // LockOptions.SKIP_LOCKED
        });
    }

    @Test
    void payoutSchedulerProcessesOneBoundedBatchAndIsolatesFailures() {
        PayoutRepository payoutRepository = mock(PayoutRepository.class);
        BookingClient bookingClient = mock(BookingClient.class);
        ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
        when(tokens.bearerToken()).thenReturn("Bearer s");
        PayoutService payoutService = new PayoutService(payoutRepository, paymentRepository, bookingClient, tokens);
        ReflectionTestUtils.setField(payoutService, "batchSize", 10);
        Payout broken = Payout.builder().payoutId(UUID.randomUUID()).bookingId(UUID.randomUUID())
                .status(PayoutStatus.PENDING_CHECKIN).build();
        Payout cancelled = Payout.builder().payoutId(UUID.randomUUID()).bookingId(UUID.randomUUID())
                .status(PayoutStatus.PENDING_CHECKIN).build();
        when(payoutRepository.findDueForProcessing(any(), eq(PageRequest.of(0, 10))))
                .thenReturn(List.of(broken, cancelled));
        when(bookingClient.getBooking("Bearer s", broken.getBookingId()))
                .thenThrow(BusinessException.downstream("booking-service down"));
        when(bookingClient.getBooking("Bearer s", cancelled.getBookingId()))
                .thenReturn(BookingResponse.builder().status(BookingStatus.CANCELLED_BY_GUEST)
                        .checkInDate(LocalDate.now()).build());

        assertThatCode(payoutService::processDuePayouts).doesNotThrowAnyException();

        assertThat(broken.getNextRetryAt()).isNotNull();
        assertThat(cancelled.getStatus()).isEqualTo(PayoutStatus.CANCELLED);
    }

    @Test
    void unverifiedChargeIsFlaggedInsteadOfExpired() {
        Payment expired = pending(new UUID(0, 1));
        expired.setExpiresAt(LocalDateTime.now().minusDays(1));
        when(paymentRepository.findPageByStatusAndProvider(any(), any(), any(), any())).thenReturn(List.of(expired));
        when(vnpayService.queryTransaction(anyString(), anyString(), any(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "07"));

        reconciliation(50).reconcilePaymentIntents();

        verify(paymentService).flagPaymentForVerification(expired.getId(), "00", "07");
        verify(paymentService, never()).expireStalePendingPayment(any(), any());
    }
}
