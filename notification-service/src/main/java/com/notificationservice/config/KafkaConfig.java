package com.notificationservice.config;

import com.notificationservice.service.InvalidEventException;
import jakarta.mail.internet.AddressException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.*;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@Configuration
@EnableKafka
public class KafkaConfig {
    @Value("${spring.kafka.bootstrap-servers:${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}}")
    private String bootstrapServers;

    @Value("${notification.kafka.group-id:notification-service-group-v2}")
    private String groupId;

    /** How long the DLT consumer keeps retrying one event before giving up on it. */
    @Value("${notification.kafka.dlt-retry-max-ms:21600000}")
    private long dltRetryMaxMs = 21_600_000L;

    @Bean
    public ConsumerFactory<String, byte[]> consumerFactory() {
        return new DefaultKafkaConsumerFactory<>(consumerConfig());
    }

    private Map<String, Object> consumerConfig() {
        Map<String, Object> config = new HashMap<>();

        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);

        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);

        return config;
    }

    @Bean
    public ProducerFactory<String, byte[]> dltProducerFactory() {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        return new DefaultKafkaProducerFactory<>(config);
    }

    @Bean
    public KafkaTemplate<String, byte[]> dltKafkaTemplate() {
        return new KafkaTemplate<>(dltProducerFactory());
    }

    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, byte[]> dltKafkaTemplate) {
        // Retry for ~15s only: a longer wait here would hold back every other user's notification on the partition.
        // Longer outages are covered by the DLT consumer below, which has nothing else to delay.
        return errorHandler(toDeadLetterTopic(dltKafkaTemplate), backOff(8_000L, 15_000L));
    }

    @Bean
    public DefaultErrorHandler emailErrorHandler(KafkaTemplate<String, byte[]> dltKafkaTemplate) {
        DefaultErrorHandler handler = errorHandler(toDeadLetterTopic(dltKafkaTemplate), backOff(30_000L, 120_000L));
        handler.addNotRetryableExceptions(AddressException.class);
        return handler;
    }

    @Bean
    public DefaultErrorHandler dltErrorHandler() {
        // Each single wait must stay well below max.poll.interval.ms (5 min); the total may exceed it.
        return errorHandler(
                (record, ex) -> log.error("Giving up on dead-letter event {}-{}@{}; it stays in the topic until retention",
                        record.topic(), record.partition(), record.offset(), ex),
                backOff(60_000L, dltRetryMaxMs));
    }

    private static DeadLetterPublishingRecoverer toDeadLetterTopic(KafkaTemplate<String, byte[]> template) {
        return new DeadLetterPublishingRecoverer(
                template,
                (record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition())
        );
    }

    private static DefaultErrorHandler errorHandler(ConsumerRecordRecoverer recoverer, ExponentialBackOff backOff) {
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidEventException.class);
        return handler;
    }

    private static ExponentialBackOff backOff(long maxIntervalMs, long maxElapsedMs) {
        ExponentialBackOff backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxInterval(maxIntervalMs);
        backOff.setMaxElapsedTime(maxElapsedMs);
        return backOff;
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, byte[]> kafkaListenerContainerFactory(
            DefaultErrorHandler kafkaErrorHandler
    ) {
        ConcurrentKafkaListenerContainerFactory<String, byte[]> factory =
                new ConcurrentKafkaListenerContainerFactory<>();

        factory.setConsumerFactory(consumerFactory());
        factory.setCommonErrorHandler(kafkaErrorHandler);
        return factory;
    }

    /**
     * Sends are slow, so take few records per poll (stay inside max.poll.interval.ms) and commit after each one
     * (a crash resends at most one email). The group id is unchanged on purpose: a new group would either skip
     * the waiting emails (latest) or send all retained welcome emails again (earliest).
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, byte[]> emailKafkaListenerContainerFactory(
            DefaultErrorHandler emailErrorHandler
    ) {
        Map<String, Object> config = consumerConfig();
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);

        ConcurrentKafkaListenerContainerFactory<String, byte[]> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.setCommonErrorHandler(emailErrorHandler);
        return factory;
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, byte[]> dltKafkaListenerContainerFactory(
            DefaultErrorHandler dltErrorHandler
    ) {
        Map<String, Object> config = consumerConfig();
        config.put(ConsumerConfig.GROUP_ID_CONFIG, groupId + "-dlt");
        // The topic is created by its first dead letter, which "latest" would skip.
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 10);

        ConcurrentKafkaListenerContainerFactory<String, byte[]> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.setCommonErrorHandler(dltErrorHandler);
        return factory;
    }
}
