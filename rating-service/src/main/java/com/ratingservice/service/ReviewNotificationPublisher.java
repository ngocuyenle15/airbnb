package com.ratingservice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
public class ReviewNotificationPublisher {

  private final ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider;
  private final String notificationsTopic;

  public ReviewNotificationPublisher(
      ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider,
      @Value("${kafka.topics.notifications:notification.events}") String notificationsTopic
  ) {
    this.kafkaTemplateProvider = kafkaTemplateProvider;
    this.notificationsTopic = notificationsTopic;
  }

  public void publishReviewCreated(String hostId, String ratingId, String listingId, String bookingId, Double overallRating) {
    publishReviewCreated(hostId, ratingId, listingId, null, bookingId, overallRating);
  }

  public void publishReviewCreated(
      String hostId,
      String ratingId,
      String listingId,
      String listingName,
      String bookingId,
      Double overallRating
  ) {
    if (hostId == null || hostId.isBlank()) {
      return;
    }
    KafkaTemplate<String, Object> kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
    if (kafkaTemplate == null) {
      log.warn("KafkaTemplate bean unavailable; dropping REVIEW_CREATED notification for hostId={} ratingId={}",
          hostId, ratingId);
      return;
    }

    Map<String, Object> payload = new LinkedHashMap<>();
    if (ratingId != null) payload.put("ratingId", ratingId);
    if (listingId != null) payload.put("listingId", listingId);
    if (listingName != null && !listingName.isBlank()) payload.put("listingName", listingName.trim());
    if (bookingId != null) payload.put("bookingId", bookingId);
    if (overallRating != null) payload.put("overallRating", overallRating);

    Map<String, Object> event = new LinkedHashMap<>();
    event.put("eventId", UUID.randomUUID().toString());
    event.put("eventType", "REVIEW_CREATED");
    event.put("channel", "IN_APP");
    event.put("recipientId", hostId);
    event.put("recipientRole", "HOST");
    event.put("payload", payload);
    event.put("meta", Map.of());
    event.put("occurredAt", Instant.now());

    Runnable send = () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
      try {
        var future = kafkaTemplate.send(notificationsTopic, "REVIEW_CREATED:" + hostId, event);
        if (future != null) {
          future.whenComplete((result, ex) -> {
            if (ex != null) {
              log.warn("Async Kafka send failed for REVIEW_CREATED hostId={} ratingId={}", hostId, ratingId, ex);
            }
          });
        }
      } catch (RuntimeException ex) {
        log.warn("Failed to publish REVIEW_CREATED notification for hostId={} ratingId={}", hostId, ratingId, ex);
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
}
