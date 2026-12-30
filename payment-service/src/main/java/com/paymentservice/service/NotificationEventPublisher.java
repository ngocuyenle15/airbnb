package com.paymentservice.service;

import com.paymentservice.event.NotificationEvent;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationEventPublisher {
    private final KafkaTemplate<String, Object> kafkaTemplate;

    // KafkaTemplate.send() blocks for up to max.block.ms while Kafka is unreachable, so it never runs
    // on the request thread (which still holds its DB connection in afterCommit). One thread keeps order.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1000),
            runnable -> {
                Thread thread = new Thread(runnable, "notification-publish");
                thread.setDaemon(true);
                return thread;
            });

    @Value("${kafka.topics.notifications:notification.events}")
    private String notificationsTopic;

    public void publish(String eventType, UUID recipientId, String recipientRole, Map<String, Object> payload) {
        publish(eventType, recipientId, recipientRole, null, null, payload);
    }

    public void publishToRole(String eventType, String role, Map<String, Object> payload) {
        publish(eventType, (UUID) null, role, payload);
    }

    /** Alert for every admin with an explicit text (used when the event type alone is not descriptive). */
    public void publishAdminAlert(String eventType, String title, String message, Map<String, Object> payload) {
        publish(eventType, null, "ADMIN", title, message, payload);
    }

    private void publish(String eventType, UUID recipientId, String recipientRole,
                         String title, String message, Map<String, Object> payload) {
        NotificationEvent event = new NotificationEvent(
                eventType,
                "IN_APP",
                recipientId != null ? recipientId.toString() : null,
                recipientRole,
                title,
                message,
                payload != null ? payload : Map.of(),
                Instant.now()
        );
        String key = eventType + ":" + (recipientId != null ? recipientId : recipientRole);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enqueue(key, event);
                }
            });
        } else {
            enqueue(key, event);
        }
    }

    private void enqueue(String key, NotificationEvent event) {
        try {
            executor.execute(() -> send(key, event));
        } catch (RejectedExecutionException exception) {
            log.error("Notification dropped, publish queue is full or stopped: eventType={} recipient={}",
                    event.eventType(), event.recipientId());
        }
    }

    private void send(String key, NotificationEvent event) {
        try {
            kafkaTemplate.send(notificationsTopic, key, event).whenComplete((result, ex) -> {
                if (ex != null) {
                    log.warn("Failed to publish notification eventType={} recipient={}",
                            event.eventType(), event.recipientId(), ex);
                }
            });
        } catch (RuntimeException ex) {
            log.warn("Failed to enqueue notification eventType={} recipient={}",
                    event.eventType(), event.recipientId(), ex);
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}
