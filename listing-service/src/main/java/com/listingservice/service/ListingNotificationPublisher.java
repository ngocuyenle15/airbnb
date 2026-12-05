package com.listingservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
public class ListingNotificationPublisher {

    private final ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider;
    private final String notificationsTopic;

    public ListingNotificationPublisher(
            ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider,
            @Value("${kafka.topics.notifications:notification.events}") String notificationsTopic
    ) {
        this.kafkaTemplateProvider = kafkaTemplateProvider;
        this.notificationsTopic = notificationsTopic;
    }

    public void publishDirectAdminStatusEvent(
            String eventType,
            UUID listingId,
            String hostId,
            String listingTitle,
            String reason,
            LocalDateTime suspendedUntil
    ) {
        if (isServiceBookingCaller()) {
            // booking-service already publishes notifications when suspending/unsuspending via ComplaintService/HostPenalty.
            return;
        }
        KafkaTemplate<String, Object> kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
        if (kafkaTemplate == null) {
            log.warn("KafkaTemplate bean unavailable; dropping {} notification for listingId={} hostId={}",
                    eventType, listingId, hostId);
            return;
        }
        if (hostId == null || hostId.isBlank()) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("listingId", listingId.toString());
        payload.put("listingName", listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Listing " + listingId);
        if (reason != null && !reason.isBlank()) {
            payload.put("content", reason.trim());
        }
        if (suspendedUntil != null) {
            payload.put("suspendedUntil", suspendedUntil.toString());
        }

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", UUID.randomUUID().toString());
        event.put("eventType", eventType);
        event.put("channel", "IN_APP");
        event.put("recipientId", hostId);
        event.put("recipientRole", "HOST");
        event.put("payload", payload);
        event.put("meta", Map.of("href", "/host/listings"));
        event.put("occurredAt", Instant.now());

        Runnable send = () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                var future = kafkaTemplate.send(notificationsTopic, eventType + ":" + hostId, event);
                if (future != null) {
                    future.whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("Async Kafka send failed for {} listingId={} hostId={}", eventType, listingId, hostId, ex);
                        }
                    });
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to publish {} notification for listingId={} hostId={}", eventType, listingId, hostId, ex);
            }
        });

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private boolean isServiceBookingCaller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }
        return auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_SERVICE_BOOKING".equals(a.getAuthority()) || "SERVICE_BOOKING".equals(a.getAuthority()));
    }
}
