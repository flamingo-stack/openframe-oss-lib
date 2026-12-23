package com.openframe.stream.handler.software.mirror;

import com.openframe.data.document.fleet.software.FleetHostSoftwareEntry;
import com.openframe.data.document.fleet.software.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.software.FleetSoftwareCve;
import com.openframe.data.document.fleet.software.FleetSoftwareVersion;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

// Explicit like OutboxIndexInitializer: auto-index-creation is off in the shared plane. Before the Kafka containers
// start, so the initial snapshot is written to indexed collections.
@Component
@ConditionalOnProperty(name = FleetSoftwareMirrorWriter.ENABLED_PROPERTY, havingValue = "true")
@RequiredArgsConstructor
public class FleetSoftwareMirrorIndexInitializer implements SmartLifecycle {

    private final MongoOperations mongoOperations;

    @Getter(onMethod_ = @Override)
    private volatile boolean running;

    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public void start() {
        create(FleetHostSoftwareEntry.class, "host", FleetHostSoftwareEntry.HOST_ID);
        create(FleetHostSoftwareEntry.class, "software_host",
                FleetHostSoftwareEntry.SOFTWARE_ID, FleetHostSoftwareEntry.HOST_ID);
        create(FleetHostSoftwareWindowsDetails.class, "software", FleetHostSoftwareWindowsDetails.SOFTWARE_ID);
        create(FleetSoftwareVersion.class, "title", FleetSoftwareVersion.TITLE_ID);
        create(FleetSoftwareCve.class, "software", FleetSoftwareCve.SOFTWARE_ID);
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    private void create(Class<?> document, String name, String... fields) {
        Index index = new Index().named(name);
        for (String field : fields) {
            index.on(field, Sort.Direction.ASC);
        }
        mongoOperations.indexOps(document).createIndex(index);
    }
}
