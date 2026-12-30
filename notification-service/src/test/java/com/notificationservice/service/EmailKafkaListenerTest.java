package com.notificationservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.notificationservice.config.TemplateMappingConfig;
import com.notificationservice.model.SentEmailDocument;
import com.notificationservice.repository.SentEmailRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailKafkaListenerTest {
    private static final byte[] EVENT = """
            {"eventId":"USER_REGISTERED:u1","eventType":"USER_REGISTERED","recipientEmail":"a@example.com"}
            """.getBytes();

    private final EmailService emailService = mock(EmailService.class);
    private final SentEmailRepository sentEmails = mock(SentEmailRepository.class);
    private EmailKafkaListener listener;

    @BeforeEach
    void setUp() {
        TemplateMappingConfig templates = mock(TemplateMappingConfig.class);
        when(templates.getTemplates()).thenReturn(Map.of("USER_REGISTERED", "email/welcome_email"));
        listener = new EmailKafkaListener(
                emailService, new ObjectMapper(), templates, mock(TemplateEngineService.class), sentEmails);
    }

    @Test
    void sendsThenRecordsTheEventId() {
        listener.send(EVENT);

        verify(emailService).sendEmail(any());
        verify(sentEmails).save(argThat((SentEmailDocument sent) -> "USER_REGISTERED:u1".equals(sent.eventId())));
    }

    @Test
    void redeliveredEventIsNotSentAgain() {
        when(sentEmails.existsById("USER_REGISTERED:u1")).thenReturn(true);

        listener.send(EVENT);

        verifyNoInteractions(emailService);
    }

    @Test
    void failedSendIsNotRecordedSoItCanBeRetried() {
        doThrow(new RuntimeException("smtp timeout")).when(emailService).sendEmail(any());

        assertThatThrownBy(() -> listener.send(EVENT)).hasMessage("smtp timeout");

        verify(sentEmails, never()).save(any());
    }

    @Test
    void failureToRecordDoesNotTriggerASecondSend() {
        when(sentEmails.save(any())).thenThrow(new DataAccessResourceFailureException("mongo down"));

        assertThatCode(() -> listener.send(EVENT)).doesNotThrowAnyException();
    }

    @Test
    void eventsWithoutEventIdAreStillSent() {
        listener.send("""
                {"eventType":"USER_REGISTERED","recipientEmail":"a@example.com"}
                """.getBytes());

        verify(emailService).sendEmail(any());
        verifyNoInteractions(sentEmails);
    }

    @Test
    void unusableEventsAreMarkedNotRetryable() {
        assertThatThrownBy(() -> listener.send("{".getBytes())).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> listener.send("{\"eventType\":\"OTHER\"}".getBytes()))
                .isInstanceOf(InvalidEventException.class);
    }
}
