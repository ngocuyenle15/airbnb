package com.notificationservice.config;

import com.notificationservice.service.InvalidEventException;
import com.notificationservice.service.NotificationKafkaListener;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaConfigTest {
    private final KafkaConfig config = new KafkaConfig();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(config, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(config, "groupId", "test-group");
    }

    @Test
    void deadLettersAreConsumedByTheirOwnGroupFromTheBeginning() throws Exception {
        KafkaListener listener = NotificationKafkaListener.class
                .getMethod("replayDeadLetter", byte[].class).getAnnotation(KafkaListener.class);
        assertThat(listener.topics()).containsExactly("${notification.kafka.topic:notification.events}.DLT");
        assertThat(listener.containerFactory()).isEqualTo("dltKafkaListenerContainerFactory");

        Map<String, Object> properties = properties(config.dltKafkaListenerContainerFactory(config.dltErrorHandler()));
        assertThat(properties.get(ConsumerConfig.GROUP_ID_CONFIG)).asString().isEqualTo("test-group-dlt");
        assertThat(properties).containsEntry(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    }

    @Test
    void emailConsumerTakesSmallBatchesAndCommitsEachRecord() {
        ConcurrentKafkaListenerContainerFactory<String, byte[]> factory =
                config.emailKafkaListenerContainerFactory(new DefaultErrorHandler());

        assertThat(properties(factory)).containsEntry(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);
        assertThat(factory.getContainerProperties().getAckMode()).isEqualTo(ContainerProperties.AckMode.RECORD);
    }

    @Test
    void invalidEventsGoStraightToTheDltWithoutRetry() {
        KafkaTemplate<String, byte[]> template = template();

        handle(config.kafkaErrorHandler(template), new InvalidEventException("bad json"));

        verify(template).send(any(ProducerRecord.class));
    }

    @Test
    void transientFailuresAreRetriedFirst() {
        KafkaTemplate<String, byte[]> template = template();

        assertThatThrownBy(() -> handle(config.kafkaErrorHandler(template), new IllegalStateException("user-service down")))
                .isNotNull();

        verify(template, never()).send(any(ProducerRecord.class));
    }

    private static Map<String, Object> properties(ConcurrentKafkaListenerContainerFactory<String, byte[]> factory) {
        return factory.getConsumerFactory().getConfigurationProperties();
    }

    @SuppressWarnings("unchecked")
    private static KafkaTemplate<String, byte[]> template() {
        KafkaTemplate<String, byte[]> template = mock(KafkaTemplate.class);
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        return template;
    }

    private static void handle(DefaultErrorHandler handler, Exception failure) {
        MessageListenerContainer container = mock(MessageListenerContainer.class);
        when(container.getContainerProperties()).thenReturn(new ContainerProperties("notification.events"));
        when(container.isRunning()).thenReturn(true);
        handler.handleRemaining(
                new ListenerExecutionFailedException("listener", failure),
                List.of(new ConsumerRecord<>("notification.events", 0, 7L, "k", new byte[0])),
                mock(Consumer.class),
                container);
    }
}
