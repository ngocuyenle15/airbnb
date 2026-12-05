package com.bookingservice.service;

import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.response.BookingDetailResponse;
import com.bookingservice.dto.response.ListingAccessInfoResponse;
import com.bookingservice.dto.response.ListingResponse;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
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
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingAccessInfoTest {

    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID HOST_ID = UUID.fromString("00000000-0000-0000-0000-000000000012");
    private static final UUID LISTING_ID = UUID.fromString("00000000-0000-0000-0000-000000000013");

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
        Jwt jwt = Jwt.withTokenValue("guest-token")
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
    void confirmedBookingDetailIncludesListingAccessInfoAndGuideSteps() {
        Booking booking = bookingWithStatus(BookingStatus.CONFIRMED);
        when(bookingRepository.findById(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(listingClient.getListingById("Bearer booking-service-token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(listing()).build());

        ListingAccessInfoResponse accessInfo = ListingAccessInfoResponse.builder()
                .listingId(LISTING_ID)
                .wifiPassword("StrongWifi!23")
                .entryCode("4589#")
                .smartLockInstructions("Enter code then press #")
                .keyPickupInstructions("Lockbox next to gate")
                .checkInGuide(List.of(
                        ListingAccessInfoResponse.GuideStepResponse.builder()
                                .stepNumber(1)
                                .title("Arrive at lobby")
                                .description("Ring bell 204")
                                .build()
                ))
                .build();
        when(listingClient.getAccessInfoByListing("Bearer booking-service-token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingAccessInfoResponse>builder().data(accessInfo).build());

        BookingDetailResponse detail = bookingService.getMyBookingDetail(booking.getBookingId());

        assertThat(detail.getAccessInfo()).isNotNull();
        assertThat(detail.getAccessInfo().getWifiPassword()).isEqualTo("StrongWifi!23");
        assertThat(detail.getAccessInfo().getEntryCode()).isEqualTo("4589#");
        assertThat(detail.getAccessInfo().getSmartLockInstructions()).isEqualTo("Enter code then press #");
        assertThat(detail.getAccessInfo().getKeyPickupInstructions()).isEqualTo("Lockbox next to gate");
        assertThat(detail.getAccessInfo().getCheckInGuide()).hasSize(1);
        assertThat(detail.getAccessInfo().getCheckInGuide().getFirst().getTitle()).isEqualTo("Arrive at lobby");
        verify(listingClient).getAccessInfoByListing("Bearer booking-service-token", LISTING_ID);
    }

    @Test
    void pendingPaymentBookingDoesNotFetchOrExposeAccessInfo() {
        Booking booking = bookingWithStatus(BookingStatus.PENDING_PAYMENT);
        when(bookingRepository.findById(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(listingClient.getListingById("Bearer booking-service-token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(listing()).build());

        BookingDetailResponse detail = bookingService.getMyBookingDetail(booking.getBookingId());

        assertThat(detail.getAccessInfo()).isNotNull();
        assertThat(detail.getAccessInfo().getWifiPassword()).isNull();
        assertThat(detail.getAccessInfo().getEntryCode()).isNull();
        assertThat(detail.getAccessInfo().getCheckInGuide()).hasSize(2);
        assertThat(detail.getListing().getAddress()).isNull();
        assertThat(detail.getAccessInfo().getCheckInGuide().get(1).getDescription()).doesNotContain("123 Nguyen Hue");
        verify(listingClient, never()).getAccessInfoByListing(any(), any());
    }

    @Test
    void completedBookingHidesAccessInfoAfterStayCompletes() {
        Booking booking = bookingWithStatus(BookingStatus.COMPLETED);
        booking.setCompletedAt(java.time.LocalDateTime.now().minusDays(1));
        when(bookingRepository.findById(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(listingClient.getListingById("Bearer booking-service-token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(listing()).build());

        BookingDetailResponse detail = bookingService.getMyBookingDetail(booking.getBookingId());

        assertThat(detail.getAccessInfo().getWifiPassword()).isNull();
        assertThat(detail.getAccessInfo().getEntryCode()).isNull();
        verify(listingClient, never()).getAccessInfoByListing(any(), any());
    }

    @Test
    void fallsBackGracefullyWhenListingHasNoAccessInfoConfigured() {
        Booking booking = bookingWithStatus(BookingStatus.CONFIRMED);
        when(bookingRepository.findById(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(listingClient.getListingById("Bearer booking-service-token", LISTING_ID))
                .thenReturn(ApiResponse.<ListingResponse>builder().data(listing()).build());
        when(listingClient.getAccessInfoByListing("Bearer booking-service-token", LISTING_ID))
                .thenThrow(new RuntimeException("404 Not Found"));

        BookingDetailResponse detail = bookingService.getMyBookingDetail(booking.getBookingId());

        assertThat(detail.getAccessInfo()).isNotNull();
        assertThat(detail.getAccessInfo().getWifiPassword()).isNull();
        assertThat(detail.getAccessInfo().getEntryCode()).isNull();
        assertThat(detail.getAccessInfo().getCheckInGuide()).hasSize(2);
    }

    private Booking bookingWithStatus(BookingStatus status) {
        return Booking.builder()
                .bookingId(UUID.randomUUID())
                .listingId(LISTING_ID)
                .guestId(GUEST_ID)
                .hostId(HOST_ID)
                .checkInDate(LocalDate.now().plusDays(3))
                .checkOutDate(LocalDate.now().plusDays(5))
                .totalNights(2)
                .totalPrice(2_000_000L)
                .currency("VND")
                .status(status)
                .build();
    }

    private ListingResponse listing() {
        return ListingResponse.builder()
                .listingId(LISTING_ID)
                .title("Cozy Loft")
                .address("123 Nguyen Hue")
                .city("Ho Chi Minh City")
                .country("Vietnam")
                .checkInStartTime(LocalTime.of(14, 0))
                .checkInEndTime(LocalTime.of(22, 0))
                .build();
    }
}
