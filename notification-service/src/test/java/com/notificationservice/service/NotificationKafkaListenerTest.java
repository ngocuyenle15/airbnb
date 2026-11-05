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
}
