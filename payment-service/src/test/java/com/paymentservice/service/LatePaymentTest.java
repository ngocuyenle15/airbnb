package com.paymentservice.service;

import com.paymentservice.dto.ApiResponse;
import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.request.CreateBookingRequest;
import com.paymentservice.dto.request.UpdateBookingStatusRequest;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.dto.response.CreateBookingResponse;
import com.paymentservice.dto.response.HostPayoutAccountResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.BookingMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.BookingClient;
import com.paymentservice.repository.client.UserClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B2: a guest must never be charged for an expired booking without a refund path. */
class LatePaymentTest {
    PaymentRepository paymentRepository = mock(PaymentRepository.class);
    BookingClient bookingClient = mock(BookingClient.class);
    BookingMapper bookingMapper = mock(BookingMapper.class);
    UserClient userClient = mock(UserClient.class);
    ServiceTokenProvider serviceTokenProvider = mock(ServiceTokenProvider.class);
    TransactionRepository transactionRepository = mock(TransactionRepository.class);
    PayoutRepository payoutRepository = mock(PayoutRepository.class);
    PaymentEventPublisher eventPublisher = mock(PaymentEventPublisher.class);
    VnpayService vnpayService = mock(VnpayService.class);
    RefundService refundService = mock(RefundService.class);
    PaymentService service;

    UUID bookingId = UUID.randomUUID();
    Payment payment;

    @BeforeEach
    void setUp() {
        service = new PaymentService(paymentRepository, bookingClient, bookingMapper, userClient,
                serviceTokenProvider, transactionRepository, payoutRepository,
                eventPublisher, vnpayService, refundService);
        payment = Payment.builder().id(UUID.randomUUID()).bookingId(bookingId).guestId(UUID.randomUUID())
                .hostId(UUID.randomUUID()).provider("VNPAY").merchantTransactionRef("ref123")
                .amount(500_000L).currency("vnd").status(PaymentStatus.PAYMENT_PENDING).build();
        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer service");
        when(vnpayService.verify(any())).thenReturn(true);
        when(paymentRepository.findByMerchantTransactionRefForUpdate("ref123")).thenReturn(Optional.of(payment));
        when(paymentRepository.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        when(transactionRepository.findByGatewayTransactionId("ref123")).thenReturn(Optional.empty());
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> i.getArgument(0));
        when(payoutRepository.findByBookingId(bookingId)).thenReturn(List.of());
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private Map<String, String> successIpn() {
        return Map.of("vnp_TxnRef", "ref123", "vnp_Amount", "50000000", "vnp_ResponseCode", "00",
                "vnp_TransactionStatus", "00", "vnp_TransactionNo", "777", "vnp_SecureHash", "x");
    }

    private void bookingStatus(BookingStatus status) {
        when(bookingClient.getBooking("Bearer service", bookingId))
                .thenReturn(BookingResponse.builder().status(status).build());
    }

    private Transaction assertPaymentTransactionRecordedAndRefunded() {
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PAID);
        ArgumentCaptor<Transaction> tx = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(tx.capture());
        assertThat(tx.getValue().getTransactionType()).isEqualTo("PAYMENT");
        assertThat(tx.getValue().getStatus()).isEqualTo("COMPLETED");
        assertThat(tx.getValue().getGatewayTransactionId()).isEqualTo("ref123");
        verify(refundService).refundUnconfirmableBookingPayment(eq(tx.getValue()), anyString());
        verify(eventPublisher, never()).paymentSucceeded(anyString(), any());
        return tx.getValue();
    }

    // ---------- link expiry ----------

    @Test
    void vnpayLinkExpiresBeforeBookingHold() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime hold = now.plusMinutes(15);

        LocalDateTime link = PaymentService.vnpayLinkExpiry(hold, now);

