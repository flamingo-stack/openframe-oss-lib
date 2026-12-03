package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import org.bson.Document;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.INSTALL;
import static com.openframe.data.repository.device.mdm.WindowsProfileStatusUpdate.Kind.REMOVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
@Execution(CONCURRENT)
@SpringBootTest(classes = WindowsProfileStatusProjectorIT.RepositoryApplication.class)
class WindowsProfileStatusProjectorIT extends BaseMongoIntegrationTest {

    private static final Instant FAILED_AT = Instant.parse("2026-12-01T22:00:00Z");
    private static final long FLEET_HOST = 27L;

    @Autowired
    private WindowsProfileDeviceStatusRepository repository;

    @Autowired
    private MongoTemplate mongo;

    @Test
    void project_replayedOrOutOfOrderChangesAndRemoval_preserveLatestTenantScopedState() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String anotherTenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        WindowsProfileStatusUpdate failed = new WindowsProfileStatusUpdate(
                tenant, profile, "Storage Settings", FLEET_HOST, "01", FAILED_AT, false, INSTALL, FAILED,
                "Device rejected the profile");
        WindowsProfileStatusUpdate retry = new WindowsProfileStatusUpdate(
                tenant, profile, " ", FLEET_HOST, "02", FAILED_AT.plusSeconds(5), false, INSTALL, PENDING, null);
        WindowsProfileStatusUpdate removed = new WindowsProfileStatusUpdate(
                tenant, profile, null, FLEET_HOST, "03", FAILED_AT.plusSeconds(10), false, REMOVED, null, null);
        WindowsProfileStatusUpdate foreign = new WindowsProfileStatusUpdate(
                anotherTenant, profile, null, FLEET_HOST, "04", FAILED_AT.plusSeconds(12), false, INSTALL, VERIFIED, null);

        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(failed, machine);
        projector.project(failed, machine);
        projector.project(retry, machine);
        projector.project(failed, machine);
        projector.project(removed, null);
        projector.project(retry, machine);
        projector.project(foreign, machine);

        // verifications
        assertThat(changes).hasSize(5);
        WindowsProfileStatusChanged first = changes.get(0);
        WindowsProfileStatusChanged replay = changes.get(1);
        WindowsProfileStatusChanged pending = changes.get(2);
        WindowsProfileStatusChanged done = changes.get(3);
        assertThat(first.getCurrent().getFailureCycleId()).isEqualTo("01");
        assertThat(replay.getCurrent().getFailureCycleId()).isEqualTo("01");
        assertThat(pending.getCurrent().getFailureCycleId()).isEqualTo("01");
        assertThat(replay.getOccurredAt()).isEqualTo(FAILED_AT);
        assertThat(pending.getCurrent().getProfileName()).isEqualTo("Storage Settings");
        assertThat(done.getCurrent().isRemoved()).isTrue();
        assertThat(done.getCurrent().getMachineId()).isEqualTo(machine);
        assertThat(mongo.findById(failed.projectionId(), Document.class, mongo.getCollectionName(WindowsProfileDeviceStatus.class)))
                .isNotNull().doesNotContainKeys("previousStatus", "failureStartedAt", "failureStartedFromSnapshot");
        assertThat(repository.findByTenantIdAndProfileUuidAndRemovedFalse(tenant, profile)).isEmpty();
        assertThat(repository.findByTenantIdAndMachineIdAndRemovedFalse(anotherTenant, machine))
                .extracting(WindowsProfileDeviceStatus::getStatus)
                .containsExactly(VERIFIED);
    }

    @ParameterizedTest
    @CsvSource({"13, 4, 0", "12, 455, 0", "12, 454, 2"})
    void project_laterBinlogOffsetWithEarlierTimestamp_replacesFailure(long file, long position, int row) {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        Instant verifiedAt = FAILED_AT.minusSeconds(30);
        WindowsProfileStatusUpdate failed = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, sourcePosition(FAILED_AT, 12, 454, 1), FAILED_AT, false, INSTALL, FAILED, "Rejected");
        WindowsProfileStatusUpdate verified = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(verifiedAt, file, position, row), verifiedAt, false, INSTALL, VERIFIED, null);
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(failed, machine);
        projector.project(verified, machine);
        projector.project(failed, machine);

        // verifications
        assertThat(changes).hasSize(2);
        WindowsProfileDeviceStatus stored = repository.findForProjection(verified.projectionId(), tenant).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(VERIFIED);
        assertThat(stored.getUpdatedAt()).isEqualTo(verifiedAt);
        assertThat(stored.getSourcePosition()).isEqualTo(verified.getSourcePosition());
        assertThat(stored.getFailureCycleId()).isNull();
    }

    private static String sourcePosition(Instant timestamp, long file, long position, int row) {
        return String.format(Locale.ROOT, "%019d:%019d:%019d:%010d", timestamp.toEpochMilli(), file, position, row);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WindowsProfileDeviceStatusRepository.class)
    static class RepositoryApplication {
    }
}
