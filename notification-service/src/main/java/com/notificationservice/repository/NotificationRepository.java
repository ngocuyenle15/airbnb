package com.notificationservice.repository;

import com.notificationservice.model.NotificationDocument;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public interface NotificationRepository extends MongoRepository<NotificationDocument, String> {
    long countByUserIdAndReadFalseAndTypeNot(String userId, String excludedType);

    Page<NotificationDocument> findByUserIdAndTypeNotOrderByCreatedAtDesc(
            String userId,
            String excludedType,
            Pageable pageable
    );

    Page<NotificationDocument> findByUserIdAndReadFalseAndTypeNotOrderByCreatedAtDesc(
            String userId,
            String excludedType,
            Pageable pageable
    );

    @Query("{ 'userId': ?0, 'read': false, 'type': { $ne: ?1 } }")
    java.util.List<NotificationDocument> findUnreadByUserIdExcludingType(
            String userId,
            String excludedType
    );
}
