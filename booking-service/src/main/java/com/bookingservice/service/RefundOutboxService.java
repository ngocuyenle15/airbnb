package com.bookingservice.service;

import com.bookingservice.dto.request.BookingRefundRequest;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.RefundOutboxRepository;
import com.bookingservice.repository.client.PaymentClient;
import com.bookingservice.security.ServiceTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Sends refunds to payment-service AFTER the cancellation transaction has committed (A1).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundOutboxService {

    static final int MAX_ATTEMPTS = 10;
    static final int BATCH_SIZE = 50;
    /** payment-service answers 409 with this message when (businessCause, businessCauseId) exists. */
    static final String ALREADY_EXISTS_MARKER = "already exists";

    private final RefundOutboxRepository repository;
    private final PaymentClient paymentClient;
    private final ServiceTokenProvider serviceTokenProvider;

    /**
     * Must join the caller's transaction: the refund is recorded only if the cancellation commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID bookingId, BigDecimal amount, String reason, String details,
                        String businessCause, UUID businessCauseId) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        if (repository.existsByBusinessCauseAndBusinessCauseId(businessCause, businessCauseId)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        repository.save(RefundOutbox.builder()
                .bookingId(bookingId)
                .amount(amount)
                .reason(reason)
                .details(details)
                .businessCause(businessCause)
                .businessCauseId(businessCauseId)
                .nextAttemptAt(now)
                .createdAt(now)
                .build());
    }

    /** Sends due refunds. Returns how many rows reached SENT. */
    @Transactional
    public int sendDue(LocalDateTime now) {
        int sent = 0;
        for (RefundOutbox row : repository.findDueForUpdate(now, PageRequest.of(0, BATCH_SIZE))) {
            if (send(row, now)) {
                sent++;
            }
            repository.save(row);
        }
        return sent;
    }

    private boolean send(RefundOutbox row, LocalDateTime now) {
        row.setAttempts(row.getAttempts() + 1);
        try {
            paymentClient.createBookingRefund(
                    serviceTokenProvider.bearerToken(),
                    row.getBookingId(),
                    BookingRefundRequest.builder()
                            .refundAmount(row.getAmount())
                            .refundReason(row.getReason())
                            .refundDetails(row.getDetails())
                            .businessCause(row.getBusinessCause())
                            .businessCauseId(row.getBusinessCauseId())
                            .build());
            markSent(row, now, null);
            return true;
        } catch (BusinessException exception) {
            HttpStatus status = exception.getStatus();
            if (status == HttpStatus.CONFLICT && exception.getMessage() != null
                    && exception.getMessage().contains(ALREADY_EXISTS_MARKER)) {
                // A previous attempt reached payment-service but its answer was lost: already done.
                markSent(row, now, "already existed in payment-service");
                return true;
            }
            if (status != null && status.is4xxClientError()) {
                // Permanent: retrying cannot succeed. Needs an operator (visible in refund_outbox).
                fail(row, exception.getMessage());
                return false;
            }
            retryLater(row, now, exception.getMessage());
            return false;
        } catch (RuntimeException exception) {
            retryLater(row, now, exception.getMessage());
            return false;
        }
    }

    private void markSent(RefundOutbox row, LocalDateTime now, String note) {
        row.setStatus(RefundOutbox.Status.SENT);
        row.setSentAt(now);
        row.setLastError(note);
    }

    private void fail(RefundOutbox row, String error) {
        row.setStatus(RefundOutbox.Status.FAILED);
        row.setLastError(truncate(error));
        log.error("Refund {} for booking {} failed permanently: {}", row.getBusinessCauseId(), row.getBookingId(), error);
    }

    private void retryLater(RefundOutbox row, LocalDateTime now, String error) {
        if (row.getAttempts() >= MAX_ATTEMPTS) {
            fail(row, "gave up after " + row.getAttempts() + " attempts: " + error);
            return;
        }
        long backoffSeconds = Math.min(3600, 30L * (1L << Math.min(row.getAttempts() - 1, 7)));
        row.setNextAttemptAt(now.plus(Duration.ofSeconds(backoffSeconds)));
        row.setLastError(truncate(error));
        log.warn("Refund {} for booking {} will be retried in {}s: {}", row.getBusinessCauseId(), row.getBookingId(), backoffSeconds, error);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
