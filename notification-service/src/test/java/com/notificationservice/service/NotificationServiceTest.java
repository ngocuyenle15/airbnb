package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.notificationservice.model.NotificationDocument;
import com.notificationservice.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.Map;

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
}
