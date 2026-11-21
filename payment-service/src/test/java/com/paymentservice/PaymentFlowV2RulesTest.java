package com.paymentservice;

import com.paymentservice.config.FeignConfig;
import com.paymentservice.dto.request.BookingStatus;
import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.request.CreateBookingRequest;
import com.paymentservice.dto.request.UpdateBookingStatusRequest;
import com.paymentservice.dto.response.AdminHostPayableResponse;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.entity.PaymentStatus;
import com.paymentservice.entity.Payout;
import com.paymentservice.entity.PayoutStatus;
import com.paymentservice.entity.RefundBusinessCause;
import com.paymentservice.entity.RefundStatus;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.BookingMapper;
import com.paymentservice.repository.PaymentAuditLogRepository;
import com.paymentservice.repository.PaymentRepository;
import com.paymentservice.repository.PayoutRepository;
import com.paymentservice.repository.RefundRepository;
import com.paymentservice.repository.TransactionRepository;
import com.paymentservice.repository.client.BookingClient;
import com.paymentservice.repository.client.UserClient;
import com.paymentservice.service.PaymentAdminService;
import com.paymentservice.service.PaymentEventPublisher;
import com.paymentservice.service.PaymentService;
import com.paymentservice.service.ServiceTokenProvider;
import com.paymentservice.service.VnpayService;
import feign.Request;
import feign.RequestTemplate;
import feign.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentFlowV2RulesTest {
    @Mock PaymentRepository paymentRepository;
    @Mock BookingClient bookingClient;
    @Mock BookingMapper bookingMapper;
    @Mock UserClient userClient;
    @Mock ServiceTokenProvider serviceTokenProvider;
    @Mock TransactionRepository transactionRepository;
    @Mock PayoutRepository payoutRepository;
    @Mock PaymentAuditLogRepository auditLogRepository;
    @Mock PaymentEventPublisher eventPublisher;
    @Mock VnpayService vnpayService;

    @Test
    void paymentSuccessConfirmsOnlyPendingPaymentBooking() {
        UUID bookingId = UUID.randomUUID();
        PaymentService service = new PaymentService(
                paymentRepository,
                bookingClient,
                bookingMapper,
                userClient,
                serviceTokenProvider,
                transactionRepository,
                payoutRepository,
                auditLogRepository,
                eventPublisher,
                vnpayService,
                org.mockito.Mockito.mock(com.paymentservice.service.RefundService.class)
        );
        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer service");
        when(bookingClient.getBooking("Bearer service", bookingId))
                .thenReturn(BookingResponse.builder().status(BookingStatus.PENDING_PAYMENT).build());
        when(bookingClient.updateBookingStatus(org.mockito.ArgumentMatchers.eq("Bearer service"),
                org.mockito.ArgumentMatchers.eq(bookingId),
                org.mockito.ArgumentMatchers.any(UpdateBookingStatusRequest.class)))
                .thenReturn(BookingResponse.builder().status(BookingStatus.CONFIRMED).build());

        BookingResponse response = ReflectionTestUtils.invokeMethod(service, "confirmBookingIfPending", bookingId, "provider-ref-123");

        ArgumentCaptor<UpdateBookingStatusRequest> requestCaptor = ArgumentCaptor.forClass(UpdateBookingStatusRequest.class);
        verify(bookingClient).updateBookingStatus(org.mockito.ArgumentMatchers.eq("Bearer service"),
                org.mockito.ArgumentMatchers.eq(bookingId),
                requestCaptor.capture());
        assertThat(response.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(requestCaptor.getValue().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(requestCaptor.getValue().getPaymentIntentId()).isEqualTo("provider-ref-123");
    }

    @Test
    void statusEnumsUseBookingAndPaymentV2() {
        assertThat(Arrays.asList(BookingStatus.values()))
                .extracting(Enum::name)
                .doesNotContain("PAID", "CANCELLED")
                .contains("PENDING_PAYMENT", "CONFIRMED", "CANCELLED_BY_ADMIN");

        assertThat(Arrays.asList(PaymentStatus.values()))
                .extracting(Enum::name)
                .containsExactly(
                        "PAYMENT_PENDING",
                        "PAID",
                        "PAYMENT_FAILED",
                        "PAYMENT_CANCELLED",
                        "REFUND_PENDING",
                        "PARTIALLY_REFUNDED",
                        "REFUNDED",
                        "REFUND_FAILED"
                );

        assertThat(Arrays.asList(RefundStatus.values()))
                .extracting(Enum::name)
                .containsExactly("PENDING", "PROCESSING", "COMPLETED", "FAILED");

        assertThat(Arrays.asList(RefundBusinessCause.values()))
                .extracting(Enum::name)
                .containsExactly("CANCELLATION_QUOTE", "COMPLAINT_DECISION", "ADMIN_FORCE_CANCELLATION");
    }

    @Test
    void checkoutRequestDefaultsToUppercaseVnd() {
        CheckoutRequest checkoutRequest = new CheckoutRequest();
        CreateBookingRequest bookingRequest = new CreateBookingRequest();

        assertThat(checkoutRequest.getCurrency()).isEqualTo("VND");
        assertThat(bookingRequest.getCurrency()).isEqualTo("VND");
    }

    @Test
    void feignErrorDecoderPreservesDownstream4xxWithUnknownProperties() {
        FeignConfig feignConfig = new FeignConfig();
        Request request = Request.create(
                Request.HttpMethod.POST,
                "http://booking-service/bookings",
                Collections.emptyMap(),
                null,
                StandardCharsets.UTF_8,
                null
        );
        Response response = Response.builder()
                .status(404)
                .reason("Not Found")
                .request(request)
                .headers(Collections.emptyMap())
                .body("{\"success\":false,\"code\":2001,\"message\":\"Listing not found\"}", StandardCharsets.UTF_8)
                .build();

        Exception decoded = feignConfig.feignErrorDecoder().decode("BookingClient#createBooking", response);

        assertThat(decoded).isInstanceOf(BusinessException.class);
        BusinessException businessException = (BusinessException) decoded;
        assertThat(businessException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(businessException.getErrorCode()).isEqualTo("NOT_FOUND");
        assertThat(businessException.getMessage()).isEqualTo("Listing not found");
    }

    @Test
    void feignRequestInterceptorSkipsWhenAuthorizationHeaderAlreadyPresent() {
        FeignConfig feignConfig = new FeignConfig();
        RequestTemplate template = new RequestTemplate();
        template.target("http://user-service");
        template.uri("/users/host-payout-accounts/default");
        template.header("Authorization", "Bearer service-token");

        feignConfig.requestInterceptor().apply(template);

        assertThat(template.headers().get("Authorization")).containsExactly("Bearer service-token");
    }

    @Test
    void adminHostPayablesReturnsNullBankFieldsWhenHostPayoutAccountLookupFails() {
        RefundRepository refundRepository = org.mockito.Mockito.mock(RefundRepository.class);
        PaymentAdminService adminService = new PaymentAdminService(
                paymentRepository,
                transactionRepository,
                refundRepository,
                payoutRepository,
                userClient,
                serviceTokenProvider
        );
        UUID hostId = UUID.randomUUID();
        Payout payout = Payout.builder()
                .payoutId(UUID.randomUUID())
                .bookingId(UUID.randomUUID())
                .hostId(hostId)
                .status(PayoutStatus.RETRY)
                .hostEarnings(java.math.BigDecimal.valueOf(1_800_000))
                .platformFee(java.math.BigDecimal.valueOf(200_000))
                .currency("VND")
                .scheduledAt(LocalDateTime.now())
                .build();
        when(payoutRepository.findAll()).thenReturn(List.of(payout));
        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer service-token");
        when(userClient.getDefaultPayoutAccount("Bearer service-token", hostId))
                .thenThrow(BusinessException.downstream("User service lookup failed"));

        List<AdminHostPayableResponse> result = adminService.getHostPayables(null);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().id()).isEqualTo(payout.getPayoutId());
        assertThat(result.getFirst().bankCode()).isNull();
    }
}
