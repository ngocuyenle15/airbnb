package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.notificationservice.config.TemplateMappingConfig;
import com.notificationservice.dto.request.Recipient;
import com.notificationservice.dto.request.SendEmailRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class EmailKafkaListener {
    EmailService emailService;
    ObjectMapper objectMapper;
    TemplateMappingConfig mappingConfig;
    TemplateEngineService templateEngineService;

    @KafkaListener(topics = "user.notification.email")
    public void send(byte[] message) {
        NotificationEvent event;
        try {
            event = objectMapper.readValue(message, NotificationEvent.class);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to deserialize email notification event", ex);
        }

        String templateName = mappingConfig.getTemplates().get(event.getEventType());
        if (templateName == null) {
            throw new IllegalArgumentException("No email template mapping for event " + event.getEventType());
        }

        Map<String, Object> payload = event.getPayload() != null ? event.getPayload() : Map.of();
        String html = templateEngineService.render(templateName, payload);
        Object rawFirstName = payload.get("firstName");
        String firstName = rawFirstName != null && !String.valueOf(rawFirstName).isBlank()
                ? String.valueOf(rawFirstName).trim()
                : "there";
        String subject = "Welcome " + firstName;

        log.info("Received email event {}", event.getEventType());

        SendEmailRequest request = SendEmailRequest.builder()
                .to(Recipient.builder()
                        .email(event.getRecipientEmail())
                        .build())
                .subject(subject)
                .htmlContent(html)
                .build();

        emailService.sendEmail(request);
    }
}
