package com.openframe.client.service.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MachinePackageManagerDetails;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.nats.rmm.model.MachinePackageManagersMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Map;

import static com.openframe.data.document.packagesearch.PackageManagerState.MISSING;
import static com.openframe.data.document.packagesearch.PackageManagerState.PRESENT;
import static com.openframe.data.document.packagesearch.PackageManagerState.UNKNOWN;
import static com.openframe.data.document.packagesearch.PackageManagerType.BREW;
import static com.openframe.data.document.packagesearch.PackageManagerType.WINGET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class PackageManagerDetailsTrackerTest {

    private static final String VERSION = "1.9.25200";
    private static final String NEWER_VERSION = "1.10.340";
    private static final String EXECUTION_ID = "execution-1";
    private static final Instant STORED_CHANGED_AT = Instant.parse("2026-11-01T08:00:00Z");
    private static final Instant REPORTED_AT = Instant.parse("2026-12-08T10:00:00Z");

    private PackageManagerDetailsTracker tracker;

    private Machine machine;

    @BeforeEach
    void setUp() {
        tracker = new PackageManagerDetailsTracker();
        machine = new Machine();
    }

    @Test
    void track_noDetailsNothingStored_noRecord() {
        // setup
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of());

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).isEmpty();
    }

    @Test
    void track_firstVersionOfManagerNeverSeenMissing_storedWithoutChangeTime() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, null)));
    }

    @Test
    void track_neverReportedMachine_storedWithoutChangeTime() {
        // setup
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, null)));
    }

    @Test
    void track_managerArrivesAfterMissing_changeTimeIsReportTime() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, MISSING));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, REPORTED_AT)));
    }

    @Test
    void track_managerArrivesWithoutVersion_arrivalTimeKeptForLaterVersion() {
        // setup
        machine.setPackageManagers(Map.of(BREW, MISSING));
        ReportedPackageManagers reported = reported(Map.of(BREW, PRESENT), Map.of("BREW", details(true, null)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(BREW, stored(true, null, REPORTED_AT)));
    }

    @Test
    void track_firstVersionAfterArrivalWithoutVersion_arrivalTimeKept() {
        // setup
        machine.setPackageManagers(Map.of(BREW, PRESENT));
        machine.setPackageManagerDetails(Map.of(BREW, stored(true, null, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(BREW, PRESENT), Map.of("BREW", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(BREW, stored(true, VERSION, STORED_CHANGED_AT)));
    }

    @Test
    void track_missingTurnsUnknown_noChangeTime() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, MISSING));
        ReportedPackageManagers reported = reported(Map.of(WINGET, UNKNOWN), Map.of("WINGET", details(true, null)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, null, null)));
    }

    @Test
    void track_sameVersion_changeTimeKept() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
    }

    @Test
    void track_differentVersion_changeTimeIsReportTime() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported =
                reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, NEWER_VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, NEWER_VERSION, REPORTED_AT)));
    }

    @Test
    void track_differentVersionAfterUnknownChangeTime_changeTimeIsReportTime() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, null)));
        ReportedPackageManagers reported =
                reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, NEWER_VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, NEWER_VERSION, REPORTED_AT)));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "1.9\nforged line", "1.\u00079",
            "11111111112222222222333333333344444444445555555555666666666677777"})
    void track_presentWithUnusableVersion_storedVersionKept(String version) {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, version)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
    }

    @Test
    void track_versionOfMaximumLength_stored() {
        // setup
        String version = "1111111111222222222233333333334444444444555555555566666666667777";
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, version)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, version, null)));
    }

    @Test
    void track_versionWithSurroundingSpaces_trimmed() {
        // setup
        ReportedPackageManagers reported =
                reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, " " + VERSION + "\n")));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, null)));
    }

    @Test
    void track_unknownStateWithVersion_reportedVersionIgnoredStoredKept() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported =
                reported(Map.of(WINGET, UNKNOWN), Map.of("WINGET", details(true, NEWER_VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
    }

    @ParameterizedTest
    @EnumSource(value = PackageManagerState.class, names = {"MISSING", "UNSUPPORTED"})
    void track_managerGone_versionAndChangeTimeCleared(PackageManagerState state) {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, state), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, null, null)));
    }

    @Test
    void track_noDetailsForManager_storedSupportedKept() {
        // setup
        machine.setPackageManagers(Map.of(WINGET, PRESENT));
        machine.setPackageManagerDetails(Map.of(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of());

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, VERSION, STORED_CHANGED_AT)));
    }

    @Test
    void track_detailsWithoutSupported_storedSupportedKept() {
        // setup
        machine.setPackageManagerDetails(Map.of(WINGET, stored(false, null, null)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(null, null)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(false, null, null)));
    }

    @Test
    void track_supportedChanged_reportedValueStored() {
        // setup
        machine.setPackageManagerDetails(Map.of(WINGET, stored(false, null, null)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, null)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(WINGET, stored(true, null, null)));
    }

    @Test
    void track_bootstrapRunning_executionIdStored() {
        // setup
        ReportedPackageManagers reported = ReportedPackageManagers.builder()
                .states(Map.of(BREW, MISSING))
                .details(Map.of())
                .bootstrapExecutionIds(Map.of(BREW, EXECUTION_ID))
                .reportedAt(REPORTED_AT)
                .build();

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(
                entry(BREW, MachinePackageManagerDetails.builder().bootstrapExecutionId(EXECUTION_ID).build()));
    }

    @Test
    void track_noBootstrapRunning_storedExecutionIdDropped() {
        // setup
        machine.setPackageManagers(Map.of(BREW, MISSING));
        machine.setPackageManagerDetails(Map.of(BREW,
                MachinePackageManagerDetails.builder().supported(true).bootstrapExecutionId(EXECUTION_ID).build()));
        ReportedPackageManagers reported = reported(Map.of(BREW, PRESENT), Map.of("BREW", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnly(entry(BREW, stored(true, VERSION, REPORTED_AT)));
    }

    @Test
    void track_managerNotInReport_recordDropped() {
        // setup
        machine.setPackageManagerDetails(Map.of(BREW, stored(true, VERSION, STORED_CHANGED_AT)));
        ReportedPackageManagers reported = reported(Map.of(WINGET, PRESENT), Map.of("WINGET", details(true, VERSION)));

        // execution
        Map<PackageManagerType, MachinePackageManagerDetails> tracked = tracker.track(machine, reported);

        // verifications
        assertThat(tracked).containsOnlyKeys(WINGET);
    }

    private static ReportedPackageManagers reported(Map<PackageManagerType, PackageManagerState> states,
                                                    Map<String, MachinePackageManagersMessage.Details> details) {
        return ReportedPackageManagers.builder()
                .states(states)
                .details(details)
                .bootstrapExecutionIds(Map.of())
                .reportedAt(REPORTED_AT)
                .build();
    }

    private static MachinePackageManagersMessage.Details details(Boolean supported, String version) {
        MachinePackageManagersMessage.Details details = new MachinePackageManagersMessage.Details();
        details.setSupported(supported);
        details.setVersion(version);
        return details;
    }

    private static MachinePackageManagerDetails stored(Boolean supported, String version, Instant versionChangedAt) {
        return MachinePackageManagerDetails.builder()
                .supported(supported)
                .version(version)
                .versionChangedAt(versionChangedAt)
                .build();
    }
}
