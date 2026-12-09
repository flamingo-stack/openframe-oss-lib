package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.MacosUpdatePresence;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsPendingUpdateServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final Instant DISCOVERED_AT = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant RECEIVED_AT = Instant.parse("2026-11-20T09:14:03.120Z");
    private static final Instant EARLIER_INSTALL = Instant.parse("2026-11-19T02:10:00Z");
    private static final Instant LATER_INSTALL = Instant.parse("2026-11-20T02:10:00Z");
    private static final List<DeviceOsUpdateHistoryEntry> NO_HISTORY = List.of();

    @Mock private DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    @Mock private DeviceOsReportMetrics deviceOsReportMetrics;

    @InjectMocks private DeviceOsPendingUpdateService service;

    private Machine machine;

    @BeforeEach
    void setUp() {
        machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
    }

    @Test
    void replacePendingUpdates_nothingStored_everyReportedUpdateSavedAsItCame() {
        // setup
        List<DeviceOsPendingUpdate> reported = List.of(reported("kb-1"), reported("kb-2"));
        List<DeviceOsPendingUpdate> expectedSaved = List.of(reported("kb-1"), reported("kb-2"));
        stubStored(List.of());

        // execution
        service.replacePendingUpdates(machine, reported, NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).deleteAll(List.of());
        verify(deviceOsPendingUpdateRepository).saveAll(expectedSaved);
    }

    @Test
    void replacePendingUpdates_storedUpdateReportedAgainUnchanged_notWrittenAtAll() {
        // setup
        stubStored(List.of(stored("id-1", "kb-1")));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).deleteAll(List.of());
        verify(deviceOsPendingUpdateRepository).saveAll(List.of());
    }

    @Test
    void replacePendingUpdates_storedUpdateNoLongerReported_deletedAndNothingSaved() {
        // setup
        DeviceOsPendingUpdate gone = stored("id-2", "kb-2");
        stubStored(List.of(stored("id-1", "kb-1"), gone));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).deleteAll(List.of(gone));
        verify(deviceOsPendingUpdateRepository).saveAll(List.of());
    }

    @Test
    void replacePendingUpdates_deviceReportsAnEmptyList_everyStoredUpdateDeleted() {
        // setup
        List<DeviceOsPendingUpdate> stored = List.of(stored("id-1", "kb-1"), stored("id-2", "kb-2"));
        List<DeviceOsPendingUpdate> nothingReported = List.of();
        stubStored(stored);

        // execution
        service.replacePendingUpdates(machine, nothingReported, NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).deleteAll(stored);
        verify(deviceOsPendingUpdateRepository).saveAll(List.of());
    }

    @Test
    void replacePendingUpdates_storedUpdateReportedWithOtherValues_savedUnderTheStoredIdWithTheStoredDiscoveredAt() {
        // setup
        DeviceOsPendingUpdate changed = reported("kb-1");
        changed.setDownloaded(true);
        changed.setMacosPresence(MacosUpdatePresence.HELD_OVER);
        DeviceOsPendingUpdate expectedSaved = stored("id-1", "kb-1");
        expectedSaved.setDownloaded(true);
        expectedSaved.setMacosPresence(MacosUpdatePresence.HELD_OVER);
        stubStored(List.of(stored("id-1", "kb-1")));

        // execution
        service.replacePendingUpdates(machine, List.of(changed), NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).deleteAll(List.of());
        verify(deviceOsPendingUpdateRepository).saveAll(List.of(expectedSaved));
    }

    @Test
    void replacePendingUpdates_storedUpdateThatLostAValue_savedWithoutIt() {
        // setup
        DeviceOsPendingUpdate storedDownloaded = stored("id-1", "kb-1");
        storedDownloaded.setDownloaded(true);
        DeviceOsPendingUpdate expectedSaved = stored("id-1", "kb-1");
        stubStored(List.of(storedDownloaded));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), NO_HISTORY);

        // verifications
        verify(deviceOsPendingUpdateRepository).saveAll(List.of(expectedSaved));
    }

    @Test
    void replacePendingUpdates_removedNewChangedAndUnchangedInOneReport_goneDeletedFirstThenOnlyNewAndChangedSaved() {
        // setup
        DeviceOsPendingUpdate gone = stored("id-gone", "kb-gone");
        DeviceOsPendingUpdate changed = reported("kb-changed");
        changed.setDownloaded(true);
        DeviceOsPendingUpdate expectedChanged = stored("id-changed", "kb-changed");
        expectedChanged.setDownloaded(true);
        DeviceOsPendingUpdate expectedNew = reported("kb-new");
        List<DeviceOsPendingUpdate> reported = List.of(reported("kb-unchanged"), changed, reported("kb-new"));
        stubStored(List.of(gone, stored("id-unchanged", "kb-unchanged"), stored("id-changed", "kb-changed")));
        InOrder inOrder = inOrder(deviceOsPendingUpdateRepository);

        // execution
        service.replacePendingUpdates(machine, reported, NO_HISTORY);

        // verifications
        inOrder.verify(deviceOsPendingUpdateRepository).deleteAll(List.of(gone));
        inOrder.verify(deviceOsPendingUpdateRepository).saveAll(List.of(expectedChanged, expectedNew));
    }

    @Test
    void replacePendingUpdates_twoNewOneChangedOneRemovedOneUnchanged_writtenCountsRecordedPerKind() {
        // setup
        DeviceOsPendingUpdate changed = reported("kb-changed");
        changed.setDownloaded(true);
        List<DeviceOsPendingUpdate> reported =
                List.of(reported("kb-unchanged"), changed, reported("kb-new-1"), reported("kb-new-2"));
        stubStored(List.of(
                stored("id-gone", "kb-gone"),
                stored("id-unchanged", "kb-unchanged"),
                stored("id-changed", "kb-changed")));

        // execution
        service.replacePendingUpdates(machine, reported, NO_HISTORY);

        // verifications
        verify(deviceOsReportMetrics).recordPendingUpdatesWritten(2L, 1L, 1L);
    }

    @Test
    void replacePendingUpdates_storedUpdateReportedAgainUnchanged_zeroCountsRecorded() {
        // setup
        List<DeviceOsPendingUpdate> reported = List.of(reported("kb-1"));
        stubStored(List.of(stored("id-1", "kb-1")));

        // execution
        service.replacePendingUpdates(machine, reported, NO_HISTORY);

        // verifications
        verify(deviceOsReportMetrics).recordPendingUpdatesWritten(0L, 0L, 0L);
    }

    @Test
    void replacePendingUpdates_installsOfSeveralOutcomesInTheReport_onlyAnUpdateWhoseLatestInstallFailedCarriesItsTime() {
        // setup
        List<DeviceOsPendingUpdate> reported = List.of(reported("failed-last"), reported("aborted-only"),
                reported("succeeded-after-failure"), reported("unknown-after-failure"), reported("failed-uninstall"),
                reported("failed-and-succeeded-at-once"), reported("never-installed"));
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                historyEntry("failed-last", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry("failed-last", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("aborted-only", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.ABORTED),
                historyEntry("succeeded-after-failure", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("succeeded-after-failure", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry("unknown-after-failure", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("unknown-after-failure", LATER_INSTALL, OsUpdateOperation.INSTALL, null),
                historyEntry("failed-uninstall", LATER_INSTALL, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("failed-and-succeeded-at-once", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("failed-and-succeeded-at-once", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED),
                historyEntry("not-pending", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED));
        stubStored(List.of());

        // execution
        service.replacePendingUpdates(machine, reported, history);

        // verifications
        verify(deviceOsPendingUpdateRepository).saveAll(reported);
        assertThat(reported)
                .extracting(DeviceOsPendingUpdate::getIdentifier, DeviceOsPendingUpdate::getLastInstallFailedAt)
                .containsExactly(
                        tuple("failed-last", LATER_INSTALL),
                        tuple("aborted-only", EARLIER_INSTALL),
                        tuple("succeeded-after-failure", null),
                        tuple("unknown-after-failure", null),
                        tuple("failed-uninstall", null),
                        tuple("failed-and-succeeded-at-once", null),
                        tuple("never-installed", null));
    }

    @Test
    void replacePendingUpdates_storedFailedUpdateInstalledSuccessfullyLater_savedWithoutTheFailure() {
        // setup
        DeviceOsPendingUpdate storedFailed = stored("id-1", "kb-1");
        storedFailed.setLastInstallFailedAt(EARLIER_INSTALL);
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                historyEntry("kb-1", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED),
                historyEntry("kb-1", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED));
        stubStored(List.of(storedFailed));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), history);

        // verifications
        verify(deviceOsPendingUpdateRepository).saveAll(List.of(stored("id-1", "kb-1")));
    }

    @Test
    void replacePendingUpdates_storedFailedUpdateReportedWithTheSameFailure_notWrittenAgain() {
        // setup
        DeviceOsPendingUpdate storedFailed = stored("id-1", "kb-1");
        storedFailed.setLastInstallFailedAt(LATER_INSTALL);
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                historyEntry("kb-1", LATER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.FAILED));
        stubStored(List.of(storedFailed));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), history);

        // verifications
        verify(deviceOsPendingUpdateRepository).saveAll(List.of());
    }

    @Test
    void replacePendingUpdates_storedFailedUpdateAndAReportWithoutALaterInstallOfIt_failureKeptAndNotWrittenAgain() {
        // setup
        DeviceOsPendingUpdate storedFailed = stored("id-1", "kb-1");
        storedFailed.setLastInstallFailedAt(LATER_INSTALL);
        List<DeviceOsUpdateHistoryEntry> olderInstallOnly = List.of(
                historyEntry("kb-1", EARLIER_INSTALL, OsUpdateOperation.INSTALL, OsUpdateInstallResult.SUCCEEDED));
        stubStored(List.of(storedFailed));

        // execution
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), NO_HISTORY);
        service.replacePendingUpdates(machine, List.of(reported("kb-1")), olderInstallOnly);

        // verifications
        verify(deviceOsPendingUpdateRepository, times(2)).saveAll(List.of());
    }

    @Test
    void replacePendingUpdates_oneStoredAndOneNewUpdateReported_pendingUpdatesReturnedAsTheyAreStoredNow() {
        // setup
        stubStored(List.of(stored("id-1", "kb-1")));

        // execution
        List<DeviceOsPendingUpdate> pendingUpdates =
                service.replacePendingUpdates(machine, List.of(reported("kb-1"), reported("kb-2")), NO_HISTORY);

        // verifications
        assertThat(pendingUpdates).containsExactly(stored("id-1", "kb-1"), reported("kb-2"));
    }

    @Test
    void listPendingUpdates_deviceWithStoredUpdates_theStoredUpdatesReturned() {
        // setup
        List<DeviceOsPendingUpdate> stored = List.of(stored("id-1", "kb-1"), stored("id-2", "kb-2"));
        stubStored(stored);

        // execution
        List<DeviceOsPendingUpdate> pendingUpdates = service.listPendingUpdates(machine);

        // verifications
        assertThat(pendingUpdates).isEqualTo(stored);
    }

    private void stubStored(List<DeviceOsPendingUpdate> stored) {
        when(deviceOsPendingUpdateRepository.findByTenantIdAndMachineIdOrderByDiscoveredAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(stored);
    }

    private static DeviceOsPendingUpdate reported(String identifier) {
        return DeviceOsPendingUpdate.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .discoveredAt(RECEIVED_AT)
                .build();
    }

    private static DeviceOsPendingUpdate stored(String id, String identifier) {
        return DeviceOsPendingUpdate.builder()
                .id(id)
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .discoveredAt(DISCOVERED_AT)
                .build();
    }

    private static DeviceOsUpdateHistoryEntry historyEntry(String identifier, Instant installedAt,
                                                           OsUpdateOperation operation, OsUpdateInstallResult result) {
        return DeviceOsUpdateHistoryEntry.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifier(identifier)
                .installedAt(installedAt)
                .operation(operation)
                .result(result)
                .build();
    }
}