        assertThat(link).isBefore(hold);
        assertThat(link).isEqualTo(hold.minusMinutes(3));
    }

    @Test
    void vnpayLinkExpiryIsNeverInThePast() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 10, 0);

        assertThat(PaymentService.vnpayLinkExpiry(now.plusMinutes(2), now)).isEqualTo(now.plusMinutes(1));
        assertThat(PaymentService.vnpayLinkExpiry(now.minusMinutes(5), now)).isAfter(now);
    }

    @Test
    void checkoutCreatesVnpayLinkThatExpiresBeforeTheHold() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
        LocalDateTime hold = LocalDateTime.now().plusMinutes(15).truncatedTo(ChronoUnit.SECONDS);
        UUID hostId = UUID.randomUUID();
        when(bookingMapper.toCreateBookingRequest(any())).thenReturn(new CreateBookingRequest());
        when(bookingClient.createBooking(anyString(), any(), any())).thenReturn(CreateBookingResponse.builder()
                .bookingId(bookingId).hostId(hostId.toString()).currency("VND").totalAmount(500_000L)
                .expiresAt(hold).build());
        HostPayoutAccountResponse account = new HostPayoutAccountResponse();
        account.setId(UUID.randomUUID());
        when(userClient.getDefaultPayoutAccount("Bearer service", hostId))
                .thenReturn(ApiResponse.<HostPayoutAccountResponse>builder().data(account).build());
        when(bookingClient.getBooking("Bearer service", bookingId))
                .thenReturn(BookingResponse.builder().checkInDate(LocalDate.now().plusDays(3)).build());
        when(vnpayService.createPaymentUrl(anyString(), eq(500_000L), anyString(), anyString(), any(), any()))
                .thenReturn("https://pay");

        var response = service.checkout(new CheckoutRequest(), null);

        ArgumentCaptor<LocalDateTime> linkExpiry = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(vnpayService).createPaymentUrl(anyString(), eq(500_000L), anyString(), anyString(), linkExpiry.capture(), any());
        assertThat(linkExpiry.getValue()).isEqualTo(hold.minusMinutes(3));
        assertThat(response.getExpiresAt()).isEqualTo(linkExpiry.getValue());
    }

    // ---------- B10: checkout failures release the calendar hold ----------

    private UUID heldBooking() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
        UUID hostId = UUID.randomUUID();
        when(bookingMapper.toCreateBookingRequest(any())).thenReturn(new CreateBookingRequest());
        when(bookingClient.createBooking(anyString(), any(), any())).thenReturn(CreateBookingResponse.builder()
                .bookingId(bookingId).hostId(hostId.toString()).currency("VND").totalAmount(500_000L)
                .expiresAt(LocalDateTime.now().plusMinutes(15)).build());
        return hostId;
    }

    private void assertHoldReleased() {
        ArgumentCaptor<com.paymentservice.dto.request.UpdateBookingStatusRequest> update =
                ArgumentCaptor.forClass(com.paymentservice.dto.request.UpdateBookingStatusRequest.class);
        verify(bookingClient).updateBookingStatus(eq("Bearer service"), eq(bookingId), update.capture());
        assertThat(update.getValue().getStatus()).isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void hostWithoutVerifiedPayoutAccountReleasesHoldAndReturns409() {
        UUID hostId = heldBooking();
        // user-service answers 404 (decoded by FeignConfig) when no VERIFIED account exists
        when(userClient.getDefaultPayoutAccount("Bearer service", hostId))
                .thenThrow(BusinessException.notFound("No verified payout account"));

        assertThatThrownBy(() -> service.checkout(new CheckoutRequest(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus().value()).isEqualTo(409));
        assertHoldReleased();
        verify(vnpayService, never()).createPaymentUrl(anyString(), any(Long.class), anyString(), anyString(), any(), any());
    }

    @Test
    void vnpayFailureAfterBookingCreationReleasesHold() {
        UUID hostId = heldBooking();
        HostPayoutAccountResponse account = new HostPayoutAccountResponse();
        account.setId(UUID.randomUUID());
        when(userClient.getDefaultPayoutAccount("Bearer service", hostId))
                .thenReturn(ApiResponse.<HostPayoutAccountResponse>builder().data(account).build());
        when(vnpayService.createPaymentUrl(anyString(), eq(500_000L), anyString(), anyString(), any(), any()))
                .thenThrow(new IllegalStateException("signing failed"));

        assertThatThrownBy(() -> service.checkout(new CheckoutRequest(), null)).isInstanceOf(IllegalStateException.class);
        assertHoldReleased();
    }

    // ---------- late IPN ----------

    @Test
    void ipnForExpiredBookingRecordsPaymentTransactionAndRefunds() {
        bookingStatus(BookingStatus.EXPIRED);

        Map<String, String> result = service.handleVnpayIpn(successIpn());

        assertThat(result.get("RspCode")).isEqualTo("00");
        assertPaymentTransactionRecordedAndRefunded();
        verify(bookingClient, never()).updateBookingStatus(anyString(), any(), any());
    }

    @Test
    void ipnWhenBookingServiceRejectsConfirmationRefunds() {
        bookingStatus(BookingStatus.PENDING_PAYMENT);
        when(bookingClient.updateBookingStatus(eq("Bearer service"), eq(bookingId), any(UpdateBookingStatusRequest.class)))
                .thenThrow(BusinessException.unprocessable("Invalid booking transition from EXPIRED to CONFIRMED"));

        Map<String, String>[] holder = new Map[1];
        assertThatCode(() -> holder[0] = service.handleVnpayIpn(successIpn()))
                .as("409/422 from booking-service means refund, not IPN retry").doesNotThrowAnyException();
        Map<String, String> result = holder[0];

        assertThat(result.get("RspCode")).isEqualTo("00");
        assertPaymentTransactionRecordedAndRefunded();
    }

    @Test
    void ipnWhenBookingServiceIsDownPropagatesForRetryWithoutRefund() {
        bookingStatus(BookingStatus.PENDING_PAYMENT);
        when(bookingClient.updateBookingStatus(eq("Bearer service"), eq(bookingId), any(UpdateBookingStatusRequest.class)))
                .thenThrow(BusinessException.downstream("booking-service unavailable"));

        assertThatThrownBy(() -> service.handleVnpayIpn(successIpn())).isInstanceOf(BusinessException.class);
        verify(refundService, never()).refundUnconfirmableBookingPayment(any(), anyString());
    }

    @Test
    void ipnForPendingBookingConfirmsAndPublishesWithoutRefund() {
        bookingStatus(BookingStatus.PENDING_PAYMENT);
        when(bookingClient.updateBookingStatus(eq("Bearer service"), eq(bookingId), any(UpdateBookingStatusRequest.class)))
                .thenReturn(BookingResponse.builder().status(BookingStatus.CONFIRMED).build());

        assertThat(service.handleVnpayIpn(successIpn()).get("RspCode")).isEqualTo("00");

        verify(eventPublisher).paymentSucceeded(eq(bookingId.toString()), any());
        verify(refundService, never()).refundUnconfirmableBookingPayment(any(), anyString());
        verify(transactionRepository).save(any(Transaction.class));
    }

    @Test
    void ipnUsesLockedPaymentLookup() {
        bookingStatus(BookingStatus.CONFIRMED);

        service.handleVnpayIpn(successIpn());

        verify(paymentRepository).findByMerchantTransactionRefForUpdate("ref123");
        verify(paymentRepository, never()).findByMerchantTransactionRef(anyString());
    }

    // ---------- reconciliation (late success found by querydr) ----------

    @Test
    void reconciledPaymentForExpiredBookingRecordsTransactionAndRefunds() {
        bookingStatus(BookingStatus.EXPIRED);

        boolean applied = service.applyReconciledVnpayPayment(payment.getId(), "00", "00", "777");

        assertThat(applied).isTrue();
        assertThat(payment.getProviderTransactionId()).isEqualTo("777");
        assertPaymentTransactionRecordedAndRefunded();
    }

    @Test
    void reconciledPaymentIsNoOpWhenIpnAlreadyHandledIt() {
        payment.setStatus(PaymentStatus.PAID);
        bookingStatus(BookingStatus.CONFIRMED);

        boolean applied = service.applyReconciledVnpayPayment(payment.getId(), "00", "00", "777");

        assertThat(applied).isFalse();
        verify(paymentRepository, never()).save(any());
        verify(transactionRepository, never()).save(any());
        verify(bookingClient, never()).getBooking(anyString(), any());
    }

    // ---------- PAY-06: charges reported after we gave up, or not confirmed by VNPAY ----------

    @Test
    void successfulIpnForCancelledOrFailedPaymentIsRecordedAndRefunded() {
        payment.setStatus(PaymentStatus.PAYMENT_CANCELLED);
        bookingStatus(BookingStatus.EXPIRED);

        assertThat(service.handleVnpayIpn(successIpn()).get("RspCode")).isEqualTo("00");

        assertPaymentTransactionRecordedAndRefunded();
    }

    @Test
    void failedIpnForCancelledPaymentIsStillIgnored() {
        payment.setStatus(PaymentStatus.PAYMENT_CANCELLED);

        assertThat(service.handleVnpayIpn(ipn("24", "02")).get("RspCode")).isEqualTo("02");
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void suspectedFraudChargeStaysPendingAndAlertsAdminsOnce() {
        NotificationEventPublisher notifications = mock(NotificationEventPublisher.class);
        service = new PaymentService(paymentRepository, bookingClient, bookingMapper, userClient,
                serviceTokenProvider, transactionRepository, payoutRepository,
                eventPublisher, vnpayService, refundService, notifications);

        assertThat(service.handleVnpayIpn(ipn("07", "07")).get("RspCode")).isEqualTo("00");
        service.flagPaymentForVerification(payment.getId(), "00", "07");

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PAYMENT_PENDING);
        verify(notifications).publishAdminAlert(eq("PAYMENT_VERIFICATION_REQUIRED"), anyString(), anyString(), any());
        verify(bookingClient, never()).updateBookingStatus(anyString(), any(), any());
    }

    private static Map<String, String> ipn(String responseCode, String transactionStatus) {
        return Map.of("vnp_TxnRef", "ref123", "vnp_Amount", "50000000", "vnp_ResponseCode", responseCode,
                "vnp_TransactionStatus", transactionStatus, "vnp_TransactionNo", "777", "vnp_SecureHash", "x");
    }

    // ---------- PAY-07: checkout idempotency key reaches booking-service ----------

    @Test
    void checkoutForwardsIdempotencyKeyToBookingService() {
        UUID hostId = heldBooking();
        when(userClient.getDefaultPayoutAccount("Bearer service", hostId))
                .thenThrow(BusinessException.notFound("No verified payout account"));

        assertThatThrownBy(() -> service.checkout(new CheckoutRequest(), " key-1 "));

        verify(bookingClient).createBooking(anyString(), eq("key-1"), any());
        assertHoldReleased();
    }

    @Test
    void bookingConflictReturnsTheCheckoutCreatedByTheConcurrentRequest() {
        heldBooking();
        when(bookingClient.createBooking(anyString(), any(), any()))
                .thenThrow(BusinessException.conflict("Listing is not available for the selected dates"));
        when(paymentRepository.findByGuestIdAndCheckoutIdempotencyKey(any(), eq("key-1")))
                .thenReturn(Optional.empty(), Optional.of(payment));

        assertThat(service.checkout(new CheckoutRequest(), "key-1").getPaymentId()).isEqualTo(payment.getId());
    }

    @Test
    void failingDuplicateCheckoutDoesNotReleaseTheBookingItSharesWithTheWinner() {
        UUID hostId = heldBooking();
        when(userClient.getDefaultPayoutAccount("Bearer service", hostId))
                .thenThrow(BusinessException.downstream("user-service down"));
        when(paymentRepository.findByBookingId(bookingId)).thenReturn(Optional.of(payment));

        assertThatThrownBy(() -> service.checkout(new CheckoutRequest(), "key-1"));

        verify(bookingClient, never()).updateBookingStatus(anyString(), any(), any());
    }
}
