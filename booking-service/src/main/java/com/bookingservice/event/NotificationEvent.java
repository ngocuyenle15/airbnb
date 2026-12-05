package com.bookingservice.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record NotificationEvent(
        String eventId,
        String eventType,
        String channel,
        String recipientId,
        String recipientRole,
        String title,
        String message,
        Map<String, Object> meta,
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
            Map<String, Object> meta,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        this(UUID.randomUUID().toString(), eventType, channel, recipientId, recipientRole, title, message, meta, payload, occurredAt);
    }
}
