package com.bookingservice.service;

import com.bookingservice.dto.request.BookingRefundRequest;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.RefundOutboxRepository;
import com.bookingservice.repository.client.PaymentClient;
import com.bookingservice.security.ServiceTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Review finding A1: refunds are sent after commit, retried, and never sent with a user JWT. */
class RefundOutboxServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 21, 12, 0);

    private RefundOutboxRepository repository;
    private PaymentClient paymentClient;
    private ServiceTokenProvider tokens;
    private RefundOutboxService service;

    @BeforeEach
    void setUp() {
        repository = mock(RefundOutboxRepository.class);
        paymentClient = mock(PaymentClient.class);
        tokens = mock(ServiceTokenProvider.class);
        when(tokens.bearerToken()).thenReturn("Bearer booking-service-token");
        service = new RefundOutboxService(repository, paymentClient, tokens);
    }

    private RefundOutbox due(int attempts) {
        RefundOutbox row = RefundOutbox.builder()
                .bookingId(UUID.randomUUID()).amount(new BigDecimal("750001")).reason("GUEST_CANCELLATION")
                .businessCause("CANCELLATION_QUOTE").businessCauseId(UUID.randomUUID())
                .nextAttemptAt(NOW).createdAt(NOW).attempts(attempts).build();
        when(repository.findDueForUpdate(eq(NOW), any())).thenReturn(List.of(row));
        return row;
    }

    @Test
    void sendsWithServiceTokenAndMarksSent() {
        RefundOutbox row = due(0);
        assertThat(service.sendDue(NOW)).isEqualTo(1);

        ArgumentCaptor<BookingRefundRequest> request = ArgumentCaptor.forClass(BookingRefundRequest.class);
        verify(paymentClient).createBookingRefund(eq("Bearer booking-service-token"), eq(row.getBookingId()), request.capture());
        assertThat(request.getValue().getBusinessCauseId()).isEqualTo(row.getBusinessCauseId());
        assertThat(request.getValue().getRefundAmount()).isEqualByComparingTo("750001");
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.SENT);
        assertThat(row.getSentAt()).isEqualTo(NOW);
        verify(repository).save(row);
    }

    @Test
    void duplicateAnswerFromPaymentMeansAlreadyRefunded() {
        RefundOutbox row = due(1);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(
                new BusinessException(HttpStatus.CONFLICT, "CONFLICT", "Refund already exists for business cause"));
        assertThat(service.sendDue(NOW)).isEqualTo(1);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.SENT);
    }

    @Test
    void otherClientErrorsFailPermanentlyWithoutRetry() {
        RefundOutbox row = due(0);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(
                new BusinessException(HttpStatus.CONFLICT, "CONFLICT", "Refund exceeds paid amount"));
        assertThat(service.sendDue(NOW)).isZero();
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.FAILED);
        assertThat(row.getLastError()).contains("exceeds");
    }

    @Test
    void transientErrorsAreRetriedWithBackoff() {
        RefundOutbox row = due(0);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(BusinessException.downstream("down"));
        assertThat(service.sendDue(NOW)).isZero();
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.PENDING);
        assertThat(row.getAttempts()).isEqualTo(1);
        assertThat(row.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void outageNeverTurnsIntoAFailedRefundAndBackoffIsCappedAtOneHour() {
        RefundOutbox row = due(500);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(new RuntimeException("timeout"));
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.PENDING);
        assertThat(row.getNextAttemptAt()).isEqualTo(NOW.plusHours(1));
    }

    @Test
    void handsTheRefundOverToPaymentServiceWhenTheProviderKeepsRejectingIt() {
        RefundOutbox row = due(RefundOutboxService.MAX_ATTEMPTS - 1);
        com.bookingservice.dto.response.RefundResponse failed = new com.bookingservice.dto.response.RefundResponse();
        failed.setStatus("FAILED");
        when(paymentClient.createBookingRefund(any(), any(), any())).thenReturn(failed);
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.SENT);
        assertThat(row.getLastError()).contains("payment-service as FAILED");
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 408, 425, 429, 503})
    void authAndThrottlingErrorsAreRetried(int status) {
        RefundOutbox row = due(RefundOutboxService.MAX_ATTEMPTS);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(
                new BusinessException(HttpStatus.valueOf(status), "X", "nope"));
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.PENDING);
        verify(tokens, status == 401 ? times(1) : never()).invalidate("Bearer booking-service-token");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 422})
    void rejectedRefundsFailPermanently(int status) {
        RefundOutbox row = due(0);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(
                new BusinessException(HttpStatus.valueOf(status), "X", "nope"));
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.FAILED);
    }

    @Test
    void identityProviderErrorIsRetriedEvenWhenItAnswers400() {
        RefundOutbox row = due(0);
        when(tokens.bearerToken()).thenThrow(BusinessException.badRequest("unauthorized_client"));
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.PENDING);
        verify(paymentClient, never()).createBookingRefund(any(), any(), any());
    }

    @Test
    void platformFeePartIsStoredAndSent() {
        service.enqueue(UUID.randomUUID(), new BigDecimal("1150000"), new BigDecimal("150000"), "R", "D",
                "CANCELLATION_QUOTE", UUID.randomUUID());
        ArgumentCaptor<RefundOutbox> stored = ArgumentCaptor.forClass(RefundOutbox.class);
        verify(repository).save(stored.capture());
        assertThat(stored.getValue().getPlatformFeeRefundAmount()).isEqualByComparingTo("150000");

        when(repository.findDueForUpdate(eq(NOW), any())).thenReturn(List.of(stored.getValue()));
        service.sendDue(NOW);
        ArgumentCaptor<BookingRefundRequest> request = ArgumentCaptor.forClass(BookingRefundRequest.class);
        verify(paymentClient).createBookingRefund(any(), any(), request.capture());
        assertThat(request.getValue().getPlatformFeeRefundAmount()).isEqualByComparingTo("150000");
    }

    @Test
    void refundWithoutFeePartSendsZeroAndCutsLongDetails() {
        service.enqueue(UUID.randomUUID(), BigDecimal.TEN, "R", "x".repeat(2100), "COMPLAINT_DECISION", UUID.randomUUID());
        ArgumentCaptor<RefundOutbox> stored = ArgumentCaptor.forClass(RefundOutbox.class);
        verify(repository).save(stored.capture());
        assertThat(stored.getValue().getPlatformFeeRefundAmount()).isEqualByComparingTo("0");
        assertThat(stored.getValue().getDetails()).hasSize(1000);
    }

    // ---------- refund overview (C4) ----------

    private RefundOutbox row(RefundOutbox.Status status, int attempts) {
        return RefundOutbox.builder().bookingId(UUID.randomUUID()).amount(new BigDecimal("500")).status(status)
                .attempts(attempts).build();
    }

    private RefundOutboxService.RefundOverview overview(List<RefundOutbox> rows, String remote, String refunded) {
        UUID bookingId = UUID.randomUUID();
        when(repository.findByBookingIdOrderByCreatedAtDesc(bookingId)).thenReturn(rows);
        if (remote == null) {
            doThrow(BusinessException.downstream("down")).when(paymentClient).getBookingRefundSummary(any(), any());
        } else {
            when(paymentClient.getBookingRefundSummary("Bearer booking-service-token", bookingId)).thenReturn(
                    new com.bookingservice.dto.response.RefundSummaryResponse(
                            bookingId, remote, new BigDecimal("500"), new BigDecimal(refunded)));
        }
        return service.getRefundOverview(bookingId);
    }

    @Test
    void overviewCombinesOutboxWithPaymentService() {
        var sent = List.of(row(RefundOutbox.Status.SENT, 1));
        assertThat(overview(List.of(), "NONE", "0").status()).isEqualTo("NONE");
        assertThat(overview(sent, "COMPLETED", "500").status()).isEqualTo("COMPLETED");
        assertThat(overview(sent, "COMPLETED", "500").refundedAmount()).isEqualByComparingTo("500");
        assertThat(overview(sent, "PENDING", "0").status()).isEqualTo("PENDING");
        assertThat(overview(sent, "FAILED", "0").status()).isEqualTo("FAILED");
        assertThat(overview(List.of(row(RefundOutbox.Status.FAILED, 3)), "NONE", "0").status()).isEqualTo("FAILED");
        // The same refund is known on both sides: it must not be counted twice.
        assertThat(overview(List.of(row(RefundOutbox.Status.PENDING, 1)), "FAILED", "0").requestedAmount())
                .isEqualByComparingTo("500");
    }

    @Test
    void overviewFallsBackToTheOutboxWhenPaymentServiceIsDown() {
        assertThat(overview(List.of(row(RefundOutbox.Status.SENT, 1)), null, null).status()).isEqualTo("PENDING");
        assertThat(overview(List.of(row(RefundOutbox.Status.FAILED, 1)), null, null).status()).isEqualTo("FAILED");
        assertThat(overview(List.of(), null, null).status()).isEqualTo("NONE");
    }

    // ---------- admin retry (C5) ----------

    private void authenticate(String role) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminRetryRequeuesOnlyFailedRows() {
        authenticate("ADMIN");
        UUID id = UUID.randomUUID();
        RefundOutbox failed = row(RefundOutbox.Status.FAILED, 10);
        when(repository.findByIdForUpdate(id)).thenReturn(Optional.of(failed));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(service.retryFailedRefund(id).status()).isEqualTo("PENDING");
        assertThat(failed.getAttempts()).isZero();
        assertThatThrownBy(() -> service.retryFailedRefund(id))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void refundOutboxAdminMethodsRejectOtherRoles() {
        authenticate("HOST");
        assertThatThrownBy(() -> service.retryFailedRefund(UUID.randomUUID()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Admin role");
        assertThatThrownBy(() -> service.getAdminRefundOutbox(RefundOutbox.Status.FAILED, 0, 20))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Admin role");
    }

    @Test
    void enqueueIsIdempotentAndSkipsZeroAmounts() {
        UUID cause = UUID.randomUUID();
        when(repository.existsByBusinessCauseAndBusinessCauseId("CANCELLATION_QUOTE", cause)).thenReturn(true);
        service.enqueue(UUID.randomUUID(), BigDecimal.TEN, "R", "D", "CANCELLATION_QUOTE", cause);
        service.enqueue(UUID.randomUUID(), BigDecimal.ZERO, "R", "D", "CANCELLATION_QUOTE", UUID.randomUUID());
        verify(repository, never()).save(any());
        verify(paymentClient, never()).createBookingRefund(any(), any(), any());
    }

    @Test
    void failedRefundStatusInResponseTriggersRetryInsteadOfMarkingSent() {
        RefundOutbox row = due(0);
        com.bookingservice.dto.response.RefundResponse failed = new com.bookingservice.dto.response.RefundResponse();
        failed.setStatus("FAILED");
        failed.setFailureReason("VNPAY temporary rejection");
        when(paymentClient.createBookingRefund(any(), any(), any())).thenReturn(failed);

        assertThat(service.sendDue(NOW)).isZero();
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.PENDING);
        assertThat(row.getAttempts()).isEqualTo(1);
        assertThat(row.getLastError()).contains("VNPAY temporary rejection");
    }

    @Test
    void enqueueMustJoinTheCallersTransaction() throws Exception {
        var annotation = RefundOutboxService.class
                .getMethod("enqueue", UUID.class, BigDecimal.class, String.class, String.class, String.class, UUID.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertThat(annotation.propagation()).isEqualTo(org.springframework.transaction.annotation.Propagation.MANDATORY);
    }
}
