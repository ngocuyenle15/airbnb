package com.paymentservice.event;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record NotificationEvent(
        String eventId,
        String eventType,
        String channel,
        String recipientId,
        String recipientRole,
        Map<String, Object> payload,
        Instant occurredAt
) {
    public NotificationEvent(
            String eventType,
            String channel,
            String recipientId,
            String recipientRole,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        this(UUID.randomUUID().toString(), eventType, channel, recipientId, recipientRole, payload, occurredAt);
    }
}
