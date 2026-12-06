package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestFailure;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateOnDeviceServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final String IDENTIFIER = "kb-1";
    private static final String OTHER_IDENTIFIER = "kb-2";
    private static final String UNNAMED_IDENTIFIER = "kb-3";
    private static final String REQUEST_ID = "request-1";
    private static final Long VERSION = 3L;
    private static final Duration INSTALL_ANSWER_TIMEOUT = Duration.ofHours(3);
    private static final Instant INSTALLING_SINCE = Instant.parse("2026-11-20T08:00:00Z");
    private static final Instant DISCOVERED_AT = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant EARLIER_INSTALL = Instant.parse("2026-11-19T02:10:00Z");
    private static final Instant LATER_INSTALL = Instant.parse("2026-11-20T02:10:00Z");
    private static final List<DeviceOsPendingUpdate> NOTHING_PENDING = List.of();
    private static final List<DeviceOsUpdateHistoryEntry> NO_HISTORY = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_STORED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_REMOVED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_SAVED = List.of();
    private static final Set<OsUpdateOnDeviceStatus> INSTALLABLE_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);

    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    @Mock private TenantIdProvider tenantIdProvider;

    @Captor private ArgumentCaptor<List<OsUpdateOnDevice>> osUpdateOnDevicesCaptor;
    @Captor private ArgumentCaptor<Instant> oldestWaitedCaptor;

    @InjectMocks private OsUpdateOnDeviceService service;

    private Machine machine;
    private DeviceOsState manageableState;
    private OsUpdateInstallRequestDevice sentCommand;

    @BeforeEach
    void setUp() {
        machine = new Machine();
        machine.setTenantId(TENANT_ID);
        machine.setMachineId(MACHINE_ID);
        machine.setOrganizationId(ORGANIZATION_ID);
        manageableState = stateOf(OsUpdateManageabilityState.MANAGEABLE);
        sentCommand = OsUpdateInstallRequestDevice.builder()
                .id("command-1")
                .tenantId(TENANT_ID)
                .requestId(REQUEST_ID)
                .machineId(MACHINE_ID)
                .identifiers(List.of(IDENTIFIER, OTHER_IDENTIFIER))
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .build();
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

    @Test
    void replaceOsUpdateOnDevices_installingUpdateStillWaitingInTheReport_storedRowStaysInstallingAndIsNotWritten() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateReportedWithTheFailureKnownBeforeTheCommand_staysInstalling() {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(EARLIER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateReportedWithALaterFailure_savedAsFailedWithoutTheInstallRequest() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        expected.setVersion(VERSION);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateNowNeedsARestart_savedAsRestartPendingWithoutTheInstallRequest() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, null, null, null);
        expected.setVersion(VERSION);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateInstalledAndNotPending_savedAsInstalledWithoutTheInstallRequest() {
        // setup
        DeviceOsUpdateHistoryEntry reportedInstall = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(reportedInstall);
        OsUpdateOnDevice stored = installingRow(null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(history, history);
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, LATER_INSTALL, null, null);
        expected.setVersion(VERSION);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_lostCommandAndTheReportShowsNoChange_reasonStaysAndTheRowIsNotWritten() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stored.setVersion(VERSION);
        stored.setLastInstallRequestFailure(OsUpdateInstallRequestFailure.NOT_DELIVERED);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_lostCommandAndTheReportShowsALaterFailure_savedWithoutTheReason() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stored.setVersion(VERSION);
        stored.setLastInstallRequestFailure(OsUpdateInstallRequestFailure.NO_ANSWER);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        expected.setVersion(VERSION);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void startInstall_commandOfTheDevice_commandSavedAsAccepted() {
        // setup
        stubSentCommand();
        stubInstallable(NOTHING_STORED);

        // execution
        service.startInstall(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
    }

    @Test
    void startInstall_commandOfTheDevice_updatesItNamesThatStillWaitSavedAsInstallingByTheRequest() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        notInstalled.setLastInstallRequestFailure(OsUpdateInstallRequestFailure.NOT_DELIVERED);
        OsUpdateOnDevice failed = waitingRow(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        OsUpdateOnDevice unnamed = waitingRow(UNNAMED_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installableOsUpdateOnDevices = List.of(notInstalled, failed, unnamed);
        stubSentCommand();
        stubInstallable(installableOsUpdateOnDevices);

        // execution
        service.startInstall(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId, OsUpdateOnDevice::getLastInstallRequestFailure)
                .containsExactly(
                        tuple(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, REQUEST_ID, null),
                        tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, REQUEST_ID, null));
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getInstallingSince)
                .doesNotContainNull();
    }

    @Test
    void startInstall_noSuchCommand_nothingSaved() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateInstallRequestDeviceRepository.findByTenantIdAndRequestIdAndMachineId(
                TENANT_ID, REQUEST_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        service.startInstall(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @Test
    void failUndelivered_commandOfTheDevice_commandSavedAsNotDelivered() {
        // setup
        stubSentCommand();
        stubInstallable(NOTHING_STORED);

        // execution
        service.failUndelivered(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
    }

    @Test
    void failUndelivered_commandOfTheDevice_updatesItNamesThatStillWaitKeepTheirStatusAndGetTheReason() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice failed = waitingRow(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        OsUpdateOnDevice unnamed = waitingRow(UNNAMED_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installableOsUpdateOnDevices = List.of(notInstalled, failed, unnamed);
        stubSentCommand();
        stubInstallable(installableOsUpdateOnDevices);

        // execution
        service.failUndelivered(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId, OsUpdateOnDevice::getLastInstallRequestFailure)
                .containsExactly(
                        tuple(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, null,
                                OsUpdateInstallRequestFailure.NOT_DELIVERED),
                        tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, null,
                                OsUpdateInstallRequestFailure.NOT_DELIVERED));
    }

    @Test
    void failUndelivered_noSuchCommand_nothingSaved() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateInstallRequestDeviceRepository.findByTenantIdAndRequestIdAndMachineId(
                TENANT_ID, REQUEST_ID, MACHINE_ID)).thenReturn(Optional.empty());

        // execution
        service.failUndelivered(REQUEST_ID, MACHINE_ID);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @Test
    void closeUnansweredInstalls_installsWithoutAnAnswer_eachBackToItsStatusBeforeTheCommandWithTheReason() {
        // setup
        OsUpdateOnDevice neverFailed = installingRow(null, null);
        OsUpdateOnDevice failedBefore = installingRow(EARLIER_INSTALL, ERROR_CODE);
        failedBefore.setIdentifier(OTHER_IDENTIFIER);
        List<OsUpdateOnDevice> unansweredOsUpdateOnDevices = List.of(neverFailed, failedBefore);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndStatusAndInstallingSinceBefore(
                eq(TENANT_ID), eq(OsUpdateOnDeviceStatus.INSTALLING), any(Instant.class)))
                .thenReturn(unansweredOsUpdateOnDevices);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId, OsUpdateOnDevice::getInstallingSince,
                        OsUpdateOnDevice::getLastInstallRequestFailure)
                .containsExactly(
                        tuple(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, null, null,
                                OsUpdateInstallRequestFailure.NO_ANSWER),
                        tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, null, null,
                                OsUpdateInstallRequestFailure.NO_ANSWER));
        assertThat(closedCount).isEqualTo(2);
    }

    @Test
    void closeUnansweredInstalls_noInstallWaitsLongerThanThreeHours_noneClosed() {
        // setup
        Instant threeHoursAgo = Instant.now().minus(INSTALL_ANSWER_TIMEOUT);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndStatusAndInstallingSinceBefore(
                eq(TENANT_ID), eq(OsUpdateOnDeviceStatus.INSTALLING), any(Instant.class)))
                .thenReturn(NOTHING_STORED);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).findByTenantIdAndStatusAndInstallingSinceBefore(
                eq(TENANT_ID), eq(OsUpdateOnDeviceStatus.INSTALLING), oldestWaitedCaptor.capture());
        assertThat(oldestWaitedCaptor.getValue()).isCloseTo(threeHoursAgo, within(1, ChronoUnit.MINUTES));
        assertThat(closedCount).isZero();
    }

    private void stubSentCommand() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateInstallRequestDeviceRepository.findByTenantIdAndRequestIdAndMachineId(
                TENANT_ID, REQUEST_ID, MACHINE_ID)).thenReturn(Optional.of(sentCommand));
        when(osUpdateInstallRequestDeviceRepository.save(sentCommand)).thenReturn(sentCommand);
    }

    private void stubInstallable(List<OsUpdateOnDevice> installable) {
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdAndStatusIn(
                TENANT_ID, MACHINE_ID, INSTALLABLE_STATUSES)).thenReturn(installable);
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
                .identifier(IDENTIFIER)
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
                .identifier(IDENTIFIER)
                .status(status)
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .lastInstallFailedAt(lastInstallFailedAt)
                .lastInstallErrorCode(lastInstallErrorCode)
                .build();
    }

    private static OsUpdateOnDevice installingRow(Instant lastInstallFailedAt, String lastInstallErrorCode) {
        OsUpdateOnDevice installing = row("id-1", OsUpdateOnDeviceStatus.INSTALLING, DISCOVERED_AT, null,
                lastInstallFailedAt, lastInstallErrorCode);
        installing.setVersion(VERSION);
        installing.setInstallRequestId(REQUEST_ID);
        installing.setInstallingSince(INSTALLING_SINCE);
        return installing;
    }

    private static OsUpdateOnDevice waitingRow(String identifier, OsUpdateOnDeviceStatus status) {
        OsUpdateOnDevice waiting = row("id-" + identifier, status, DISCOVERED_AT, null, null, null);
        waiting.setIdentifier(identifier);
        return waiting;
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
                .identifier(IDENTIFIER)
                .installedAt(installedAt)
                .operation(operation)
                .result(result)
                .errorCode(errorCode)
                .build();
    }
}
