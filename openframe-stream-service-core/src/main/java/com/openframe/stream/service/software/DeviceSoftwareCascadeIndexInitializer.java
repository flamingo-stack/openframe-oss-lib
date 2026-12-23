package com.openframe.stream.service.software;

import com.openframe.data.document.rmm.software.DeviceSoftware;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "openframe.fleet.software-cdc.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceSoftwareCascadeIndexInitializer implements SmartLifecycle {

    private static final int BEFORE_KAFKA_LISTENERS = 0;

    private final MongoTemplate mongoTemplate;

    @Getter
    private volatile boolean running;

    @Override
    public int getPhase() {
        return BEFORE_KAFKA_LISTENERS;
    }

    @Override
    public void start() {
        createIndex("title", "softwareTitleId");
        createIndex("installed_software", "installedVersions.softwareId");
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    private void createIndex(String name, String field) {
        Index index = new Index().named(name).on(field, Sort.Direction.ASC);
        mongoTemplate.indexOps(DeviceSoftware.class).createIndex(index);
    }
}
