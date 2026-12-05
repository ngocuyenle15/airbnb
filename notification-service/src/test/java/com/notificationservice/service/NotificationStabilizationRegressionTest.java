package com.notificationservice.service;

import com.event.dto.NotificationEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.notificationservice.client.UserAdminClient;
import com.notificationservice.model.NotificationDocument;
import com.notificationservice.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationStabilizationRegressionTest {

    @Mock private NotificationRepository notificationRepository;
    @Mock private NotificationStreamService notificationStreamService;
    @Mock private UserAdminClient userAdminClient;
    @Mock private ServiceTokenProvider serviceTokenProvider;

    @Test
    void hostComplaintNotificationRoutesToReservationDetailNot404HostComplaints() {
        NotificationService service = new NotificationService(notificationRepository, null);
        when(notificationRepository.save(any(NotificationDocument.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        NotificationDocument saved = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-complaint-host-1")
                .eventType("COMPLAINT_CREATED")
                .channel("IN_APP")
                .recipientId("host-1")
                .recipientRole("HOST")
                .payload(Map.of("bookingId", "bk-12345678"))
                .build());

        assertThat(saved.getMeta().get("href")).isEqualTo("/host/reservations/bk-12345678");
    }

    @Test
    void refundCompletedAndPayoutCompletedMessagesIncludeAmounts() {
        NotificationService service = new NotificationService(notificationRepository, null);
        when(notificationRepository.save(any(NotificationDocument.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        NotificationDocument refundDoc = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-ref-amt")
                .eventType("REFUND_COMPLETED")
                .channel("IN_APP")
                .recipientId("guest-1")
                .recipientRole("GUEST")
                .payload(Map.of("bookingId", "bk-11112222", "refundAmount", 250000, "currency", "VND"))
                .build());
        assertThat(refundDoc.getMessage()).contains("250,000").contains("VND");

        NotificationDocument payoutDoc = service.saveEvent(NotificationEvent.builder()
                .eventId("evt-pay-amt")
                .eventType("PAYOUT_COMPLETED")
                .channel("IN_APP")
                .recipientId("host-1")
                .recipientRole("HOST")
                .payload(Map.of("bookingId", "bk-11112222", "hostEarnings", 850000, "currency", "VND"))
                .build());
        assertThat(payoutDoc.getMessage()).contains("850,000").contains("VND");
    }

    @Test
    void adminRecipientDirectoryThrowsWhenTokenUnavailableAndCacheEmptySoKafkaRetries() {
        AdminRecipientDirectory directory = new AdminRecipientDirectory(userAdminClient, serviceTokenProvider);
        when(serviceTokenProvider.bearerToken()).thenReturn(null);

        assertThatThrownBy(directory::getActiveAdminIds)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Service token unavailable");
    }

    @Test
    void listenerDeserializesBothIsoAndEpochOccurredAt() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        NotificationService service = new NotificationService(notificationRepository, null);
        when(notificationRepository.save(any(NotificationDocument.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        NotificationKafkaListener listener = new NotificationKafkaListener(mapper, service, notificationStreamService);

        String isoJson = """
                {"eventId":"evt-iso","eventType":"BOOKING_CONFIRMED","channel":"IN_APP",
                 "recipientId":"u1","recipientRole":"GUEST","payload":{"bookingId":"b1"},
                 "occurredAt":"2026-12-05T07:00:00Z"}
                """;
        String epochJson = """
                {"eventId":"evt-epoch","eventType":"BOOKING_CONFIRMED","channel":"IN_APP",
                 "recipientId":"u2","recipientRole":"GUEST","payload":{"bookingId":"b2"},
                 "occurredAt":1796454000.123}
                """;

        listener.handle(isoJson.getBytes(StandardCharsets.UTF_8));
        listener.handle(epochJson.getBytes(StandardCharsets.UTF_8));

        ArgumentCaptor<NotificationDocument> captor = ArgumentCaptor.forClass(NotificationDocument.class);
        verify(notificationRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(NotificationDocument::getEventId)
                .containsExactly("evt-iso", "evt-epoch");
    }
}
