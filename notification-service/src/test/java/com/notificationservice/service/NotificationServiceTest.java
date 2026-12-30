package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.notificationservice.model.NotificationDocument;
import com.notificationservice.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    @Test
    void rejectsMissingOrForeignNotificationsWhenMarkingRead() {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.findByIdAndUserId("notification-1", "user-1"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markAsRead("user-1", "notification-1"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        verify(repository).findByIdAndUserId("notification-1", "user-1");
    }

    @Test
    void storesOnlySafeNavigationMetadataForApplicationNotifications() {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.save(any(NotificationDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        NotificationEvent event = NotificationEvent.builder()
                .eventType("BOOKING_CONFIRMED")
                .recipientId("user-1")
                .recipientRole("GUEST")
                .payload(Map.of(
                        "bookingId", "booking-1",
                        "listingId", "listing-1",
                        "guestId", "private-guest-id",
                        "totalAmount", "999.00",
                        "nested", Map.of("email", "private@example.com")))
                .meta(Map.of("href", "https://evil.example/phishing", "secret", "private"))
                .build();

        NotificationDocument saved = service.saveEvent(event);

        assertThat(saved.getMeta())
                .containsEntry("bookingId", "booking-1")
                .containsEntry("listingId", "listing-1")
                .containsEntry("href", "/trips/booking-1")
                .doesNotContainKeys("guestId", "totalAmount", "nested", "secret");
    }

    @Test
    void skipsDuplicateEventIdIdempotently() {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.save(any(NotificationDocument.class)))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("duplicate eventId"));

        NotificationDocument result = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-dup-1")
                .eventType("REFUND_COMPLETED")
                .recipientId("user-1")
                .recipientRole("GUEST")
                .payload(Map.of("bookingId", "booking-1", "refundAmount", "500000", "currency", "VND"))
                .build());

        assertThat(result).isNull();
    }

    @Test
    void resolvesTemplatesAndSafeHrefsForRefundComplaintAndPenaltyEvents() {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.save(any(NotificationDocument.class))).thenAnswer(invocation -> invocation.getArgument(0));

        NotificationDocument refundCompleted = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-r1")
                .eventType("REFUND_COMPLETED")
                .recipientId("guest-1")
                .recipientRole("GUEST")
                .payload(Map.of("bookingId", "booking-1", "refundAmount", "500000", "currency", "VND", "secret", "x"))
                .build());
        assertThat(refundCompleted.getTitle()).isEqualTo("Refund completed");
        assertThat(refundCompleted.getMeta()).containsEntry("href", "/trips/booking-1").doesNotContainKey("secret");

        NotificationDocument complaintEscalated = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-c1")
                .eventType("COMPLAINT_ESCALATED")
                .recipientId("admin-1")
                .recipientRole("ADMIN")
                .payload(Map.of("bookingId", "booking-1", "complaintId", "comp-1"))
                .build());
        assertThat(complaintEscalated.getTitle()).isEqualTo("Complaint escalated to admin");
        assertThat(complaintEscalated.getMeta()).containsEntry("href", "/admin/complaints");

        NotificationDocument penalty = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-p1")
                .eventType("HOST_PENALTY_CREATED")
                .recipientId("host-1")
                .recipientRole("HOST")
                .payload(Map.of("bookingId", "booking-1", "penaltyId", "pen-1", "points", 2))
                .build());
        assertThat(penalty.getTitle()).isEqualTo("Host cancellation penalty applied");
        assertThat(penalty.getMeta()).containsEntry("href", "/host/reservations");
    }

    @ParameterizedTest
    @MethodSource("suspendedUntilForms")
    void showsSuspensionEndAsReadableDateForStringAndArrayForms(Object suspendedUntil, String isoValue) {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.save(any(NotificationDocument.class))).thenAnswer(invocation -> invocation.getArgument(0));

        NotificationDocument saved = service.saveEvent(NotificationEvent.builder()
                .eventType("LISTING_SUSPENDED")
                .recipientId("host-1")
                .recipientRole("HOST")
                .payload(Map.of("listingName", "Villa", "suspendedUntil", suspendedUntil))
                .build());

        assertThat(saved.getMessage()).isEqualTo("Admin suspended \"Villa\" until 30/12/2026 10:15.");
        assertThat(saved.getMeta()).containsEntry("suspendedUntil", isoValue);
    }

    static Stream<Arguments> suspendedUntilForms() {
        return Stream.of(
                Arguments.of("2026-12-30T10:15", "2026-12-30T10:15"),
                Arguments.of("2026-12-30T10:15:07.123456", "2026-12-30T10:15:07.123456"),
                Arguments.of(List.of(2026, 12, 30, 10, 15), "2026-12-30T10:15"),
                Arguments.of(List.of(2026, 12, 30, 10, 15, 7, 123_456_000), "2026-12-30T10:15:07.123456"));
    }
}
