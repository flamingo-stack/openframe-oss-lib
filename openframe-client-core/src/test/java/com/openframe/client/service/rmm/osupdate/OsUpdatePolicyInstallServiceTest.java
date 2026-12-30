package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatch;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatchService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateIdentifiersOfMachine;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.service.TenantIdProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdatePolicyInstallServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String POLICY_ID = "policy-1";
    private static final String OTHER_POLICY_ID = "policy-2";
    private static final String MACHINE_ID = "machine-1";
    private static final String OTHER_MACHINE_ID = "machine-2";
    private static final String IDENTIFIER = "update-a:1";
    private static final String KYIV = "Europe/Kyiv";
    private static final int DAYS_AFTER_RELEASE = 7;
    // Monday 2026-12-07 23:00 in Kyiv.
    private static final Instant NOW = Instant.parse("2026-12-07T21:00:00Z");
    private static final Instant WINDOW_END = Instant.parse("2026-12-08T02:00:00Z");
    private static final Limit PAGE_LIMIT = Limit.of(OsUpdatePolicyInstallService.PAGE_SIZE);

    @Mock private OsUpdatePolicyRepository osUpdatePolicyRepository;
    @Mock private DeviceOsStateRepository deviceOsStateRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private OsUpdateInstallWindowService osUpdateInstallWindowService;
    @Mock private OsUpdateInstallDispatchService osUpdateInstallDispatchService;
    @Mock private TenantIdProvider tenantIdProvider;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final OsUpdateInstallMetrics osUpdateInstallMetrics = new OsUpdateInstallMetrics(meterRegistry);
    private OsUpdatePolicyInstallService service;
    private OsUpdateInstallWindow nightWindow;
    private OsUpdatePolicy nightPolicy;

    @BeforeEach
    void setUp() {
        service = new OsUpdatePolicyInstallService(osUpdatePolicyRepository, deviceOsStateRepository,
                machineRepository, osUpdateOnDeviceRepository, osUpdateInstallWindowService,
                osUpdateInstallDispatchService, tenantIdProvider, osUpdateInstallMetrics);
        nightWindow = OsUpdateInstallWindow.builder()
                .daysOfWeek(List.of(DayOfWeek.MONDAY))
                .fromTime("22:00")
                .toTime("04:00")
                .build();
        nightPolicy = policy(POLICY_ID, true, nightWindow);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        lenient().when(osUpdateInstallDispatchService.toIdentifiersOfMachines(anyList()))
                .thenAnswer(invocation -> toIdentifiersOfMachines(invocation.getArgument(0)));
    }

    @Test
    void sendDueInstalls_deviceInItsOpenWindow_sentWithTheWindowEndAsStartBeforeAndTheReleaseDay() {
        // setup
        stubPolicies(nightPolicy);
        stubDevicesOfPolicy(POLICY_ID, MACHINE_ID);
        stubMachineInKyiv(MACHINE_ID);
        when(osUpdateInstallWindowService.findOpenWindowEnd(nightWindow, KYIV, NOW)).thenReturn(Optional.of(WINDOW_END));
        List<OsUpdateIdentifiersOfMachine> waiting = stubNotInstalled(List.of(MACHINE_ID));
        Instant releasedBefore = NOW.minus(Duration.ofDays(DAYS_AFTER_RELEASE));
        when(osUpdateInstallDispatchService.findSendableOfPolicy(waiting, releasedBefore)).thenReturn(waiting);
        Map<String, Instant> startBeforeByMachineId = Map.of(MACHINE_ID, WINDOW_END);
        when(osUpdateInstallDispatchService.dispatchOfPolicy(waiting, nightPolicy, startBeforeByMachineId))
                .thenReturn(dispatched(1));

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isEqualTo(1);
    }

    @Test
    void sendDueInstalls_updateInstalledBeforeAndOfferedAgain_countedAsAReinstall() {
        // setup
        OsUpdatePolicy anyTimePolicy = policy(POLICY_ID, true, null);
        stubPolicies(anyTimePolicy);
        stubDevicesOfPolicy(POLICY_ID, MACHINE_ID, OTHER_MACHINE_ID);
        List<String> machineIds = List.of(MACHINE_ID, OTHER_MACHINE_ID);
        OsUpdateOnDevice installedBefore = notInstalled(MACHINE_ID, IDENTIFIER, NOW.minus(Duration.ofHours(1)));
        OsUpdateOnDevice neverInstalled = notInstalled(OTHER_MACHINE_ID, IDENTIFIER, null);
        OsUpdateOnDevice notSendable = notInstalled(OTHER_MACHINE_ID, "update-b:1", NOW.minus(Duration.ofHours(1)));
        when(osUpdateOnDeviceRepository.findByMachineIdInAndStatus(machineIds, OsUpdateOnDeviceStatus.NOT_INSTALLED))
                .thenReturn(List.of(installedBefore, neverInstalled, notSendable));
        List<OsUpdateIdentifiersOfMachine> sendable = toIdentifiersOfMachines(List.of(installedBefore, neverInstalled));
        when(osUpdateInstallDispatchService.findSendableOfPolicy(anyList(), any(Instant.class))).thenReturn(sendable);
        when(osUpdateInstallDispatchService.dispatchOfPolicy(sendable, anyTimePolicy, Map.of())).thenReturn(dispatched(2));

        // execution
        service.sendDueInstalls(NOW);

        // verifications
        assertThat(updatesSent("true")).isEqualTo(1);
        assertThat(updatesSent("false")).isEqualTo(1);
    }

    @Test
    void sendDueInstalls_windowOfTheDeviceClosed_nothingReadOrSent() {
        // setup
        stubPolicies(nightPolicy);
        stubDevicesOfPolicy(POLICY_ID, MACHINE_ID);
        stubMachineInKyiv(MACHINE_ID);
        when(osUpdateInstallWindowService.findOpenWindowEnd(nightWindow, KYIV, NOW)).thenReturn(Optional.empty());

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isZero();
        verifyNoInteractions(osUpdateOnDeviceRepository);
        verify(osUpdateInstallDispatchService, never()).dispatchOfPolicy(any(), any(), any());
    }

    @Test
    void sendDueInstalls_policyWithoutAWindow_everyDeviceSentWithoutStartBeforeAndNoClockRead() {
        // setup
        OsUpdatePolicy anyTimePolicy = policy(POLICY_ID, true, null);
        stubPolicies(anyTimePolicy);
        stubDevicesOfPolicy(POLICY_ID, MACHINE_ID, OTHER_MACHINE_ID);
        List<OsUpdateIdentifiersOfMachine> waiting = stubNotInstalled(List.of(MACHINE_ID, OTHER_MACHINE_ID));
        when(osUpdateInstallDispatchService.findSendableOfPolicy(eq(waiting), any(Instant.class))).thenReturn(waiting);
        Map<String, Instant> noStartBefore = Map.of();
        when(osUpdateInstallDispatchService.dispatchOfPolicy(waiting, anyTimePolicy, noStartBefore))
                .thenReturn(dispatched(2));

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isEqualTo(2);
        verifyNoInteractions(machineRepository, osUpdateInstallWindowService);
    }

    @Test
    void sendDueInstalls_disabledPolicy_itsDevicesNotRead() {
        // setup
        OsUpdatePolicy disabled = policy(POLICY_ID, false, null);
        stubPolicies(disabled);

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isZero();
        verifyNoInteractions(deviceOsStateRepository, osUpdateInstallDispatchService);
    }

    @Test
    void sendDueInstalls_nothingSendable_noCommand() {
        // setup
        OsUpdatePolicy anyTimePolicy = policy(POLICY_ID, true, null);
        stubPolicies(anyTimePolicy);
        stubDevicesOfPolicy(POLICY_ID, MACHINE_ID);
        List<OsUpdateIdentifiersOfMachine> waiting = stubNotInstalled(List.of(MACHINE_ID));
        when(osUpdateInstallDispatchService.findSendableOfPolicy(eq(waiting), any(Instant.class))).thenReturn(List.of());

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isZero();
        verify(osUpdateInstallDispatchService, never()).dispatchOfPolicy(any(), any(), any());
    }

    @Test
    void sendDueInstalls_onePolicyFails_theNextStillSends() {
        // setup
        OsUpdatePolicy broken = policy(POLICY_ID, true, null);
        OsUpdatePolicy working = policy(OTHER_POLICY_ID, true, null);
        stubPolicies(broken, working);
        when(deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc(POLICY_ID, PAGE_LIMIT))
                .thenThrow(new IllegalStateException("mongo away"));
        stubDevicesOfPolicy(OTHER_POLICY_ID, OTHER_MACHINE_ID);
        List<OsUpdateIdentifiersOfMachine> waiting = stubNotInstalled(List.of(OTHER_MACHINE_ID));
        when(osUpdateInstallDispatchService.findSendableOfPolicy(eq(waiting), any(Instant.class))).thenReturn(waiting);
        when(osUpdateInstallDispatchService.dispatchOfPolicy(waiting, working, Map.of())).thenReturn(dispatched(1));

        // execution
        int sentCount = service.sendDueInstalls(NOW);

        // verifications
        assertThat(sentCount).isEqualTo(1);
    }

    @Test
    void sendDueInstalls_fullPageOfDevices_nextPageReadAfterItsLastDevice() {
        // setup
        OsUpdatePolicy anyTimePolicy = policy(POLICY_ID, true, null);
        stubPolicies(anyTimePolicy);
        List<DeviceOsState> fullPage = IntStream.range(0, OsUpdatePolicyInstallService.PAGE_SIZE)
                .mapToObj(index -> deviceOsState("state-" + index, "machine-p" + index))
                .toList();
        String lastId = fullPage.getLast().getId();
        when(deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc(POLICY_ID, PAGE_LIMIT))
                .thenReturn(fullPage);
        when(deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueAndIdGreaterThanOrderByIdAsc(
                POLICY_ID, lastId, PAGE_LIMIT))
                .thenReturn(List.of());
        when(osUpdateOnDeviceRepository.findByMachineIdInAndStatus(anyList(), eq(OsUpdateOnDeviceStatus.NOT_INSTALLED)))
                .thenReturn(List.of());
        when(osUpdateInstallDispatchService.findSendableOfPolicy(anyList(), any(Instant.class))).thenReturn(List.of());

        // execution
        service.sendDueInstalls(NOW);

        // verifications
        verify(deviceOsStateRepository)
                .findByOsUpdatePolicyIdAndOsUpdateInstallTrueAndIdGreaterThanOrderByIdAsc(
                        POLICY_ID, lastId, PAGE_LIMIT);
    }

    private void stubPolicies(OsUpdatePolicy... osUpdatePolicies) {
        when(osUpdatePolicyRepository.findByTenantIdOrderByCreatedAtAsc(TENANT_ID))
                .thenReturn(List.of(osUpdatePolicies));
    }

    private void stubDevicesOfPolicy(String osUpdatePolicyId, String... machineIds) {
        List<DeviceOsState> deviceOsStates = IntStream.range(0, machineIds.length)
                .mapToObj(index -> deviceOsState("state-" + index, machineIds[index]))
                .toList();
        when(deviceOsStateRepository.findByOsUpdatePolicyIdAndOsUpdateInstallTrueOrderByIdAsc(
                osUpdatePolicyId, PAGE_LIMIT))
                .thenReturn(deviceOsStates);
    }

    private void stubMachineInKyiv(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setTimezone(KYIV);
        when(machineRepository.findByMachineIdIn(List.of(machineId))).thenReturn(List.of(machine));
    }

    private List<OsUpdateIdentifiersOfMachine> stubNotInstalled(List<String> machineIds) {
        List<OsUpdateOnDevice> notInstalled = machineIds.stream()
                .map(machineId -> OsUpdateOnDevice.builder()
                        .machineId(machineId)
                        .platform(OsPlatform.WINDOWS)
                        .identifier(IDENTIFIER)
                        .status(OsUpdateOnDeviceStatus.NOT_INSTALLED)
                        .build())
                .toList();
        when(osUpdateOnDeviceRepository.findByMachineIdInAndStatus(machineIds, OsUpdateOnDeviceStatus.NOT_INSTALLED))
                .thenReturn(notInstalled);
        return toIdentifiersOfMachines(notInstalled);
    }

    private static List<OsUpdateIdentifiersOfMachine> toIdentifiersOfMachines(List<OsUpdateOnDevice> rows) {
        return rows.stream()
                .map(row -> OsUpdateIdentifiersOfMachine.builder()
                        .machineId(row.getMachineId())
                        .platform(row.getPlatform())
                        .identifiers(List.of(row.getIdentifier()))
                        .build())
                .toList();
    }

    private static DeviceOsState deviceOsState(String id, String machineId) {
        return DeviceOsState.builder()
                .id(id)
                .machineId(machineId)
                .build();
    }

    private static OsUpdatePolicy policy(String id, boolean enabled, OsUpdateInstallWindow installWindow) {
        return OsUpdatePolicy.builder()
                .id(id)
                .enabled(enabled)
                .installWindow(installWindow)
                .daysAfterRelease(DAYS_AFTER_RELEASE)
                .build();
    }

    private static OsUpdateInstallDispatch dispatched(int deviceCount) {
        return OsUpdateInstallDispatch.builder()
                .requestId("request-1")
                .deviceCount(deviceCount)
                .createdAt(NOW)
                .build();
    }

    private static OsUpdateOnDevice notInstalled(String machineId, String identifier, Instant installedAt) {
        return OsUpdateOnDevice.builder()
                .machineId(machineId)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .status(OsUpdateOnDeviceStatus.NOT_INSTALLED)
                .installedAt(installedAt)
                .build();
    }

    private double updatesSent(String reinstall) {
        return meterRegistry.get("openframe.rmm.os_update.auto_update.updates_sent")
                .tag("reinstall", reinstall)
                .counter()
                .count();
    }
}
