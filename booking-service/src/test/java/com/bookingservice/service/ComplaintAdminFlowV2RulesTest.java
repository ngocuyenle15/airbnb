package com.bookingservice.service;

import com.bookingservice.dto.request.AdminComplaintDecisionRequest;
import com.bookingservice.dto.request.BookingRefundRequest;
import com.bookingservice.dto.request.CreateComplaintRequest;
import com.bookingservice.dto.response.RefundResponse;
import com.bookingservice.entity.AdminComplaintDecision;
import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingComplaint;
import com.bookingservice.entity.BookingStatus;
import com.bookingservice.entity.ComplaintStatus;
import com.bookingservice.entity.ComplaintType;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.repository.client.PaymentClient;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ComplaintAdminFlowV2RulesTest {
    private static final UUID BOOKING_ID = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000012");
    private static final UUID HOST_ID = UUID.fromString("00000000-0000-0000-0000-000000000013");
    private static final UUID LISTING_ID = UUID.fromString("00000000-0000-0000-0000-000000000014");

    @Mock BookingComplaintRepository complaintRepository;
    @Mock BookingRepository bookingRepository;
    @Mock PaymentClient paymentClient;
    @Mock ListingClient listingClient;
    @Mock NotificationEventPublisher notificationEventPublisher;
    @Mock RefundOutboxService refundOutboxService;

    ComplaintService complaintService;

    @BeforeEach
    void setUp() {
        complaintService = new ComplaintService(
                complaintRepository,
                bookingRepository,
                listingClient,
                notificationEventPublisher,
                refundOutboxService
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void guestCanCreateComplaintOnlyForCheckedInBooking() {
        setJwt(GUEST_ID, "GUEST");
        Booking booking = checkedInBooking();
        when(bookingRepository.findByIdForUpdate(BOOKING_ID)).thenReturn(Optional.of(booking));
        when(complaintRepository.existsByBookingIdAndStatusIn(any(), any())).thenReturn(false);
        when(complaintRepository.save(any(BookingComplaint.class))).thenAnswer(invocation -> {
            BookingComplaint complaint = invocation.getArgument(0);
            complaint.setComplaintId(UUID.randomUUID());
            return complaint;
        });

        CreateComplaintRequest request = new CreateComplaintRequest();
        request.setType(ComplaintType.SAFETY_ISSUE);
        request.setDescription("Door lock is broken");

        var response = complaintService.createComplaint(BOOKING_ID, request);

        assertThat(response.getStatus()).isEqualTo(ComplaintStatus.WAITING_HOST_RESPONSE);
        assertThat(response.getType()).isEqualTo(ComplaintType.SAFETY_ISSUE);
        verify(notificationEventPublisher).publish(
                org.mockito.ArgumentMatchers.eq("COMPLAINT_CREATED"),
                org.mockito.ArgumentMatchers.eq(HOST_ID),
                org.mockito.ArgumentMatchers.eq("HOST"),
                org.mockito.ArgumentMatchers.anyMap()
        );
    }

    @Test
    void adminFullRefundComplaintCancelsCheckedInBookingByAdmin() {
        setJwt(UUID.fromString("00000000-0000-0000-0000-000000000099"), "ADMIN");
        Booking booking = checkedInBooking();
        BookingComplaint complaint = BookingComplaint.builder()
                .complaintId(UUID.randomUUID())
                .bookingId(BOOKING_ID)
                .guestId(GUEST_ID)
                .hostId(HOST_ID)
                .listingId(LISTING_ID)
                .type(ComplaintType.SAFETY_ISSUE)
                .status(ComplaintStatus.ESCALATED_TO_ADMIN)
                .description("Unsafe")
                .build();
        when(complaintRepository.findByIdForUpdate(complaint.getComplaintId())).thenReturn(Optional.of(complaint));
        when(bookingRepository.findByIdForUpdate(BOOKING_ID)).thenReturn(Optional.of(booking));
        when(complaintRepository.save(any(BookingComplaint.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminComplaintDecisionRequest request = new AdminComplaintDecisionRequest();
        request.setDecision(AdminComplaintDecision.FULL_REFUND);
        request.setAdminNote("Safety issue confirmed");

        var response = complaintService.decideComplaint(complaint.getComplaintId(), request);

        // A1: the refund is queued in the decision transaction (sent after commit with the service token).
        ArgumentCaptor<String> causeCaptor = ArgumentCaptor.forClass(String.class);
        verify(refundOutboxService).enqueue(org.mockito.ArgumentMatchers.eq(BOOKING_ID), any(), any(), any(), any(), causeCaptor.capture(), org.mockito.ArgumentMatchers.eq(complaint.getComplaintId()));
        verifyNoInteractions(paymentClient);
        assertThat(response.getStatus()).isEqualTo(ComplaintStatus.RESOLVED);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED_BY_ADMIN);
        assertThat(causeCaptor.getValue()).isEqualTo("COMPLAINT_DECISION");
    }

    @Test
    void adminComplaintListUsesDatabaseStatusFilteringAndPagination() {
        setJwt(UUID.fromString("00000000-0000-0000-0000-000000000099"), "ADMIN");
        var pageable = PageRequest.of(2, 25);
        when(complaintRepository.findByStatusOrderByCreatedAtDesc(
                ComplaintStatus.ESCALATED_TO_ADMIN, pageable))
                .thenReturn(new PageImpl<>(List.of(), pageable, 75));

        var response = complaintService.getAdminComplaints(
                ComplaintStatus.ESCALATED_TO_ADMIN, pageable);

        assertThat(response.getTotalElements()).isEqualTo(75);
        assertThat(response.getNumber()).isEqualTo(2);
        verify(complaintRepository).findByStatusOrderByCreatedAtDesc(
                ComplaintStatus.ESCALATED_TO_ADMIN, pageable);
    }

    @Test
    void partialRefundWithSubDongDecimalsIsRejectedForVnd() {
        // B1: payment-service transfers whole VND only; 1000.5 used to fail AFTER the decision was made.
        setJwt(UUID.fromString("00000000-0000-0000-0000-000000000099"), "ADMIN");
        Booking booking = checkedInBooking();
        booking.setCurrency("VND");
        booking.setTotalPrice(1_000_000L);
        BookingComplaint complaint = BookingComplaint.builder()
                .complaintId(UUID.randomUUID()).bookingId(BOOKING_ID).guestId(GUEST_ID).hostId(HOST_ID)
                .listingId(LISTING_ID).type(ComplaintType.UNCLEAN)
                .status(ComplaintStatus.ESCALATED_TO_ADMIN).description("Dirty").build();
        when(complaintRepository.findByIdForUpdate(complaint.getComplaintId())).thenReturn(Optional.of(complaint));
        when(bookingRepository.findByIdForUpdate(BOOKING_ID)).thenReturn(Optional.of(booking));

        AdminComplaintDecisionRequest request = new AdminComplaintDecisionRequest();
        request.setDecision(AdminComplaintDecision.PARTIAL_REFUND);
        request.setRefundAmount(new java.math.BigDecimal("1000.5"));
        request.setAdminNote("Room was not cleaned");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> complaintService.decideComplaint(complaint.getComplaintId(), request))
                .isInstanceOf(com.bookingservice.exception.BusinessException.class)
                .hasMessageContaining("decimals");
        verifyNoInteractions(refundOutboxService);

        request.setRefundAmount(new java.math.BigDecimal("1000.00"));
        when(complaintRepository.save(any(BookingComplaint.class))).thenAnswer(invocation -> invocation.getArgument(0));
        complaintService.decideComplaint(complaint.getComplaintId(), request);
        verify(refundOutboxService).enqueue(org.mockito.ArgumentMatchers.eq(BOOKING_ID), any(), any(), any(), any(), any());
    }

    @Test
    void guestCanCreateComplaintForDerivedCheckedInConfirmedBookingWithin24Hours() {
        setJwt(GUEST_ID, "GUEST");
        Booking booking = Booking.builder()
                .bookingId(BOOKING_ID)
                .guestId(GUEST_ID)
                .hostId(HOST_ID)
                .listingId(LISTING_ID)
                .status(BookingStatus.CONFIRMED)
                .paidAt(java.time.LocalDateTime.now().minusHours(3))
                .checkInDate(java.time.LocalDate.now())
                .checkOutDate(java.time.LocalDate.now().plusDays(2))
                .scheduledCheckInAt(java.time.LocalDateTime.now().minusHours(2))
                .scheduledCheckOutAt(java.time.LocalDateTime.now().plusDays(2))
                .totalPrice(300)
                .currency("USD")
                .build();
        when(bookingRepository.findByIdForUpdate(BOOKING_ID)).thenReturn(Optional.of(booking));
        when(complaintRepository.existsByBookingIdAndStatusIn(any(), any())).thenReturn(false);
        when(complaintRepository.save(any(BookingComplaint.class))).thenAnswer(invocation -> {
            BookingComplaint complaint = invocation.getArgument(0);
            complaint.setComplaintId(UUID.randomUUID());
            return complaint;
        });

        CreateComplaintRequest request = new CreateComplaintRequest();
        request.setType(ComplaintType.MISSING_AMENITY);
        request.setDescription("Wifi is not working after check-in");

        var response = complaintService.createComplaint(BOOKING_ID, request);

        assertThat(response.getStatus()).isEqualTo(ComplaintStatus.WAITING_HOST_RESPONSE);
        assertThat(response.getType()).isEqualTo(ComplaintType.MISSING_AMENITY);
    }

    private Booking checkedInBooking() {
        return Booking.builder()
                .bookingId(BOOKING_ID)
                .guestId(GUEST_ID)
                .hostId(HOST_ID)
                .listingId(LISTING_ID)
                .status(BookingStatus.CHECKED_IN)
                .checkInDate(java.time.LocalDate.now())
                .checkOutDate(java.time.LocalDate.now().plusDays(2))
                .checkedInAt(java.time.LocalDateTime.now().minusHours(1))
                .totalPrice(300)
                .currency("USD")
                .build();
    }

    private void setJwt(UUID subject, String role) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(subject.toString())
                .claim("realm_access", Map.of("roles", List.of(role)))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
    }
}
