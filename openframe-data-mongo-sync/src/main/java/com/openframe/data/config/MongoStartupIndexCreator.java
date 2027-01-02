package com.openframe.data.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationListener;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.mapping.context.MappingContextEvent;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexOperationsProvider;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexCreator;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.stereotype.Component;

/**
 * Creates the indexes declared on entities (@Indexed, @CompoundIndex...) after the context refresh,
 * in place of spring.data.mongodb.auto-index-creation, which creates them while repositories are
 * built: a primary step-down at that moment fails the bean and the whole start. Here each index
 * waits out a step-down ({@link StepDownRetry}). Needs auto-index-creation: false.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "openframe.mongodb.startup-index-creation.enabled", havingValue = "true")
@RequiredArgsConstructor
public class MongoStartupIndexCreator implements SmartLifecycle, ApplicationListener<MappingContextEvent<?, ?>> {

    private final MongoTemplate mongoTemplate;
    private final MongoMappingContext mappingContext;

    private volatile MongoPersistentEntityIndexCreator indexCreator;
    private volatile boolean running;

    /**
     * Phase -1: before MongoIndexConfig (phase 0), whose indexes share names with some @CompoundIndex
     * ones, as when Spring created these in the refresh; a refresh alone still needs no Mongo.
     */
    @Override
    public int getPhase() {
        return -1;
    }

    @Override
    public void start() {
        if (mappingContext.isAutoIndexCreation()) {
            log.warn("spring.data.mongodb.auto-index-creation is on: Spring already created the entity indexes in the refresh");
            running = true;
            return;
        }
        IndexOperationsProvider indexOperations = (collection, type) ->
            new StepDownRetryingIndexOperations(mongoTemplate.indexOps(collection, type), collection, StepDownRetry.DEFAULT);
        // The constructor indexes every entity known now; onApplicationEvent the ones registered later.
        indexCreator = new MongoPersistentEntityIndexCreator(mappingContext, indexOperations);
        log.info("Ensured the entity indexes of {} persistent entities", mappingContext.getPersistentEntities().size());
        running = true;
    }

    @Override
    public void onApplicationEvent(MappingContextEvent<?, ?> event) {
        MongoPersistentEntityIndexCreator creator = indexCreator;
        if (creator != null) {
            creator.onApplicationEvent(event);
        }
    }

    @Override
    public void stop() {
        indexCreator = null;
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
