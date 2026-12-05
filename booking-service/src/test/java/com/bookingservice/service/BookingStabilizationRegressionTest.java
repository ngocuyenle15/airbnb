package com.bookingservice.service;

import com.bookingservice.dto.request.AdminForceCancelRequest;
import com.bookingservice.dto.request.AdminListingStatusRequest;
import com.bookingservice.dto.response.ListingAvailabilityCheckResponse;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.exception.BusinessException;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.scheduler.BookingExpirationScheduler;
import com.bookingservice.security.ServiceTokenProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingStabilizationRegressionTest {

    @Mock private BookingService bookingService;
    @Mock private RefundOutboxService refundOutboxService;
    @Mock private BookingComplaintRepository complaintRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private ListingClient listingClient;
    @Mock private NotificationEventPublisher notificationEventPublisher;
    @Mock private ServiceTokenProvider serviceTokenProvider;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void refundOutboxSchedulerUsesBusinessZoneEvenUnderUtcJvm() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            BookingExpirationScheduler scheduler = new BookingExpirationScheduler(bookingService, refundOutboxService);
            LocalDateTime expected = LocalDateTime.now(BookingService.BUSINESS_ZONE);

            scheduler.sendPendingRefunds();

            ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(refundOutboxService).sendDue(captor.capture());
            long diffSeconds = Math.abs(ChronoUnit.SECONDS.between(expected, captor.getValue()));
            assertThat(diffSeconds).isLessThan(10L);
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void forceCancelRejectsRefundExceedingRemainingAfterPriorOutboxEntries() {
        authenticateAsAdmin();
        UUID bookingId = UUID.randomUUID();
        Booking booking = Booking.builder()
                .bookingId(bookingId)
                .listingId(UUID.randomUUID())
                .hostId(UUID.randomUUID())
                .guestId(UUID.randomUUID())
                .checkInDate(LocalDate.now().plusDays(2))
                .checkOutDate(LocalDate.now().plusDays(5))
                .totalPrice(1_000_000L)
                .currency("VND")
                .status(BookingStatus.CONFIRMED)
                .build();

        ComplaintService complaintService = new ComplaintService(
                complaintRepository, bookingRepository, listingClient,
                notificationEventPublisher, refundOutboxService, serviceTokenProvider);

        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(refundOutboxService.sumActiveRefundAmountByBookingId(bookingId)).thenReturn(BigDecimal.valueOf(600_000));

        AdminForceCancelRequest req = new AdminForceCancelRequest();
        req.setReason("Safety");
        req.setAdminNote("Second refund attempt");
        req.setRefundAmount(BigDecimal.valueOf(500_000));

        assertThatThrownBy(() -> complaintService.forceCancelBooking(bookingId, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("exceeds remaining refundable");
    }

    @Test
    void suspendListingUsesServiceBookingTokenToPreventDuplicateNotifications() {
        authenticateAsAdmin();
        UUID listingId = UUID.randomUUID();
        ComplaintService complaintService = new ComplaintService(
                complaintRepository, bookingRepository, listingClient,
                notificationEventPublisher, refundOutboxService, serviceTokenProvider);

        when(serviceTokenProvider.bearerToken()).thenReturn("Bearer service-booking-token");

        AdminListingStatusRequest req = new AdminListingStatusRequest();
        req.setReason("Repeated cancellations");
        req.setSuspendedUntil(LocalDateTime.now(BookingService.BUSINESS_ZONE).plusDays(7));

        complaintService.suspendListing(listingId, req);

        verify(listingClient).suspendListing(eq("Bearer service-booking-token"), eq(listingId), any());
    }

    @Test
    void availabilityCheckResponseResolvesListingServiceMessageAndReasons() {
        ListingAvailabilityCheckResponse response = ListingAvailabilityCheckResponse.builder()
                .available(false)
                .reasons(List.of("HOST_BLOCKED_DATE"))
                .message("The host has blocked at least one date in this range.")
                .build();

        assertThat(response.resolvedReasonMessage())
                .isEqualTo("The host has blocked at least one date in this range.");

        ListingAvailabilityCheckResponse reasonsOnly = ListingAvailabilityCheckResponse.builder()
                .available(false)
                .reasons(List.of("MIN_NIGHTS_NOT_MET"))
                .build();
        assertThat(reasonsOnly.resolvedReasonMessage()).isEqualTo("MIN_NIGHTS_NOT_MET");
    }

    private void authenticateAsAdmin() {
        Jwt jwt = new Jwt(
                "admin-token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("alg", "none"),
                Map.of("sub", UUID.randomUUID().toString(), "realm_access", Map.of("roles", List.of("ADMIN")))
        );
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }
}
