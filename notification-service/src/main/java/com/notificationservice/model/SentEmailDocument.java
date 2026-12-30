package com.notificationservice.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** One row per email event already sent. The eventId is the _id, so it is unique without an extra index. */
@Document("sent_emails")
public record SentEmailDocument(@Id String eventId, Instant sentAt) {
}
