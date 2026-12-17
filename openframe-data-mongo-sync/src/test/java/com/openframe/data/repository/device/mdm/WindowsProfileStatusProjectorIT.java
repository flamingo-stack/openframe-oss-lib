package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository.StatusRepairCandidate;
import org.bson.Document;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.Optional;
import java.util.UUID;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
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
    void project_failureBeforeFleetConnection_keepsTheOrderedStatusUntilItCanBeLinked() {
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        WindowsProfileStatusUpdate failure = new WindowsProfileStatusUpdate(
                tenant, profile, "Storage Settings", FLEET_HOST, "02", FAILED_AT, false, INSTALL, FAILED, "Rejected");
        WindowsProfileStatusUpdate older = new WindowsProfileStatusUpdate(
                tenant, profile, null, FLEET_HOST, "01", FAILED_AT.minusSeconds(1), false, INSTALL, PENDING, null);
        Instant reportedAgainAt = FAILED_AT.plusSeconds(5);
        WindowsProfileStatusUpdate repeatedFailure = new WindowsProfileStatusUpdate(
                tenant, profile, null, FLEET_HOST, "03", reportedAgainAt, false, INSTALL, FAILED, "Still rejected");
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        projector.project(failure, null);
        projector.project(older, null);

        assertThat(repository.findForProjection(failure.projectionId(), tenant)).hasValueSatisfying(stored -> {
            assertThat(stored.getMachineId()).isNull();
            assertThat(stored.getSourcePosition()).isEqualTo(failure.getSourcePosition());
            assertThat(stored.getStatus()).isEqualTo(FAILED);
        });
        assertThat(changes).isEmpty();

        projector.project(repeatedFailure, null);
        projector.attachMachine(tenant, failure.projectionId(), machine);

        assertThat(changes).singleElement().satisfies(change -> {
            assertThat(change.getCurrent().getMachineId()).isEqualTo(machine);
            assertThat(change.getCurrent().getFailureCycleId()).isEqualTo(failure.getSourcePosition());
            assertThat(change.getOccurredAt()).isEqualTo(reportedAgainAt);
            assertThat(change.getFailureOccurredAt()).isEqualTo(FAILED_AT);
        });
        assertThat(repository.findForProjection(failure.projectionId(), tenant)).hasValueSatisfying(stored -> {
            assertThat(stored.getSourcePosition()).isEqualTo(repeatedFailure.getSourcePosition());
            assertThat(stored.getUnlinkedFailureAt()).isNull();
        });
    }

    @Test
    void attachMachine_orderedSnapshotAfterLiveFailure_deliversTheOriginalFailureOnce() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        Instant snapshotAt = FAILED_AT.plusSeconds(5);
        WindowsProfileStatusUpdate failure = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, sourcePosition(FAILED_AT, 3, 709849, 0), FAILED_AT, false, INSTALL, FAILED, "Rejected");
        WindowsProfileStatusUpdate snapshot = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(snapshotAt, 5, 695, 0), snapshotAt, true, INSTALL, FAILED, "Still rejected");
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(failure, null);
        projector.project(snapshot, null);
        projector.attachMachine(tenant, failure.projectionId(), machine);
        projector.project(snapshot, machine);

        // verifications
        assertThat(changes).extracting(WindowsProfileStatusChanged::getFailureOccurredAt)
                .containsExactly(FAILED_AT, null);
        WindowsProfileStatusChanged linked = changes.getFirst();
        assertThat(linked.getCurrent().isSnapshot()).isTrue();
        assertThat(linked.getCurrent().getMachineId()).isEqualTo(machine);
        assertThat(linked.getCurrent().getFailureCycleId()).isEqualTo(failure.getSourcePosition());
        assertThat(repository.findForProjection(failure.projectionId(), tenant)).hasValueSatisfying(stored -> {
            assertThat(stored.getSourcePosition()).isEqualTo(snapshot.getSourcePosition());
            assertThat(stored.getUnlinkedFailureAt()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void attachMachine_failureFromSnapshot_neverBecomesAnIncidentCandidate(boolean incremental) {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        String snapshotPosition = incremental ? sourcePosition(FAILED_AT, 3, 709849, 0) : "snapshot";
        WindowsProfileStatusUpdate snapshot = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, snapshotPosition, FAILED_AT, true, INSTALL, FAILED, "Rejected");
        WindowsProfileStatusUpdate repeatedFailure = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(FAILED_AT.plusSeconds(1), 5, 695, 0),
                FAILED_AT.plusSeconds(1), false, INSTALL, FAILED, "Still rejected");
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(snapshot, null);
        projector.project(repeatedFailure, null);
        projector.attachMachine(tenant, snapshot.projectionId(), machine);

        // verifications
        assertThat(changes).singleElement().satisfies(change -> {
            assertThat(change.getCurrent().getMachineId()).isEqualTo(machine);
            assertThat(change.getCurrent().getStatus()).isEqualTo(FAILED);
            assertThat(change.getFailureOccurredAt()).isNull();
        });
    }

    @Test
    void project_verifiedWhileFleetConnectionIsMissing_publishesRecoveryOnlyAfterRelinking() {
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        Instant verifiedAt = FAILED_AT.plusSeconds(5);
        WindowsProfileStatusUpdate failure = new WindowsProfileStatusUpdate(
                tenant, profile, "Storage Settings", FLEET_HOST, "01", FAILED_AT, false, INSTALL, FAILED, "Rejected");
        WindowsProfileStatusUpdate verified = new WindowsProfileStatusUpdate(
                tenant, profile, null, FLEET_HOST, "02", verifiedAt, false, INSTALL, VERIFIED, null);
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        projector.project(failure, machine);
        projector.project(verified, null);
        projector.project(failure, machine);

        assertThat(changes).hasSize(1);
        assertThat(repository.findForProjection(verified.projectionId(), tenant)).hasValueSatisfying(stored -> {
            assertThat(stored.getMachineId()).isNull();
            assertThat(stored.getSourcePosition()).isEqualTo(verified.getSourcePosition());
            assertThat(stored.getStatus()).isEqualTo(VERIFIED);
        });

        projector.attachMachine(tenant, verified.projectionId(), machine);

        assertThat(changes).hasSize(2);
        WindowsProfileStatusChanged recovery = changes.getLast();
        assertThat(recovery.getCurrent().getMachineId()).isEqualTo(machine);
        assertThat(recovery.getCurrent().getStatus()).isEqualTo(VERIFIED);
        assertThat(recovery.getOccurredAt()).isEqualTo(verifiedAt);
        assertThat(recovery.getFailureOccurredAt()).isNull();
    }

    @Test
    void project_retriesFailureAfterFleetConnectionIsLost_waitsForCurrentMachineLink() {
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String originalMachine = UUID.randomUUID().toString();
        String currentMachine = UUID.randomUUID().toString();
        WindowsProfileStatusUpdate failure = new WindowsProfileStatusUpdate(
                tenant, profile, "Storage Settings", FLEET_HOST, "01", FAILED_AT, false, INSTALL, FAILED, "Rejected");
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        projector.project(failure, originalMachine);
        projector.project(failure, null);
        projector.project(failure, currentMachine);

        assertThat(changes).extracting(change -> change.getCurrent().getMachineId())
                .containsExactly(originalMachine, currentMachine);
        assertThat(changes.getLast().getFailureOccurredAt()).isEqualTo(FAILED_AT);
    }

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

    @Test
    void project_incrementalSnapshot_repairsTheStatusWithoutReplayingAPreGapFailure() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        Instant verifiedAt = FAILED_AT.plusSeconds(10);
        WindowsProfileStatusUpdate beforeGap = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, sourcePosition(FAILED_AT, 3, 709849, 0), FAILED_AT, false, INSTALL, VERIFYING, null);
        WindowsProfileStatusUpdate recovered = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(verifiedAt, 5, 695, 0), verifiedAt, true, INSTALL, VERIFIED, null);
        WindowsProfileStatusUpdate initial = new WindowsProfileStatusUpdate(tenant, profile, null, FLEET_HOST,
                "snapshot", verifiedAt.plusSeconds(1), true, INSTALL, FAILED, "Obsolete failure");
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(beforeGap, machine);
        projector.project(recovered, machine);
        projector.project(beforeGap, machine);
        projector.project(initial, machine);

        // verifications
        WindowsProfileDeviceStatus stored = repository.findForProjection(recovered.projectionId(), tenant).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(VERIFIED);
        assertThat(stored.getSourcePosition()).isEqualTo(recovered.getSourcePosition());
        assertThat(stored.isSnapshot()).isTrue();
        assertThat(changes).hasSize(2);
        assertThat(changes.getLast().getFailureOccurredAt()).isNull();
    }

    @Test
    void project_liveWriteAtTheSameBinlogPosition_winsOverIncrementalRead() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        WindowsProfileStatusUpdate historical = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, sourcePosition(FAILED_AT, 5, 695, 0), FAILED_AT, true, INSTALL, FAILED, "Historical error");
        WindowsProfileStatusUpdate live = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(FAILED_AT, 5, 695, 0), FAILED_AT, false, INSTALL, VERIFIED, null);
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(historical, machine);
        projector.project(live, machine);
        projector.project(historical, machine);

        // verifications
        WindowsProfileDeviceStatus stored = repository.findForProjection(live.projectionId(), tenant).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(VERIFIED);
        assertThat(stored.getSourcePosition()).isEqualTo(live.getSourcePosition());
        assertThat(stored.getFailureCycleId()).isNull();
        assertThat(changes).hasSize(2);
        assertThat(changes).allSatisfy(change -> assertThat(change.getFailureOccurredAt()).isNull());
    }

    @Test
    void repairPendingStatus_lostInstallRow_preservesTheWatermarkAndNeverOverwritesANewerVersion() {
        // setup
        String tenant = UUID.randomUUID().toString();
        String anotherTenant = UUID.randomUUID().toString();
        String profile = "w" + UUID.randomUUID();
        String machine = UUID.randomUUID().toString();
        WindowsProfileStatusUpdate failure = new WindowsProfileStatusUpdate(tenant, profile, "Storage Settings",
                FLEET_HOST, sourcePosition(FAILED_AT, 3, 709849, 0), FAILED_AT, false, INSTALL, FAILED, "Rejected");
        Instant verifiedAt = FAILED_AT.plusSeconds(5);
        WindowsProfileStatusUpdate live = new WindowsProfileStatusUpdate(tenant, profile, null,
                FLEET_HOST, sourcePosition(verifiedAt, 5, 695, 0), verifiedAt, false, INSTALL, VERIFIED, null);
        List<WindowsProfileStatusChanged> changes = new ArrayList<>();
        WindowsProfileStatusProjector projector = new WindowsProfileStatusProjector(repository,
                event -> changes.add((WindowsProfileStatusChanged) event), new WindowsProfileStatusProjectionMapperImpl());

        // execution
        projector.project(failure, machine);
        List<StatusRepairCandidate> candidates =
                repository.findByTenantIdAndProfileUuidAndRemovedFalseAndStatusIn(tenant, profile, List.of(FAILED));
        StatusRepairCandidate candidate = candidates.getFirst();
        long version = candidate.version();
        long foreignRepairs = repository.updateStatusAndClearDetailIfUnchanged(
                candidate.id(), anotherTenant, profile, version, PENDING);
        long ownRepairs = repository.updateStatusAndClearDetailIfUnchanged(candidate.id(), tenant, profile, version, PENDING);
        Optional<WindowsProfileDeviceStatus> afterRepair = repository.findForProjection(candidate.id(), tenant);
        int publishedBeforeLiveUpdate = changes.size();
        projector.project(live, machine);
        long staleRepairs = repository.updateStatusAndClearDetailIfUnchanged(candidate.id(), tenant, profile, version + 1, PENDING);
        Optional<WindowsProfileDeviceStatus> afterLiveUpdate = repository.findForProjection(candidate.id(), tenant);

        // verifications
        assertThat(candidates).containsExactly(new StatusRepairCandidate(failure.projectionId(), FLEET_HOST, version));
        assertThat(foreignRepairs).isZero();
        assertThat(ownRepairs).isOne();
        assertThat(afterRepair).hasValueSatisfying(repaired ->
                assertThat(repaired)
                        .returns(PENDING, WindowsProfileDeviceStatus::getStatus)
                        .returns(null, WindowsProfileDeviceStatus::getDetail)
                        .returns(failure.getSourcePosition(), WindowsProfileDeviceStatus::getSourcePosition)
                        .returns(failure.getSourcePosition(), WindowsProfileDeviceStatus::getFailureCycleId)
                        .returns(version + 1, WindowsProfileDeviceStatus::getVersion));
        assertThat(publishedBeforeLiveUpdate).isEqualTo(1);
        assertThat(staleRepairs).isZero();
        assertThat(afterLiveUpdate).hasValueSatisfying(stored ->
                assertThat(stored).returns(VERIFIED, WindowsProfileDeviceStatus::getStatus)
                        .returns(live.getSourcePosition(), WindowsProfileDeviceStatus::getSourcePosition));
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
