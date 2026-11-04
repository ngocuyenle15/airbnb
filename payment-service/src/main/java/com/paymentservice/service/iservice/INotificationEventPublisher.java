package com.paymentservice.service.iservice;

import java.util.Map;
import java.util.UUID;

public interface INotificationEventPublisher {
    void publish(String eventType, UUID recipientId, String recipientRole, Map<String, Object> payload);

    void publishToRole(String eventType, String role, Map<String, Object> payload);
}
