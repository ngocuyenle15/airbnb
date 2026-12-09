package com.bookingservice.service;

import com.bookingservice.constant.ListingStatus;
import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.request.CreateBookingRequest;
import com.bookingservice.dto.request.UpdateBookingStatusRequest;
import com.bookingservice.dto.response.CreateBookingResponse;
import com.bookingservice.dto.response.HouseRulesResponse;
import com.bookingservice.dto.response.ListingPricingResponse;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.BookingCancellationQuoteRepository;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.HostCancellationQuoteRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.repository.client.PaymentClient;
import com.bookingservice.repository.client.RatingClient;
import com.bookingservice.repository.client.UserClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingFlowV2RulesTest {
    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID HOST_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID LISTING_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Mock BookingRepository bookingRepository;
    @Mock BookingCancellationQuoteRepository cancellationQuoteRepository;
    @Mock BookingComplaintRepository complaintRepository;
    @Mock HostCancellationQuoteRepository hostCancellationQuoteRepository;
    @Mock ListingClient listingClient;
    @Mock PaymentClient paymentClient;
    @Mock RatingClient ratingClient;
    @Mock UserClient userClient;
    @Mock HostPenaltyService hostPenaltyService;
    @Mock NotificationEventPublisher notificationEventPublisher;
    @Mock TransactionTemplate transactionTemplate;
    @Mock com.bookingservice.security.ServiceTokenProvider serviceTokenProvider;
    @Mock RefundOutboxService refundOutboxService;

    BookingService bookingService;

    @BeforeEach
    void setUp() {
        bookingService = new BookingService(
                bookingRepository,
                cancellationQuoteRepository,
                complaintRepository,
                hostCancellationQuoteRepository,
                listingClient,
                ratingClient,
                userClient,
                hostPenaltyService,
                notificationEventPublisher,
                transactionTemplate,
                serviceTokenProvider,
                refundOutboxService
        );
        lenient().when(serviceTokenProvider.bearerToken()).thenReturn("Bearer booking-service-token");
        lenient().when(bookingRepository.tryAcquireListingBookingLock(any())).thenReturn(true);
        lenient().when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(GUEST_ID.toString())
                .claim("realm_access", Map.of("roles", List.of("GUEST")))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void checkoutCreatesPendingPaymentHoldAndDoesNotCallPayment() {
        CreateBookingRequest request = CreateBookingRequest.builder()
                .roomId(LISTING_ID)
                .checkInDate(LocalDate.now().plusDays(10))
                .checkOutDate(LocalDate.now().plusDays(12))
                .currency("USD")
                .numberOfAdults(2)
                .build();
        when(bookingRepository.tryAcquireListingBookingLock(LISTING_ID.toString())).thenReturn(true);
        when(listingClient.getListingById("Bearer token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(activeListing()).build());
        when(listingClient.checkBookableAvailability(eq("Bearer token"), eq(LISTING_ID), eq(request.getCheckInDate()), eq(request.getCheckOutDate())))
                .thenReturn(ApiResponse.<com.bookingservice.dto.response.ListingAvailabilityCheckResponse>builder()
                        .data(com.bookingservice.dto.response.ListingAvailabilityCheckResponse.builder().available(true).build())
                        .build());
        // B5: 2 nights quoted at 300 (weekend/custom prices) with a 30 discount, not basePrice x nights.
        when(listingClient.getPriceQuote(eq("Bearer token"), eq(LISTING_ID), eq(request.getCheckInDate()), eq(request.getCheckOutDate())))
                .thenReturn(com.bookingservice.dto.response.ListingPriceQuoteResponse.builder()
                        .basePrice(new java.math.BigDecimal("300")).discount(new java.math.BigDecimal("30"))
                        .cleaningFee(new java.math.BigDecimal("10")).serviceFee(new java.math.BigDecimal("27"))
                        .totalPrice(new java.math.BigDecimal("307")).build());
        when(bookingRepository.findConflictingBookings(eq(LISTING_ID), any(), any(), any())).thenReturn(List.of());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> {
            Booking booking = invocation.getArgument(0);
            booking.setBookingId(UUID.randomUUID());
            booking.setCreatedAt(LocalDateTime.now());
            booking.setUpdatedAt(LocalDateTime.now());
            booking.setExpiresAt(LocalDateTime.now().plusMinutes(15));
            return booking;
        });

        CreateBookingResponse response = bookingService.createBooking(request);

        ArgumentCaptor<Booking> bookingCaptor = ArgumentCaptor.forClass(Booking.class);
        verify(bookingRepository).save(bookingCaptor.capture());
        assertThat(response.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(bookingCaptor.getValue().getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(bookingCaptor.getValue().getTotalNights()).isEqualTo(2);
        assertThat(bookingCaptor.getValue().getAccommodationSubtotal()).isEqualByComparingTo("270");
        assertThat(bookingCaptor.getValue().getServiceFee()).isEqualByComparingTo("27");
        assertThat(bookingCaptor.getValue().getTotalPrice()).isEqualTo(307L);
        verifyNoInteractions(paymentClient, refundOutboxService);
    }

    @Test
    void checkoutFailsFastWhenListingBookingLockIsBusy() {
        CreateBookingRequest request = CreateBookingRequest.builder()
                .roomId(LISTING_ID)
                .checkInDate(LocalDate.now().plusDays(10))
                .checkOutDate(LocalDate.now().plusDays(12))
                .currency("USD")
                .numberOfAdults(2)
                .build();
        when(listingClient.getListingById("Bearer token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(activeListing()).build());
        when(listingClient.checkBookableAvailability(eq("Bearer token"), eq(LISTING_ID), eq(request.getCheckInDate()), eq(request.getCheckOutDate())))
                .thenReturn(ApiResponse.<com.bookingservice.dto.response.ListingAvailabilityCheckResponse>builder()
                        .data(com.bookingservice.dto.response.ListingAvailabilityCheckResponse.builder().available(true).build())
                        .build());
        when(listingClient.getPriceQuote(any(), eq(LISTING_ID), any(), any()))
                .thenReturn(com.bookingservice.dto.response.ListingPriceQuoteResponse.builder()
                        .basePrice(new java.math.BigDecimal("200")).discount(java.math.BigDecimal.ZERO)
                        .cleaningFee(java.math.BigDecimal.ZERO).serviceFee(java.math.BigDecimal.ZERO)
                        .totalPrice(new java.math.BigDecimal("200")).build());
        when(bookingRepository.tryAcquireListingBookingLock(LISTING_ID.toString())).thenReturn(false);

        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Another booking is being processed");

        verify(listingClient).getListingById("Bearer token", LISTING_ID);
        verify(bookingRepository, never()).findConflictingBookings(any(), any(), any(), any());
        verify(bookingRepository, never()).save(any(Booking.class));
    }

    @Test
    void expirationChangesPendingPaymentToExpired() {
        Booking booking = booking(BookingStatus.PENDING_PAYMENT);
        booking.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(bookingRepository.findExpiredPendingForUpdate(any(), any())).thenReturn(List.of(booking));

        int expired = bookingService.expirePendingBookings();

        assertThat(expired).isEqualTo(1);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        verify(bookingRepository).saveAll(List.of(booking));
    }

    @Test
    void lifecycleAllowsConfirmedToCheckedInToCheckedOutToCompleted() {
        invokeTransition(BookingStatus.CONFIRMED, BookingStatus.CHECKED_IN);
        invokeTransition(BookingStatus.CHECKED_IN, BookingStatus.CHECKED_OUT);
        invokeTransition(BookingStatus.CHECKED_OUT, BookingStatus.COMPLETED);
    }

    @Test
    void cancellationAndAdminTransitionsFollowV2() {
        invokeTransition(BookingStatus.CONFIRMED, BookingStatus.CANCELLED_BY_GUEST);
        invokeTransition(BookingStatus.CONFIRMED, BookingStatus.CANCELLED_BY_HOST);
        invokeTransition(BookingStatus.CONFIRMED, BookingStatus.CANCELLED_BY_ADMIN);
        invokeTransition(BookingStatus.CHECKED_IN, BookingStatus.CANCELLED_BY_ADMIN);

        assertThatThrownBy(() -> invokeTransition(BookingStatus.CHECKED_IN, BookingStatus.CANCELLED_BY_GUEST))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> invokeTransition(BookingStatus.COMPLETED, BookingStatus.CANCELLED_BY_ADMIN))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void paymentSuccessOnlyConfirmsPendingPayment() {
        Booking pending = booking(BookingStatus.PENDING_PAYMENT);
        when(bookingRepository.findByIdForUpdate(pending.getBookingId())).thenReturn(Optional.of(pending));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        bookingService.updateBookingStatus(pending.getBookingId(), UpdateBookingStatusRequest.builder()
                .status(BookingStatus.CONFIRMED)
                .paymentIntentId("pi_123")
                .build());

        assertThat(pending.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(pending.getPaymentIntentId()).isEqualTo("pi_123");
        assertThat(pending.getPaidAt()).isNotNull();
    }

    @Test
    void guestCanReadOnlyTheirOwnBooking() {
        Booking ownBooking = booking(BookingStatus.CONFIRMED);
        when(bookingRepository.findById(ownBooking.getBookingId())).thenReturn(Optional.of(ownBooking));

        assertThat(bookingService.getBookingForCurrentCaller(ownBooking.getBookingId()).getId())
                .isEqualTo(ownBooking.getBookingId());

        ownBooking.setGuestId(UUID.randomUUID());
        assertThatThrownBy(() -> bookingService.getBookingForCurrentCaller(ownBooking.getBookingId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Booking not found");
    }

    @Test
    void statusEndpointRejectsRegularUsersAndAllowsPaymentServiceToken() {
        Booking pending = booking(BookingStatus.PENDING_PAYMENT);
        UpdateBookingStatusRequest request = UpdateBookingStatusRequest.builder()
                .status(BookingStatus.CONFIRMED)
                .paymentIntentId("pi_123")
                .build();

        assertThatThrownBy(() -> bookingService.updateBookingStatusForCurrentCaller(pending.getBookingId(), request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("trusted service");

        // S3 regression: azp alone (anyone holding the leaked client secret) is NOT enough.
        setCurrentJwt("service-account", Map.of("roles", List.of()), "payment_service");
        assertThatThrownBy(() -> bookingService.updateBookingStatusForCurrentCaller(pending.getBookingId(), request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("trusted service");
        // A user token cannot fake the role through azp either.
        setCurrentJwt("guest", Map.of("roles", List.of("USER", "service_payment")), "payment_service");
        assertThatThrownBy(() -> bookingService.updateBookingStatusForCurrentCaller(pending.getBookingId(), request))
                .isInstanceOf(BusinessException.class);

        setCurrentJwt("service-account", Map.of("roles", List.of("SERVICE_PAYMENT")), "payment_service");
        when(bookingRepository.findByIdForUpdate(pending.getBookingId())).thenReturn(Optional.of(pending));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(bookingService.updateBookingStatusForCurrentCaller(pending.getBookingId(), request).getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void availabilityUsesV2BlockingStatesRepositoryQuery() {
        LocalDate checkIn = LocalDate.of(2026, 8, 1);
        LocalDate checkOut = LocalDate.of(2026, 8, 3);
        when(bookingRepository.findConflictingBookings(eq(LISTING_ID), eq(checkIn), eq(checkOut), any())).thenReturn(List.of());

        assertThat(bookingService.isListingAvailable(LISTING_ID, checkIn, checkOut)).isTrue();

        Booking conflict = booking(BookingStatus.CONFIRMED);
        when(bookingRepository.findConflictingBookings(eq(LISTING_ID), eq(checkIn), eq(checkOut), any())).thenReturn(List.of(conflict));

        assertThat(bookingService.isListingAvailable(LISTING_ID, checkIn, checkOut)).isFalse();
    }

    @Test
    void calendarReturnsEveryOccupiedNightAndRejectsInvalidRanges() {
        LocalDate requestedStart = LocalDate.of(2026, 8, 1);
        LocalDate requestedEnd = LocalDate.of(2026, 8, 6);
        Booking reservation = booking(BookingStatus.CONFIRMED);
        reservation.setCheckInDate(LocalDate.of(2026, 8, 2));
        reservation.setCheckOutDate(LocalDate.of(2026, 8, 5));
        when(bookingRepository.findConflictingBookings(eq(LISTING_ID), eq(requestedStart), eq(requestedEnd), any()))
                .thenReturn(List.of(reservation));

        var calendar = bookingService.getListingUnavailableDates(LISTING_ID, requestedStart, requestedEnd);

        assertThat(calendar.getUnavailableDates()).containsExactly(
                LocalDate.of(2026, 8, 2),
                LocalDate.of(2026, 8, 3),
                LocalDate.of(2026, 8, 4)
        );
        assertThatThrownBy(() -> bookingService.getListingUnavailableDates(
                LISTING_ID, requestedEnd, requestedStart))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void hostReservationsAndAdminReservationsBindNonNullSentinelParameters() {
        setCurrentJwt(HOST_ID.toString(), Map.of("roles", List.of("HOST")), "user_service");
        when(bookingRepository.findReservationsForDashboard(
                eq(HOST_ID),
                eq(true),
                eq(new UUID(0L, 0L)),
                eq(false),
                eq(List.of(BookingStatus.PENDING_PAYMENT)),
                eq(false),
                eq(LocalDate.of(1970, 1, 1)),
                eq(false),
                eq(LocalDate.of(9999, 12, 31)),
                eq(false)
        )).thenReturn(List.of());

        var hostPage = bookingService.getHostReservations(null, null, null, null, null, 0, 8);
        assertThat(hostPage.getContent()).isEmpty();

        setCurrentJwt(HOST_ID.toString(), Map.of("roles", List.of("ADMIN")), "user_service");
        when(bookingRepository.findAdminReservationsPage(
                eq(List.of(BookingStatus.CONFIRMED)),
                eq(true),
                eq(LocalDate.of(2027, 1, 1)),
                eq(true),
                eq(LocalDate.of(9999, 12, 31)),
                eq(false),
                any()
        )).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));

        var adminList = bookingService.getAdminReservations(
                List.of(BookingStatus.CONFIRMED),
                null,
                LocalDate.of(2027, 1, 1),
                null,
                null,
                null,
                null,
                null,
                0,
                25
        );
        assertThat(adminList).isEmpty();
    }

    @Test
    void feignErrorDecoderPropagatesDownstream404FromApiResponsePayload() {
        var decoder = new com.bookingservice.config.FeignConfig().feignErrorDecoder();
        var request = feign.Request.create(
                feign.Request.HttpMethod.GET,
                "http://listing-service/listings/00000000-0000-0000-0000-000000000000",
                Map.of(),
                null,
                java.nio.charset.StandardCharsets.UTF_8,
                null
        );
        var response = feign.Response.builder()
                .status(404)
                .reason("Not Found")
                .request(request)
                .headers(Map.of())
                .body("{\"success\":false,\"code\":2001,\"message\":\"Listing not found\"}", java.nio.charset.StandardCharsets.UTF_8)
                .build();

        Exception decoded = decoder.decode("ListingClient#getListingById(String,UUID)", response);
        assertThat(decoded).isInstanceOf(BusinessException.class);
        BusinessException businessEx = (BusinessException) decoded;
        assertThat(businessEx.getStatus()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);
        assertThat(businessEx.getErrorCode()).isEqualTo("NOT_FOUND");
        assertThat(businessEx.getMessage()).isEqualTo("Listing not found");
    }

    private void invokeTransition(BookingStatus from, BookingStatus to) {
        ReflectionTestUtils.invokeMethod(bookingService, "validateStatusTransition", from, to);
    }

    private Booking booking(BookingStatus status) {
        return Booking.builder()
                .bookingId(UUID.randomUUID())
                .listingId(LISTING_ID)
                .guestId(GUEST_ID)
                .hostId(HOST_ID)
                .checkInDate(LocalDate.now().plusDays(10))
                .checkOutDate(LocalDate.now().plusDays(12))
                .status(status)
                .currency("USD")
                .totalPrice(220)
                .build();
    }

    private ListingResponse activeListing() {
        return ListingResponse.builder()
                .listingId(LISTING_ID)
                .hostId(HOST_ID.toString())
                .status(ListingStatus.ACTIVE)
                .maxGuests(4)
                .pricing(ListingPricingResponse.builder()
                        .basePrice(BigDecimal.valueOf(100))
                        .cleaningFee(BigDecimal.valueOf(20))
                        .serviceFeePercentage(BigDecimal.TEN)
                        .currency("USD")
                        .build())
                .houseRules(HouseRulesResponse.builder().petsAllowed(false).build())
                .cancellationPolicyCode("FLEXIBLE")
                .build();
    }

    private void setCurrentJwt(String subject, Map<String, Object> realmAccess, String authorizedParty) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject)
                .claim("realm_access", realmAccess)
                .claim("azp", authorizedParty)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }
}
