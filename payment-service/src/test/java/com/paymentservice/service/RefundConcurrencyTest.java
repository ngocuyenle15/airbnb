package com.paymentservice.service;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.RefundResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.RefundMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B3: concurrent refunds must not over-refund; B2: automatic refund of unconfirmable payments. */
class RefundConcurrencyTest {
    private static final List<RefundStatus> IN_FLIGHT = List.of(RefundStatus.PENDING, RefundStatus.PROCESSING);
    private static final List<RefundStatus> COMPLETED = List.of(RefundStatus.COMPLETED);

    RefundRepository refundRepository = mock(RefundRepository.class);
    TransactionRepository transactionRepository = mock(TransactionRepository.class);
    PaymentRepository paymentRepository = mock(PaymentRepository.class);
    PayoutRepository payoutRepository = mock(PayoutRepository.class);
    VnpayService vnpayService = mock(VnpayService.class);
    RefundService service;

    UUID bookingId = UUID.randomUUID();
    Payment payment;
    Transaction paymentTx;

    @BeforeEach
    void setUp() {
        service = new RefundService(refundRepository, transactionRepository, paymentRepository, payoutRepository,
                mock(TransactionService.class), mock(RefundMapper.class), mock(PaymentEventPublisher.class),
                mock(NotificationEventPublisher.class), vnpayService);
        payment = Payment.builder().id(UUID.randomUUID()).bookingId(bookingId).guestId(UUID.randomUUID())
                .provider("VNPAY").merchantTransactionRef("ref").amount(1_000_000L).refundedAmount(0L)
                .currency("vnd").status(PaymentStatus.PAID).createdAt(LocalDateTime.now()).build();
        paymentTx = Transaction.builder().transactionId(UUID.randomUUID()).bookingId(bookingId)
                .transactionType("PAYMENT").status("COMPLETED").currency("VND").build();
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));
        when(transactionRepository.findByBookingId(bookingId)).thenReturn(List.of(paymentTx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));
        when(refundRepository.save(any(Refund.class))).thenAnswer(i -> {
            Refund r = i.getArgument(0);
            if (r.getRefundId() == null) r.setRefundId(UUID.randomUUID());
            stored(r);
            return r;
        });
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any()))
                .thenReturn(BigDecimal.ZERO);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "05"));
    }

    /** The refund is re-read in a second transaction after VNPAY answered. */
    private void stored(Refund refund) {
        when(refundRepository.findById(refund.getRefundId())).thenReturn(Optional.of(refund));
        when(refundRepository.findBookingIdByRefundId(refund.getRefundId())).thenReturn(Optional.of(bookingId));
    }

    private BookingRefundRequest request(long amount) {
        BookingRefundRequest request = new BookingRefundRequest();
        request.setRefundAmount(BigDecimal.valueOf(amount));
        request.setRefundReason("cancel");
        request.setBusinessCause("CANCELLATION_QUOTE");
        request.setBusinessCauseId(UUID.randomUUID());
        return request;
    }

    @Test
    void refundIsRejectedBeforeVnpayWhenInFlightRefundsWouldBeExceeded() {
        // A first refund of 800k is still PROCESSING at VNPAY; payment.refundedAmount is still 0.
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId, IN_FLIGHT))
                .thenReturn(BigDecimal.valueOf(800_000));

        assertThatThrownBy(() -> service.processBookingRefund(bookingId, request(300_000)))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus())
                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verify(vnpayService, never()).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(),
                any(), anyString(), anyString(), anyString());
        verify(refundRepository, never()).save(any(Refund.class));
    }

    @Test
    void refundWithinRemainingAmountIsSentToVnpayThroughLockedPayment() {
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId, IN_FLIGHT))
                .thenReturn(BigDecimal.valueOf(800_000));

        service.processBookingRefund(bookingId, request(200_000));

        // locked once to reserve the refund and once to apply VNPAY's answer
        verify(paymentRepository, org.mockito.Mockito.times(2)).findByBookingIdForUpdate(bookingId);
        verify(paymentRepository, never()).findByBookingId(any());
        verify(vnpayService).requestRefund(anyString(), eq("03"), eq("ref"), eq(200_000L), any(), any(),
                anyString(), anyString(), anyString());
    }

    @Test
    void completedRefundRowsCountEvenIfPaymentRefundedAmountLags() {
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId, COMPLETED))
                .thenReturn(BigDecimal.valueOf(900_000));

        assertThatThrownBy(() -> service.processBookingRefund(bookingId, request(200_000)))
                .isInstanceOf(BusinessException.class);
        verify(vnpayService, never()).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(),
                any(), anyString(), anyString(), anyString());
    }

    @Test
    void lockedFinderIsPessimisticWrite() throws Exception {
        Lock lock = PaymentRepository.class.getMethod("findByBookingIdForUpdate", UUID.class).getAnnotation(Lock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(PaymentRepository.class.getMethod("findByMerchantTransactionRefForUpdate", String.class)
                .getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        assertThat(PaymentRepository.class.getMethod("findByIdForUpdate", UUID.class)
                .getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    // ---------- B2: automatic refund of a payment whose booking cannot be confirmed ----------

    @Test
    void unconfirmableBookingPaymentIsFullyRefundedOnce() {
        RefundResponse ignored = service.refundUnconfirmableBookingPayment(paymentTx, "hold expired");

        // Only queued inside the caller's transaction; VNPAY is called by the after-commit dispatch.
        verify(vnpayService, never()).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(),
                any(), anyString(), anyString(), anyString());
        ArgumentCaptor<Refund> queued = ArgumentCaptor.forClass(Refund.class);
        verify(refundRepository, org.mockito.Mockito.atLeastOnce()).save(queued.capture());
        assertThat(queued.getValue().getStatus()).isEqualTo(RefundStatus.PENDING);
        service.dispatchQueuedRefund(queued.getValue().getRefundId());
        service.dispatchQueuedRefund(queued.getValue().getRefundId());

        verify(vnpayService).requestRefund(anyString(), eq("02"), eq("ref"), eq(1_000_000L), any(), any(),
                anyString(), anyString(), anyString());
        ArgumentCaptor<Refund> refund = ArgumentCaptor.forClass(Refund.class);
        verify(refundRepository, org.mockito.Mockito.atLeastOnce()).save(refund.capture());
        assertThat(refund.getValue().getBusinessCause()).isEqualTo(RefundBusinessCause.ADMIN_FORCE_CANCELLATION);
        assertThat(refund.getValue().getBusinessCauseId()).isEqualTo(payment.getId());
        assertThat(refund.getValue().getRefundReason()).isEqualTo(RefundService.AUTO_REFUND_REASON);
    }

    @Test
    void unconfirmableBookingPaymentIsNotRefundedTwice() {
        when(refundRepository.existsByBusinessCauseAndBusinessCauseId(
                RefundBusinessCause.ADMIN_FORCE_CANCELLATION, payment.getId())).thenReturn(true);

        assertThatCode(() -> service.refundUnconfirmableBookingPayment(paymentTx, "hold expired"))
                .doesNotThrowAnyException();
        assertThat(service.refundUnconfirmableBookingPayment(paymentTx, "hold expired")).isNull();
        verify(vnpayService, never()).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(),
                any(), anyString(), anyString(), anyString());
    }

    // ---------- P-SCH: reconciliation apply step is guarded by lock + status re-check ----------

    @Test
    void reconciledRefundIsAppliedOnlyWhileStillProcessing() {
        Refund refund = Refund.builder().refundId(UUID.randomUUID()).status(RefundStatus.COMPLETED)
                .refundAmount(BigDecimal.valueOf(100_000)).originalTransaction(paymentTx).build();
        when(refundRepository.findById(refund.getRefundId())).thenReturn(Optional.of(refund));

        boolean applied = service.applyReconciledVnpayRefund(refund.getRefundId(), bookingId,
                Map.of("vnp_ResponseCode", "00", "vnp_TransactionType", "02", "vnp_TransactionStatus", "00"));

        assertThat(applied).isFalse();
        assertThat(payment.getRefundedAmount()).isZero();
        verify(paymentRepository).findByBookingIdForUpdate(bookingId);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void reconciledRefundCompletesProcessingRefund() {
        Refund refund = Refund.builder().refundId(UUID.randomUUID()).status(RefundStatus.PROCESSING)
                .refundAmount(BigDecimal.valueOf(100_000)).originalTransaction(paymentTx).build();
        when(refundRepository.findById(refund.getRefundId())).thenReturn(Optional.of(refund));

        boolean applied = service.applyReconciledVnpayRefund(refund.getRefundId(), bookingId,
                Map.of("vnp_ResponseCode", "00", "vnp_TransactionType", "03", "vnp_TransactionStatus", "00"));

        assertThat(applied).isTrue();
        assertThat(refund.getStatus()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(payment.getRefundedAmount()).isEqualTo(100_000L);
    }

    @Test
    void vnpayResultIsStoredAgainAfterAPayoutVersionConflictWithoutCallingVnpayAgain() {
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00"));
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment))
                .thenThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException("Payout", "1"))
                .thenReturn(Optional.of(payment));

        service.processBookingRefund(bookingId, request(200_000));

        assertThat(payment.getRefundedAmount()).isEqualTo(200_000L);
        verify(vnpayService).requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString());
    }
}
