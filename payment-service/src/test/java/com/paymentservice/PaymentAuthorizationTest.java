package com.paymentservice;

import com.paymentservice.controller.PaymentMethodController;
import com.paymentservice.controller.RefundController;
import com.paymentservice.controller.TransactionController;
import com.paymentservice.dto.response.TransactionResponse;
import com.paymentservice.entity.PaymentMethod;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.mapper.PaymentMethodMapper;
import com.paymentservice.repository.PaymentMethodRepository;
import com.paymentservice.service.PaymentMethodService;
import com.paymentservice.service.PayoutService;
import com.paymentservice.service.RefundService;
import com.paymentservice.service.TransactionService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Regression tests for review findings S4 and payment-service IDOR.
 */
class PaymentAuthorizationTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-0000000000ad");

    private static Jwt jwt(UUID subject, String... roles) {
        return Jwt.withTokenValue("t")
                .header("alg", "none")
                .subject(subject == null ? null : subject.toString())
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .build();
    }

    private static void assertForbidden(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    // ---------- S4: no endpoint may create a transaction ----------

    @Test
    void transactionControllerExposesNoPostEndpoint() {
        assertThat(Arrays.stream(TransactionController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PostMapping.class)))
                .as("POST /transactions creates forged COMPLETED payments (S4)")
                .isEmpty();
    }

    @Test
    void transactionServiceHasNoProcessPayment() {
        assertThat(Arrays.stream(TransactionService.class.getDeclaredMethods()).map(Method::getName))
                .doesNotContain("processPayment");
    }

    // ---------- IDOR: identity never comes from a request parameter ----------

    @Test
    void paymentControllersDoNotTakeUserIdFromRequestParam() {
        for (Class<?> controller : List.of(PaymentMethodController.class, TransactionController.class, RefundController.class)) {
            for (Method method : controller.getDeclaredMethods()) {
                for (Parameter parameter : method.getParameters()) {
                    RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
                    if (requestParam == null) {
                        continue;
                    }
                    String name = !requestParam.name().isEmpty() ? requestParam.name()
                            : !requestParam.value().isEmpty() ? requestParam.value() : parameter.getName();
                    assertThat(name.toLowerCase())
                            .as(controller.getSimpleName() + "." + method.getName())
                            .doesNotContain("userid");
                }
            }
        }
    }

    // ---------- TransactionController ----------

    private TransactionResponse tx(UUID payer, UUID payee) {
        return TransactionResponse.builder().transactionId(UUID.randomUUID()).payerId(payer).payeeId(payee).build();
    }

    @Test
    void getTransactionAllowsPartiesAndAdminOnly() {
        TransactionService service = mock(TransactionService.class);
        UUID id = UUID.randomUUID();
        when(service.getTransaction(id)).thenReturn(tx(ALICE, null));
        TransactionController controller = new TransactionController(service, mock(PayoutService.class));

        assertThat(controller.getTransaction(id, jwt(ALICE)).getBody()).isNotNull();
        assertThat(controller.getTransaction(id, jwt(ADMIN, "ADMIN")).getBody()).isNotNull();
        assertForbidden(() -> controller.getTransaction(id, jwt(BOB)));
        // role names are matched exactly, same as PaymentAdminController
        assertForbidden(() -> controller.getTransaction(id, jwt(BOB, "admin")));
        assertForbidden(() -> controller.getTransaction(id, jwt(BOB, "HOST")));
    }

    @Test
    void getTransactionRejectsMissingOrNonUuidSubject() {
        TransactionController controller = new TransactionController(mock(TransactionService.class), mock(PayoutService.class));
        assertThatThrownBy(() -> controller.getTransaction(UUID.randomUUID(), null)).isInstanceOf(BusinessException.class);
        Jwt serviceToken = Jwt.withTokenValue("t").header("alg", "none").subject("service-account-x").claim("x", 1).build();
        assertForbidden(() -> controller.getTransaction(UUID.randomUUID(), serviceToken));
    }

    @Test
    void getBookingTransactionsFiltersForNonAdmin() {
        TransactionService service = mock(TransactionService.class);
        UUID bookingId = UUID.randomUUID();
        when(service.getBookingTransactions(bookingId)).thenReturn(List.of(tx(ALICE, null), tx(BOB, null), tx(null, ALICE)));
        TransactionController controller = new TransactionController(service, mock(PayoutService.class));

        assertThat(controller.getBookingTransactions(bookingId, jwt(ALICE)).getBody()).hasSize(2);
        assertThat(controller.getBookingTransactions(bookingId, jwt(BOB)).getBody()).hasSize(1);
        assertThat(controller.getBookingTransactions(bookingId, jwt(UUID.randomUUID())).getBody()).isEmpty();
        assertThat(controller.getBookingTransactions(bookingId, jwt(ADMIN, "ROLE_ADMIN")).getBody()).hasSize(3);
    }

    @Test
    void userTransactionListsAreSelfOrAdmin() {
        TransactionService service = mock(TransactionService.class);
        TransactionController controller = new TransactionController(service, mock(PayoutService.class));

        controller.getUserPaymentTransactions(ALICE, jwt(ALICE));
        controller.getUserPayoutTransactions(ALICE, jwt(ADMIN, "ADMIN"));
        assertForbidden(() -> controller.getUserPaymentTransactions(ALICE, jwt(BOB)));
        assertForbidden(() -> controller.getUserPayoutTransactions(ALICE, jwt(BOB)));
        verify(service, never()).getUserPaymentTransactions(BOB);
    }

    // ---------- RefundController reads ----------

    @Test
    void refundReadsAreAdminOnly() {
        RefundService service = mock(RefundService.class);
        RefundController controller = new RefundController(service);
        UUID id = UUID.randomUUID();

        assertForbidden(() -> controller.getRefund(id, jwt(ALICE)));
        assertForbidden(() -> controller.getTransactionRefunds(id, jwt(ALICE)));
        verifyNoInteractions(service);
        controller.getRefund(id, jwt(ADMIN, "ADMIN"));
        verify(service).getRefund(id);
    }

    // ---------- PaymentMethodService ownership ----------

    private PaymentMethodService paymentMethodService(PaymentMethodRepository repository) {
        return new PaymentMethodService(repository, mock(PaymentMethodMapper.class));
    }

    private PaymentMethod method(UUID owner) {
        PaymentMethod pm = new PaymentMethod();
        pm.setPaymentMethodId(UUID.randomUUID());
        pm.setUserId(owner);
        pm.setIsDefault(false);
        return pm;
    }

    @Test
    void paymentMethodGetAndDeleteRequireOwnership() {
        PaymentMethodRepository repository = mock(PaymentMethodRepository.class);
        PaymentMethod alices = method(ALICE);
        when(repository.findById(alices.getPaymentMethodId())).thenReturn(Optional.of(alices));
        PaymentMethodService service = paymentMethodService(repository);

        assertForbidden(() -> service.getPaymentMethod(BOB, alices.getPaymentMethodId()));
        assertForbidden(() -> service.deletePaymentMethod(BOB, alices.getPaymentMethodId()));
        assertForbidden(() -> service.deletePaymentMethod(null, alices.getPaymentMethodId()));
        verify(repository, never()).delete(any());

        service.deletePaymentMethod(ALICE, alices.getPaymentMethodId());
        verify(repository).delete(alices);
    }

    @Test
    void setDefaultChecksOwnershipBeforeClearingCurrentDefault() {
        PaymentMethodRepository repository = mock(PaymentMethodRepository.class);
        PaymentMethod alices = method(ALICE);
        when(repository.findById(alices.getPaymentMethodId())).thenReturn(Optional.of(alices));
        PaymentMethodService service = paymentMethodService(repository);

        assertForbidden(() -> service.setAsDefault(BOB, alices.getPaymentMethodId()));
        verify(repository, never()).findByUserIdAndIsDefaultTrue(any());
        verify(repository, never()).save(any());
    }

    // ---------- S2: refund creation is reserved to booking-service ----------

    private static Jwt serviceJwt(String azp, String... roles) {
        return Jwt.withTokenValue("t").header("alg", "none").subject("service-account-" + azp)
                .claim("azp", azp)
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .build();
    }

    @Test
    void refundCreationRequiresBookingServiceRole() {
        RefundService service = mock(RefundService.class);
        RefundController controller = new RefundController(service);
        UUID bookingId = UUID.randomUUID();
        com.paymentservice.dto.request.BookingRefundRequest request = new com.paymentservice.dto.request.BookingRefundRequest();

        assertForbidden(() -> controller.processBookingRefund(bookingId, request, jwt(ALICE, "USER")));
        assertForbidden(() -> controller.processBookingRefund(bookingId, request, jwt(ADMIN, "ADMIN")));
        // azp alone (old trust model) is not enough
        assertForbidden(() -> controller.processBookingRefund(bookingId, request, serviceJwt("booking_service")));
        // case variant of the role must not pass
        assertForbidden(() -> controller.processBookingRefund(bookingId, request, serviceJwt("booking_service", "service_booking")));
        // payment's own service role is not booking's
        assertForbidden(() -> controller.processBookingRefund(bookingId, request, serviceJwt("payment_service", "SERVICE_PAYMENT")));
        assertThatThrownBy(() -> controller.processBookingRefund(bookingId, request, null)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(service);

        controller.processBookingRefund(bookingId, request, serviceJwt("booking_service", "SERVICE_BOOKING"));
        verify(service).processBookingRefund(bookingId, request);
    }

    // ---------- client_secret must travel in the form body, not the URL ----------

    @Test
    void identityClientSendsCredentialsAsFormBody() {
        for (Method method : com.paymentservice.repository.client.IdentityClient.class.getDeclaredMethods()) {
            for (Parameter parameter : method.getParameters()) {
                assertThat(parameter.isAnnotationPresent(feign.QueryMap.class))
                        .as(method.getName() + " must not put credentials in the query string")
                        .isFalse();
            }
        }
        var form = com.paymentservice.dto.identity.ClientTokenExchangeParam.builder()
                .grant_type("client_credentials").client_id("payment_service").client_secret("s3cr3t").build().toForm();
        assertThat(form.getFirst("client_secret")).isEqualTo("s3cr3t");
        assertThat(form.getFirst("grant_type")).isEqualTo("client_credentials");
        assertThat(form.containsKey("scope")).isFalse();
        assertThat(com.paymentservice.dto.identity.ClientTokenExchangeParam.builder().client_secret("s3cr3t").build().toString())
                .doesNotContain("s3cr3t");
    }
}
