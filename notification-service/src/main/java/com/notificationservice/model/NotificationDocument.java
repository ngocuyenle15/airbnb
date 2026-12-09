package com.notificationservice.model;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
@Document("notifications")
// NO3: query patterns (NotificationRepository / NotificationService.markAllAsRead):
//  - list all:    {userId, type != MESSAGE} sort createdAt desc        -> user_created_idx
//  - list unread / count unread / mark-all-read: {userId, read=false, type != MESSAGE} (sort createdAt desc)
//                                                                       -> user_read_created_idx
// Created at startup by NotificationIndexInitializer (auto-index-creation is off by default in Spring Data).
@CompoundIndexes({
        @CompoundIndex(name = NotificationDocument.USER_CREATED_INDEX, def = "{'userId': 1, 'createdAt': -1}"),
        @CompoundIndex(name = NotificationDocument.USER_READ_CREATED_INDEX,
                def = "{'userId': 1, 'read': 1, 'createdAt': -1}")
})
public class NotificationDocument {
    public static final String USER_CREATED_INDEX = "user_created_idx";
    public static final String USER_READ_CREATED_INDEX = "user_read_created_idx";
    public static final String EVENT_ID_INDEX = "idx_notifications_event_id";

    @Id
    String id;
    @Indexed(name = NotificationDocument.EVENT_ID_INDEX, unique = true, sparse = true)
    String eventId;
    String userId;
    String type;
    String title;
    String message;
    Map<String, Object> meta;
    Boolean read;
    Instant createdAt;
    Instant updatedAt;
}
