package com.openframe.data.config;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.mockito.ArgumentCaptor;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MongoStartupIndexCreatorTest {

    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final IndexOperations indexOperations = mock(IndexOperations.class);

    @Test
    void start_autoIndexCreationOff_createsTheEntityIndexes() {
        // setup
        MongoMappingContext mappingContext = mappingContext(false);
        when(mongoTemplate.indexOps("sample_documents", null)).thenReturn(indexOperations);
        ArgumentCaptor<IndexDefinition> index = ArgumentCaptor.forClass(IndexDefinition.class);
        MongoStartupIndexCreator creator = new MongoStartupIndexCreator(mongoTemplate, mappingContext);

        // execution
        creator.start();

        // verifications
        verify(indexOperations).createIndex(index.capture());
        assertThat(index.getValue().getIndexKeys()).isEqualTo(new Document("code", 1));
        assertThat(creator.isRunning()).isTrue();
    }

    @Test
    void start_autoIndexCreationOn_leavesTheIndexesToSpring() {
        // setup
        MongoStartupIndexCreator creator = new MongoStartupIndexCreator(mongoTemplate, mappingContext(true));

        // execution
        creator.start();

        // verifications
        verify(mongoTemplate, never()).indexOps(anyString(), any());
        assertThat(creator.isRunning()).isTrue();
    }

    private static MongoMappingContext mappingContext(boolean autoIndexCreation) {
        MongoMappingContext mappingContext = new MongoMappingContext();
        mappingContext.setAutoIndexCreation(autoIndexCreation);
        mappingContext.setInitialEntitySet(Set.of(SampleDocument.class));
        mappingContext.afterPropertiesSet();
        return mappingContext;
    }

    @org.springframework.data.mongodb.core.mapping.Document("sample_documents")
    static class SampleDocument {
        String id;
        @Indexed String code;
    }
}
