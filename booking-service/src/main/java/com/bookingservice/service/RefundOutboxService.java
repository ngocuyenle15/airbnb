package com.bookingservice.service;

import com.bookingservice.constant.TextLimits;
import com.bookingservice.dto.request.BookingRefundRequest;
import com.bookingservice.dto.response.RefundOutboxResponse;
import com.bookingservice.dto.response.RefundResponse;
import com.bookingservice.dto.response.RefundSummaryResponse;
import com.bookingservice.entity.RefundOutbox;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.RefundOutboxRepository;
import com.bookingservice.repository.client.PaymentClient;
import com.bookingservice.security.ServiceRoles;
import com.bookingservice.security.ServiceTokenProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Sends refunds to payment-service AFTER the cancellation transaction has committed (A1).
 */
@Service
@Slf4j
public class RefundOutboxService {

    /** Attempts before a refund that the payment provider keeps rejecting is handed to an operator. */
    static final int MAX_ATTEMPTS = 10;
    static final int BATCH_SIZE = 50;
    /** payment-service answers 409 with this message when (businessCause, businessCauseId) exists. */
    static final String ALREADY_EXISTS_MARKER = "already exists";
    private static final Set<HttpStatus> PERMANENT_ERRORS = Set.of(
            HttpStatus.BAD_REQUEST, HttpStatus.NOT_FOUND, HttpStatus.CONFLICT, HttpStatus.valueOf(422));
    private static final List<RefundOutbox.Status> UNSENT_STATUSES =
            List.of(RefundOutbox.Status.PENDING, RefundOutbox.Status.FAILED);

    private final RefundOutboxRepository repository;
    private final PaymentClient paymentClient;
    private final ServiceTokenProvider serviceTokenProvider;
    private final TransactionTemplate transactionTemplate;

    public RefundOutboxService(
            RefundOutboxRepository repository,
            PaymentClient paymentClient,
            ServiceTokenProvider serviceTokenProvider
    ) {
        this(repository, paymentClient, serviceTokenProvider, null);
    }

