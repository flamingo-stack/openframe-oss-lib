package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateOnDeviceServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final Instant DISCOVERED_AT = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant EARLIER_INSTALL = Instant.parse("2026-11-19T02:10:00Z");
    private static final Instant LATER_INSTALL = Instant.parse("2026-11-20T02:10:00Z");
    private static final List<DeviceOsPendingUpdate> NOTHING_PENDING = List.of();
    private static final List<DeviceOsUpdateHistoryEntry> NO_HISTORY = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_STORED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_REMOVED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_SAVED = List.of();

    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;

    @InjectMocks private OsUpdateOnDeviceService service;

    private Machine machine;
    private DeviceOsState manageableState;

    @BeforeEach
    void setUp() {
        machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId(ORGANIZATION_ID);
        manageableState = stateOf(OsUpdateManageabilityState.MANAGEABLE);
    }

    @Test
    void replaceOsUpdateOnDevices_updatePendingAndNeverInstalled_savedAsNotInstalledSinceItsDiscovery() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected = row(null, OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_pendingUpdateWhoseLatestInstallFailed_savedAsFailedWithTheCodeOfThatInstall() {
        // setup
        DeviceOsUpdateHistoryEntry earlierFailure =
                install(EARLIER_INSTALL, OsUpdateInstallResult.FAILED, "0x8024200d");
        DeviceOsUpdateHistoryEntry laterFailure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(earlierFailure, laterFailure);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateOnDevice expected =
                row(null, OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, ERROR_CODE);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_failedInstallMissingFromTheReport_codeStoredWithTheSameFailureStays() {
        // setup
        OsUpdateOnDevice stored =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_failedInstallMissingFromTheReportAndAnotherFailureStored_codeLeftEmpty() {
        // setup
        OsUpdateOnDevice stored =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void replaceOsUpdateOnDevices_pendingUpdateWithoutARequiredRestart_notInstalledEvenWithAnInstallInTheHistory(
            Boolean rebootRequired) {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateOnDevice expected =
                row(null, OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, LATER_INSTALL, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(rebootRequired);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_restartRequiredAndTheLatestInstallFailed_savedAsFailed() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected = row(null, OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_pendingUpdateTheDeviceSaysNeedsARestart_savedAsRestartPendingWithItsInstallTime() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateOnDevice expected =
                row(null, OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, LATER_INSTALL, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_updateInstalledAndNoLongerPending_storedRowBecomesInstalled() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall =
                install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        OsUpdateOnDevice storedOsUpdateOnDevice =
                row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(storedOsUpdateOnDevice);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(history, history);
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_installedUpdateMissingFromAShorterHistory_storedRowNeitherRemovedNorWritten() {
        // setup
        OsUpdateOnDevice storedOsUpdateOnDevice =
                row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(storedOsUpdateOnDevice);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installEarlierThanTheStoredOneReported_storedInstallStays() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        OsUpdateOnDevice storedOsUpdateOnDevice =
                row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(storedOsUpdateOnDevice);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_pendingUpdateNeitherReportedAgainNorInstalled_storedRowRemoved() {
        // setup
        OsUpdateOnDevice gone = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(gone);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<OsUpdateOnDevice> expectedRemoved = List.of(gone);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installedUpdateUninstalledLater_storedRowRemoved() {
        // setup
        OsUpdateOnDevice uninstalled = row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, EARLIER_INSTALL, null, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null),
                historyEntry(LATER_INSTALL, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.SUCCEEDED, null));
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(uninstalled);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(history, history);
        List<OsUpdateOnDevice> expectedRemoved = List.of(uninstalled);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installOutsideTheRetention_updateStaysNotInstalled() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, NO_HISTORY);
        OsUpdateOnDevice expected = row(null, OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_deviceWeCannotManage_pendingUpdateNotListedAndItsStoredRowRemoved() {
        // setup
        OsUpdateOnDevice gone = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(gone);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsState notManageableState = stateOf(OsUpdateManageabilityState.NOT_MANAGEABLE);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedRemoved = List.of(gone);

        // execution
        service.replaceOsUpdateOnDevices(machine, notManageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_deviceThatDidNotSayWhetherWeCanManageIt_pendingUpdateListed() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsState stateWithoutManageability = DeviceOsState.builder().platform(OsPlatform.WINDOWS).build();
        OsUpdateOnDevice expected = row(null, OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, stateWithoutManageability, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    private void stubStored(List<OsUpdateOnDevice> stored) {
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(stored);
    }

    private void stubRetained(List<DeviceOsUpdateHistoryEntry> reported, List<DeviceOsUpdateHistoryEntry> retained) {
        when(deviceOsUpdateHistoryService.findWithinRetention(reported)).thenReturn(retained);
    }

    private static DeviceOsState stateOf(OsUpdateManageabilityState manageabilityState) {
        OsUpdateManageability manageability = OsUpdateManageability.builder().state(manageabilityState).build();
        return DeviceOsState.builder().platform(OsPlatform.WINDOWS).manageability(manageability).build();
    }

    private static DeviceOsPendingUpdate pending(Instant lastInstallFailedAt) {
        return DeviceOsPendingUpdate.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier("kb-1")
                .discoveredAt(DISCOVERED_AT)
                .lastInstallFailedAt(lastInstallFailedAt)
                .build();
    }

    private static OsUpdateOnDevice row(String id, OsUpdateOnDeviceStatus status, Instant pendingSince, Instant installedAt,
                                      Instant lastInstallFailedAt, String lastInstallErrorCode) {
        return OsUpdateOnDevice.builder()
                .id(id)
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .organizationId(ORGANIZATION_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier("kb-1")
                .status(status)
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .lastInstallFailedAt(lastInstallFailedAt)
                .lastInstallErrorCode(lastInstallErrorCode)
                .build();
    }

    private static DeviceOsUpdateHistoryEntry install(Instant installedAt, OsUpdateInstallResult result,
                                                      String errorCode) {
        return historyEntry(installedAt, OsUpdateOperation.INSTALL, result, errorCode);
    }

    private static DeviceOsUpdateHistoryEntry historyEntry(Instant installedAt, OsUpdateOperation operation,
                                                           OsUpdateInstallResult result, String errorCode) {
        return DeviceOsUpdateHistoryEntry.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifier("kb-1")
                .installedAt(installedAt)
                .operation(operation)
                .result(result)
                .errorCode(errorCode)
                .build();
    }
}
