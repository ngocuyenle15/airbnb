package com.paymentservice.service;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Refund;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.mapper.RefundMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.BookingClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PayoutAndRefundPolicyTest {

    @Test
    void payoutBecomesReadyForCheckedInAndCompletedAndPartiallyRefundedStays() {
        PayoutRepository payoutRepository = mock(PayoutRepository.class);
        PaymentRepository paymentRepository = mock(PaymentRepository.class);
        BookingClient bookingClient = mock(BookingClient.class);
        ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
        when(tokens.bearerToken()).thenReturn("Bearer s");
        PayoutService service = new PayoutService(payoutRepository, paymentRepository, bookingClient, tokens);
        ReflectionTestUtils.setField(service, "batchSize", 10);

        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        Payout payout = Payout.builder()
                .payoutId(UUID.randomUUID())
                .bookingId(bookingId)
                .paymentId(paymentId)
                .hostEarnings(BigDecimal.valueOf(500_000))
                .platformFee(BigDecimal.valueOf(75_000))
                .status(PayoutStatus.PENDING_CHECKIN)
                .build();
        Payment payment = Payment.builder()
                .id(paymentId)
                .bookingId(bookingId)
                .amount(1_150_000L)
                .refundedAmount(575_000L)
                .status(PaymentStatus.PARTIALLY_REFUNDED)
                .build();
        when(payoutRepository.findDueForProcessing(any(), eq(PageRequest.of(0, 10)))).thenReturn(List.of(payout));
        when(paymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));
        when(bookingClient.getBooking("Bearer s", bookingId)).thenReturn(BookingResponse.builder()
                .status(BookingStatus.CHECKED_IN)
                .hasOpenComplaint(false)
                .scheduledCheckInAt(LocalDateTime.now().minusHours(25))
                .checkInDate(LocalDate.now().minusDays(2))
                .build());

        service.processDuePayouts();

        assertThat(payout.getStatus()).isEqualTo(PayoutStatus.READY_FOR_SETTLEMENT);
    }

    @Test
    void payoutIsPutOnHoldWhenBookingHasOpenComplaint() {
        PayoutRepository payoutRepository = mock(PayoutRepository.class);
        PaymentRepository paymentRepository = mock(PaymentRepository.class);
        BookingClient bookingClient = mock(BookingClient.class);
        ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
        when(tokens.bearerToken()).thenReturn("Bearer s");
        PayoutService service = new PayoutService(payoutRepository, paymentRepository, bookingClient, tokens);
        ReflectionTestUtils.setField(service, "batchSize", 10);

        UUID paymentId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        Payout payout = Payout.builder()
                .payoutId(UUID.randomUUID())
                .bookingId(bookingId)
                .paymentId(paymentId)
                .hostEarnings(BigDecimal.valueOf(1_000_000))
                .status(PayoutStatus.PENDING_CHECKIN)
                .build();
        when(payoutRepository.findDueForProcessing(any(), eq(PageRequest.of(0, 10)))).thenReturn(List.of(payout));
        when(paymentRepository.findById(paymentId)).thenReturn(Optional.of(Payment.builder()
                .id(paymentId).bookingId(bookingId).status(PaymentStatus.PAID).build()));
        when(bookingClient.getBooking("Bearer s", bookingId)).thenReturn(BookingResponse.builder()
                .status(BookingStatus.CHECKED_IN)
                .hasOpenComplaint(true)
                .scheduledCheckInAt(LocalDateTime.now().minusHours(30))
                .build());

        service.processDuePayouts();

        assertThat(payout.getStatus()).isEqualTo(PayoutStatus.ON_HOLD);
    }

    @Test
    void partialRefundWithoutFeePartKeepsPlatformFeeAndChargesTheHostWithZeroDrift() {
        RefundRepository refundRepository = mock(RefundRepository.class);
        TransactionRepository transactionRepository = mock(TransactionRepository.class);
        PaymentRepository paymentRepository = mock(PaymentRepository.class);
        PayoutRepository payoutRepository = mock(PayoutRepository.class);
        VnpayService vnpayService = mock(VnpayService.class);
        RefundService refundService = new RefundService(
                refundRepository, transactionRepository, paymentRepository, payoutRepository,
                mock(TransactionService.class), mock(RefundMapper.class),
                mock(PaymentEventPublisher.class), mock(NotificationEventPublisher.class), vnpayService);

        UUID bookingId = UUID.randomUUID();
        // 1,000,000 host + 15% (150,000) platform fee = 1,150,000 total paid
        Payment payment = Payment.builder()
                .id(UUID.randomUUID()).bookingId(bookingId).guestId(UUID.randomUUID())
                .provider("VNPAY").merchantTransactionRef("ref")
                .amount(1_150_000L).platformFeeAmount(150_000L).hostAmount(1_000_000L)
                .refundedAmount(0L).currency("VND").status(PaymentStatus.PAID)
                .createdAt(LocalDateTime.now()).build();
        Payout payout = Payout.builder()
                .payoutId(UUID.randomUUID()).bookingId(bookingId)
                .platformFee(BigDecimal.valueOf(150_000)).hostEarnings(BigDecimal.valueOf(1_000_000))
                .status(PayoutStatus.SCHEDULED).build();
        Transaction paymentTx = Transaction.builder().transactionId(UUID.randomUUID()).bookingId(bookingId)
                .transactionType("PAYMENT").status("COMPLETED").currency("VND").build();

        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));
        when(transactionRepository.findByBookingId(bookingId)).thenReturn(List.of(paymentTx));
        when(payoutRepository.findByBookingId(bookingId)).thenReturn(List.of(payout));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));
        when(refundRepository.save(any(Refund.class))).thenAnswer(i -> {
            Refund r = i.getArgument(0);
            if (r.getRefundId() == null) r.setRefundId(UUID.randomUUID());
            when(refundRepository.findById(r.getRefundId())).thenReturn(Optional.of(r));
            return r;
        });
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "R1"));

        BookingRefundRequest req = new BookingRefundRequest();
        req.setRefundAmount(BigDecimal.valueOf(575_000)); // 50% partial refund
        req.setRefundReason("PARTIAL");
        req.setBusinessCause("CANCELLATION_QUOTE");
        req.setBusinessCauseId(UUID.randomUUID());

        refundService.processBookingRefund(bookingId, req);

        assertThat(payment.getRefundedAmount()).isEqualTo(575_000L);
        assertThat(payout.getPlatformFee()).isEqualByComparingTo("150000");
        assertThat(payout.getHostEarnings()).isEqualByComparingTo("425000");
        // Exact ledger invariant: refunded + platformFee + hostEarnings == paidAmount
        long sum = payment.getRefundedAmount() + payout.getPlatformFee().longValue() + payout.getHostEarnings().longValue();
        assertThat(sum).isEqualTo(payment.getAmount());
    }

    @Test
    void vnpayTransportTimeoutKeepsRefundProcessingInsteadOfMarkingFailed() {
        RefundRepository refundRepository = mock(RefundRepository.class);
        TransactionRepository transactionRepository = mock(TransactionRepository.class);
        PaymentRepository paymentRepository = mock(PaymentRepository.class);
        PayoutRepository payoutRepository = mock(PayoutRepository.class);
        VnpayService vnpayService = mock(VnpayService.class);
        RefundService refundService = new RefundService(
                refundRepository, transactionRepository, paymentRepository, payoutRepository,
                mock(TransactionService.class), mock(RefundMapper.class),
                mock(PaymentEventPublisher.class), mock(NotificationEventPublisher.class), vnpayService);

        UUID bookingId = UUID.randomUUID();
        Payment payment = Payment.builder()
                .id(UUID.randomUUID()).bookingId(bookingId).guestId(UUID.randomUUID())
                .provider("VNPAY").merchantTransactionRef("ref").amount(1_000_000L)
                .refundedAmount(0L).currency("VND").status(PaymentStatus.PAID)
                .createdAt(LocalDateTime.now()).build();
        Transaction paymentTx = Transaction.builder().transactionId(UUID.randomUUID()).bookingId(bookingId)
                .transactionType("PAYMENT").status("COMPLETED").currency("VND").build();
        Refund[] savedRefund = new Refund[1];

        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));
        when(transactionRepository.findByBookingId(bookingId)).thenReturn(List.of(paymentTx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));
        when(refundRepository.save(any(Refund.class))).thenAnswer(i -> {
            Refund r = i.getArgument(0);
            if (r.getRefundId() == null) r.setRefundId(UUID.randomUUID());
            when(refundRepository.findById(r.getRefundId())).thenReturn(Optional.of(r));
            savedRefund[0] = r;
            return r;
        });
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                anyString(), anyString(), anyString()))
                .thenThrow(new ResourceAccessException("Read timed out"));

        BookingRefundRequest req = new BookingRefundRequest();
        req.setRefundAmount(BigDecimal.valueOf(500_000));
        req.setRefundReason("TIMEOUT_TEST");
        req.setBusinessCause(RefundBusinessCause.COMPLAINT_DECISION.name());
        req.setBusinessCauseId(UUID.randomUUID());

        refundService.processBookingRefund(bookingId, req);

        assertThat(savedRefund[0].getStatus()).isEqualTo(RefundStatus.PROCESSING);
    }

    @Test
    void vnpayNullSafeMapAndTmnCodeVerificationWorkCorrectly() {
        Map<Object, Object> raw = new HashMap<>();
        raw.put("vnp_ResponseCode", "00");
        raw.put("vnp_PromotionCode", null);
        Map<String, Object> safe = VnpayService.toNullSafeMap(raw);
        assertThat(safe).containsEntry("vnp_ResponseCode", "00").containsKey("vnp_PromotionCode");
        assertThat(safe.get("vnp_PromotionCode")).isNull();

        VnpayConfig config = new VnpayConfig();
        ReflectionTestUtils.setField(config, "tmnCode", "REALCODE");
        ReflectionTestUtils.setField(config, "hashSecret", "secret");
        VnpayService vnpay = new VnpayService(config);
        assertThat(vnpay.verify(Map.of("vnp_TmnCode", "WRONGCODE", "vnp_SecureHash", "abc"))).isFalse();
    }
}