    @Autowired
    public RefundOutboxService(
            RefundOutboxRepository repository,
            PaymentClient paymentClient,
            ServiceTokenProvider serviceTokenProvider,
            TransactionTemplate transactionTemplate
    ) {
        this.repository = repository;
        this.paymentClient = paymentClient;
        this.serviceTokenProvider = serviceTokenProvider;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public List<RefundOutbox> findByBookingId(UUID bookingId) {
        if (bookingId == null) {
            return List.of();
        }
        return repository.findByBookingIdOrderByCreatedAtDesc(bookingId);
    }

    /** True while a refund of this booking has not been accepted by payment-service (still queued, or given up). */
    @Transactional(readOnly = true)
    public boolean hasUnsentRefund(UUID bookingId) {
        return bookingId != null && repository.existsByBookingIdAndStatusIn(bookingId, UNSENT_STATUSES);
    }

    @Transactional(readOnly = true)
    public List<RefundOutboxResponse> getAdminRefundOutbox(RefundOutbox.Status status, int page, int size) {
        requireAdmin();
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200)));
        return repository.findByStatusOrderByCreatedAtDescIdDesc(status, pageable).stream()
                .map(RefundOutboxResponse::from)
                .toList();
    }

    /** Puts a given-up refund back in the queue; the scheduler sends it. payment-service de-duplicates resends. */
    @Transactional
    public RefundOutboxResponse retryFailedRefund(UUID id) {
        requireAdmin();
        RefundOutbox row = repository.findByIdForUpdate(id)
                .orElseThrow(() -> BusinessException.notFound("Refund request not found"));
        if (row.getStatus() != RefundOutbox.Status.FAILED) {
            throw BusinessException.conflict("Only failed refund requests can be retried");
        }
        row.setStatus(RefundOutbox.Status.PENDING);
        row.setAttempts(0);
        row.setNextAttemptAt(LocalDateTime.now(BookingService.BUSINESS_ZONE));
        return RefundOutboxResponse.from(repository.save(row));
    }

    private void requireAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Jwt jwt = authentication != null && authentication.getPrincipal() instanceof Jwt token ? token : null;
        if (!ServiceRoles.isAdmin(jwt)) {
            throw BusinessException.forbidden("Admin role is required");
        }
    }

    /**
     * Refund state of a booking for the UI: what is still in this outbox combined with what
     * payment-service knows. Deliberately NOT @Transactional: it makes an HTTP call.
     */
    public RefundOverview getRefundOverview(UUID bookingId) {
        List<RefundOutbox> rows = repository.findByBookingIdOrderByCreatedAtDesc(bookingId);
        BigDecimal queued = rows.stream().map(RefundOutbox::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean failed = rows.stream().anyMatch(row -> row.getStatus() == RefundOutbox.Status.FAILED);
        boolean pending = rows.stream().anyMatch(row -> row.getStatus() == RefundOutbox.Status.PENDING);
        boolean nothingSentYet = !rows.isEmpty() && rows.stream()
                .allMatch(row -> row.getStatus() == RefundOutbox.Status.PENDING && row.getAttempts() == 0);
        if (nothingSentYet) {
            return new RefundOverview("PENDING", queued, BigDecimal.ZERO);
        }

        RefundSummaryResponse remote = fetchRefundSummary(bookingId);
        if (remote == null) {
            // Payment-service did not answer: a refund that was handed over is at least in progress.
            String status = failed ? "FAILED" : rows.isEmpty() ? "NONE" : "PENDING";
            return new RefundOverview(status, queued, BigDecimal.ZERO);
        }
        String status;
        if (failed || "FAILED".equals(remote.status())) {
            status = "FAILED";
        } else if (pending || "PENDING".equals(remote.status())) {
            status = "PENDING";
        } else {
            status = remote.status();
        }
        BigDecimal remoteRequested = remote.requestedAmount() != null ? remote.requestedAmount() : BigDecimal.ZERO;
        // max, not sum: a row that is being retried can already exist in payment-service.
        return new RefundOverview(status, queued.max(remoteRequested),
                remote.refundedAmount() != null ? remote.refundedAmount() : BigDecimal.ZERO);
    }

    private RefundSummaryResponse fetchRefundSummary(UUID bookingId) {
        try {
            RefundSummaryResponse summary = paymentClient.getBookingRefundSummary(
                    serviceTokenProvider.bearerToken(), bookingId);
            return summary != null && summary.status() != null ? summary : null;
        } catch (RuntimeException exception) {
            log.warn("Failed to fetch refund summary for booking {}: {}", bookingId, exception.getMessage());
            return null;
        }
    }

    /** status: NONE, PENDING, COMPLETED or FAILED. */
    public record RefundOverview(String status, BigDecimal requestedAmount, BigDecimal refundedAmount) {
    }

    @Transactional(readOnly = true)
    public BigDecimal sumActivePlatformFeeRefundByBookingId(UUID bookingId) {
        BigDecimal sum = bookingId == null ? null : repository.sumActivePlatformFeeRefundByBookingId(bookingId);
        return sum == null ? BigDecimal.ZERO : sum;
    }

    @Transactional(readOnly = true)
    public BigDecimal sumActiveRefundAmountByBookingId(UUID bookingId) {
        if (bookingId == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal sum = repository.sumActiveRefundAmountByBookingId(bookingId);
        return sum == null ? BigDecimal.ZERO : sum;
    }

    /** Refund that keeps the platform fee (complaint and admin partial refunds). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID bookingId, BigDecimal amount, String reason, String details,
                        String businessCause, UUID businessCauseId) {
        enqueue(bookingId, amount, BigDecimal.ZERO, reason, details, businessCause, businessCauseId);
    }

    /**
     * Must join the caller's transaction: the refund is recorded only if the cancellation commits.
     *
     * @param platformFeeRefundAmount part of {@code amount} that gives back the platform fee
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID bookingId, BigDecimal amount, BigDecimal platformFeeRefundAmount, String reason,
                        String details, String businessCause, UUID businessCauseId) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        if (repository.existsByBusinessCauseAndBusinessCauseId(businessCause, businessCauseId)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(BookingService.BUSINESS_ZONE);
        repository.save(RefundOutbox.builder()
                .bookingId(bookingId)
                .amount(amount)
                .platformFeeRefundAmount(platformFeeRefundAmount)
                .reason(reason)
                .details(TextLimits.truncate(details, TextLimits.REFUND_DETAILS))
                .businessCause(businessCause)
                .businessCauseId(businessCauseId)
                .nextAttemptAt(now)
                .createdAt(now)
                .build());
    }

    /**
     * Sends due refunds WITHOUT holding a single DB transaction across remote HTTP calls.
     * Each due row is claimed (pushed forward temporarily) in a short DB transaction, dispatched
     * to payment-service outside any DB transaction, and persisted in its own short DB transaction.
     * Returns how many rows reached SENT.
     */
    public int sendDue(LocalDateTime now) {
        List<RefundOutbox> dueRows = claimDueRows(now);
        int sent = 0;
        for (RefundOutbox row : dueRows) {
            if (dispatchAndRecord(row, now)) {
                sent++;
            }
        }
        return sent;
    }

    private List<RefundOutbox> claimDueRows(LocalDateTime now) {
        if (transactionTemplate == null) {
            return repository.findDueForUpdate(now, PageRequest.of(0, BATCH_SIZE));
        }
        List<RefundOutbox> claimed = transactionTemplate.execute(status -> {
            List<RefundOutbox> rows = repository.findDueForUpdate(now, PageRequest.of(0, BATCH_SIZE));
            // Lease each claimed row for 2 minutes so another replica does not pick it up while HTTP is in flight.
            LocalDateTime leaseUntil = now.plusMinutes(2);
            for (RefundOutbox row : rows) {
                row.setNextAttemptAt(leaseUntil);
                repository.save(row);
            }
            return rows;
        });
        return claimed == null ? List.of() : claimed;
    }

    private boolean dispatchAndRecord(RefundOutbox row, LocalDateTime now) {
        boolean reachedSent = send(row, now);
        if (transactionTemplate == null) {
            repository.save(row);
        } else {
            transactionTemplate.executeWithoutResult(status -> repository.save(row));
        }
        return reachedSent;
    }

    private boolean send(RefundOutbox row, LocalDateTime now) {
        row.setAttempts(row.getAttempts() + 1);
        String bearerToken;
        try {
            bearerToken = serviceTokenProvider.bearerToken();
        } catch (RuntimeException exception) {
            // The refund itself was never judged, whatever status the identity provider answered with.
            retryLater(row, now, "no service token: " + exception.getMessage());
            return false;
        }
        try {
            RefundResponse response = paymentClient.createBookingRefund(
                    bearerToken,
                    row.getBookingId(),
                    BookingRefundRequest.builder()
                            .refundAmount(row.getAmount())
                            .refundReason(row.getReason())
                            .refundDetails(row.getDetails())
                            .businessCause(row.getBusinessCause())
                            .businessCauseId(row.getBusinessCauseId())
                            .platformFeeRefundAmount(row.getPlatformFeeRefundAmount())
                            .build());
            if (response != null && "FAILED".equalsIgnoreCase(response.getStatus())) {
                String reason = response.getFailureReason() != null && !response.getFailureReason().isBlank()
                        ? response.getFailureReason()
                        : "payment-service reported refund FAILED";
                if (row.getAttempts() >= MAX_ATTEMPTS) {
                    // The provider keeps refusing it, but payment-service has the refund on record as FAILED: it
                    // holds the host payout, alerts and lets an admin resolve it. Keeping a second FAILED here
                    // would never learn about that resolution and would block the payout for good.
                    log.error("Refund {} for booking {} left to payment-service after {} rejected attempts: {}",
                            row.getBusinessCauseId(), row.getBookingId(), row.getAttempts(), reason);
                    markSent(row, now, truncate("handed over to payment-service as FAILED: " + reason));
                } else {
                    retryLater(row, now, reason);
                }
                return false;
            }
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
            if (status != null && PERMANENT_ERRORS.contains(status)) {
                // payment-service judged this refund: retrying cannot succeed. Needs an operator
                // (GET /admin/refund-outbox). 401/403/408/425/429 say nothing about the refund.
                fail(row, exception.getMessage());
                return false;
            }
            if (status == HttpStatus.UNAUTHORIZED) {
                serviceTokenProvider.invalidate(bearerToken);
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

    /** No attempt limit: an outage must never turn into a refund the guest does not get. */
    private void retryLater(RefundOutbox row, LocalDateTime now, String error) {
        long backoffSeconds = Math.min(3600, 30L * (1L << Math.min(row.getAttempts() - 1, 7)));
        row.setNextAttemptAt(now.plus(Duration.ofSeconds(backoffSeconds)));
        row.setLastError(truncate(error));
        if (row.getAttempts() >= MAX_ATTEMPTS) {
            log.error("Refund {} for booking {} still not sent after {} attempts; next try in {}s: {}",
                    row.getBusinessCauseId(), row.getBookingId(), row.getAttempts(), backoffSeconds, error);
            return;
        }
        log.warn("Refund {} for booking {} will be retried in {}s: {}", row.getBusinessCauseId(), row.getBookingId(), backoffSeconds, error);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
