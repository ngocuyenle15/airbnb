package com.paymentservice.service;

import com.paymentservice.config.ClockConfig;
import com.paymentservice.config.VnpayConfig;
import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.request.MarkPayoutSettledRequest;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.dto.response.HostPayoutAccountResponse;
import com.paymentservice.dto.ApiResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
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
import com.paymentservice.repository.client.BookingClient;
import com.paymentservice.repository.client.UserClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StabilizationRegressionTest {

    @Mock private RefundRepository refundRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private PayoutRepository payoutRepository;
    @Mock private TransactionService transactionService;
    @Mock private RefundMapper refundMapper;
    @Mock private PaymentEventPublisher eventPublisher;
    @Mock private NotificationEventPublisher notificationEventPublisher;
    @Mock private VnpayService vnpayService;
    @Mock private BookingClient bookingClient;
    @Mock private UserClient userClient;
    @Mock private ServiceTokenProvider serviceTokenProvider;

    @Test
    void clockConfigAlwaysUsesBusinessZoneEvenWhenJvmDefaultIsUtc() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Clock clock = new ClockConfig().clock("Asia/Ho_Chi_Minh");
            assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Ho_Chi_Minh"));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void onHoldPayoutAdvancesToReadyAfterComplaintClosesWithoutRefund() {
        UUID bookingId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        Payout onHold = Payout.builder()
                .payoutId(UUID.randomUUID())
                .bookingId(bookingId)
                .paymentId(paymentId)
                .hostId(UUID.randomUUID())
                .hostEarnings(BigDecimal.valueOf(850_000))
                .platformFee(BigDecimal.valueOf(150_000))
                .status(PayoutStatus.ON_HOLD)
                .scheduledAt(LocalDateTime.of(2026, 12, 1, 10, 0))
                .build();
        Payment paid = Payment.builder()
                .id(paymentId)
                .bookingId(bookingId)
                .status(PaymentStatus.PAID)
                .amount(1_000_000L)
                .build();
        BookingResponse booking = new BookingResponse();
        booking.setId(bookingId);
        booking.setStatus(BookingStatus.COMPLETED);
        booking.setHasOpenComplaint(false);
        booking.setCheckInDate(LocalDate.of(2026, 11, 25));

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-05T07:00:00Z"), ClockConfig.DEFAULT_BUSINESS_ZONE);
        PayoutService payoutService = new PayoutService(
                payoutRepository, paymentRepository, bookingClient, serviceTokenProvider, refundRepository, fixedClock);

        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer svc");
        when(payoutRepository.findDueForProcessing(any(), any())).thenReturn(List.of(onHold));
        when(bookingClient.getBooking("Bearer svc", bookingId)).thenReturn(booking);
        when(paymentRepository.findById(paymentId)).thenReturn(Optional.of(paid));
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);

        payoutService.processDuePayouts();

        assertThat(onHold.getStatus()).isEqualTo(PayoutStatus.READY_FOR_SETTLEMENT);
        assertThat(onHold.getFailureReason()).isNull();
    }

    @Test
    void secondPartialRefundOnAdjustmentRequiredPayoutNeverResurrectsToPendingCheckin() {
        UUID bookingId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        Payment payment = Payment.builder()
                .id(paymentId)
                .bookingId(bookingId)
                .guestId(UUID.randomUUID())
                .hostId(UUID.randomUUID())
                .provider("VNPAY")
                .merchantTransactionRef("ref-double")
                .amount(1_000_000L)
                .platformFeeAmount(150_000L)
                .refundedAmount(200_000L)
                .currency("VND")
                .status(PaymentStatus.PARTIALLY_REFUNDED)
                .createdAt(LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE))
                .build();
        Transaction original = Transaction.builder()
                .transactionId(UUID.randomUUID())
                .bookingId(bookingId)
                .payerId(payment.getGuestId())
                .payeeId(payment.getHostId())
                .transactionType("PAYMENT")
                .status("COMPLETED")
                .amount(BigDecimal.valueOf(1_000_000))
                .currency("VND")
                .build();
        Payout alreadyAdjusted = Payout.builder()
                .payoutId(UUID.randomUUID())
                .bookingId(bookingId)
                .paymentId(paymentId)
                .status(PayoutStatus.ADJUSTMENT_REQUIRED)
                .hostEarnings(BigDecimal.valueOf(850_000))
                .platformFee(BigDecimal.valueOf(150_000))
                .build();

        RefundService refundService = new RefundService(
                refundRepository, transactionRepository, paymentRepository, payoutRepository,
                transactionService, refundMapper, eventPublisher, notificationEventPublisher, vnpayService);

        when(transactionRepository.findByBookingId(bookingId)).thenReturn(List.of(original));
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));
        when(refundRepository.findByBusinessCauseAndBusinessCauseId(any(), any())).thenReturn(Optional.empty());
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));
        when(refundRepository.save(any(Refund.class))).thenAnswer(inv -> {
            Refund r = inv.getArgument(0);
            if (r.getRefundId() == null) r.setRefundId(UUID.randomUUID());
            org.mockito.Mockito.lenient().when(refundRepository.findById(r.getRefundId())).thenReturn(Optional.of(r));
            return r;
        });
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(), anyString(), anyString(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "VNP-2"));
        when(payoutRepository.findByBookingId(bookingId)).thenReturn(List.of(alreadyAdjusted));

        BookingRefundRequest req = new BookingRefundRequest();
        req.setRefundAmount(BigDecimal.valueOf(100_000));
        req.setRefundReason("COMPLAINT_PARTIAL_REFUND");
        req.setBusinessCause("COMPLAINT_DECISION");
        req.setBusinessCauseId(UUID.randomUUID());

        refundService.processBookingRefund(bookingId, req);

        assertThat(alreadyAdjusted.getStatus()).isEqualTo(PayoutStatus.ADJUSTMENT_REQUIRED);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(notificationEventPublisher).publish(eq("REFUND_COMPLETED"), eq(payment.getGuestId()), eq("GUEST"), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().get("refundAmount")).isEqualTo(100_000L);
    }

    @Test
    void retryFailedRefundGeneratesFreshRequestIdDifferentFromRefundId() {
        UUID bookingId = UUID.randomUUID();
        UUID refundId = UUID.randomUUID();
        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .bookingId(bookingId)
                .guestId(UUID.randomUUID())
                .hostId(UUID.randomUUID())
                .provider("VNPAY")
                .merchantTransactionRef("ref-retry")
                .amount(500_000L)
                .refundedAmount(0L)
                .currency("VND")
                .status(PaymentStatus.REFUND_FAILED)
                .createdAt(LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE))
                .build();
        Transaction original = Transaction.builder()
                .transactionId(UUID.randomUUID())
                .bookingId(bookingId)
                .payerId(payment.getGuestId())
                .payeeId(payment.getHostId())
                .currency("VND")
                .build();
        Transaction refundTx = Transaction.builder()
                .transactionId(UUID.randomUUID())
                .bookingId(bookingId)
                .currency("VND")
                .build();
        Refund failedRefund = Refund.builder()
                .refundId(refundId)
                .originalTransaction(original)
                .refundTransaction(refundTx)
                .refundAmount(BigDecimal.valueOf(200_000))
                .status(RefundStatus.FAILED)
                .businessCause(RefundBusinessCause.CANCELLATION_QUOTE)
                .businessCauseId(UUID.randomUUID())
                .build();

        RefundService refundService = new RefundService(
                refundRepository, transactionRepository, paymentRepository, payoutRepository,
                transactionService, refundMapper, eventPublisher, notificationEventPublisher, vnpayService);

        when(refundRepository.findById(refundId)).thenReturn(Optional.of(failedRefund));
        when(refundRepository.findBookingIdByRefundId(refundId)).thenReturn(Optional.of(bookingId));
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);
        when(vnpayService.requestRefund(anyString(), anyString(), anyString(), anyLong(), any(), any(), anyString(), anyString(), anyString()))
                .thenReturn(Map.of("vnp_ResponseCode", "00", "vnp_TransactionStatus", "00", "vnp_TransactionNo", "VNP-RETRY"));
        when(refundRepository.save(any(Refund.class))).thenAnswer(inv -> inv.getArgument(0));
        when(payoutRepository.findByBookingId(bookingId)).thenReturn(List.of());

        refundService.retryFailedRefund(refundId);

        ArgumentCaptor<String> reqIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(vnpayService).requestRefund(reqIdCaptor.capture(), anyString(), anyString(), eq(200_000L), any(), any(), anyString(), anyString(), anyString());
        assertThat(reqIdCaptor.getValue()).isNotEqualTo(refundId.toString().replace("-", ""));
    }

    @Test
    void markSettledRejectsOpenComplaintAndPublishesHostEarningsWhenValid() {
        UUID payoutId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID hostId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Payout ready = Payout.builder()
                .payoutId(payoutId)
                .bookingId(bookingId)
                .hostId(hostId)
                .hostEarnings(BigDecimal.valueOf(850_000))
                .platformFee(BigDecimal.valueOf(150_000))
                .currency("VND")
                .status(PayoutStatus.READY_FOR_SETTLEMENT)
                .build();

        PaymentAdminService adminService = new PaymentAdminService(
                paymentRepository, transactionRepository, refundRepository, payoutRepository,
                userClient, serviceTokenProvider, eventPublisher, notificationEventPublisher,
                bookingClient, Clock.system(ClockConfig.DEFAULT_BUSINESS_ZONE));

        when(payoutRepository.findById(payoutId)).thenReturn(Optional.of(ready));
        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(eq(bookingId), any())).thenReturn(BigDecimal.ZERO);
        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer svc");

        BookingResponse disputed = new BookingResponse();
        disputed.setId(bookingId);
        disputed.setStatus(BookingStatus.CHECKED_OUT);
        disputed.setHasOpenComplaint(true);
        when(bookingClient.getBooking("Bearer svc", bookingId)).thenReturn(disputed);

        MarkPayoutSettledRequest req = new MarkPayoutSettledRequest("BANK-REF-1", null, "Settled");
        assertThatThrownBy(() -> adminService.markSettled(payoutId, adminId, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("open guest complaint");

        // Now close the complaint and verify hostEarnings is emitted in notification payload.
        disputed.setHasOpenComplaint(false);
        HostPayoutAccountResponse verified = new HostPayoutAccountResponse();
        verified.setId(UUID.randomUUID());
        verified.setStatus("VERIFIED");
        ApiResponse<HostPayoutAccountResponse> userResp = new ApiResponse<>();
        userResp.setData(verified);
        when(userClient.getDefaultPayoutAccount("Bearer svc", hostId)).thenReturn(userResp);
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(Payment.builder()
                .bookingId(bookingId).amount(1_000_000L).status(PaymentStatus.PAID).build()));
        when(payoutRepository.existsByBankTransactionReference("BANK-REF-1")).thenReturn(false);
        when(payoutRepository.save(any(Payout.class))).thenAnswer(inv -> inv.getArgument(0));

        adminService.markSettled(payoutId, adminId, req);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(notificationEventPublisher).publish(eq("PAYOUT_COMPLETED"), eq(hostId), eq("HOST"), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().get("hostEarnings")).isEqualTo(850_000L);
    }

    @Test
    void vnpayVerifyApiResponseIntegrityFailsClosedOnMissingSignatureOrEmptyResponse() {
        VnpayConfig config = new VnpayConfig();
        org.springframework.test.util.ReflectionTestUtils.setField(config, "tmnCode", "TMN123");
        org.springframework.test.util.ReflectionTestUtils.setField(config, "hashSecret", "SECRET_KEY_123456");
        VnpayService service = new VnpayService(config);

        assertThatThrownBy(() -> service.verifyApiResponseIntegrity(Map.of(), "querydr", "TXN1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("empty response");

        assertThatThrownBy(() -> service.verifyApiResponseIntegrity(
                Map.of("vnp_ResponseCode", "00", "vnp_TmnCode", "TMN123", "vnp_TxnRef", "TXN1"),
                "refund",
                "TXN1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("missing signature");
    }

    // ---------- PAY-08 / C3: the host is not paid while the guest is owed a refund ----------

    private Payout readyPayout(UUID bookingId) {
        return Payout.builder().payoutId(UUID.randomUUID()).bookingId(bookingId).hostId(UUID.randomUUID())
                .paymentId(UUID.randomUUID()).hostEarnings(BigDecimal.valueOf(850_000))
                .platformFee(BigDecimal.valueOf(150_000)).currency("VND")
                .status(PayoutStatus.READY_FOR_SETTLEMENT).build();
    }

    private void assertSettlementRejected(Payout payout, String message) {
        PaymentAdminService adminService = new PaymentAdminService(
                paymentRepository, transactionRepository, refundRepository, payoutRepository,
                userClient, serviceTokenProvider, eventPublisher, notificationEventPublisher,
                bookingClient, Clock.system(ClockConfig.DEFAULT_BUSINESS_ZONE));
        when(payoutRepository.findById(payout.getPayoutId())).thenReturn(Optional.of(payout));
        assertThatThrownBy(() -> adminService.markSettled(payout.getPayoutId(), UUID.randomUUID(),
                new MarkPayoutSettledRequest("BANK-REF-2", null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining(message);
        assertThat(payout.getStatus()).isEqualTo(PayoutStatus.READY_FOR_SETTLEMENT);
    }

    private BookingResponse checkedOut(UUID bookingId) {
        BookingResponse booking = new BookingResponse();
        booking.setId(bookingId);
        booking.setStatus(BookingStatus.CHECKED_OUT);
        booking.setCheckInDate(LocalDate.of(2026, 1, 1));
        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer svc");
        when(bookingClient.getBooking("Bearer svc", bookingId)).thenReturn(booking);
        return booking;
    }

    @Test
    void markSettledRejectsFailedRefundUnpayablePaymentAndUnsentRefund() {
        UUID bookingId = UUID.randomUUID();
        BookingResponse booking = checkedOut(bookingId);
        Payment payment = Payment.builder().bookingId(bookingId).amount(1_000_000L)
                .status(PaymentStatus.PARTIALLY_REFUNDED).build();
        when(paymentRepository.findByBookingIdForUpdate(bookingId)).thenReturn(Optional.of(payment));

        when(refundRepository.sumRefundAmountByBookingIdAndStatusIn(bookingId,
                List.of(RefundStatus.PENDING, RefundStatus.PROCESSING, RefundStatus.FAILED)))
                .thenReturn(BigDecimal.valueOf(100_000), BigDecimal.ZERO);
        assertSettlementRejected(readyPayout(bookingId), "refund is unresolved");

        payment.setStatus(PaymentStatus.REFUND_FAILED);
        assertSettlementRejected(readyPayout(bookingId), "Payment status is not eligible");

        booking.setHasUnsentRefund(true);
        assertSettlementRejected(readyPayout(bookingId), "waiting to be sent");
    }

    @Test
    void payoutIsHeldWhileBookingServiceHasAnUnsentRefund() {
        UUID bookingId = UUID.randomUUID();
        Payout due = readyPayout(bookingId);
        due.setStatus(PayoutStatus.SCHEDULED);
        checkedOut(bookingId).setHasUnsentRefund(true);
        when(payoutRepository.findDueForProcessing(any(), any())).thenReturn(List.of(due));
        when(paymentRepository.findById(due.getPaymentId())).thenReturn(Optional.of(
                Payment.builder().bookingId(bookingId).status(PaymentStatus.PAID).amount(1_000_000L).build()));

        new PayoutService(payoutRepository, paymentRepository, bookingClient, serviceTokenProvider, refundRepository,
                Clock.system(ClockConfig.DEFAULT_BUSINESS_ZONE)).processDuePayouts();

        assertThat(due.getStatus()).isEqualTo(PayoutStatus.ON_HOLD);
    }
}
