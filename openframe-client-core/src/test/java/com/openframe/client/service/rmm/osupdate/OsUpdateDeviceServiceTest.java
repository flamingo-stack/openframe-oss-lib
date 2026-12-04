package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceRepository;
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
class OsUpdateDeviceServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final Instant DISCOVERED_AT = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant EARLIER_INSTALL = Instant.parse("2026-11-19T02:10:00Z");
    private static final Instant LATER_INSTALL = Instant.parse("2026-11-20T02:10:00Z");
    private static final List<DeviceOsPendingUpdate> NOTHING_PENDING = List.of();
    private static final List<DeviceOsUpdateHistoryEntry> NO_HISTORY = List.of();
    private static final List<OsUpdateDevice> NOTHING_STORED = List.of();
    private static final List<OsUpdateDevice> NOTHING_REMOVED = List.of();
    private static final List<OsUpdateDevice> NOTHING_SAVED = List.of();

    @Mock private OsUpdateDeviceRepository osUpdateDeviceRepository;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;

    @InjectMocks private OsUpdateDeviceService service;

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
    void replaceOsUpdateDevices_updatePendingAndNeverInstalled_savedAsNotInstalledSinceItsDiscovery() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateDevice expected = row(null, OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_pendingUpdateWhoseLatestInstallFailed_savedAsFailedWithTheCodeOfThatInstall() {
        // setup
        DeviceOsUpdateHistoryEntry earlierFailure =
                install(EARLIER_INSTALL, OsUpdateInstallResult.FAILED, "0x8024200d");
        DeviceOsUpdateHistoryEntry laterFailure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(earlierFailure, laterFailure);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateDevice expected =
                row(null, OsUpdateDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, ERROR_CODE);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_failedInstallMissingFromTheReport_codeStoredWithTheSameFailureStays() {
        // setup
        OsUpdateDevice stored =
                row("id-1", OsUpdateDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, ERROR_CODE);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(stored);
        stubStored(storedOsUpdateDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_failedInstallMissingFromTheReportAndAnotherFailureStored_codeLeftEmpty() {
        // setup
        OsUpdateDevice stored =
                row("id-1", OsUpdateDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(stored);
        stubStored(storedOsUpdateDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateDevice expected = row("id-1", OsUpdateDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void replaceOsUpdateDevices_pendingUpdateWithoutARequiredRestart_notInstalledEvenWithAnInstallInTheHistory(
            Boolean rebootRequired) {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateDevice expected =
                row(null, OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, LATER_INSTALL, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(rebootRequired);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_restartRequiredAndTheLatestInstallFailed_savedAsFailed() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateDevice expected = row(null, OsUpdateDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_pendingUpdateTheDeviceSaysNeedsARestart_savedAsRestartPendingWithItsInstallTime() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, history);
        OsUpdateDevice expected =
                row(null, OsUpdateDeviceStatus.RESTART_PENDING, DISCOVERED_AT, LATER_INSTALL, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_updateInstalledAndNoLongerPending_storedRowBecomesInstalled() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall =
                install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED_WITH_ERRORS, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        OsUpdateDevice storedOsUpdateDevice =
                row("id-1", OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(storedOsUpdateDevice);
        stubStored(storedOsUpdateDevices);
        stubRetained(history, history);
        OsUpdateDevice expected = row("id-1", OsUpdateDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_installedUpdateMissingFromAShorterHistory_storedRowNeitherRemovedNorWritten() {
        // setup
        OsUpdateDevice storedOsUpdateDevice =
                row("id-1", OsUpdateDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(storedOsUpdateDevice);
        stubStored(storedOsUpdateDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_installEarlierThanTheStoredOneReported_storedInstallStays() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        OsUpdateDevice storedOsUpdateDevice =
                row("id-1", OsUpdateDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(storedOsUpdateDevice);
        stubStored(storedOsUpdateDevices);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_pendingUpdateNeitherReportedAgainNorInstalled_storedRowRemoved() {
        // setup
        OsUpdateDevice gone = row("id-1", OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(gone);
        stubStored(storedOsUpdateDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<OsUpdateDevice> expectedRemoved = List.of(gone);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_installedUpdateUninstalledLater_storedRowRemoved() {
        // setup
        OsUpdateDevice uninstalled = row("id-1", OsUpdateDeviceStatus.INSTALLED, null, EARLIER_INSTALL, null, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(
                install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null),
                historyEntry(LATER_INSTALL, OsUpdateOperation.UNINSTALL, OsUpdateInstallResult.SUCCEEDED, null));
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(uninstalled);
        stubStored(storedOsUpdateDevices);
        stubRetained(history, history);
        List<OsUpdateDevice> expectedRemoved = List.of(uninstalled);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_installOutsideTheRetention_updateStaysNotInstalled() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(EARLIER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        stubStored(NOTHING_STORED);
        stubRetained(history, NO_HISTORY);
        OsUpdateDevice expected = row(null, OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, manageableState, pendingUpdates, history);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateDevices_deviceWeCannotManage_pendingUpdateNotListedAndItsStoredRowRemoved() {
        // setup
        OsUpdateDevice gone = row("id-1", OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateDevice> storedOsUpdateDevices = List.of(gone);
        stubStored(storedOsUpdateDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsState notManageableState = stateOf(OsUpdateManageabilityState.NOT_MANAGEABLE);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedRemoved = List.of(gone);

        // execution
        service.replaceOsUpdateDevices(machine, notManageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateDevices_deviceThatDidNotSayWhetherWeCanManageIt_pendingUpdateListed() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsState stateWithoutManageability = DeviceOsState.builder().platform(OsPlatform.WINDOWS).build();
        OsUpdateDevice expected = row(null, OsUpdateDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateDevices(machine, stateWithoutManageability, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateDeviceRepository).saveAll(expectedSaved);
    }

    private void stubStored(List<OsUpdateDevice> stored) {
        when(osUpdateDeviceRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(stored);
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

    private static OsUpdateDevice row(String id, OsUpdateDeviceStatus status, Instant pendingSince, Instant installedAt,
                                      Instant lastInstallFailedAt, String lastInstallErrorCode) {
        return OsUpdateDevice.builder()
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
