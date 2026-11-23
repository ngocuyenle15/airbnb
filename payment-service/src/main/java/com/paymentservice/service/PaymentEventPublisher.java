package com.paymentservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentEventPublisher {
    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${kafka.topics.payment-succeeded:payment.succeeded}")
    private String paymentSucceededTopic;

    @Value("${kafka.topics.payout-completed:payout.completed}")
    private String payoutCompletedTopic;

    @Value("${kafka.topics.refund-completed:refund.completed}")
    private String refundCompletedTopic;

    @Value("${kafka.topics.refund-failed:refund.failed}")
    private String refundFailedTopic;

    public void paymentSucceeded(String key, Object event) {
        sendSafely(paymentSucceededTopic, key, event);
    }

    public void payoutCompleted(String key, Object event) {
        sendSafely(payoutCompletedTopic, key, event);
    }

    public void refundCompleted(String key, Object event) {
        sendSafely(refundCompletedTopic, key, event);
    }

    public void refundFailed(String key, Object event) {
        sendSafely(refundFailedTopic, key, event);
    }

    private void sendSafely(String topic, String key, Object event) {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                kafkaTemplate.send(topic, key, event)
                        .whenComplete((result, ex) -> logSendResult(topic, key, ex));
            } catch (RuntimeException ex) {
                log.warn("Failed to enqueue payment event topic={} key={}", topic, key, ex);
            }
        });
    }

    private void logSendResult(String topic, String key, Throwable ex) {
        if (ex != null) {
            log.error("Failed to publish event topic={} key={}", topic, key, ex);
        }
    }
}
