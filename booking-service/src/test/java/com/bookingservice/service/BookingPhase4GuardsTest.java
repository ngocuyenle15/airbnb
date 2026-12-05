package com.bookingservice.service;

import com.bookingservice.constant.ListingStatus;
import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.request.AdminForceCancelRequest;
import com.bookingservice.dto.request.CreateBookingRequest;
import com.bookingservice.dto.request.UpdateBookingStatusRequest;
import com.bookingservice.dto.response.HouseRulesResponse;
import com.bookingservice.dto.response.ListingAvailabilityCheckResponse;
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
import com.bookingservice.repository.client.RatingClient;
import com.bookingservice.repository.client.UserClient;
import com.bookingservice.security.ServiceTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingPhase4GuardsTest {

    private static final UUID GUEST_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID HOST_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID LISTING_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Mock BookingRepository bookingRepository;
    @Mock BookingCancellationQuoteRepository cancellationQuoteRepository;
    @Mock BookingComplaintRepository complaintRepository;
    @Mock HostCancellationQuoteRepository hostCancellationQuoteRepository;
    @Mock ListingClient listingClient;
    @Mock RatingClient ratingClient;
    @Mock UserClient userClient;
    @Mock HostPenaltyService hostPenaltyService;
    @Mock NotificationEventPublisher notificationEventPublisher;
    @Mock TransactionTemplate transactionTemplate;
    @Mock ServiceTokenProvider serviceTokenProvider;
    @Mock RefundOutboxService refundOutboxService;

    BookingService bookingService;
    ComplaintService complaintService;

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
        complaintService = new ComplaintService(
                complaintRepository,
                bookingRepository,
                listingClient,
                notificationEventPublisher,
                refundOutboxService
        );
        lenient().when(serviceTokenProvider.bearerToken()).thenReturn("Bearer booking-service-token");
        lenient().when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        setJwt(GUEST_ID.toString(), List.of("GUEST"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createBookingRejectsSelfBooking() {
        setJwt(HOST_ID.toString(), List.of("HOST"));
        when(listingClient.getListingById(any(), eq(LISTING_ID)))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(activeListing(true)).build());

        assertThatThrownBy(() -> bookingService.createBooking(validRequest(0)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("own listing");
    }

    @Test
    void createBookingRejectsChildrenWhenHouseRulesDisallowChildren() {
        when(listingClient.getListingById(any(), eq(LISTING_ID)))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(activeListing(false)).build());

        assertThatThrownBy(() -> bookingService.createBooking(validRequest(1)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Children are not allowed");
    }

    @Test
    void createBookingRejectsHostBlockedCalendarDates() {
        when(listingClient.getListingById(any(), eq(LISTING_ID)))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(activeListing(true)).build());
        when(listingClient.checkBookableAvailability(any(), eq(LISTING_ID), any(), any()))
                .thenReturn(ApiResponse.<ListingAvailabilityCheckResponse>builder()
                        .data(ListingAvailabilityCheckResponse.builder()
                                .listingId(LISTING_ID)
                                .available(false)
                                .reason("Host blocked selected dates")
                                .build())
                        .build());

        assertThatThrownBy(() -> bookingService.createBooking(validRequest(0)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Host blocked selected dates");
    }

    @Test
    void updateBookingStatusRejectsLateConfirmationOnExpiredPendingBooking() {
        Booking expiredPending = Booking.builder()
                .bookingId(UUID.randomUUID())
                .listingId(LISTING_ID)
                .hostId(HOST_ID)
                .guestId(GUEST_ID)
                .checkInDate(LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(5))
                .checkOutDate(LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(7))
                .totalPrice(1_500_000L)
                .currency("VND")
                .status(BookingStatus.PENDING_PAYMENT)
                .expiresAt(LocalDateTime.now(BookingService.BUSINESS_ZONE).minusMinutes(2))
                .build();
        when(bookingRepository.findByIdForUpdate(expiredPending.getBookingId())).thenReturn(Optional.of(expiredPending));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> bookingService.updateBookingStatus(
                expiredPending.getBookingId(),
                UpdateBookingStatusRequest.builder()
                        .status(BookingStatus.CONFIRMED)
                        .paymentIntentId("VNPAY-123")
                        .build()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(expiredPending.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        verify(bookingRepository).save(expiredPending);
    }

    @Test
    void forceCancelRejectsRefundExceedingBookingTotal() {
        setJwt(UUID.randomUUID().toString(), List.of("ADMIN"));
        Booking confirmed = Booking.builder()
                .bookingId(UUID.randomUUID())
                .listingId(LISTING_ID)
                .hostId(HOST_ID)
                .guestId(GUEST_ID)
                .checkInDate(LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(5))
                .checkOutDate(LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(7))
                .totalPrice(1_000_000L)
                .currency("VND")
                .status(BookingStatus.CONFIRMED)
                .build();
        when(bookingRepository.findByIdForUpdate(confirmed.getBookingId())).thenReturn(Optional.of(confirmed));

        AdminForceCancelRequest request = new AdminForceCancelRequest();
        request.setReason("Safety concern");
        request.setAdminNote("Verified report");
        request.setRefundAmount(new BigDecimal("1500000"));

        assertThatThrownBy(() -> complaintService.forceCancelBooking(confirmed.getBookingId(), request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("cannot exceed total booking amount");
    }

    private CreateBookingRequest validRequest(int children) {
        LocalDate checkIn = LocalDate.now(BookingService.BUSINESS_ZONE).plusDays(10);
        return CreateBookingRequest.builder()
                .roomId(LISTING_ID)
                .checkInDate(checkIn)
                .checkOutDate(checkIn.plusDays(2))
                .currency("VND")
                .numberOfAdults(2)
                .numberOfChildren(children)
                .build();
    }

    private ListingResponse activeListing(boolean childrenAllowed) {
        return ListingResponse.builder()
                .listingId(LISTING_ID)
                .hostId(HOST_ID.toString())
                .status(ListingStatus.ACTIVE)
                .maxGuests(4)
                .pricing(ListingPricingResponse.builder().basePrice(new BigDecimal("500000")).currency("VND").build())
                .houseRules(HouseRulesResponse.builder().petsAllowed(false).childrenAllowed(childrenAllowed).build())
                .build();
    }

    private void setJwt(String subject, List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject)
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }
}
