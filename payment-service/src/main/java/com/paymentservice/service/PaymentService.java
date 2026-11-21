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
import com.paymentservice.entity.PaymentAuditLog;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.Transaction;
import com.paymentservice.event.PaymentSucceededEvent;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.BookingMapper;
import com.paymentservice.repository.PaymentAuditLogRepository;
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

    private final PaymentRepository paymentRepository;
    private final BookingClient bookingServiceClient;
    private final BookingMapper bookingMapper;
    private final UserClient userClient;
    private final ServiceTokenProvider serviceTokenProvider;
    private final TransactionRepository transactionRepository;
    private final PayoutRepository payoutRepository;
    private final PaymentAuditLogRepository auditLogRepository;
    private final PaymentEventPublisher eventPublisher;
    private final VnpayService vnpayService;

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

        var payoutAccount = userClient.getDefaultPayoutAccount(
                serviceTokenProvider.bearerToken(), hostId).getData();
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
        LocalDateTime expiresAt = booking.getExpiresAt() == null
                ? LocalDateTime.now().plusMinutes(15) : booking.getExpiresAt();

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
        Payment payment = paymentRepository.findByMerchantTransactionRef(transactionRef).orElse(null);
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

        payment.setStatus(PaymentStatus.PAID);
        payment.setSucceededAt(LocalDateTime.now());
        paymentRepository.save(payment);
        confirmBookingIfPending(payment.getBookingId(), transactionRef);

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

        eventPublisher.paymentSucceeded(payment.getBookingId().toString(), new PaymentSucceededEvent(
                payment.getId(), payment.getBookingId(), payment.getGuestId(), payment.getHostId(),
                transactionRef, payment.getAmount(), payment.getPlatformFeeAmount(), payment.getHostAmount(),
                "VND", LocalDateTime.now()));
        return Map.of("RspCode", "00", "Message", "Confirm success");
    }

    @Transactional(readOnly = true)
    public PaymentStatusResponse getPaymentStatus(UUID paymentId) {
        Payment payment = paymentRepository.findById(paymentId)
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

    private BookingResponse confirmBookingIfPending(UUID bookingId, String providerTransactionRef) {
        BookingResponse current = bookingServiceClient.getBooking(serviceTokenProvider.bearerToken(), bookingId);
        if (current.getStatus() == BookingStatus.CONFIRMED) {
            return current;
        }
        if (current.getStatus() != BookingStatus.PENDING_PAYMENT) {
            throw BusinessException.unprocessable("Cannot confirm booking from status " + current.getStatus());
        }
        return bookingServiceClient.updateBookingStatus(
                serviceTokenProvider.bearerToken(),
                bookingId,
                UpdateBookingStatusRequest.builder()
                        .paymentIntentId(providerTransactionRef)
                        .status(BookingStatus.CONFIRMED)
                        .build());
    }

    private LocalDateTime resolvePayoutEligibilityAt(BookingResponse booking) {
        LocalDateTime scheduledCheckInAt = booking.getScheduledCheckInAt() != null
                ? booking.getScheduledCheckInAt()
                : booking.getCheckInDate().atStartOfDay();
        return scheduledCheckInAt.plusHours(24);
    }

    private void audit(String action, Transaction transaction, String status, Map<String, Object> responseData) {
        auditLogRepository.save(PaymentAuditLog.builder()
                .transaction(transaction)
                .action(action)
                .status(status)
                .responseData(responseData)
                .build());
    }

    private Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return (Jwt) authentication.getPrincipal();
    }
}
