package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.rmm.osupdate.notification.OsUpdateInstallFailedSpec;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsPendingUpdate;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.DeviceOsUpdateHistoryEntry;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import com.openframe.data.document.rmm.osupdate.OsUpdateListConfidence;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateStability;
import com.openframe.data.nats.rmm.model.OsUpdateInstallResultMessage;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.notification.NotificationEmitter;
import com.openframe.notification.NotificationRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateOnDeviceServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String ERROR_CODE = "0x80070002";
    private static final String CLOCK_WRONG = OsUpdateInstallResultMessage.DEVICE_CLOCK_WRONG;
    private static final String IDENTIFIER = "kb-1";
    private static final String OTHER_IDENTIFIER = "kb-2";
    private static final String UNNAMED_IDENTIFIER = "kb-3";
    private static final String REQUEST_ID = "request-1";
    private static final String OTHER_REQUEST_ID = "request-2";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String TECHNICIAN_ID = "user-1";
    private static final String DEVICE_NAME = "Reception PC";
    private static final String OS_UPDATE_ID = "os-update-1";
    private static final Long VERSION = 3L;
    private static final String OS_PRODUCT_NAME = "Windows 11 Pro";
    private static final Duration INSTALL_ANSWER_TIMEOUT = Duration.ofMinutes(90);
    private static final long RECONNECT_WINDOW_SECONDS = 86_400L;
    private static final Instant INSTALLING_SINCE = Instant.parse("2026-11-20T08:00:00Z");
    private static final Instant DELIVERY_FINISHED_AT = Instant.parse("2026-11-20T07:59:30Z");
    private static final Instant DISCOVERED_AT = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant EARLIER_INSTALL = Instant.parse("2026-11-19T02:10:00Z");
    private static final Instant LATER_INSTALL = Instant.parse("2026-11-20T02:10:00Z");
    private static final Instant RESULT_RECEIVED_AT = Instant.parse("2026-11-20T08:20:05Z");
    private static final Instant REPORT_RECEIVED_AT = Instant.parse("2026-11-20T09:00:00Z");
    private static final List<DeviceOsPendingUpdate> NOTHING_PENDING = List.of();
    private static final List<DeviceOsUpdateHistoryEntry> NO_HISTORY = List.of();
    private static final List<OsUpdateStability> NO_RATINGS = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_STORED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_REMOVED = List.of();
    private static final List<OsUpdateOnDevice> NOTHING_SAVED = List.of();
    private static final List<String> MACHINE_IDS = List.of(MACHINE_ID);
    private static final List<String> BOTH_MACHINE_IDS = List.of(MACHINE_ID, OTHER_MACHINE_ID);
    private static final int PAGE_SIZE = 500;
    private static final Set<OsUpdateOnDeviceStatus> INSTALLABLE_STATUSES =
            EnumSet.of(OsUpdateOnDeviceStatus.NOT_INSTALLED, OsUpdateOnDeviceStatus.FAILED);

    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private OsUpdateInstallRequestDeviceRepository osUpdateInstallRequestDeviceRepository;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    @Mock private DeliveryTracker deliveryTracker;
    @Mock private DeliveryProperties deliveryProperties;
    @Mock private MachineRepository machineRepository;
    @Mock private OsUpdateRepository osUpdateRepository;
    @Mock private NotificationEmitter notificationEmitter;
    @Mock private OsUpdateInstallOutcomeService osUpdateInstallOutcomeService;
    @Mock private AgentAudit agentAudit;

    @Captor private ArgumentCaptor<List<OsUpdateOnDevice>> osUpdateOnDevicesCaptor;
    @Captor private ArgumentCaptor<Instant> oldestWaitedCaptor;
    @Captor private ArgumentCaptor<NotificationRequest> notificationRequestCaptor;
    @Captor private ArgumentCaptor<OsUpdateOnDevice> osUpdateOnDeviceCaptor;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(meterRegistry);
    private OsUpdateOnDeviceService service;

    private Machine machine;
    private DeviceOsState manageableState;
    private OsUpdateInstallRequestDevice sentCommand;
    private OsUpdateInstallRequestDevice otherMachineCommand;
    private OsUpdateInstallRequestDevice otherRequestCommand;

    @BeforeEach
    void setUp() {
        service = new OsUpdateOnDeviceService(osUpdateOnDeviceRepository, osUpdateInstallRequestDeviceRepository,
                deviceOsUpdateHistoryService, deliveryTracker, deliveryProperties, machineRepository, osUpdateRepository,
                notificationEmitter, osUpdateInstallOutcomeService, osUpdateInstallMetrics, agentAudit,
                INSTALL_ANSWER_TIMEOUT);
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
        otherMachineCommand = OsUpdateInstallRequestDevice.builder()
                .id("command-2")
                .tenantId(TENANT_ID)
                .requestId(REQUEST_ID)
                .machineId(OTHER_MACHINE_ID)
                .identifiers(List.of(IDENTIFIER))
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .build();
        otherRequestCommand = OsUpdateInstallRequestDevice.builder()
                .id("command-3")
                .tenantId(TENANT_ID)
                .requestId(OTHER_REQUEST_ID)
                .machineId(MACHINE_ID)
                .identifiers(List.of(UNNAMED_IDENTIFIER))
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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_storedRowWithoutTheEditionAndTheSameReport_savedAgainWithTheEditionOfTheDevice() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        manageableState.setOsProductName(OS_PRODUCT_NAME);
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        expected.setOsProductName(OS_PRODUCT_NAME);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_storedRowWithAScoreAndNoRatingOfTheUpdate_scoreKeptAndNothingSaved() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stored.setStabilityScore(6.5);
        stubStored(List.of(stored));
        stubRetained(NO_HISTORY, NO_HISTORY);
        manageableState.setLastScanAt(Instant.parse("2026-12-20T06:00:00Z"));
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_reportRatedTwoInstallsOfTheUpdate_rowSavedWithTheScoreOfTheLatest() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stored.setStabilityScore(9.0);
        stubStored(List.of(stored));
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<OsUpdateStability> ratedStabilities =
                List.of(stability(LATER_INSTALL, 4.0), stability(EARLIER_INSTALL, 9.0));
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        expected.setStabilityScore(4.0);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, ratedStabilities);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(List.of(expected));
    }

    @Test
    void replaceOsUpdateOnDevices_latestInstallOfTheUpdateNotRatedYet_scoreOfTheRowCleared() {
        // setup
        OsUpdateOnDevice stored = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stored.setStabilityScore(8.0);
        stubStored(List.of(stored));
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<OsUpdateStability> ratedStabilities = List.of(stability(LATER_INSTALL, null));
        OsUpdateOnDevice expected = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, ratedStabilities);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(List.of(expected));
    }

    @Test
    void replaceOsUpdateOnDevices_pendingUpdateThatFailed_rowSavedWithTheFailureAsItsStatusTime() {
        // setup
        Instant failedAt = Instant.parse("2026-11-19T09:00:00Z");
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(failedAt));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue()).extracting(OsUpdateOnDevice::getStatusAt)
                .containsExactly(failedAt);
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
        expected.setFailedInstallCount(1);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
        verifyNoInteractions(osUpdateInstallOutcomeService);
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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_restartRequiredAndTheLatestInstallFailed_savedAsFailed() {
        // setup
        stubStored(NOTHING_STORED);
        stubRetained(NO_HISTORY, NO_HISTORY);
        OsUpdateOnDevice expected = row(null, OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, null);
        expected.setFailedInstallCount(1);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);
        List<OsUpdateOnDevice> expectedSaved = List.of(expected);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void replaceOsUpdateOnDevices_restartPendingAfterARetryWithTheOldFailureStillLatest_staysRestartPendingSilently() {
        // setup
        DeviceOsUpdateHistoryEntry oldFailure = install(EARLIER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(oldFailure);
        OsUpdateOnDevice restartPending =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, null, null, null);
        restartPending.setRestartPendingRequestId(REQUEST_ID);
        stubStored(List.of(restartPending));
        stubRetained(history, history);
        DeviceOsPendingUpdate pendingUpdate = pending(EARLIER_INSTALL);
        pendingUpdate.setRebootRequired(true);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getRestartPendingRequestId)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.RESTART_PENDING, REQUEST_ID));
        verifyNoInteractions(osUpdateInstallOutcomeService, agentAudit);
    }

    @Test
    void replaceOsUpdateOnDevices_restartPendingUpdateWaitingAgainAfterTheRestart_failedAsRolledBackAndCounted() {
        // setup
        OsUpdateOnDevice restartPending =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, LATER_INSTALL, null, null);
        restartPending.setRestartPendingRequestId(REQUEST_ID);
        stubStored(List.of(restartPending));
        stubCommand(sentCommand);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(false);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallFailedAt,
                        OsUpdateOnDevice::getLastInstallErrorCode, OsUpdateOnDevice::getFailedInstallCount,
                        OsUpdateOnDevice::getRestartPendingRequestId)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.FAILED, REPORT_RECEIVED_AT,
                        OsUpdateOnDeviceService.ROLLED_BACK_ERROR_CODE, 1, null));
        verifyNoInteractions(osUpdateInstallOutcomeService);
        assertThat(installResults("rolled_back", "none")).isEqualTo(1);
        verify(agentAudit).recordOsUpdateFailedAtRestart(sentCommand, IDENTIFIER);
    }

    @Test
    void replaceOsUpdateOnDevices_updateRolledBackAfterAnEarlierFailure_failedHandedOverAndTheOwnersNotified() {
        // setup
        OsUpdateOnDevice restartPending =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, LATER_INSTALL, null, null);
        restartPending.setFailedInstallCount(1);
        stubStored(List.of(restartPending));
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(false);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallFailedAt,
                        OsUpdateOnDevice::getLastInstallErrorCode)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.FAILED, REPORT_RECEIVED_AT,
                        OsUpdateOnDeviceService.ROLLED_BACK_ERROR_CODE));
        verify(osUpdateInstallOutcomeService).handle(any(OsUpdateOnDevice.class),
                eq(OsUpdateInstallOutcome.Outcome.FAILED), eq(REPORT_RECEIVED_AT));
        verify(notificationEmitter).notify(notificationRequestCaptor.capture());
        assertThat(notificationRequestCaptor.getValue().getSeed())
                .asInstanceOf(InstanceOfAssertFactories.type(OsUpdateInstallFailedSpec.Seed.class))
                .extracting(OsUpdateInstallFailedSpec.Seed::getRequestedBy)
                .isNull();
        verifyNoInteractions(osUpdateInstallRequestDeviceRepository);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = true)
    void replaceOsUpdateOnDevices_restartPendingUpdateWithoutAReportedRestartAnswer_notTakenForARollback(
            Boolean rebootRequired) {
        // setup
        OsUpdateOnDevice restartPending =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, LATER_INSTALL, null, null);
        stubStored(List.of(restartPending));
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        pendingUpdate.setRebootRequired(rebootRequired);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verifyNoInteractions(osUpdateInstallOutcomeService);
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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, notManageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(expectedRemoved);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_windowsUpdateDidNotAnswer_storedRowsUntouchedAndNoOutcome() {
        // setup
        DeviceOsState unreadableState = stateOf(OsUpdateManageabilityState.NOT_MANAGEABLE, List.of("UNREADABLE"));
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, unreadableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceRepository, osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_unreadableAndAnotherReason_storedRowRemoved() {
        // setup
        OsUpdateOnDevice gone = row("id-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        stubStored(List.of(gone));
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsState notManageableState =
                stateOf(OsUpdateManageabilityState.NOT_MANAGEABLE, List.of("UNREADABLE", "WSUS"));
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));
        List<OsUpdateOnDevice> expectedRemoved = List.of(gone);

        // execution
        service.replaceOsUpdateOnDevices(machine, notManageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(expectedRemoved);
    }

    @Test
    void replaceOsUpdateOnDevices_unconfirmedListThatStillNamesAnUpdateWaitingForTheRestart_itsStatusKept() {
        // setup
        OsUpdateOnDevice restartPending =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, null, null, null);
        stubStored(List.of(restartPending));
        stubRetained(NO_HISTORY, NO_HISTORY);
        manageableState.setPendingUpdatesConfidence(OsUpdateListConfidence.UNCONFIRMED);
        List<DeviceOsPendingUpdate> storedPendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, storedPendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(List.of());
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
        service.replaceOsUpdateOnDevices(machine, stateWithoutManageability, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).deleteAll(NOTHING_REMOVED);
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateOfACommandWithAStartBefore_keepsItsStartBeforeAndIsNotWritten() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stored.setInstallStartBefore(INSTALLING_SINCE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(stored);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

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
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(expectedSaved);
    }

    @Test
    void closeSentInstallCommands_deliveryDone_commandSavedAsAcceptedAndCounted() {
        // setup
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, NOTHING_STORED);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_deliveryDone_updatesItNamesThatStillWaitInstallingSinceTheDeliveryFinished() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        OsUpdateOnDevice failed = waitingRow(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        OsUpdateOnDevice unnamed = waitingRow(UNNAMED_IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installable = List.of(notInstalled, failed, unnamed);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, installable);

        // execution
        service.closeSentInstallCommands();

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId, OsUpdateOnDevice::getInstallingSince)
                .containsExactly(
                        tuple(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, REQUEST_ID, DELIVERY_FINISHED_AT),
                        tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, REQUEST_ID, DELIVERY_FINISHED_AT));
    }

    @Test
    void closeSentInstallCommands_updateFailedAfterTheDeliveryFinished_itStaysFailed() {
        // setup
        Instant failedBeforeTheCommand = DELIVERY_FINISHED_AT.minusSeconds(3600);
        Instant failedAfterTheCommand = DELIVERY_FINISHED_AT.plusSeconds(20);
        OsUpdateOnDevice failedEarlier = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        failedEarlier.setLastInstallFailedAt(failedBeforeTheCommand);
        OsUpdateOnDevice failedByTheCommand = waitingRow(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        failedByTheCommand.setLastInstallFailedAt(failedAfterTheCommand);
        List<OsUpdateOnDevice> installable = List.of(failedEarlier, failedByTheCommand);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, installable);

        // execution
        service.closeSentInstallCommands();

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus)
                .containsExactly(tuple(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING));
        assertThat(failedByTheCommand.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.FAILED);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
    }

    @Test
    void closeSentInstallCommands_deliveryDoneWithoutTheMomentItFinished_updatesInstallingSinceNow() {
        // setup
        Instant now = Instant.now();
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installable = List.of(notInstalled);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        done.setFinishedAt(null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, installable);

        // execution
        service.closeSentInstallCommands();

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .singleElement()
                .extracting(OsUpdateOnDevice::getInstallingSince, InstanceOfAssertFactories.INSTANT)
                .isCloseTo(now, within(1, ChronoUnit.MINUTES));
    }

    @Test
    void closeSentInstallCommands_deliveryDone_updatesSavedBeforeTheCommand() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installable = List.of(notInstalled);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, installable);
        InOrder saves = inOrder(osUpdateOnDeviceRepository, osUpdateInstallRequestDeviceRepository);

        // execution
        service.closeSentInstallCommands();

        // verifications
        saves.verify(osUpdateOnDeviceRepository).saveAll(installable);
        saves.verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
    }

    @Test
    void closeSentInstallCommands_deviceRefusedTheCommand_commandSavedAsRejectedAndItsUpdatesUntouched() {
        // setup
        MachineDelivery refused = delivery(MACHINE_ID, DeliveryStatus.FAILED, DeliveryFailure.AGENT_ERROR);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, refused);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.REJECTED);
        assertThat(closedCount).isEqualTo(1);
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = DeliveryFailure.class, mode = EnumSource.Mode.EXCLUDE, names = "AGENT_ERROR")
    void closeSentInstallCommands_deliveryFailedBeforeTheDevice_commandSavedAsNotDeliveredAndItsUpdatesUntouched(
            DeliveryFailure failure) {
        // setup
        MachineDelivery failed = delivery(MACHINE_ID, DeliveryStatus.FAILED, failure);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, failed);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_deliveryCancelled_commandSavedAsNotDeliveredAndItsUpdatesUntouched() {
        // setup
        MachineDelivery cancelled = delivery(MACHINE_ID, DeliveryStatus.CANCELLED, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, cancelled);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        assertThat(closedCount).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryStatus.class, names = {"PENDING", "ACKED"})
    void closeSentInstallCommands_deliveryStillOnItsWay_nothingSaved(DeliveryStatus deliveryStatus) {
        // setup
        MachineDelivery open = delivery(MACHINE_ID, deliveryStatus, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, open);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.SENT);
        assertThat(closedCount).isZero();
    }

    @Test
    void closeSentInstallCommands_noDeliveryRowWithinTheReconnectWindow_nothingSaved() {
        // setup
        Instant sentAnHourAgo = Instant.now().minus(1, ChronoUnit.HOURS);
        sentCommand.setCreatedAt(sentAnHourAgo);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS);
        stubReconnectWindow();

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.SENT);
        assertThat(closedCount).isZero();
    }

    @Test
    void closeSentInstallCommands_noDeliveryRowAfterTheReconnectWindow_commandSavedAsNotDelivered() {
        // setup
        Instant sentTwoDaysAgo = Instant.now().minus(2, ChronoUnit.DAYS);
        sentCommand.setCreatedAt(sentTwoDaysAgo);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS);
        stubReconnectWindow();

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        verifyNoInteractions(osUpdateOnDeviceRepository);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_commandsOfTwoRequests_deliveriesOfEachRequestReadOnce() {
        // setup
        MachineDelivery pending = delivery(MACHINE_ID, DeliveryStatus.PENDING, null);
        MachineDelivery otherMachinePending = delivery(OTHER_MACHINE_ID, DeliveryStatus.PENDING, null);
        stubSentCommands(sentCommand, otherMachineCommand, otherRequestCommand);
        stubDeliveries(REQUEST_ID, BOTH_MACHINE_IDS, pending, otherMachinePending);
        stubDeliveries(OTHER_REQUEST_ID, MACHINE_IDS, pending);

        // execution
        service.closeSentInstallCommands();

        // verifications
        verify(deliveryTracker).findAll(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, BOTH_MACHINE_IDS);
        verify(deliveryTracker).findAll(DeliveryType.OS_UPDATE_INSTALL, OTHER_REQUEST_ID, MACHINE_IDS);
    }

    @Test
    void closeSentInstallCommands_noSentCommands_engineNotAskedAndNothingSaved() {
        // setup
        stubSentCommands();

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verifyNoInteractions(deliveryTracker, osUpdateOnDeviceRepository);
        assertThat(closedCount).isZero();
    }

    @Test
    void closeSentInstallCommands_updatesLostToAReportOfTheDevice_commandStaysSentAndTheNextOneIsClosed() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        List<OsUpdateOnDevice> installable = List.of(notInstalled);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        MachineDelivery otherMachineDone = delivery(OTHER_MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand, otherMachineCommand);
        stubDeliveries(REQUEST_ID, BOTH_MACHINE_IDS, done, otherMachineDone);
        stubInstallable(MACHINE_ID, installable);
        stubInstallable(OTHER_MACHINE_ID, NOTHING_STORED);
        when(osUpdateOnDeviceRepository.saveAll(installable))
                .thenThrow(new OptimisticLockingFailureException("the report won the row"));

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        verify(osUpdateInstallRequestDeviceRepository).save(otherMachineCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.SENT);
        assertThat(otherMachineCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_savingOneCommandThrows_notCountedAndTheNextOneIsClosed() {
        // setup
        MachineDelivery cancelled = delivery(MACHINE_ID, DeliveryStatus.CANCELLED, null);
        MachineDelivery otherMachineCancelled = delivery(OTHER_MACHINE_ID, DeliveryStatus.CANCELLED, null);
        stubSentCommands(sentCommand, otherMachineCommand);
        stubDeliveries(REQUEST_ID, BOTH_MACHINE_IDS, cancelled, otherMachineCancelled);
        when(osUpdateInstallRequestDeviceRepository.save(sentCommand))
                .thenThrow(new IllegalStateException("mongo away"));

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(otherMachineCommand);
        assertThat(otherMachineCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_deliveriesOfOneRequestUnreadable_theOtherRequestStillClosed() {
        // setup
        MachineDelivery cancelled = delivery(MACHINE_ID, DeliveryStatus.CANCELLED, null);
        stubSentCommands(sentCommand, otherRequestCommand);
        when(deliveryTracker.findAll(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_IDS))
                .thenThrow(new IllegalStateException("deliveries unreadable"));
        stubDeliveries(OTHER_REQUEST_ID, MACHINE_IDS, cancelled);

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(otherRequestCommand);
        verify(osUpdateInstallRequestDeviceRepository, never()).save(sentCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.SENT);
        assertThat(otherRequestCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_DELIVERED);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeSentInstallCommands_fullPageStillOnItsWay_theNextPageReadAfterItsLastCommand() {
        // setup
        List<OsUpdateInstallRequestDevice> fullPage = IntStream.range(0, PAGE_SIZE)
                .mapToObj(index -> sentCommandOfMachine("machine-" + index))
                .toList();
        OsUpdateInstallRequestDevice lastOfThePage = fullPage.getLast();
        MachineDelivery cancelled = delivery(MACHINE_ID, DeliveryStatus.CANCELLED, null);
        when(osUpdateInstallRequestDeviceRepository.findByStatusOrderByIdAsc(
                OsUpdateInstallRequestDeviceStatus.SENT, Limit.of(PAGE_SIZE))).thenReturn(fullPage);
        when(osUpdateInstallRequestDeviceRepository.findByStatusAndIdGreaterThanOrderByIdAsc(
                OsUpdateInstallRequestDeviceStatus.SENT, lastOfThePage.getId(), Limit.of(PAGE_SIZE)))
                .thenReturn(List.of(otherRequestCommand));
        when(deliveryTracker.findAll(eq(DeliveryType.OS_UPDATE_INSTALL), eq(REQUEST_ID), any()))
                .thenReturn(List.of());
        stubDeliveries(OTHER_REQUEST_ID, MACHINE_IDS, cancelled);
        stubReconnectWindow();

        // execution
        int closedCount = service.closeSentInstallCommands();

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(otherRequestCommand);
        assertThat(fullPage).extracting(OsUpdateInstallRequestDevice::getStatus)
                .containsOnly(OsUpdateInstallRequestDeviceStatus.SENT);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void closeUnansweredInstalls_installsWithoutAnAnswer_eachBackToItsStatusBeforeTheCommand() {
        // setup
        OsUpdateOnDevice neverFailed = installingRow(null, null);
        OsUpdateOnDevice failedBefore = installingRow(EARLIER_INSTALL, ERROR_CODE);
        failedBefore.setIdentifier(OTHER_IDENTIFIER);
        stubUnansweredInstalls(neverFailed, failedBefore);
        stubCommand(sentCommand);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).save(neverFailed);
        verify(osUpdateOnDeviceRepository).save(failedBefore);
        assertThat(List.of(neverFailed, failedBefore))
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId, OsUpdateOnDevice::getInstallingSince)
                .containsExactly(
                        tuple(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, null, null),
                        tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, null, null));
        assertThat(closedCount).isEqualTo(2);
        verify(agentAudit).recordOsUpdateUnanswered(sentCommand, IDENTIFIER, INSTALL_ANSWER_TIMEOUT);
        verify(agentAudit).recordOsUpdateUnanswered(sentCommand, OTHER_IDENTIFIER, INSTALL_ANSWER_TIMEOUT);
    }

    @Test
    void closeUnansweredInstalls_oneWriteLostToTheDevice_theOthersStillClosed() {
        // setup
        OsUpdateOnDevice lostToTheDevice = installingRow(null, null);
        OsUpdateOnDevice failedBefore = installingRow(EARLIER_INSTALL, ERROR_CODE);
        failedBefore.setIdentifier(OTHER_IDENTIFIER);
        stubUnansweredInstalls(lostToTheDevice, failedBefore);
        when(osUpdateOnDeviceRepository.save(lostToTheDevice))
                .thenThrow(new OptimisticLockingFailureException("the report won the row"));

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).save(failedBefore);
        assertThat(failedBefore.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.FAILED);
        assertThat(closedCount).isEqualTo(1);
        assertThat(installResults("no_answer", "none")).isEqualTo(1);
    }

    @Test
    void closeUnansweredInstalls_fullPage_theNextPageReadAfterItsLastRow() {
        // setup
        List<OsUpdateOnDevice> fullPage = IntStream.range(0, PAGE_SIZE)
                .mapToObj(index -> installingRowWithId("row-" + index))
                .toList();
        OsUpdateOnDevice lastOfThePage = fullPage.getLast();
        OsUpdateOnDevice onTheNextPage = installingRowWithId("row-next");
        when(osUpdateOnDeviceRepository.findByStatusAndInstallingSinceBeforeOrderByIdAsc(
                eq(OsUpdateOnDeviceStatus.INSTALLING), any(Instant.class), any(Limit.class))).thenReturn(fullPage);
        when(osUpdateOnDeviceRepository.findByStatusAndInstallingSinceBeforeAndIdGreaterThanOrderByIdAsc(
                eq(OsUpdateOnDeviceStatus.INSTALLING), any(Instant.class), eq(lastOfThePage.getId()),
                any(Limit.class))).thenReturn(List.of(onTheNextPage));

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).save(onTheNextPage);
        assertThat(closedCount).isEqualTo(PAGE_SIZE + 1);
    }

    @Test
    void closeUnansweredInstalls_noInstallWaitsLongerThanTheAnswerTimeout_noneClosed() {
        // setup
        Instant answerTimeoutAgo = Instant.now().minus(INSTALL_ANSWER_TIMEOUT);
        stubUnansweredInstalls();

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).findByStatusAndInstallingSinceBeforeOrderByIdAsc(
                eq(OsUpdateOnDeviceStatus.INSTALLING), oldestWaitedCaptor.capture(), eq(Limit.of(PAGE_SIZE)));
        assertThat(oldestWaitedCaptor.getValue()).isCloseTo(answerTimeoutAgo, within(1, ChronoUnit.MINUTES));
        verify(osUpdateOnDeviceRepository, never())
                .findByStatusAndInstallingSinceBeforeAndIdGreaterThanOrderByIdAsc(any(), any(), any(), any());
        assertThat(closedCount).isZero();
    }

    @ParameterizedTest
    @CsvSource({"NOT_OFFERED, not_offered", "HIDDEN, hidden", "EXCLUDED_DRIVER, excluded"})
    void applyInstallResult_refusedBeforeWindowsTriedIt_countedAsNotStartedNotAsFailed(String errorCode, String reason) {
        // setup
        OsUpdateInstallResultMessage refusal = new OsUpdateInstallResultMessage();
        refusal.setRequestId(REQUEST_ID);
        refusal.setIdentifier(IDENTIFIER);
        refusal.setOutcome(OsUpdateInstallResultMessage.Outcome.FAILED);
        refusal.setErrorCode(errorCode);

        // execution
        service.applyInstallResult(MACHINE_ID, refusal, RESULT_RECEIVED_AT);

        // verifications
        assertThat(installResults("not_started", reason)).isEqualTo(1);
    }

    @Test
    void applyInstallResult_installed_rowSavedAsInstalledWhenReceivedNoLongerPendingOrFailedOrInstalling() {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        stored.setRestartPendingRequestId(OTHER_REQUEST_ID);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.INSTALLED, null, RESULT_RECEIVED_AT, null, null);
        expected.setVersion(VERSION);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(expected);
    }

    @Test
    void applyInstallResult_restartPending_rowSavedAsRestartPendingStillPendingWithoutItsEarlierFailure() {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        stored.setInstalledAt(EARLIER_INSTALL);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage restartPending =
                installResult(OsUpdateInstallResultMessage.Outcome.RESTART_PENDING, null);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.RESTART_PENDING, DISCOVERED_AT, EARLIER_INSTALL, null, null);
        expected.setVersion(VERSION);
        expected.setRestartPendingRequestId(REQUEST_ID);

        // execution
        service.applyInstallResult(MACHINE_ID, restartPending, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(expected);
    }

    @Test
    void applyInstallResult_failed_rowSavedAsFailedWhenReceivedWithItsCodeAndWithoutTheInstallRequest() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, RESULT_RECEIVED_AT, ERROR_CODE);
        expected.setVersion(VERSION);
        expected.setFailedInstallCount(1);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(expected);
        assertThat(installResults("failed", "windows_error")).isEqualTo(1);
    }

    @Test
    void applyInstallResult_failedOfASentCommand_commandAcceptedAtOnceAndItsOtherUpdateMarkedInstalling() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        OsUpdate osUpdate = OsUpdate.builder().id(OS_UPDATE_ID).build();
        stubOsUpdates(List.of(osUpdate));
        sentCommand.setCreatedAt(INSTALLING_SINCE);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sentCommand));
        OsUpdateOnDevice otherWaiting =
                row("id-2", OsUpdateOnDeviceStatus.NOT_INSTALLED, DISCOVERED_AT, null, null, null);
        otherWaiting.setIdentifier(OTHER_IDENTIFIER);
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(MACHINE_ID, INSTALLABLE_STATUSES))
                .thenReturn(List.of(stored, otherWaiting));
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sentCommand);
        assertThat(sentCommand.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getIdentifier, OsUpdateOnDevice::getStatus,
                        OsUpdateOnDevice::getInstallRequestId)
                .containsExactly(tuple(OTHER_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLING, REQUEST_ID));
        assertThat(stored.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.FAILED);
        verify(agentAudit).recordOsUpdateFailed(sentCommand, OS_UPDATE_ID);
    }

    @Test
    void applyInstallResult_resultOfACommandTheCronClosedAlready_commandLeftAsItIs() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        sentCommand.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sentCommand));
        OsUpdateInstallResultMessage restartPending =
                installResult(OsUpdateInstallResultMessage.Outcome.RESTART_PENDING, null);

        // execution
        service.applyInstallResult(MACHINE_ID, restartPending, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository, never()).save(any(OsUpdateInstallRequestDevice.class));
        verify(osUpdateOnDeviceRepository, never()).saveAll(any());
        verify(agentAudit).recordOsUpdateInstalled(sentCommand, IDENTIFIER);
    }

    @Test
    void applyInstallResult_commandCloseLostToTheCron_resultKeptAndNothingThrown() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        sentCommand.setCreatedAt(INSTALLING_SINCE);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sentCommand));
        when(osUpdateInstallRequestDeviceRepository.save(sentCommand))
                .thenThrow(new OptimisticLockingFailureException("closed by the cron"));
        OsUpdateInstallResultMessage restartPending =
                installResult(OsUpdateInstallResultMessage.Outcome.RESTART_PENDING, null);

        // execution
        service.applyInstallResult(MACHINE_ID, restartPending, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(stored);
        assertThat(stored.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.RESTART_PENDING);
    }

    @Test
    void applyInstallResult_failedWithoutACode_codeOfTheEarlierFailureDoesNotStay() {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, null);
        OsUpdateOnDevice expected =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, RESULT_RECEIVED_AT, null);
        expected.setVersion(VERSION);
        expected.setFailedInstallCount(1);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(expected);
    }

    @Test
    void applyInstallResult_secondFailureOfATechniciansCommand_technicianNotifiedAfterTheFailureIsSaved() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stubStoredUpdate(stored);
        OsUpdateInstallRequestDevice technicianCommand = sentCommandOfMachine(MACHINE_ID);
        technicianCommand.setRequestedBy(TECHNICIAN_ID);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(technicianCommand));
        machine.setNickname(DEVICE_NAME);
        when(machineRepository.findByMachineId(MACHINE_ID)).thenReturn(Optional.of(machine));
        OsUpdate osUpdate = OsUpdate.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName("2026-12 Cumulative Update")
                .kbArticleIds(List.of("5034441"))
                .build();
        stubOsUpdates(List.of(osUpdate));
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        InOrder savedThenNotified = inOrder(osUpdateOnDeviceRepository, notificationEmitter);
        savedThenNotified.verify(osUpdateOnDeviceRepository).save(stored);
        savedThenNotified.verify(notificationEmitter).notify(notificationRequestCaptor.capture());
        assertThat(notificationRequestCaptor.getValue().getSeed())
                .asInstanceOf(InstanceOfAssertFactories.type(OsUpdateInstallFailedSpec.Seed.class))
                .extracting(OsUpdateInstallFailedSpec.Seed::getDeviceId, OsUpdateInstallFailedSpec.Seed::getDeviceName,
                        OsUpdateInstallFailedSpec.Seed::getOsUpdateId, OsUpdateInstallFailedSpec.Seed::getOsUpdateName,
                        OsUpdateInstallFailedSpec.Seed::getErrorCode, OsUpdateInstallFailedSpec.Seed::getFailedAt,
                        OsUpdateInstallFailedSpec.Seed::getRequestedBy)
                .containsExactly(MACHINE_ID, DEVICE_NAME, OS_UPDATE_ID, "KB5034441", ERROR_CODE, RESULT_RECEIVED_AT,
                        TECHNICIAN_ID);
    }

    @Test
    void applyInstallResult_secondFailureOfAnAutoUpdateOnAnUnknownDeviceAndUpdate_notifiedByIdsWithoutATechnician() {
        // setup
        stubStoredUpdate(failedOnceRetried());
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sentCommandOfMachine(MACHINE_ID)));
        stubOsUpdates(List.of());
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(notificationEmitter).notify(notificationRequestCaptor.capture());
        assertThat(notificationRequestCaptor.getValue().getSeed())
                .asInstanceOf(InstanceOfAssertFactories.type(OsUpdateInstallFailedSpec.Seed.class))
                .extracting(OsUpdateInstallFailedSpec.Seed::getDeviceName, OsUpdateInstallFailedSpec.Seed::getOsUpdateId,
                        OsUpdateInstallFailedSpec.Seed::getOsUpdateName, OsUpdateInstallFailedSpec.Seed::getRequestedBy)
                .containsExactly(MACHINE_ID, null, IDENTIFIER, null);
    }

    @Test
    void applyInstallResult_secondFailureOfAnUpdateWithoutAKbArticle_namedByItsTitle() {
        // setup
        stubStoredUpdate(failedOnceRetried());
        OsUpdate osUpdate = OsUpdate.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName("Microsoft Defender Antivirus platform update")
                .build();
        stubOsUpdates(List.of(osUpdate));
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(notificationEmitter).notify(notificationRequestCaptor.capture());
        assertThat(notificationRequestCaptor.getValue().getSeed())
                .asInstanceOf(InstanceOfAssertFactories.type(OsUpdateInstallFailedSpec.Seed.class))
                .extracting(OsUpdateInstallFailedSpec.Seed::getOsUpdateName)
                .isEqualTo("Microsoft Defender Antivirus platform update");
    }

    @ParameterizedTest
    @EnumSource(value = OsUpdateInstallResultMessage.Outcome.class, names = {"INSTALLED", "RESTART_PENDING"})
    void applyInstallResult_notFailed_nobodyNotified(OsUpdateInstallResultMessage.Outcome outcome) {
        // setup
        stubStoredUpdate(installingRow(null, null));
        OsUpdateInstallResultMessage answered = installResult(outcome, null);

        // execution
        service.applyInstallResult(MACHINE_ID, answered, RESULT_RECEIVED_AT);

        // verifications
        verifyNoInteractions(notificationEmitter);
    }

    @Test
    void applyInstallResult_updateWithoutARow_nothingSavedAndTheResultStillAudited() {
        // setup
        stubStoredUpdate(null);
        sentCommand.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        stubCommand(sentCommand);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        verify(agentAudit).recordOsUpdateInstalled(sentCommand, IDENTIFIER);
    }

    @ParameterizedTest
    @EnumSource(value = OsUpdateOnDeviceStatus.class, names = {"NOT_INSTALLED", "FAILED"})
    void applyInstallResult_rowTheCronHasNotMarkedInstallingYet_resultSavedAllTheSame(
            OsUpdateOnDeviceStatus statusBeforeTheCron) {
        // setup
        OsUpdateOnDevice stored = waitingRow(IDENTIFIER, statusBeforeTheCron);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);
        OsUpdateOnDevice expected = row("id-" + IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null,
                RESULT_RECEIVED_AT, null, null);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(expected);
    }

    @Test
    void applyInstallResult_writeLostToAReportOfTheDevice_thrownToTheCaller() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);
        OptimisticLockingFailureException lostWrite = new OptimisticLockingFailureException("row changed");
        when(osUpdateOnDeviceRepository.save(stored)).thenThrow(lostWrite);

        // execution + verifications
        assertThatThrownBy(() -> service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT))
                .isSameAs(lostWrite);
    }

    @Test
    void closeSentInstallCommands_commandWithAStartBefore_updatesInstallingKeepIt() {
        // setup
        Instant startBefore = Instant.parse("2026-11-20T09:00:00Z");
        sentCommand.setStartBefore(startBefore);
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        MachineDelivery done = delivery(MACHINE_ID, DeliveryStatus.DONE, null);
        stubSentCommands(sentCommand);
        stubDeliveries(REQUEST_ID, MACHINE_IDS, done);
        stubInstallable(MACHINE_ID, List.of(notInstalled));

        // execution
        service.closeSentInstallCommands();

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getInstallStartBefore)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.INSTALLING, startBefore));
    }

    @Test
    void closeUnansweredInstalls_startBeforeLessThanTheAnswerTimeoutAgo_stillWaitedAndNotSaved() {
        // setup
        OsUpdateOnDevice startedLate = installingRow(null, null);
        Instant startBeforeAMinuteAgo = Instant.now().minus(1, ChronoUnit.MINUTES);
        startedLate.setInstallStartBefore(startBeforeAMinuteAgo);
        stubUnansweredInstalls(startedLate);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        assertThat(startedLate.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLING);
        assertThat(closedCount).isZero();
    }

    @Test
    void closeUnansweredInstalls_startBeforeAndTheAnswerTimeoutPassed_backToItsStatusBeforeTheCommand() {
        // setup
        OsUpdateOnDevice unanswered = installingRow(null, null);
        Instant longAgo = Instant.now().minus(INSTALL_ANSWER_TIMEOUT).minus(1, ChronoUnit.MINUTES);
        unanswered.setInstallStartBefore(longAgo);
        stubUnansweredInstalls(unanswered);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).save(unanswered);
        assertThat(unanswered)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getInstallStartBefore)
                .containsExactly(OsUpdateOnDeviceStatus.NOT_INSTALLED, null);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void applyInstallResult_notStarted_commandClosedAndItsUpdateBackToItsStatusBeforeTheCommand() {
        // setup
        OsUpdateInstallRequestDevice accepted = sentCommandOfMachine(MACHINE_ID);
        accepted.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(accepted));
        OsUpdateOnDevice installing = installingRow(EARLIER_INSTALL, ERROR_CODE);
        installing.setInstallStartBefore(INSTALLING_SINCE);
        stubStoredUpdate(installing);
        OsUpdateInstallResultMessage notStarted =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, "WINDOW_PASSED");

        // execution
        service.applyInstallResult(MACHINE_ID, notStarted, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(accepted);
        assertThat(accepted.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        verify(osUpdateOnDeviceRepository).save(installing);
        assertThat(installing)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getInstallRequestId,
                        OsUpdateOnDevice::getInstallingSince, OsUpdateOnDevice::getInstallStartBefore,
                        OsUpdateOnDevice::getLastInstallFailedAt)
                .containsExactly(OsUpdateOnDeviceStatus.FAILED, null, null, null, EARLIER_INSTALL);
        verify(agentAudit).recordOsUpdateNotStarted(accepted, IDENTIFIER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOT_OFFERED", "HIDDEN", "EXCLUDED_DRIVER", "EXCLUDED_LICENSE_NOT_ACCEPTED"})
    void applyInstallResult_failedBecauseTheAgentRefusedTheUpdate_handledAsNotStartedWithoutAFailure(
            String refusal) {
        // setup
        OsUpdateInstallRequestDevice accepted = sentCommandOfMachine(MACHINE_ID);
        accepted.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(accepted));
        OsUpdateOnDevice installing = installingRow(null, null);
        stubStoredUpdate(installing);
        OsUpdateInstallResultMessage refused =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, refusal);

        // execution
        service.applyInstallResult(MACHINE_ID, refused, RESULT_RECEIVED_AT);

        // verifications
        assertThat(accepted.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        verify(osUpdateOnDeviceRepository).save(installing);
        assertThat(installing)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getInstallRequestId,
                        OsUpdateOnDevice::getLastInstallFailedAt, OsUpdateOnDevice::getLastInstallErrorCode)
                .containsExactly(OsUpdateOnDeviceStatus.NOT_INSTALLED, null, null, null);
        verifyNoInteractions(osUpdateInstallOutcomeService, notificationEmitter);
    }

    @Test
    void applyInstallResult_notStartedBeforeTheCronMarkedTheUpdate_commandClosedSoItIsNeverMarked() {
        // setup
        OsUpdateInstallRequestDevice sent = sentCommandOfMachine(MACHINE_ID);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sent));
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        stubStoredUpdate(notInstalled);
        OsUpdateInstallResultMessage notStarted =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, "WINDOW_PASSED");

        // execution
        service.applyInstallResult(MACHINE_ID, notStarted, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(sent);
        assertThat(sent.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
    }

    @Test
    void applyInstallResult_clockWrong_commandClosedAndItsInstallingUpdateFailedWithWindowsOwnFailureKept() {
        // setup
        OsUpdateInstallRequestDevice accepted = sentCommandOfMachine(MACHINE_ID);
        accepted.setStatus(OsUpdateInstallRequestDeviceStatus.ACCEPTED);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(accepted));
        OsUpdateOnDevice installing = installingRow(EARLIER_INSTALL, ERROR_CODE);
        installing.setInstallStartBefore(INSTALLING_SINCE);
        stubStoredUpdate(installing);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallRequestDeviceRepository).save(accepted);
        assertThat(accepted.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        verify(osUpdateOnDeviceRepository).save(installing);
        assertThat(installing)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallErrorCode,
                        OsUpdateOnDevice::getLastInstallFailedAt, OsUpdateOnDevice::getInstallRequestId,
                        OsUpdateOnDevice::getInstallingSince, OsUpdateOnDevice::getInstallStartBefore)
                .containsExactly(OsUpdateOnDeviceStatus.FAILED, CLOCK_WRONG, EARLIER_INSTALL, null, null, null);
        verifyNoInteractions(notificationEmitter);
    }

    @Test
    void applyInstallResult_clockWrongBeforeTheCronMarkedTheUpdate_updateFailedWithoutAFailedInstall() {
        // setup
        OsUpdateInstallRequestDevice sent = sentCommandOfMachine(MACHINE_ID);
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(sent));
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        stubStoredUpdate(notInstalled);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        assertThat(sent.getStatus()).isEqualTo(OsUpdateInstallRequestDeviceStatus.NOT_STARTED);
        verify(osUpdateOnDeviceRepository).save(notInstalled);
        assertThat(notInstalled)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallErrorCode,
                        OsUpdateOnDevice::getLastInstallFailedAt)
                .containsExactly(OsUpdateOnDeviceStatus.FAILED, CLOCK_WRONG, null);
    }

    @Test
    void applyInstallResult_clockWrongOfAnOlderCommand_updateInstallingByANewerOneUntouched() {
        // setup
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.empty());
        OsUpdateOnDevice installingByNewer = installingRow(null, null);
        installingByNewer.setInstallRequestId(OTHER_REQUEST_ID);
        stubStoredUpdate(installingByNewer);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        assertThat(installingByNewer.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLING);
    }

    @Test
    void applyInstallResult_clockWrongOfAnInstalledUpdate_updateUntouched() {
        // setup
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.empty());
        OsUpdateOnDevice installed = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED);
        stubStoredUpdate(installed);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        assertThat(installed.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLED);
    }

    @Test
    void closeUnansweredInstalls_retryOfAnUpdateFailedForTheClock_backToFailedForTheClock() {
        // setup
        OsUpdateOnDevice retried = installingRow(null, CLOCK_WRONG);
        stubUnansweredInstalls(retried);

        // execution
        int closedCount = service.closeUnansweredInstalls();

        // verifications
        verify(osUpdateOnDeviceRepository).save(retried);
        assertThat(retried)
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallErrorCode,
                        OsUpdateOnDevice::getInstallRequestId)
                .containsExactly(OsUpdateOnDeviceStatus.FAILED, CLOCK_WRONG, null);
        assertThat(closedCount).isEqualTo(1);
    }

    @Test
    void replaceOsUpdateOnDevices_failedForTheClockAndTheReportShowsNothingNew_staysFailedAndIsNotWritten() {
        // setup
        OsUpdateOnDevice failedForTheClock = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                null, CLOCK_WRONG);
        failedForTheClock.setVersion(VERSION);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failedForTheClock);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void replaceOsUpdateOnDevices_failedForTheClockAndWindowsFailedItSince_savedWithWindowsFailure() {
        // setup
        OsUpdateOnDevice failedForTheClock = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                EARLIER_INSTALL, CLOCK_WRONG);
        failedForTheClock.setVersion(VERSION);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failedForTheClock);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry laterFailure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(laterFailure);
        stubRetained(history, history);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallFailedAt,
                        OsUpdateOnDevice::getLastInstallErrorCode)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.FAILED, LATER_INSTALL, ERROR_CODE));
    }

    @Test
    void replaceOsUpdateOnDevices_failedForTheClockAndInstalledSince_savedInstalledWithoutTheCode() {
        // setup
        OsUpdateOnDevice failedForTheClock = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                null, CLOCK_WRONG);
        failedForTheClock.setVersion(VERSION);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failedForTheClock);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry installed = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(installed);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallErrorCode)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.INSTALLED, null));
    }

    @Test
    void replaceOsUpdateOnDevices_retryOfAnUpdateFailedForTheClockStillWaiting_keepsInstallingAndTheCode() {
        // setup
        OsUpdateOnDevice retried = installingRow(null, CLOCK_WRONG);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(retried);
        stubStored(storedOsUpdateOnDevices);
        stubRetained(NO_HISTORY, NO_HISTORY);
        DeviceOsPendingUpdate pendingUpdate = pending(null);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "2026-11-19T02:10:00Z")
    void replaceOsUpdateOnDevices_failedByAResultAndWindowsShowsNoLaterFailure_staysFailedAndIsNotWritten(
            Instant windowsLastInstallFailedAt) {
        // setup
        OsUpdateOnDevice failedByTheResult = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                RESULT_RECEIVED_AT, ERROR_CODE);
        failedByTheResult.setVersion(VERSION);
        stubStored(List.of(failedByTheResult));
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(windowsLastInstallFailedAt));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_failedByAResultAndWindowsFailedItLater_savedWithWindowsFailureAndNothingHandedOver() {
        // setup
        OsUpdateOnDevice failedByTheResult = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                RESULT_RECEIVED_AT, "NOT_DOWNLOADED");
        stubStored(List.of(failedByTheResult));
        Instant windowsFailedAt = RESULT_RECEIVED_AT.plusSeconds(600);
        DeviceOsUpdateHistoryEntry laterFailure = install(windowsFailedAt, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(laterFailure);
        stubRetained(history, history);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(windowsFailedAt));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallFailedAt,
                        OsUpdateOnDevice::getLastInstallErrorCode)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.FAILED, windowsFailedAt, ERROR_CODE));
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_failedByAnInstallResultAndInstalledSince_recoveredHandedOver() {
        // setup
        OsUpdateOnDevice failedByTheResult = row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null,
                RESULT_RECEIVED_AT, ERROR_CODE);
        stubStored(List.of(failedByTheResult));
        DeviceOsUpdateHistoryEntry installed =
                install(RESULT_RECEIVED_AT.plusSeconds(600), OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(installed);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateInstallOutcomeService).handle(osUpdateOnDeviceCaptor.capture(),
                eq(OsUpdateInstallOutcome.Outcome.RECOVERED), eq(REPORT_RECEIVED_AT));
        assertThat(osUpdateOnDeviceCaptor.getValue().getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLED);
    }

    @Test
    void replaceOsUpdateOnDevices_retryOfAnUpdateFailedByAnInstallResultStillWaiting_keepsInstallingAndItsFailure() {
        // setup
        OsUpdateOnDevice retried = installingRow(RESULT_RECEIVED_AT, ERROR_CODE);
        stubStored(List.of(retried));
        stubRetained(NO_HISTORY, NO_HISTORY);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(null));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, NO_HISTORY, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
    }

    @Test
    void applyInstallResult_notStartedOfAnOlderCommand_updateInstallingByANewerOneUntouched() {
        // setup
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.empty());
        OsUpdateOnDevice installingByNewer = installingRow(null, null);
        installingByNewer.setInstallRequestId(OTHER_REQUEST_ID);
        stubStoredUpdate(installingByNewer);
        OsUpdateInstallResultMessage notStarted =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, "WINDOW_PASSED");

        // execution
        service.applyInstallResult(MACHINE_ID, notStarted, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        assertThat(installingByNewer.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLING);
    }

    @Test
    void applyInstallResult_answerOfAnOlderCommand_updateInstallingByANewerOneUntouched() {
        // setup
        OsUpdateOnDevice installingByNewer = installingRow(null, null);
        installingByNewer.setInstallRequestId(OTHER_REQUEST_ID);
        stubStoredUpdate(installingByNewer);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository, never()).save(any(OsUpdateOnDevice.class));
        assertThat(installingByNewer.getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLING);
    }

    @Test
    void applyInstallResult_firstFailure_countedAndNothingHandedOverOrNotified() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(stored);
        assertThat(stored.getFailedInstallCount()).isEqualTo(1);
        verifyNoInteractions(osUpdateInstallOutcomeService, notificationEmitter);
    }

    @Test
    void applyInstallResult_secondFailure_failedHandedOverOnceAfterTheSave() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        InOrder inOrder = inOrder(osUpdateOnDeviceRepository, osUpdateInstallOutcomeService);
        inOrder.verify(osUpdateOnDeviceRepository).save(stored);
        inOrder.verify(osUpdateInstallOutcomeService)
                .handle(stored, OsUpdateInstallOutcome.Outcome.FAILED, RESULT_RECEIVED_AT);
        inOrder.verify(osUpdateInstallOutcomeService).opensIncident(stored);
        verifyNoMoreInteractions(osUpdateInstallOutcomeService);
        assertThat(stored.getFailedInstallCount()).isEqualTo(2);
    }

    @Test
    void applyInstallResult_secondFailureOnADeviceWhosePolicyOpensIncidents_failedHandedOverAndNobodyNotified() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stubStoredUpdate(stored);
        when(osUpdateInstallOutcomeService.opensIncident(stored)).thenReturn(true);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallOutcomeService).handle(stored, OsUpdateInstallOutcome.Outcome.FAILED, RESULT_RECEIVED_AT);
        verifyNoInteractions(notificationEmitter);
    }

    @Test
    void applyInstallResult_thirdFailure_nothingHandedOverOrNotifiedAgain() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stored.setFailedInstallCount(2);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        assertThat(stored.getFailedInstallCount()).isEqualTo(3);
        verifyNoInteractions(osUpdateInstallOutcomeService, notificationEmitter);
    }

    @Test
    void applyInstallResult_secondFailureAnsweredBeforeTheCronMarkedTheRetry_failedHandedOver() {
        // setup
        OsUpdateOnDevice stored =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        stored.setFailedInstallCount(1);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallOutcomeService).handle(stored, OsUpdateInstallOutcome.Outcome.FAILED, RESULT_RECEIVED_AT);
    }

    @Test
    void applyInstallResult_installedAfterFailures_countBackToZero() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        assertThat(stored.getFailedInstallCount()).isZero();
    }

    @Test
    void applyInstallResult_restartPendingAfterAFailure_countKeptForARollbackAtTheRestart() {
        // setup
        OsUpdateOnDevice stored = failedOnceRetried();
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage restartPending =
                installResult(OsUpdateInstallResultMessage.Outcome.RESTART_PENDING, null);

        // execution
        service.applyInstallResult(MACHINE_ID, restartPending, RESULT_RECEIVED_AT);

        // verifications
        assertThat(stored.getFailedInstallCount()).isEqualTo(1);
    }

    @Test
    void applyInstallResult_retryOfAFailedUpdateFailsAgain_nothingHandedOver() {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage failed =
                installResult(OsUpdateInstallResultMessage.Outcome.FAILED, ERROR_CODE);

        // execution
        service.applyInstallResult(MACHINE_ID, failed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(stored);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @ParameterizedTest
    @EnumSource(value = OsUpdateInstallResultMessage.Outcome.class, names = {"INSTALLED", "RESTART_PENDING"})
    void applyInstallResult_retryOfAFailedUpdateInstalls_recoveredHandedOver(
            OsUpdateInstallResultMessage.Outcome outcome) {
        // setup
        OsUpdateOnDevice stored = installingRow(EARLIER_INSTALL, ERROR_CODE);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed = installResult(outcome, null);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateInstallOutcomeService)
                .handle(stored, OsUpdateInstallOutcome.Outcome.RECOVERED, RESULT_RECEIVED_AT);
        verifyNoMoreInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void applyInstallResult_installedAndNotFailedBefore_nothingHandedOver() {
        // setup
        OsUpdateOnDevice stored = installingRow(null, null);
        stubStoredUpdate(stored);
        OsUpdateInstallResultMessage installed =
                installResult(OsUpdateInstallResultMessage.Outcome.INSTALLED, null);

        // execution
        service.applyInstallResult(MACHINE_ID, installed, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(stored);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void applyInstallResult_clockWrongAndNotFailedBefore_failedHandedOverOnceAfterTheSave() {
        // setup
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.empty());
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        stubStoredUpdate(notInstalled);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        InOrder inOrder = inOrder(osUpdateOnDeviceRepository, osUpdateInstallOutcomeService);
        inOrder.verify(osUpdateOnDeviceRepository).save(notInstalled);
        inOrder.verify(osUpdateInstallOutcomeService)
                .handle(notInstalled, OsUpdateInstallOutcome.Outcome.FAILED, RESULT_RECEIVED_AT);
        verifyNoMoreInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void applyInstallResult_clockWrongOfAFailedUpdate_nothingHandedOver() {
        // setup
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.empty());
        OsUpdateOnDevice failed = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED);
        failed.setLastInstallFailedAt(EARLIER_INSTALL);
        stubStoredUpdate(failed);
        OsUpdateInstallResultMessage clockWrong =
                installResult(OsUpdateInstallResultMessage.Outcome.NOT_STARTED, CLOCK_WRONG);

        // execution
        service.applyInstallResult(MACHINE_ID, clockWrong, RESULT_RECEIVED_AT);

        // verifications
        verify(osUpdateOnDeviceRepository).save(failed);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_reportShowsASecondFailureOfAnUpdateNotFailedNow_failedHandedOverOnceAfterTheSave() {
        // setup
        OsUpdateOnDevice notInstalled = waitingRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED);
        notInstalled.setFailedInstallCount(1);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(notInstalled);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry failure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(failure);
        stubRetained(history, history);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        InOrder inOrder = inOrder(osUpdateOnDeviceRepository, osUpdateInstallOutcomeService);
        inOrder.verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        inOrder.verify(osUpdateInstallOutcomeService).handle(osUpdateOnDeviceCaptor.capture(),
                eq(OsUpdateInstallOutcome.Outcome.FAILED), eq(REPORT_RECEIVED_AT));
        assertThat(osUpdateOnDeviceCaptor.getValue())
                .isSameAs(osUpdateOnDevicesCaptor.getValue().getFirst())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getLastInstallErrorCode,
                        OsUpdateOnDevice::getFailedInstallCount)
                .containsExactly(OsUpdateOnDeviceStatus.FAILED, ERROR_CODE, 2);
    }

    @Test
    void replaceOsUpdateOnDevices_installingUpdateReportedWithALaterFailure_leftToTheAnswerToCount() {
        // setup
        OsUpdateOnDevice installing = installingRow(EARLIER_INSTALL, ERROR_CODE);
        installing.setFailedInstallCount(1);
        stubStored(List.of(installing));
        DeviceOsUpdateHistoryEntry failure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(failure);
        stubRetained(history, history);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pending(LATER_INSTALL));

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getFailedInstallCount)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.FAILED, 1));
        verifyNoInteractions(osUpdateInstallOutcomeService, notificationEmitter);
    }

    @Test
    void replaceOsUpdateOnDevices_failedUpdateInstalledSince_countBackToZero() {
        // setup
        OsUpdateOnDevice failed =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        failed.setFailedInstallCount(2);
        stubStored(List.of(failed));
        DeviceOsUpdateHistoryEntry installed = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(installed);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue())
                .extracting(OsUpdateOnDevice::getStatus, OsUpdateOnDevice::getFailedInstallCount)
                .containsExactly(tuple(OsUpdateOnDeviceStatus.INSTALLED, 0));
    }

    @Test
    void replaceOsUpdateOnDevices_failedUpdateReportedWithALaterFailure_rowSavedAndNothingHandedOver() {
        // setup
        OsUpdateOnDevice failed =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failed);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry laterFailure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, "0x8024200d");
        List<DeviceOsUpdateHistoryEntry> history = List.of(laterFailure);
        stubRetained(history, history);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(osUpdateOnDevicesCaptor.capture());
        assertThat(osUpdateOnDevicesCaptor.getValue()).hasSize(1);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_sameFailureReportedAgain_nothingHandedOver() {
        // setup
        OsUpdateOnDevice failed =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, LATER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failed);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry failure = install(LATER_INSTALL, OsUpdateInstallResult.FAILED, ERROR_CODE);
        List<DeviceOsUpdateHistoryEntry> history = List.of(failure);
        stubRetained(history, history);
        DeviceOsPendingUpdate pendingUpdate = pending(LATER_INSTALL);
        List<DeviceOsPendingUpdate> pendingUpdates = List.of(pendingUpdate);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, pendingUpdates, history, NO_RATINGS);

        // verifications
        verify(osUpdateOnDeviceRepository).saveAll(NOTHING_SAVED);
        verifyNoInteractions(osUpdateInstallOutcomeService);
    }

    @Test
    void replaceOsUpdateOnDevices_failedUpdateInstalledSince_recoveredHandedOver() {
        // setup
        OsUpdateOnDevice failed =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failed);
        stubStored(storedOsUpdateOnDevices);
        DeviceOsUpdateHistoryEntry installed = install(LATER_INSTALL, OsUpdateInstallResult.SUCCEEDED, null);
        List<DeviceOsUpdateHistoryEntry> history = List.of(installed);
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateInstallOutcomeService).handle(osUpdateOnDeviceCaptor.capture(),
                eq(OsUpdateInstallOutcome.Outcome.RECOVERED), eq(REPORT_RECEIVED_AT));
        verifyNoMoreInteractions(osUpdateInstallOutcomeService);
        assertThat(osUpdateOnDeviceCaptor.getValue().getStatus()).isEqualTo(OsUpdateOnDeviceStatus.INSTALLED);
    }

    @Test
    void replaceOsUpdateOnDevices_failedUpdateNoLongerListed_recoveredHandedOver() {
        // setup
        OsUpdateOnDevice failed =
                row("id-1", OsUpdateOnDeviceStatus.FAILED, DISCOVERED_AT, null, EARLIER_INSTALL, ERROR_CODE);
        List<OsUpdateOnDevice> storedOsUpdateOnDevices = List.of(failed);
        stubStored(storedOsUpdateOnDevices);
        List<DeviceOsUpdateHistoryEntry> history = List.of();
        stubRetained(history, history);

        // execution
        service.replaceOsUpdateOnDevices(machine, manageableState, NOTHING_PENDING, history, NO_RATINGS);

        // verifications
        verify(osUpdateInstallOutcomeService)
                .handle(failed, OsUpdateInstallOutcome.Outcome.RECOVERED, REPORT_RECEIVED_AT);
        verifyNoMoreInteractions(osUpdateInstallOutcomeService);
    }

    // stored null = the update has no row.
    private void stubStoredUpdate(OsUpdateOnDevice stored) {
        Optional<OsUpdateOnDevice> storedOsUpdateOnDevice = Optional.ofNullable(stored);
        when(osUpdateOnDeviceRepository.findByMachineIdAndIdentifier(MACHINE_ID, IDENTIFIER))
                .thenReturn(storedOsUpdateOnDevice);
    }

    private void stubCommand(OsUpdateInstallRequestDevice command) {
        when(osUpdateInstallRequestDeviceRepository.findByRequestIdAndMachineId(REQUEST_ID, MACHINE_ID))
                .thenReturn(Optional.of(command));
    }

    private void stubOsUpdates(List<OsUpdate> osUpdates) {
        when(osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(TENANT_ID, OsPlatform.WINDOWS,
                Set.of(IDENTIFIER))).thenReturn(osUpdates);
    }

    private static OsUpdateInstallResultMessage installResult(OsUpdateInstallResultMessage.Outcome outcome,
                                                              String errorCode) {
        OsUpdateInstallResultMessage osUpdateInstallResultMessage = new OsUpdateInstallResultMessage();
        osUpdateInstallResultMessage.setRequestId(REQUEST_ID);
        osUpdateInstallResultMessage.setIdentifier(IDENTIFIER);
        osUpdateInstallResultMessage.setOutcome(outcome);
        osUpdateInstallResultMessage.setErrorCode(errorCode);
        return osUpdateInstallResultMessage;
    }

    private void stubSentCommands(OsUpdateInstallRequestDevice... sentCommands) {
        List<OsUpdateInstallRequestDevice> sentCommandsOfTenant = List.of(sentCommands);
        when(osUpdateInstallRequestDeviceRepository.findByStatusOrderByIdAsc(
                OsUpdateInstallRequestDeviceStatus.SENT, Limit.of(PAGE_SIZE))).thenReturn(sentCommandsOfTenant);
    }

    private void stubUnansweredInstalls(OsUpdateOnDevice... unanswered) {
        List<OsUpdateOnDevice> unansweredOsUpdateOnDevices = List.of(unanswered);
        when(osUpdateOnDeviceRepository.findByStatusAndInstallingSinceBeforeOrderByIdAsc(
                eq(OsUpdateOnDeviceStatus.INSTALLING), any(Instant.class), eq(Limit.of(PAGE_SIZE))))
                .thenReturn(unansweredOsUpdateOnDevices);
    }

    private void stubDeliveries(String requestId, List<String> machineIds, MachineDelivery... deliveries) {
        List<MachineDelivery> deliveriesOfRequest = List.of(deliveries);
        when(deliveryTracker.findAll(DeliveryType.OS_UPDATE_INSTALL, requestId, machineIds))
                .thenReturn(deliveriesOfRequest);
    }

    private void stubReconnectWindow() {
        Policy osUpdateInstallPolicy = new Policy();
        osUpdateInstallPolicy.setReconnectWindowSeconds(RECONNECT_WINDOW_SECONDS);
        when(deliveryProperties.resolve(DeliveryType.OS_UPDATE_INSTALL)).thenReturn(osUpdateInstallPolicy);
    }

    private void stubInstallable(String machineId, List<OsUpdateOnDevice> installable) {
        when(osUpdateOnDeviceRepository.findByMachineIdAndStatusIn(machineId, INSTALLABLE_STATUSES))
                .thenReturn(installable);
    }

    private void stubStored(List<OsUpdateOnDevice> stored) {
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineId(TENANT_ID, MACHINE_ID)).thenReturn(stored);
    }

    private void stubRetained(List<DeviceOsUpdateHistoryEntry> reported, List<DeviceOsUpdateHistoryEntry> retained) {
        when(deviceOsUpdateHistoryService.findWithinRetention(reported)).thenReturn(retained);
    }

    private static DeviceOsState stateOf(OsUpdateManageabilityState manageabilityState) {
        return stateOf(manageabilityState, null);
    }

    private static DeviceOsState stateOf(OsUpdateManageabilityState manageabilityState, List<String> reasons) {
        OsUpdateManageability manageability = OsUpdateManageability.builder()
                .state(manageabilityState).reasons(reasons).build();
        return DeviceOsState.builder()
                .platform(OsPlatform.WINDOWS)
                .manageability(manageability)
                .pendingUpdatesConfidence(OsUpdateListConfidence.CONFIRMED)
                .receivedAt(REPORT_RECEIVED_AT)
                .build();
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
                .statusAt(status == OsUpdateOnDeviceStatus.FAILED ? lastInstallFailedAt : installedAt)
                .build();
    }

    private static OsUpdateStability stability(Instant installedAt, Double score) {
        return OsUpdateStability.builder()
                .tenantId(TENANT_ID)
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .installedAt(installedAt)
                .score(score)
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

    // A retry of an update whose install failed once.
    private static OsUpdateOnDevice failedOnceRetried() {
        OsUpdateOnDevice installing = installingRow(EARLIER_INSTALL, "0x8024200d");
        installing.setFailedInstallCount(1);
        return installing;
    }

    private static OsUpdateOnDevice installingRowWithId(String id) {
        OsUpdateOnDevice installing = installingRow(null, null);
        installing.setId(id);
        return installing;
    }

    // Sent an hour ago: with no delivery row it is still on its way, the reconnect window being a day.
    private static OsUpdateInstallRequestDevice sentCommandOfMachine(String machineId) {
        Instant sentAnHourAgo = Instant.now().minus(1, ChronoUnit.HOURS);
        return OsUpdateInstallRequestDevice.builder()
                .id("command-of-" + machineId)
                .tenantId(TENANT_ID)
                .requestId(REQUEST_ID)
                .machineId(machineId)
                .identifiers(List.of(IDENTIFIER))
                .status(OsUpdateInstallRequestDeviceStatus.SENT)
                .createdAt(sentAnHourAgo)
                .build();
    }

    private static MachineDelivery delivery(String machineId, DeliveryStatus status, DeliveryFailure failure) {
        return MachineDelivery.builder()
                .type(DeliveryType.OS_UPDATE_INSTALL)
                .targetId(REQUEST_ID)
                .machineId(machineId)
                .tenantId(TENANT_ID)
                .status(status)
                .failure(failure)
                .finishedAt(DELIVERY_FINISHED_AT)
                .build();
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

    private double installResults(String outcome, String reason) {
        return meterRegistry.get("openframe.rmm.os_update.install.result")
                .tags("outcome", outcome, "reason", reason)
                .counter()
                .count();
    }
}
