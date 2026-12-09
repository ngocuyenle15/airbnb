package com.notificationservice.config;

import com.notificationservice.model.NotificationDocument;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** NO3: the notifications collection must be indexed for the per-user, newest-first and unread queries. */
class NotificationIndexInitializerTest {

    /** Configured like Boot's: java.time types are simple values, not nested entities. */
    private static MongoMappingContext mappingContext() {
        MongoMappingContext context = new MongoMappingContext();
        context.setSimpleTypeHolder(new MongoCustomConversions(List.of()).getSimpleTypeHolder());
        context.afterPropertiesSet();
        return context;
    }

    private static Map<String, Document> indexesByName() {
        MongoMappingContext context = mappingContext();
        return NotificationIndexInitializer.resolveIndexes(context, NotificationDocument.class).stream()
                .collect(Collectors.toMap(def -> def.getIndexOptions().getString("name"), IndexDefinition::getIndexKeys));
    }

    @Test
    void documentDeclaresIndexesMatchingRepositoryQueries() {
        Map<String, Document> indexes = indexesByName();

        assertThat(indexes).containsOnlyKeys(
                NotificationDocument.USER_CREATED_INDEX,
                NotificationDocument.USER_READ_CREATED_INDEX,
                NotificationDocument.EVENT_ID_INDEX);
        assertThat(List.copyOf(indexes.get(NotificationDocument.USER_CREATED_INDEX).entrySet()))
                .extracting(Map.Entry::getKey, Map.Entry::getValue)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("userId", 1),
                        org.assertj.core.groups.Tuple.tuple("createdAt", -1));
        assertThat(List.copyOf(indexes.get(NotificationDocument.USER_READ_CREATED_INDEX).entrySet()))
                .extracting(Map.Entry::getKey, Map.Entry::getValue)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("userId", 1),
                        org.assertj.core.groups.Tuple.tuple("read", 1),
                        org.assertj.core.groups.Tuple.tuple("createdAt", -1));
    }

    @Test
    void startupCreatesEveryDeclaredIndex() {
        MongoMappingContext context = mappingContext();
        MongoTemplate template = mock(MongoTemplate.class);
        IndexOperations indexOps = mock(IndexOperations.class);
        when(template.getConverter()).thenReturn(new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context));
        when(template.indexOps(NotificationDocument.class)).thenReturn(indexOps);

        new NotificationIndexInitializer(template).ensureIndexes();

        ArgumentCaptor<IndexDefinition> created = ArgumentCaptor.forClass(IndexDefinition.class);
        verify(indexOps, times(3)).createIndex(created.capture());
        assertThat(created.getAllValues())
                .extracting(def -> def.getIndexOptions().getString("name"))
                .containsExactlyInAnyOrder(
                        NotificationDocument.USER_CREATED_INDEX,
                        NotificationDocument.USER_READ_CREATED_INDEX,
                        NotificationDocument.EVENT_ID_INDEX);
    }

    @Test
    void indexFailureDoesNotPreventStartup() {
        MongoTemplate template = mock(MongoTemplate.class);
        when(template.getConverter()).thenThrow(new IllegalStateException("mongo down"));

        new NotificationIndexInitializer(template).ensureIndexes();
    }
}
