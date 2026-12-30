package com.paymentservice.service;

import com.paymentservice.config.ClockConfig;
import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.request.CreateBookingRequest;
import com.paymentservice.dto.request.UpdateBookingStatusRequest;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.dto.response.CheckoutResponse;
import com.paymentservice.dto.response.CreateBookingResponse;
import com.paymentservice.dto.response.PaymentStatusResponse;
import com.paymentservice.entity.Payment;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.event.PaymentSucceededEvent;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.BookingMapper;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.BookingClient;
import com.paymentservice.repository.client.UserClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@Slf4j
public class PaymentService {
    private static final long DEFAULT_PLATFORM_FEE_PERCENT = 15L;
    /** Prefix of payment.failureMessage while VNPAY's charge is unverified; also makes the alert one-off. */
    static final String VERIFICATION_REQUIRED = "VERIFICATION_REQUIRED";
    static final java.time.Duration VNPAY_LINK_SAFETY_MARGIN = java.time.Duration.ofMinutes(3);
    static final java.time.Duration MIN_LINK_LIFETIME = java.time.Duration.ofMinutes(1);

    private final PaymentRepository paymentRepository;
    private final BookingClient bookingServiceClient;
    private final BookingMapper bookingMapper;
    private final UserClient userClient;
    private final ServiceTokenProvider serviceTokenProvider;
    private final TransactionRepository transactionRepository;
    private final PayoutRepository payoutRepository;
    private final PaymentEventPublisher eventPublisher;
    private final VnpayService vnpayService;
    private final RefundService refundService;
    private final NotificationEventPublisher notificationEventPublisher;

    public PaymentService(
            PaymentRepository paymentRepository,
            BookingClient bookingServiceClient,
            BookingMapper bookingMapper,
            UserClient userClient,
            ServiceTokenProvider serviceTokenProvider,
            TransactionRepository transactionRepository,
            PayoutRepository payoutRepository,
            PaymentEventPublisher eventPublisher,
            VnpayService vnpayService,
            RefundService refundService
    ) {
        this(paymentRepository, bookingServiceClient, bookingMapper, userClient, serviceTokenProvider,
                transactionRepository, payoutRepository, eventPublisher, vnpayService, refundService, null);
    }

    @Autowired
    public PaymentService(
            PaymentRepository paymentRepository,
            BookingClient bookingServiceClient,
            BookingMapper bookingMapper,
            UserClient userClient,
            ServiceTokenProvider serviceTokenProvider,
            TransactionRepository transactionRepository,
            PayoutRepository payoutRepository,
            PaymentEventPublisher eventPublisher,
            VnpayService vnpayService,
            RefundService refundService,
            NotificationEventPublisher notificationEventPublisher
    ) {
        this.paymentRepository = paymentRepository;
        this.bookingServiceClient = bookingServiceClient;
        this.bookingMapper = bookingMapper;
        this.userClient = userClient;
        this.serviceTokenProvider = serviceTokenProvider;
        this.transactionRepository = transactionRepository;
        this.payoutRepository = payoutRepository;
        this.eventPublisher = eventPublisher;
        this.vnpayService = vnpayService;
        this.refundService = refundService;
        this.notificationEventPublisher = notificationEventPublisher;
    }

    /**
     * B10: the booking (calendar hold) is created before these checks. When checkout cannot
     * continue, release the hold immediately instead of keeping the dates blocked until expiry.
     * Best effort: the expiry scheduler remains the fallback.
     */
    void releaseHeldBooking(UUID bookingId, String reason) {
        try {
            bookingServiceClient.updateBookingStatus(serviceTokenProvider.bearerToken(), bookingId,
                    com.paymentservice.dto.request.UpdateBookingStatusRequest.builder()
                            .status(com.paymentservice.dto.request.BookingStatus.EXPIRED)
                            .build());
        } catch (RuntimeException exception) {
            log.warn("Could not release booking {} after failed checkout ({}): {}", bookingId, reason, exception.getMessage());
        }
    }

    public CheckoutResponse checkout(CheckoutRequest request, String idempotencyKey) {
        return checkout(request, idempotencyKey, "127.0.0.1");
    }

