package com.openframe.stream.service.software;

import com.openframe.data.document.fleet.FleetHostSoftware;
import com.openframe.data.document.fleet.FleetHostSoftwareInstalledPath;
import com.openframe.data.document.fleet.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.FleetSoftware;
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
public class FleetSoftwareIndexInitializer implements SmartLifecycle {

    private static final int BEFORE_KAFKA_LISTENERS = 0;
    private static final String SOFTWARE_ID = "softwareId";

    private final MongoTemplate mongoTemplate;

    @Getter
    private volatile boolean running;

    @Override
    public int getPhase() {
        return BEFORE_KAFKA_LISTENERS;
    }

    @Override
    public void start() {
        createIndex(FleetSoftware.class, "title", "titleId");
        createIndex(FleetSoftware.class, "source", "source");
        createIndex(FleetHostSoftware.class, "software_host", SOFTWARE_ID, "hostId");
        createIndex(FleetHostSoftwareWindowsDetails.class, "software", SOFTWARE_ID);
        createIndex(FleetHostSoftwareInstalledPath.class, "host_software", "hostId", SOFTWARE_ID);
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    private void createIndex(Class<?> document, String name, String... fields) {
        Index index = new Index().named(name);
        for (String field : fields) {
            index.on(field, Sort.Direction.ASC);
        }
        mongoTemplate.indexOps(document).createIndex(index);
    }
}
