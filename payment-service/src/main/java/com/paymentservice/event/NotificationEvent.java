package com.paymentservice.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** title/message are optional; notification-service derives them from the event type when null. */
public record NotificationEvent(
        String eventId,
        String eventType,
        String channel,
        String recipientId,
        String recipientRole,
        String title,
        String message,
        Map<String, Object> payload,
        Instant occurredAt
) {
    public NotificationEvent(
            String eventType,
            String channel,
            String recipientId,
            String recipientRole,
            String title,
            String message,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        this(UUID.randomUUID().toString(), eventType, channel, recipientId, recipientRole,
                title, message, payload, occurredAt);
    }
}