    public CheckoutResponse checkout(CheckoutRequest request, String idempotencyKey, String ipAddress) {
        Jwt jwt = currentJwt();
        UUID guestId = UUID.fromString(jwt.getSubject());
        String checkoutKey = idempotencyKey == null || idempotencyKey.isBlank()
                ? null : idempotencyKey.trim();
        if (checkoutKey != null) {
            Payment existing = paymentRepository
                    .findByGuestIdAndCheckoutIdempotencyKey(guestId, checkoutKey).orElse(null);
            if (existing != null) {
                return toCheckoutResponse(existing);
            }
        }

        CreateBookingRequest bookingRequest = bookingMapper.toCreateBookingRequest(request);
        String normalizedCurrency = request.getCurrency() == null || request.getCurrency().isBlank()
                ? "VND"
                : request.getCurrency().trim().toUpperCase(Locale.ROOT);
        bookingRequest.setCurrency(normalizedCurrency);
        CreateBookingResponse booking;
        try {
            booking = bookingServiceClient.createBooking(
                    "Bearer " + jwt.getTokenValue(), checkoutKey, bookingRequest);
        } catch (BusinessException exception) {
            // PAY-07: a concurrent request with the same key may have finished in the meantime.
            if (checkoutKey != null && exception.getStatus() == org.springframework.http.HttpStatus.CONFLICT) {
                Payment winner = paymentRepository
                        .findByGuestIdAndCheckoutIdempotencyKey(guestId, checkoutKey).orElse(null);
                if (winner != null) {
                    return toCheckoutResponse(winner);
                }
            }
            throw exception;
        }
        UUID bookingId = booking.getBookingId();
        UUID hostId = UUID.fromString(booking.getHostId());

        // B10: the booking (calendar hold) already exists. ANY failure below must release it,
        // otherwise the dates stay blocked until expiry with nobody able to pay.
        try {
            var payoutAccount = fetchVerifiedPayoutAccount(hostId);
            if (payoutAccount == null || payoutAccount.getId() == null) {
                throw BusinessException.conflict("Host does not have a verified payout account");
            }
            if (!"VND".equalsIgnoreCase(booking.getCurrency())) {
                throw BusinessException.unprocessable("VNPAY Sandbox checkout currently supports VND only");
            }

            long amount = booking.getTotalAmount();
            long platformFee = resolvePlatformFee(booking, amount);
            long hostAmount = Math.max(0L, amount - platformFee);
            String transactionRef = UUID.randomUUID().toString().replace("-", "");
            LocalDateTime now = LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE);
            LocalDateTime holdExpiresAt = booking.getExpiresAt() == null
                    ? now.plusMinutes(15) : booking.getExpiresAt();
            // B2: the VNPAY link must expire before the booking hold, otherwise the guest can pay
            // after booking-service already released the dates.
            LocalDateTime expiresAt = vnpayLinkExpiry(holdExpiresAt, now);

            // Generate VNPAY URL using the exact same providerCreatedAt timestamp stored on Payment,
            // BEFORE persisting Payment so downstream errors never leave an orphan PAYMENT_PENDING row.
            String paymentUrl = vnpayService.createPaymentUrl(
                    transactionRef, amount, "Thanh toan booking " + bookingId, ipAddress, expiresAt, now);

            Payment payment;
            try {
                payment = paymentRepository.save(Payment.builder()
                        .bookingId(bookingId)
                        .guestId(guestId)
                        .hostId(hostId)
                        .provider("VNPAY")
                        .merchantTransactionRef(transactionRef)
                        .checkoutIdempotencyKey(checkoutKey)
                        .amount(amount)
                        .platformFeeAmount(platformFee)
                        .hostAmount(hostAmount)
                        .currency("VND")
                        .status(PaymentStatus.PAYMENT_PENDING)
                        .paymentUrl(paymentUrl)
                        .expiresAt(expiresAt)
                        .providerCreatedAt(now)
                        .build());
            } catch (DataIntegrityViolationException dup) {
                if (checkoutKey != null) {
                    Payment winner = paymentRepository
                            .findByGuestIdAndCheckoutIdempotencyKey(guestId, checkoutKey)
                            .orElse(null);
                    if (winner != null) {
                        // booking-service answers both requests of one key with the same booking.
                        if (!bookingId.equals(winner.getBookingId())) {
                            releaseHeldBooking(bookingId, "Concurrent duplicate checkout idempotency key");
                        }
                        return toCheckoutResponse(winner);
                    }
                }
                throw dup;
            }

            audit("VNPAY_PAYMENT_URL_CREATED", null, "SUCCESS",
                    Map.of("bookingId", bookingId.toString(), "transactionRef", transactionRef));
            return CheckoutResponse.builder()
                    .bookingId(bookingId)
                    .paymentId(payment.getId())
                    .provider("VNPAY")
                    .merchantTransactionRef(transactionRef)
                    .paymentUrl(paymentUrl)
                    .totalAmount(amount)
                    .currency("VND")
                    .paymentStatus(PaymentStatus.PAYMENT_PENDING)
                    .expiresAt(expiresAt)
                    .message("Booking created. Continue payment on VNPAY Sandbox.")
                    .build();
        } catch (RuntimeException exception) {
            // With an idempotency key the booking may be shared with a request that succeeded.
            if (checkoutKey == null || paymentRepository.findByBookingId(bookingId).isEmpty()) {
                releaseHeldBooking(bookingId, exception.getMessage());
            }
            throw exception;
        }
    }

    /** user-service answers 404 when the host has no VERIFIED payout account. */
    private com.paymentservice.dto.response.HostPayoutAccountResponse fetchVerifiedPayoutAccount(UUID hostId) {
        try {
            return userClient.getDefaultPayoutAccount(serviceTokenProvider.bearerToken(), hostId).getData();
        } catch (BusinessException exception) {
            // FeignConfig decodes downstream 4xx into BusinessException.
            if (exception.getStatus() == org.springframework.http.HttpStatus.NOT_FOUND) {
                return null;
            }
            throw exception;
        }
    }

    /**
     * B2: expiry of the VNPAY payment link = booking hold expiry minus a safety margin (covers IPN
     * latency and clock skew between services). Never earlier than {@code now + MIN_LINK_LIFETIME}
     * so the guest always gets a usable link; in that degenerate case (hold almost over) a late
     * payment is still handled safely by the automatic refund in {@link #recordSuccessfulPayment}.
     */
    static LocalDateTime vnpayLinkExpiry(LocalDateTime holdExpiresAt, LocalDateTime now) {
        LocalDateTime candidate = holdExpiresAt.minus(VNPAY_LINK_SAFETY_MARGIN);
        LocalDateTime floor = now.plus(MIN_LINK_LIFETIME);
        return candidate.isBefore(floor) ? floor : candidate;
    }

    /**
     * B1: "Pay now" on a PENDING_PAYMENT booking must reuse that booking's own VNPAY link instead
     * of going through {@link #checkout}, which would create a second booking/calendar hold.
     * Only the guest who owns the payment may resume it; other callers get 404 so booking ids
     * cannot be probed.
     */
    @Transactional(readOnly = true)
    public CheckoutResponse resumeCheckout(UUID bookingId) {
        // 401/403 for a missing or non-UUID subject, never a 500.
        UUID guestId = com.paymentservice.security.CallerIdentity.requireUserId(currentJwt());
        Payment payment = paymentRepository.findByBookingId(bookingId)
                .filter(existing -> guestId.equals(existing.getGuestId()))
                .orElseThrow(() -> BusinessException.notFound("Payment not found"));
        if (payment.getStatus() != PaymentStatus.PAYMENT_PENDING) {
            throw BusinessException.conflict("This booking is not awaiting payment");
        }
        if (payment.getPaymentUrl() == null || payment.getPaymentUrl().isBlank()
                || payment.getExpiresAt() == null
                || !payment.getExpiresAt().isAfter(LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE))) {
            throw BusinessException.conflict("The payment link for this booking has expired");
        }
        CheckoutResponse response = toCheckoutResponse(payment);
        response.setMessage("Existing payment link returned for this booking.");
        return response;
    }

    private CheckoutResponse toCheckoutResponse(Payment payment) {
        return CheckoutResponse.builder()
                .bookingId(payment.getBookingId())
                .paymentId(payment.getId())
                .provider(payment.getProvider())
                .merchantTransactionRef(payment.getMerchantTransactionRef())
                .paymentUrl(payment.getPaymentUrl())
                .totalAmount(payment.getAmount())
                .currency(payment.getCurrency() == null ? "VND" : payment.getCurrency().toUpperCase())
                .paymentStatus(payment.getStatus())
                .expiresAt(payment.getExpiresAt())
                .message("Existing checkout returned for the same idempotency key.")
                .build();
    }

    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public Map<String, String> handleVnpayIpn(Map<String, String> params) {
        if (!vnpayService.verify(params)) {
            return Map.of("RspCode", "97", "Message", "Invalid checksum");
        }
        String transactionRef = params.get("vnp_TxnRef");
        // Locked: serialises a (retried) IPN with the reconciliation job for the same payment.
        Payment payment = paymentRepository.findByMerchantTransactionRefForUpdate(transactionRef).orElse(null);
        if (payment == null) {
            return Map.of("RspCode", "01", "Message", "Order not found");
        }

        long callbackAmount;
        try {
            callbackAmount = Long.parseLong(params.getOrDefault("vnp_Amount", "0"));
        } catch (NumberFormatException exception) {
            return Map.of("RspCode", "04", "Message", "Invalid amount");
        }
        if (callbackAmount != Math.multiplyExact(payment.getAmount(), 100L)) {
            return Map.of("RspCode", "04", "Message", "Invalid amount");
        }
        if (payment.getStatus() == PaymentStatus.PAID) {
            return Map.of("RspCode", "02", "Message", "Order already confirmed");
        }
        boolean succeeded = "00".equals(params.get("vnp_ResponseCode"))
                && "00".equals(params.get("vnp_TransactionStatus"));
        boolean unverifiedCharge = VnpayService.isUnverifiedCharge(
                params.get("vnp_ResponseCode"), params.get("vnp_TransactionStatus"));
        if (payment.getStatus() != PaymentStatus.PAYMENT_PENDING) {
            // PAY-06: we gave up on this payment, but VNPAY says the guest was charged. Record it, so
            // the booking is confirmed or the money refunded instead of silently kept.
            boolean closedUnpaid = payment.getStatus() == PaymentStatus.PAYMENT_CANCELLED
                    || payment.getStatus() == PaymentStatus.PAYMENT_FAILED;
            if (!closedUnpaid || !(succeeded || unverifiedCharge)) {
                return Map.of("RspCode", "02", "Message", "Order already updated");
            }
            log.warn("VNPAY reports a charge for payment {} which is already {}", payment.getId(), payment.getStatus());
        }

        payment.setProviderResponseCode(params.get("vnp_ResponseCode"));
        payment.setProviderTransactionStatus(params.get("vnp_TransactionStatus"));
        payment.setProviderTransactionId(params.get("vnp_TransactionNo"));
        payment.setProviderBankTransactionId(params.get("vnp_BankTranNo"));
        payment.setWebhookPayload(toJsonPayload(params));

        if (unverifiedCharge) {
            holdForVerification(payment, params.get("vnp_ResponseCode"), params.get("vnp_TransactionStatus"));
            return Map.of("RspCode", "00", "Message", "Confirm success");
        }
        if ("00".equals(params.get("vnp_ResponseCode")) && "01".equals(params.get("vnp_TransactionStatus"))) {
            // Contradictory (success, but not finished): keep it open, reconciliation gets the final result.
            paymentRepository.save(payment);
            return Map.of("RspCode", "00", "Message", "Confirm success");
        }
        if (!succeeded) {
            payment.setStatus(PaymentStatus.PAYMENT_FAILED);
            payment.setFailureMessage("VNPAY response=" + params.get("vnp_ResponseCode")
                    + ", transactionStatus=" + params.get("vnp_TransactionStatus"));
            paymentRepository.save(payment);
            cancelPayoutsForUnpaidPayment(payment.getBookingId(), "Payment failed on VNPAY");
            releaseHeldBooking(payment.getBookingId(), "VNPAY payment failed");
            return Map.of("RspCode", "00", "Message", "Confirm success");
        }

        recordSuccessfulPayment(payment);
        return Map.of("RspCode", "00", "Message", "Confirm success");
    }

    /**
     * Reconciliation counterpart of the IPN (P-SCH / B2): VNPAY querydr reported the payment as
     * successful. Runs in its own short transaction; the VNPAY call happened before, outside any
     * transaction. The payment row is locked and its status re-checked, so an IPN or another
     * scheduler instance that already handled it turns this into a no-op.
     *
     * @return true when this call recorded the payment
     */
    @Transactional
    @CacheEvict(cacheNames = {"transaction", "bookingTransactions", "userPaymentTransactions", "userPayoutTransactions"}, allEntries = true)
    public boolean applyReconciledVnpayPayment(UUID paymentId, String responseCode, String transactionStatus,
                                               String providerTransactionId) {
        Payment payment = paymentRepository.findByIdForUpdate(paymentId).orElse(null);
        if (payment == null || payment.getStatus() != PaymentStatus.PAYMENT_PENDING) {
            return false;
        }
        payment.setProviderResponseCode(responseCode);
        payment.setProviderTransactionStatus(transactionStatus);
        payment.setProviderTransactionId(providerTransactionId);
        recordSuccessfulPayment(payment);
        return true;
    }

    /**
     * Single success path shared by IPN and reconciliation (B2): mark PAID, always create the
     * PAYMENT transaction (refunds look it up), then confirm the booking. When the booking can no
     * longer be confirmed the full amount is refunded automatically instead of leaving the money
     * stuck. Transient booking-service failures propagate so the transaction rolls back and VNPAY
     * (IPN retry) or the next reconciliation run tries again.
     */
    private void recordSuccessfulPayment(Payment payment) {
        LocalDateTime now = LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE);
        String transactionRef = payment.getMerchantTransactionRef();
        payment.setStatus(PaymentStatus.PAID);
        payment.setSucceededAt(now);
        payment.setFailureMessage(null);
        paymentRepository.save(payment);

        Transaction transaction = transactionRepository.findByGatewayTransactionId(transactionRef)
                .orElseGet(() -> transactionRepository.save(Transaction.builder()
                        .bookingId(payment.getBookingId())
                        .payerId(payment.getGuestId())
                        .payeeId(payment.getHostId())
                        .transactionType("PAYMENT")
                        .amount(BigDecimal.valueOf(payment.getAmount()))
                        .currency("VND")
                        .status("COMPLETED")
                        .gatewayTransactionId(transactionRef)
                        .description("VNPAY payment for booking " + payment.getBookingId())
                        .completedAt(now)
                        .createdAt(now)
                        .build()));

        BookingResponse confirmed = confirmBookingIfPending(payment.getBookingId(), transactionRef);
        if (confirmed == null) {
            refundUnconfirmableBooking(payment, transaction);
            return;
        }

        ensurePayoutCreatedForConfirmedPayment(payment, confirmed);

        eventPublisher.paymentSucceeded(payment.getBookingId().toString(), new PaymentSucceededEvent(
                payment.getId(), payment.getBookingId(), payment.getGuestId(), payment.getHostId(),
                transactionRef, payment.getAmount(), payment.getPlatformFeeAmount(), payment.getHostAmount(),
                "VND", now));
    }

    /** PAY-06, reconciliation side: querydr reports a charge VNPAY itself does not consider settled. */
    @Transactional
    public void flagPaymentForVerification(UUID paymentId, String responseCode, String transactionStatus) {
        Payment payment = paymentRepository.findByIdForUpdate(paymentId).orElse(null);
        if (payment != null && payment.getStatus() == PaymentStatus.PAYMENT_PENDING) {
            holdForVerification(payment, responseCode, transactionStatus);
        }
    }

    /**
     * Keeps the payment PAYMENT_PENDING, so reconciliation keeps asking VNPAY until it reports a
     * final result (paid: confirm or auto-refund; not paid: expire), and alerts the admins once.
     */
    private void holdForVerification(Payment payment, String responseCode, String transactionStatus) {
        payment.setStatus(PaymentStatus.PAYMENT_PENDING);
        boolean alreadyAlerted = payment.getFailureMessage() != null
                && payment.getFailureMessage().startsWith(VERIFICATION_REQUIRED);
        if (!alreadyAlerted) {
            String message = "VNPAY may have charged the guest but did not confirm the payment (response="
                    + responseCode + ", transactionStatus=" + transactionStatus + "). Check the VNPAY portal.";
            payment.setFailureMessage(VERIFICATION_REQUIRED + ": " + message);
            log.error("Payment {} of booking {} needs verification: {}", payment.getId(), payment.getBookingId(), message);
            if (notificationEventPublisher != null) {
                notificationEventPublisher.publishAdminAlert("PAYMENT_VERIFICATION_REQUIRED",
                        "Payment needs verification", message, Map.of(
                                "paymentId", payment.getId().toString(),
                                "bookingId", payment.getBookingId().toString(),
                                "amount", payment.getAmount(),
                                "currency", "VND",
                                "status", payment.getStatus().name()));
            }
        }
        paymentRepository.save(payment);
    }

    @Transactional
    public boolean expireStalePendingPayment(UUID paymentId, String reason) {
        Payment payment = paymentRepository.findByIdForUpdate(paymentId).orElse(null);
        if (payment == null || payment.getStatus() != PaymentStatus.PAYMENT_PENDING) {
            return false;
        }
        payment.setStatus(PaymentStatus.PAYMENT_CANCELLED);
        payment.setFailureMessage(reason);
        paymentRepository.save(payment);
        cancelPayoutsForUnpaidPayment(payment.getBookingId(), reason);
        return true;
    }

    private void ensurePayoutCreatedForConfirmedPayment(Payment payment, BookingResponse booking) {
        if (!payoutRepository.findByBookingId(payment.getBookingId()).isEmpty()) {
            return;
        }
        UUID payoutAccountId = null;
        try {
            var payoutAccount = fetchVerifiedPayoutAccount(payment.getHostId());
            if (payoutAccount != null) {
                payoutAccountId = payoutAccount.getId();
            }
        } catch (RuntimeException ex) {
            log.warn("Could not fetch default payout account when creating payout for booking {}: {}",
                    payment.getBookingId(), ex.getMessage());
        }
        long platformFee = payment.getPlatformFeeAmount() != null ? payment.getPlatformFeeAmount() : 0L;
        long hostAmount = payment.getHostAmount() != null
                ? payment.getHostAmount()
                : Math.max(0L, payment.getAmount() - platformFee);
        LocalDateTime scheduledAt = resolvePayoutEligibilityAt(booking);
        payoutRepository.save(Payout.builder()
                .paymentId(payment.getId())
                .hostId(payment.getHostId())
                .bookingId(payment.getBookingId())
                .payoutAccountId(payoutAccountId)
                .platformFee(BigDecimal.valueOf(platformFee))
                .hostEarnings(BigDecimal.valueOf(hostAmount))
                .currency("VND")
                .payoutMethod("MANUAL_BANK_TRANSFER")
                .status(PayoutStatus.PENDING_CHECKIN)
                .scheduledAt(scheduledAt)
                .build());
    }

    private void cancelPayoutsForUnpaidPayment(UUID bookingId, String reason) {
        payoutRepository.findByBookingId(bookingId).forEach(payout -> {
            if (payout.getStatus() == PayoutStatus.PENDING_CHECKIN || payout.getStatus() == PayoutStatus.SCHEDULED) {
                payout.setStatus(PayoutStatus.CANCELLED);
                payout.setFailureReason(reason);
                payoutRepository.save(payout);
            }
        });
    }

    private long resolvePlatformFee(CreateBookingResponse booking, long totalAmount) {
        if (booking.getPlatformFeeAmount() != null && booking.getPlatformFeeAmount() >= 0L) {
            return Math.min(booking.getPlatformFeeAmount(), totalAmount);
        }
        // Fallback for legacy responses without explicit fee snapshot: 15% fee included in total (15/115)
        return Math.round(totalAmount * (double) DEFAULT_PLATFORM_FEE_PERCENT / (100.0 + DEFAULT_PLATFORM_FEE_PERCENT));
    }

    private String toJsonPayload(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(escapeJson(entry.getKey())).append("\":");
            if (entry.getValue() == null) {
                sb.append("null");
            } else {
                sb.append('"').append(escapeJson(entry.getValue())).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }

    private void refundUnconfirmableBooking(Payment payment, Transaction transaction) {
        String reason = "VNPAY payment " + payment.getMerchantTransactionRef()
                + " succeeded after booking " + payment.getBookingId() + " could no longer be confirmed";
        log.warn("{}; issuing automatic full refund", reason);
        try {
            refundService.refundUnconfirmableBookingPayment(transaction, reason);
            audit("VNPAY_LATE_PAYMENT_AUTO_REFUND", transaction, "SUCCESS",
                    Map.of("bookingId", payment.getBookingId().toString(),
                            "transactionRef", payment.getMerchantTransactionRef()));
        } catch (RuntimeException exception) {
            // Keep the PAID payment + PAYMENT transaction (so an admin refund can find them) and
            // flag the payment for manual follow-up instead of rolling everything back.
            log.error("Automatic refund failed for booking {}", payment.getBookingId(), exception);
            payment.setFailureMessage("REFUND_REQUIRED: booking not confirmable, automatic refund failed: "
                    + exception.getMessage());
            paymentRepository.save(payment);
            audit("VNPAY_LATE_PAYMENT_AUTO_REFUND", transaction, "FAILED",
                    Map.of("bookingId", payment.getBookingId().toString(),
                            "transactionRef", payment.getMerchantTransactionRef(),
                            "error", String.valueOf(exception.getMessage())));
        }
    }

    @Transactional(readOnly = true)
    public PaymentStatusResponse getPaymentStatus(UUID paymentId) {
        // Only the guest, the host or an admin may read a payment; everyone else gets 404 so
        // payment ids cannot be probed.
        Jwt jwt = currentJwt();
        UUID caller = com.paymentservice.security.CallerIdentity.requireUserId(jwt);
        boolean admin = com.paymentservice.security.CallerIdentity.isAdmin(jwt);
        Payment payment = paymentRepository.findById(paymentId)
                .filter(found -> admin || caller.equals(found.getGuestId()) || caller.equals(found.getHostId()))
                .orElseThrow(() -> BusinessException.notFound("Payment not found"));
        return PaymentStatusResponse.builder()
                .paymentId(payment.getId())
                .bookingId(payment.getBookingId())
                .provider(payment.getProvider())
                .merchantTransactionRef(payment.getMerchantTransactionRef())
                .providerTransactionId(payment.getProviderTransactionId())
                .status(payment.getStatus())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .paidAt(payment.getSucceededAt())
                .build();
    }

    @Transactional(readOnly = true)
    public UUID resolvePaymentIdFromVnpayReturn(Map<String, String> params) {
        if (!vnpayService.verify(params)) {
            throw BusinessException.badRequest("Invalid VNPAY checksum");
        }
        return paymentRepository.findByMerchantTransactionRef(params.get("vnp_TxnRef"))
                .map(Payment::getId)
                .orElseThrow(() -> BusinessException.notFound("Payment not found"));
    }

    /**
     * @return the confirmed booking, or {@code null} when booking-service definitively says the
     *         booking can no longer be confirmed (not PENDING_PAYMENT, or the transition to
     *         CONFIRMED was rejected with 409/422 e.g. because the hold expired meanwhile).
     *         Any other failure (booking-service down, 5xx) is rethrown.
     */
    private BookingResponse confirmBookingIfPending(UUID bookingId, String providerTransactionRef) {
        BookingResponse current = bookingServiceClient.getBooking(serviceTokenProvider.bearerToken(), bookingId);
        if (current.getStatus() == BookingStatus.CONFIRMED) {
            return current;
        }
        if (current.getStatus() != BookingStatus.PENDING_PAYMENT) {
            log.warn("Booking {} cannot be confirmed from status {}", bookingId, current.getStatus());
            return null;
        }
        try {
            return bookingServiceClient.updateBookingStatus(
                    serviceTokenProvider.bearerToken(),
                    bookingId,
                    UpdateBookingStatusRequest.builder()
                            .paymentIntentId(providerTransactionRef)
                            .status(BookingStatus.CONFIRMED)
                            .build());
        } catch (BusinessException exception) {
            if (exception.getStatus() == org.springframework.http.HttpStatus.CONFLICT
                    || exception.getStatus() == org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY) {
                log.warn("Booking-service rejected confirmation of booking {}: {}", bookingId, exception.getMessage());
                return null;
            }
            throw exception;
        }
    }

    private LocalDateTime resolvePayoutEligibilityAt(BookingResponse booking) {
        LocalDateTime now = LocalDateTime.now(ClockConfig.DEFAULT_BUSINESS_ZONE);
        if (booking == null) {
            return now.plusHours(24);
        }
        LocalDateTime scheduledCheckInAt = booking.getScheduledCheckInAt() != null
                ? booking.getScheduledCheckInAt()
                : (booking.getCheckInDate() != null ? booking.getCheckInDate().atStartOfDay() : now);
        return scheduledCheckInAt.plusHours(24);
    }

    private void audit(String action, Transaction transaction, String status, Map<String, Object> responseData) {
        UUID transactionId = transaction != null ? transaction.getTransactionId() : null;
        if ("FAILED".equalsIgnoreCase(status)) {
            log.warn("Payment audit event action={} status={} transactionId={} details={}",
                    action, status, transactionId, responseData);
        } else {
            log.info("Payment audit event action={} status={} transactionId={} details={}",
                    action, status, transactionId, responseData);
        }
    }

    private Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return (Jwt) authentication.getPrincipal();
    }
}
