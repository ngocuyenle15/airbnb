package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.notificationservice.model.NotificationDocument;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

@Component
@Slf4j
public class NotificationKafkaListener {
    private static final String RETIRED_MESSAGE_TYPE = "MESSAGE";

    private final ObjectMapper objectMapper;
    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;
    private final AdminRecipientDirectory adminRecipientDirectory;

    public NotificationKafkaListener(
            ObjectMapper objectMapper,
            NotificationService notificationService,
            NotificationStreamService notificationStreamService
    ) {
        this(objectMapper, notificationService, notificationStreamService, null);
    }

    @Autowired
    public NotificationKafkaListener(
            ObjectMapper objectMapper,
            NotificationService notificationService,
            NotificationStreamService notificationStreamService,
            AdminRecipientDirectory adminRecipientDirectory
    ) {
        this.objectMapper = objectMapper;
        this.notificationService = notificationService;
        this.notificationStreamService = notificationStreamService;
        this.adminRecipientDirectory = adminRecipientDirectory;
    }

    @KafkaListener(topics = "${notification.kafka.topic:notification.events}")
    public void handle(byte[] message) {
        NotificationEvent event = parse(message);
        try {
            if (RETIRED_MESSAGE_TYPE.equalsIgnoreCase(event.getEventType())) {
                log.debug("Ignoring retired MESSAGE notification event");
                return;
            }

            if (event.getRecipientId() == null || event.getRecipientId().isBlank()) {
                if ("ADMIN".equalsIgnoreCase(event.getRecipientRole()) && adminRecipientDirectory != null) {
                    fanOutToAdmins(event);
                }
                return;
            }

            persistAndStream(event);
        } catch (Exception ex) {
            log.error("Failed to process notification kafka event; leaving it unacknowledged for retry", ex);
            throw new IllegalStateException("Failed to process notification event", ex);
        }
    }

    /**
     * Replays events that failed on the main topic (user-service or MongoDB down). Safe to repeat: saved
     * notifications are unique by eventId.
     */
    @KafkaListener(
            topics = "${notification.kafka.topic:notification.events}.DLT",
            containerFactory = "dltKafkaListenerContainerFactory"
    )
    public void replayDeadLetter(byte[] message) {
        handle(message);
    }

    private NotificationEvent parse(byte[] message) {
        NotificationEvent event;
        try {
            event = objectMapper.readValue(message, NotificationEvent.class);
        } catch (IOException ex) {
            throw new InvalidEventException("Failed to deserialize notification event", ex);
        }
        if (event == null) {
            throw new InvalidEventException("Notification event is empty");
        }
        return event;
    }

    private void fanOutToAdmins(NotificationEvent event) {
        List<String> adminIds = adminRecipientDirectory.getActiveAdminIds();
        if (adminIds.isEmpty()) {
            log.warn("No active admin recipients found for ADMIN notification eventType={}", event.getEventType());
            return;
        }
        String baseEventId = event.getEventId();
        for (String adminId : adminIds) {
            NotificationEvent copy = NotificationEvent.builder()
                    .eventId(baseEventId != null && !baseEventId.isBlank() ? baseEventId + ":" + adminId : null)
                    .eventType(event.getEventType())
                    .channel(event.getChannel())
                    .recipientId(adminId)
                    .recipientRole("ADMIN")
                    .recipientEmail(event.getRecipientEmail())
                    .locale(event.getLocale())
                    .title(event.getTitle())
                    .message(event.getMessage())
                    .meta(event.getMeta())
                    .payload(event.getPayload())
                    .occurredAt(event.getOccurredAt())
                    .build();
            persistAndStream(copy);
        }
    }

    private void persistAndStream(NotificationEvent event) {
        NotificationDocument saved = notificationService.saveEvent(event);
        if (saved == null) {
            return;
        }
        notificationStreamService.publish(
                saved.getUserId(),
                notificationService.toResponse(saved)
        );
        log.info("Notification stored for user={} type={} id={}", saved.getUserId(), saved.getType(), saved.getId());
    }
}
