package com.notificationservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

class EmailKafkaListenerExposureTest {

    @Test
    void emailSenderIsAnInternalKafkaComponentNotAnHttpController() {
        assertThat(EmailKafkaListener.class.isAnnotationPresent(Component.class)).isTrue();
        assertThat(EmailKafkaListener.class.isAnnotationPresent(RestController.class)).isFalse();
    }
}
