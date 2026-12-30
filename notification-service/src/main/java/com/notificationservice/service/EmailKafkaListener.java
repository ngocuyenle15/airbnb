package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.notificationservice.config.TemplateMappingConfig;
import com.notificationservice.dto.request.Recipient;
import com.notificationservice.dto.request.SendEmailRequest;
import com.notificationservice.model.SentEmailDocument;
import com.notificationservice.repository.SentEmailRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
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
    SentEmailRepository sentEmailRepository;

    @KafkaListener(topics = "user.notification.email", containerFactory = "emailKafkaListenerContainerFactory")
    public void send(byte[] message) {
        NotificationEvent event;
        try {
            event = objectMapper.readValue(message, NotificationEvent.class);
        } catch (IOException ex) {
            throw new InvalidEventException("Failed to deserialize email notification event", ex);
        }

        if (event == null) {
            throw new InvalidEventException("Email notification event is empty");
        }

        String templateName = mappingConfig.getTemplates().get(event.getEventType());
        if (templateName == null) {
            throw new InvalidEventException("No email template mapping for event " + event.getEventType());
        }

        // Events published before eventId existed have none and cannot be de-duplicated.
        String eventId = event.getEventId() != null && !event.getEventId().isBlank()
                ? event.getEventId().trim()
                : null;
        if (eventId != null && sentEmailRepository.existsById(eventId)) {
            log.info("Skipping email already sent for event {}", event.getEventType());
            return;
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

        if (eventId != null) {
            recordSent(eventId);
        }
    }

    private void recordSent(String eventId) {
        try {
            sentEmailRepository.save(new SentEmailDocument(eventId, Instant.now()));
        } catch (DataAccessException ex) {
            // The email is out; failing here would make Kafka deliver the event again and send it twice.
            log.warn("Email sent but could not be recorded; a redelivery would send it again", ex);
        }
    }
}
