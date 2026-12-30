package com.notificationservice.repository;

import com.notificationservice.model.SentEmailDocument;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface SentEmailRepository extends MongoRepository<SentEmailDocument, String> {
}
