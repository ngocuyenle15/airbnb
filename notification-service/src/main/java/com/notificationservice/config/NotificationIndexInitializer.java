package com.notificationservice.config;

import com.notificationservice.model.NotificationDocument;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mapping.context.MappingContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.data.mongodb.core.mapping.MongoPersistentProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.StreamSupport;

/**
 * NO3: Spring Data MongoDB does not create {@code @Indexed}/{@code @CompoundIndex} indexes unless
 * auto-index-creation is on, and that flag's property name moved between Boot versions. Creating them here
 * from the annotations keeps the document class the single source of truth. createIndex is idempotent.
 * A failure is logged and does not stop the service (reads still work, just slower).
 * Disable with {@code notification.mongo.ensure-indexes=false} (the test profile does, no MongoDB there).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "notification.mongo.ensure-indexes", havingValue = "true", matchIfMissing = true)
public class NotificationIndexInitializer {

    private final MongoTemplate mongoTemplate;

    public NotificationIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            int created = ensureIndexes(mongoTemplate, NotificationDocument.class);
            log.info("Ensured {} MongoDB indexes for {}", created, NotificationDocument.class.getSimpleName());
        } catch (RuntimeException exception) {
            log.warn("Could not ensure MongoDB indexes for notifications", exception);
        }
    }

    static int ensureIndexes(MongoTemplate template, Class<?> documentType) {
        List<IndexDefinition> definitions = resolveIndexes(template.getConverter().getMappingContext(), documentType);
        IndexOperations indexOps = template.indexOps(documentType);
        int ensured = 0;
        for (IndexDefinition definition : definitions) {
            try {
                indexOps.createIndex(definition);
                ensured++;
            } catch (RuntimeException ex) {
                log.warn("Could not ensure MongoDB index {} on {}", definition.getIndexKeys(), documentType.getSimpleName(), ex);
            }
        }
        return ensured;
    }

    static List<IndexDefinition> resolveIndexes(
            MappingContext<? extends MongoPersistentEntity<?>, MongoPersistentProperty> mappingContext,
            Class<?> documentType) {
        MongoPersistentEntityIndexResolver resolver = new MongoPersistentEntityIndexResolver(mappingContext);
        return StreamSupport.stream(resolver.resolveIndexFor(documentType).spliterator(), false)
                .map(IndexDefinition.class::cast)
                .toList();
    }
}
