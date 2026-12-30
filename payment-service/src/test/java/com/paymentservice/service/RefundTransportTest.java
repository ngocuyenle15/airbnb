package com.paymentservice.service;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.exception.GlobalExceptionHandler;
import com.paymentservice.exception.VnpayRequestNotSentException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PAY-03: which VNPAY failures prove that no refund happened; PAY-09: Kafka must not block callers. */
class RefundTransportTest {

    private static VnpayService vnpay(String apiUrl) {
        VnpayConfig config = new VnpayConfig();
        ReflectionTestUtils.setField(config, "tmnCode", "TMN");
        ReflectionTestUtils.setField(config, "hashSecret", "secret");
        ReflectionTestUtils.setField(config, "version", "2.1.0");
        ReflectionTestUtils.setField(config, "apiUrl", apiUrl);
        return new VnpayService(config);
    }

    private static Map<String, Object> refund(VnpayService service) {
        return service.requestRefund("req", "03", "ref", 100_000L, "1", LocalDateTime.now(),
                "payment-service", "127.0.0.1", "refund");
    }

    @Test
    void connectionRefusedMeansNotSent() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        assertThatThrownBy(() -> refund(vnpay("http://127.0.0.1:" + port + "/refund")))
                .isInstanceOf(VnpayRequestNotSentException.class);
    }

    @Test
    void missingConfigurationMeansNotSent() {
        VnpayConfig config = new VnpayConfig();
        ReflectionTestUtils.setField(config, "tmnCode", "");
        ReflectionTestUtils.setField(config, "hashSecret", "");
        assertThatThrownBy(() -> refund(new VnpayService(config))).isInstanceOf(VnpayRequestNotSentException.class);
    }

    @Test
    void onlyConnectFailuresCountAsNotSent() {
        assertThat(VnpayService.isConnectFailure(new ResourceAccessException("x", new ConnectException("refused")))).isTrue();
        assertThat(VnpayService.isConnectFailure(new ResourceAccessException("x", new SocketTimeoutException("Connect timed out")))).isTrue();
        assertThat(VnpayService.isConnectFailure(new ResourceAccessException("x", new SocketTimeoutException("Read timed out")))).isFalse();
        assertThat(VnpayService.isConnectFailure(new ResourceAccessException("x", new SocketException("Connection reset")))).isFalse();
    }

    @Test
    void unsignedRejectionIsNotTrusted() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"vnp_ResponseCode\":\"02\",\"vnp_Message\":\"rejected\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            assertThatThrownBy(() -> refund(vnpay("http://127.0.0.1:" + server.getAddress().getPort() + "/")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("missing signature");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void optimisticLockConflictIsReportedAsRetryable() {
        var response = new GlobalExceptionHandler().handleConcurrentModification(
                new ObjectOptimisticLockingFailureException(Object.class, "1"), new MockHttpServletRequest());
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().message()).doesNotContain("already exists");
    }

    @Test
    void unreachableKafkaDoesNotBlockThePublishingThread() throws Exception {
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        CountDownLatch release = new CountDownLatch(1);
        when(kafka.send(any(), any(), any())).thenAnswer(invocation -> {
            release.await();
            throw new IllegalStateException("metadata timeout");
        });
        NotificationEventPublisher publisher = new NotificationEventPublisher(kafka);
        ReflectionTestUtils.setField(publisher, "notificationsTopic", "t");

        Thread caller = new Thread(() -> {
            publisher.publish("REFUND_FAILED", UUID.randomUUID(), "GUEST", Map.of());
            publisher.publishToRole("REFUND_FAILED", "ADMIN", Map.of());
        });
        caller.start();
        caller.join(2_000);
        assertThat(caller.isAlive()).isFalse();
        release.countDown();
        verify(kafka, timeout(2_000).times(2)).send(any(), any(), any());
    }
}
