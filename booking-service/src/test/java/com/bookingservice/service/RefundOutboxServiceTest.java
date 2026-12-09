package com.bookingservice.service;

import com.bookingservice.dto.request.BookingRefundRequest;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.RefundOutboxRepository;
import com.bookingservice.repository.client.PaymentClient;
import com.bookingservice.security.ServiceTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Review finding A1: refunds are sent after commit, retried, and never sent with a user JWT. */
class RefundOutboxServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 21, 12, 0);

    private RefundOutboxRepository repository;
    private PaymentClient paymentClient;
    private RefundOutboxService service;

    @BeforeEach
    void setUp() {
        repository = mock(RefundOutboxRepository.class);
        paymentClient = mock(PaymentClient.class);
        ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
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
    void givesUpAfterMaxAttempts() {
        RefundOutbox row = due(RefundOutboxService.MAX_ATTEMPTS - 1);
        when(paymentClient.createBookingRefund(any(), any(), any())).thenThrow(new RuntimeException("timeout"));
        service.sendDue(NOW);
        assertThat(row.getStatus()).isEqualTo(RefundOutbox.Status.FAILED);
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
