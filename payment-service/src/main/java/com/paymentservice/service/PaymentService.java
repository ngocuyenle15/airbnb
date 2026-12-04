package com.paymentservice.service;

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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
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
@RequiredArgsConstructor
@Slf4j
public class PaymentService {
    private static final long PLATFORM_FEE_PERCENT = 10L;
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
        CreateBookingResponse booking = bookingServiceClient.createBooking(
                "Bearer " + jwt.getTokenValue(), bookingRequest);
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
            long platformFee = amount * PLATFORM_FEE_PERCENT / 100L;
            long hostAmount = amount - platformFee;
            String transactionRef = UUID.randomUUID().toString().replace("-", "");
            LocalDateTime holdExpiresAt = booking.getExpiresAt() == null
                    ? LocalDateTime.now().plusMinutes(15) : booking.getExpiresAt();
            // B2: the VNPAY link must expire before the booking hold, otherwise the guest can pay
            // after booking-service already released the dates.
            LocalDateTime expiresAt = vnpayLinkExpiry(holdExpiresAt, LocalDateTime.now());

            Payment payment = paymentRepository.save(Payment.builder()
                    .bookingId(bookingId)
                    .guestId(guestId)
                    .hostId(hostId)
                    .provider("VNPAY")
                    .merchantTransactionRef(transactionRef)
                    .checkoutIdempotencyKey(checkoutKey)
                    .amount(amount)
                    .platformFeeAmount(platformFee)
                    .hostAmount(hostAmount)
                    .amountDecimal(BigDecimal.valueOf(amount))
                    .currency("vnd")
                    .status(PaymentStatus.PAYMENT_PENDING)
                    .expiresAt(expiresAt)
                    .providerCreatedAt(LocalDateTime.now())
                    .build());

            String paymentUrl = vnpayService.createPaymentUrl(
                    transactionRef, amount, "Thanh toan booking " + bookingId, ipAddress, expiresAt);
            payment.setPaymentUrl(paymentUrl);
            paymentRepository.save(payment);

            BookingResponse payoutBooking = bookingServiceClient.getBooking(
                    serviceTokenProvider.bearerToken(), bookingId);
            payoutRepository.save(Payout.builder()
                    .paymentId(payment.getId())
                    .hostId(hostId)
                    .bookingId(bookingId)
                    .payoutAccountId(payoutAccount.getId())
                    .payoutAmount(BigDecimal.valueOf(hostAmount))
                    .platformFee(BigDecimal.valueOf(platformFee))
                    .hostEarnings(BigDecimal.valueOf(hostAmount))
                    .currency("VND")
                    .payoutMethod("MANUAL_BANK_TRANSFER")
                    .status(PayoutStatus.PENDING_CHECKIN)
                    .scheduledAt(resolvePayoutEligibilityAt(payoutBooking))
                    .build());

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
            releaseHeldBooking(bookingId, exception.getMessage());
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
                || payment.getExpiresAt() == null || !payment.getExpiresAt().isAfter(LocalDateTime.now())) {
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
        if (payment.getStatus() != PaymentStatus.PAYMENT_PENDING) {
            return Map.of("RspCode", "02", "Message", "Order already updated");
        }

        payment.setProviderResponseCode(params.get("vnp_ResponseCode"));
        payment.setProviderTransactionStatus(params.get("vnp_TransactionStatus"));
        payment.setProviderTransactionId(params.get("vnp_TransactionNo"));
        payment.setProviderBankTransactionId(params.get("vnp_BankTranNo"));
        payment.setWebhookPayload(params.toString());

        boolean succeeded = "00".equals(params.get("vnp_ResponseCode"))
                && "00".equals(params.get("vnp_TransactionStatus"));
        if (!succeeded) {
            payment.setStatus(PaymentStatus.PAYMENT_FAILED);
            payment.setFailureMessage("VNPAY response=" + params.get("vnp_ResponseCode")
                    + ", transactionStatus=" + params.get("vnp_TransactionStatus"));
            paymentRepository.save(payment);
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
        String transactionRef = payment.getMerchantTransactionRef();
        payment.setStatus(PaymentStatus.PAID);
        payment.setSucceededAt(LocalDateTime.now());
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
                        .completedAt(LocalDateTime.now())
                        .createdAt(LocalDateTime.now())
                        .build()));

        payoutRepository.findByBookingId(payment.getBookingId()).stream().findFirst().ifPresent(payout -> {
            if (payout.getTransaction() == null) {
                payout.setTransaction(transaction);
                payoutRepository.save(payout);
            }
        });

        BookingResponse confirmed = confirmBookingIfPending(payment.getBookingId(), transactionRef);
        if (confirmed == null) {
            refundUnconfirmableBooking(payment, transaction);
            return;
        }

        eventPublisher.paymentSucceeded(payment.getBookingId().toString(), new PaymentSucceededEvent(
                payment.getId(), payment.getBookingId(), payment.getGuestId(), payment.getHostId(),
                transactionRef, payment.getAmount(), payment.getPlatformFeeAmount(), payment.getHostAmount(),
                "VND", LocalDateTime.now()));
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
        LocalDateTime scheduledCheckInAt = booking.getScheduledCheckInAt() != null
                ? booking.getScheduledCheckInAt()
                : booking.getCheckInDate().atStartOfDay();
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
