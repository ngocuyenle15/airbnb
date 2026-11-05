package com.notificationservice.service;

import com.notificationservice.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    @Test
    void rejectsMissingOrForeignNotificationsWhenMarkingRead() {
        NotificationRepository repository = mock(NotificationRepository.class);
        NotificationService service = new NotificationService(repository, mock(MongoTemplate.class));
        when(repository.findByIdAndUserId("notification-1", "user-1"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markAsRead("user-1", "notification-1"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        verify(repository).findByIdAndUserId("notification-1", "user-1");
    }
}
