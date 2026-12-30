package com.notificationservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.notificationservice.dto.NotificationResponse;
import com.notificationservice.model.NotificationDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationKafkaListenerTest {
    private NotificationService notificationService;
    private NotificationStreamService notificationStreamService;
    private NotificationKafkaListener listener;

    @BeforeEach
    void setUp() {
        notificationService = mock(NotificationService.class);
        notificationStreamService = mock(NotificationStreamService.class);
        listener = new NotificationKafkaListener(
                new ObjectMapper(),
                notificationService,
                notificationStreamService
        );
    }

    @Test
    void storesAndStreamsSupportedNotifications() {
        NotificationDocument saved = NotificationDocument.builder()
                .id("notification-1")
                .userId("user-1")
                .type("BOOKING_CONFIRMED")
                .build();
        NotificationResponse response = NotificationResponse.builder()
                .id("notification-1")
                .type("BOOKING_CONFIRMED")
                .build();

        when(notificationService.saveEvent(argThat(event ->
                "user-1".equals(event.getRecipientId())
                        && "BOOKING_CONFIRMED".equals(event.getEventType())
        ))).thenReturn(saved);
        when(notificationService.toResponse(saved)).thenReturn(response);

        listener.handle(("""
                {"eventType":"BOOKING_CONFIRMED","recipientId":"user-1"}
                """).getBytes());

        verify(notificationService).toResponse(saved);
        verify(notificationStreamService).publish("user-1", response);
    }

    @Test
    void ignoresRetiredMessageNotifications() {
        listener.handle(("""
                {"eventType":"MESSAGE","recipientId":"user-1"}
                """).getBytes());

        verifyNoInteractions(notificationService, notificationStreamService);
    }

    @Test
    void ignoresNotificationsWithoutRecipient() {
        listener.handle(("""
                {"eventType":"BOOKING_CONFIRMED"}
                """).getBytes());

        verify(notificationService, never()).saveEvent(argThat(event -> true));
        verifyNoInteractions(notificationStreamService);
    }

    @Test
    void propagatesProcessingFailuresSoKafkaCanRetry() {
        when(notificationService.saveEvent(argThat(event -> true)))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> listener.handle(("""
                {"eventType":"BOOKING_CONFIRMED","recipientId":"user-1"}
                """).getBytes()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Failed to process notification event");

        verifyNoInteractions(notificationStreamService);
    }

    @Test
    void fansOutAdminRoleNotificationsToAllActiveAdminsWithScopedEventId() {
        AdminRecipientDirectory adminDirectory = mock(AdminRecipientDirectory.class);
        when(adminDirectory.getActiveAdminIds()).thenReturn(java.util.List.of("admin-1", "admin-2"));
        NotificationKafkaListener adminListener = new NotificationKafkaListener(
                new ObjectMapper(), notificationService, notificationStreamService, adminDirectory);

        NotificationDocument doc1 = NotificationDocument.builder().id("n1").userId("admin-1").type("COMPLAINT_ESCALATED").build();
        NotificationDocument doc2 = NotificationDocument.builder().id("n2").userId("admin-2").type("COMPLAINT_ESCALATED").build();
        NotificationResponse res1 = NotificationResponse.builder().id("n1").type("COMPLAINT_ESCALATED").build();
        NotificationResponse res2 = NotificationResponse.builder().id("n2").type("COMPLAINT_ESCALATED").build();

        when(notificationService.saveEvent(argThat(e -> e != null && "admin-1".equals(e.getRecipientId()) && "evt-9:admin-1".equals(e.getEventId()))))
                .thenReturn(doc1);
        when(notificationService.saveEvent(argThat(e -> e != null && "admin-2".equals(e.getRecipientId()) && "evt-9:admin-2".equals(e.getEventId()))))
                .thenReturn(doc2);
        when(notificationService.toResponse(doc1)).thenReturn(res1);
        when(notificationService.toResponse(doc2)).thenReturn(res2);

        adminListener.handle(("""
                {"eventId":"evt-9","eventType":"COMPLAINT_ESCALATED","recipientRole":"ADMIN","payload":{"bookingId":"b-1"}}
                """).getBytes());

        verify(notificationStreamService).publish("admin-1", res1);
        verify(notificationStreamService).publish("admin-2", res2);
    }

    @Test
    void malformedEventsAreMarkedNotRetryable() {
        assertThatThrownBy(() -> listener.handle("{".getBytes())).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> listener.handle("null".getBytes())).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void deadLetteredAdminEventIsDeliveredOnceUserServiceIsBack() {
        AdminRecipientDirectory adminDirectory = mock(AdminRecipientDirectory.class);
        when(adminDirectory.getActiveAdminIds())
                .thenThrow(new IllegalStateException("user-service down"))
                .thenReturn(java.util.List.of("admin-1"));
        NotificationKafkaListener adminListener = new NotificationKafkaListener(
                new ObjectMapper(), notificationService, notificationStreamService, adminDirectory);
        byte[] event = """
                {"eventId":"evt-1","eventType":"REFUND_FAILED","recipientRole":"ADMIN"}
                """.getBytes();

        assertThatThrownBy(() -> adminListener.handle(event)).isInstanceOf(IllegalStateException.class);
        adminListener.replayDeadLetter(event);

        verify(notificationService).saveEvent(argThat(saved -> "evt-1:admin-1".equals(saved.getEventId())));
    }
}
