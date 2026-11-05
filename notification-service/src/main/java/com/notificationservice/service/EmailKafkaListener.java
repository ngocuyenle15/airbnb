package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.notificationservice.config.TemplateMappingConfig;
import com.notificationservice.dto.request.Recipient;
import com.notificationservice.dto.request.SendEmailRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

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
        NotificationEvent event = objectMapper.readValue(message, NotificationEvent.class);

        String templateName = mappingConfig.getTemplates().get(event.getEventType());
        if (templateName == null) {
            throw new IllegalArgumentException("No email template mapping for event " + event.getEventType());
        }

        String html = templateEngineService.render(templateName, event.getPayload());
        String subject = "Welcome " + event.getPayload().get("firstName");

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
