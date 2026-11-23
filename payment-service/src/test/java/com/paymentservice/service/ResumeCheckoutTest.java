package com.paymentservice.service;

import com.paymentservice.dto.response.CheckoutResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.BookingMapper;
import com.paymentservice.repository.PaymentAuditLogRepository;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.BookingClient;
import com.paymentservice.repository.client.UserClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** B1: "Pay now" on a held booking reuses its payment link and never creates a new booking. */
class ResumeCheckoutTest {
    PaymentRepository paymentRepository = mock(PaymentRepository.class);
    BookingClient bookingClient = mock(BookingClient.class);
    PaymentService service = new PaymentService(paymentRepository, bookingClient, mock(BookingMapper.class),
            mock(UserClient.class), mock(ServiceTokenProvider.class), mock(TransactionRepository.class),
            mock(PayoutRepository.class), mock(PaymentAuditLogRepository.class), mock(PaymentEventPublisher.class),
            mock(VnpayService.class), mock(RefundService.class));

    UUID guest = UUID.randomUUID();
    UUID bookingId = UUID.randomUUID();
    Payment payment;

    @BeforeEach
    void setUp() {
        payment = Payment.builder().id(UUID.randomUUID()).bookingId(bookingId).guestId(guest)
                .provider("VNPAY").merchantTransactionRef("ref").amount(500_000L).currency("vnd")
                .status(PaymentStatus.PAYMENT_PENDING).paymentUrl("https://sandbox.vnpayment.vn/pay?x=1")
                .expiresAt(LocalDateTime.now().plusMinutes(5)).build();
        when(paymentRepository.findByBookingId(bookingId)).thenReturn(Optional.of(payment));
        authenticateAs(guest);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(UUID subject) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(subject.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    private void assertStatus(HttpStatus status) {
        assertThatThrownBy(() -> service.resumeCheckout(bookingId))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus()).isEqualTo(status));
    }

    @Test
    void ownerGetsExistingLinkWithoutCreatingBooking() {
        CheckoutResponse response = service.resumeCheckout(bookingId);

        assertThat(response.getPaymentUrl()).isEqualTo(payment.getPaymentUrl());
        assertThat(response.getBookingId()).isEqualTo(bookingId);
        assertThat(response.getPaymentId()).isEqualTo(payment.getId());
        verifyNoInteractions(bookingClient);
    }

    @Test
    void otherUserGetsNotFound() {
        authenticateAs(UUID.randomUUID());
        assertStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void unknownBookingGetsNotFound() {
        when(paymentRepository.findByBookingId(any())).thenReturn(Optional.empty());
        assertStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void paidBookingCannotBeResumed() {
        payment.setStatus(PaymentStatus.PAID);
        assertStatus(HttpStatus.CONFLICT);
    }

    @Test
    void expiredLinkCannotBeResumed() {
        payment.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertStatus(HttpStatus.CONFLICT);
    }

    // Payment status: only guest, host or admin may read it; others get 404.
    @Test
    void paymentStatusIsVisibleToGuestHostAndAdminOnly() {
        UUID host = UUID.randomUUID();
        payment.setHostId(host);
        when(paymentRepository.findById(payment.getId())).thenReturn(Optional.of(payment));

        assertThat(service.getPaymentStatus(payment.getId()).bookingId()).isEqualTo(bookingId);
        authenticateAs(host);
        assertThat(service.getPaymentStatus(payment.getId()).paymentId()).isEqualTo(payment.getId());

        Jwt admin = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("realm_access", java.util.Map.of("roles", java.util.List.of("ADMIN"))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(admin, null));
        assertThat(service.getPaymentStatus(payment.getId())).isNotNull();

        authenticateAs(UUID.randomUUID());
        assertThatThrownBy(() -> service.getPaymentStatus(payment.getId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void missingLinkCannotBeResumed() {
        payment.setPaymentUrl(null);
        assertStatus(HttpStatus.CONFLICT);
    }
}
