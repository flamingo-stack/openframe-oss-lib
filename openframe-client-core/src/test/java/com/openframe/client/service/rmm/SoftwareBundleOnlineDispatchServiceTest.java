package com.openframe.client.service.rmm;

import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareBundle;
import com.openframe.data.document.rmm.software.SoftwareBundleOnlineDispatch;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.rmm.software.SoftwareScriptCode;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.publisher.SoftwareNatsPublisher;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.repository.rmm.SoftwareBundleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareBundleRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.ChocoPackageManagerHandler;
import com.openframe.data.service.rmm.software.ChocoPackageOwnership;
import com.openframe.data.service.rmm.software.PackageAutoUpdatePolicyService;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.service.rmm.software.WingetPackageManagerHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SoftwareBundleOnlineDispatchServiceTest {

    private static final String TENANT = "t1";
    private static final String BUNDLE_ID = "b1";

    @Mock private SoftwareBundleOnlineDispatchRepository dispatchRepository;
    @Mock private MachineRepository machineRepository;
    @Mock private SoftwareBundleRepository bundleRepository;
    @Mock private SoftwareBundleOnlineDispatcher bundleDispatcher;
    @Mock private ScriptRepository scriptRepository;
    @Mock private ScriptExecutionRepository scriptExecutionRepository;
    @Mock private SoftwareNatsPublisher softwareNatsPublisher;
    @Mock private ScriptDeliveryRetryStore retryStore;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private PackageUpdateEligibilityService packageUpdateEligibility;
    @Mock private PackageUpdateDispatchService packageUpdateDispatchService;
    @Mock private PackageAutoUpdatePolicyService autoUpdatePolicyService;
    @Mock private ChocoPackageOwnership chocoPackageOwnership;

    @Captor private ArgumentCaptor<ScriptMessage> messageCaptor;
    @Captor private ArgumentCaptor<List<SoftwareBundleOnlineDispatch>> savedRowsCaptor;

    private SoftwareBundleOnlineDispatchService service;

    @BeforeEach
    void setUp() {
        service = new SoftwareBundleOnlineDispatchService(dispatchRepository, machineRepository, bundleRepository, bundleDispatcher);
        ReflectionTestUtils.setField(service, "batchSize", 500);
    }

    @Test
    @DisplayName("empty batch: nothing loaded or dispatched")
    void emptyBatch_noop() {
        when(dispatchRepository.findByStatus(eq(DeviceOnlineDispatchStatus.NEW), any(Pageable.class)))
                .thenReturn(List.of());

        service.processDevicesBecameOnline();

        verifyNoInteractions(machineRepository, bundleRepository, bundleDispatcher);
        verify(dispatchRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("fires the online device, marks it DISPATCHED, and leaves the offline device NEW for a later tick")
    void firesOnline_leavesOfflineNew() {
        SoftwareBundleOnlineDispatch online = sentinel("m-online");
        SoftwareBundleOnlineDispatch offline = sentinel("m-offline");
        when(dispatchRepository.findByStatus(eq(DeviceOnlineDispatchStatus.NEW), any(Pageable.class)))
                .thenReturn(List.of(online, offline));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-online", DeviceStatus.ONLINE), machine("m-offline", DeviceStatus.OFFLINE)));
        SoftwareBundle bundle = SoftwareBundle.builder().id(BUNDLE_ID).tenantId(TENANT).build();
        when(bundleRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(bundle));

        service.processDevicesBecameOnline();

        ArgumentCaptor<Machine> fired = ArgumentCaptor.forClass(Machine.class);
        verify(bundleDispatcher).dispatch(eq(bundle), fired.capture());
        assertThat(fired.getValue().getMachineId()).isEqualTo("m-online");

        // Only the online sentinel is persisted, as DISPATCHED; the offline one is untouched (still NEW).
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SoftwareBundleOnlineDispatch>> saved = ArgumentCaptor.forClass(List.class);
        verify(dispatchRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).hasSize(1);
        assertThat(saved.getValue().get(0).getMachineId()).isEqualTo("m-online");
        assertThat(saved.getValue().get(0).getStatus()).isEqualTo(DeviceOnlineDispatchStatus.DISPATCHED);
        assertThat(saved.getValue().get(0).getDispatchedAt()).isNotNull();
        assertThat(offline.getStatus()).isEqualTo(DeviceOnlineDispatchStatus.NEW);
    }

    @Test
    @DisplayName("online is decided by telemetryStatus: status ONLINE with telemetry OFFLINE is left NEW, nothing dispatched")
    void statusOnlineTelemetryOffline_leftNew() {
        // setup
        SoftwareBundleOnlineDispatch row = sentinel("m-stale");
        Machine staleStatus = machine("m-stale", DeviceStatus.ONLINE);
        staleStatus.setTelemetryStatus(TelemetryStatus.OFFLINE);
        when(dispatchRepository.findByStatus(eq(DeviceOnlineDispatchStatus.NEW), any(Pageable.class)))
                .thenReturn(List.of(row));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of(staleStatus));
        when(bundleRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of());

        // execution
        service.processDevicesBecameOnline();

        // verifications
        verifyNoInteractions(bundleDispatcher);
        verify(dispatchRepository, never()).saveAll(any());
        assertThat(row.getStatus()).isEqualTo(DeviceOnlineDispatchStatus.NEW);
    }

    @Test
    @DisplayName("D1: a PENDING device that is online is left NEW, nothing dispatched")
    void pendingMachineOnline_leftNew() {
        // setup
        SoftwareBundleOnlineDispatch row = sentinel("m-pending");
        Machine pending = machine("m-pending", DeviceStatus.PENDING);
        pending.setTelemetryStatus(TelemetryStatus.ONLINE);
        when(dispatchRepository.findByStatus(eq(DeviceOnlineDispatchStatus.NEW), any(Pageable.class)))
                .thenReturn(List.of(row));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of(pending));
        when(bundleRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of());

        // execution
        service.processDevicesBecameOnline();

        // verifications
        verifyNoInteractions(bundleDispatcher);
        verify(dispatchRepository, never()).saveAll(any());
        assertThat(row.getStatus()).isEqualTo(DeviceOnlineDispatchStatus.NEW);
    }

    @Test
    void processDevicesBecameOnline_bundleWithAPackageOfADisabledManager_othersSentOnceAndRowDispatched() {
        // setup
        SoftwareBundleOnlineDispatch row = sentinel("m-win");
        Machine win = machine("m-win", DeviceStatus.ONLINE);
        win.setOsType(OsType.WINDOWS);
        win.setPackageManagers(Map.of(PackageManagerType.WINGET, PackageManagerState.PRESENT,
                PackageManagerType.CHOCO, PackageManagerState.MISSING));
        SoftwareBundle bundle = SoftwareBundle.builder()
                .id(BUNDLE_ID).tenantId(TENANT).action(SoftwareAction.INSTALL)
                .packages(List.of(bundlePackage(PackageManagerType.WINGET, "7zip.7zip"),
                        bundlePackage(PackageManagerType.CHOCO, "googlechrome"),
                        bundlePackage(PackageManagerType.WINGET, "VideoLAN.VLC")))
                .build();
        when(dispatchRepository.findByStatus(eq(DeviceOnlineDispatchStatus.NEW), any(Pageable.class)))
                .thenReturn(List.of(row));
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any())).thenReturn(List.of(win));
        when(bundleRepository.findByTenantIdAndIdIn(eq(TENANT), any())).thenReturn(List.of(bundle));
        when(scriptRepository.findByTenantIdAndNameAndType(
                TENANT, SoftwareScriptCode.WINGET_INSTALL.canonicalName(), ScriptType.SOFTWARE))
                .thenReturn(Optional.of(Script.builder().id("winget-install-id").type(ScriptType.SOFTWARE)
                        .supportedPlatforms(List.of(OsType.WINDOWS)).build()));
        SoftwareBundleOnlineDispatchService serviceWithChocoDisabled = serviceDispatchingWithChocoDisabled();

        // execution
        serviceWithChocoDisabled.processDevicesBecameOnline();

        // verifications
        verify(softwareNatsPublisher, times(2)).publishSoftware(eq("m-win"), messageCaptor.capture());
        assertThat(messageCaptor.getAllValues()).extracting(ScriptMessage::getArgs)
                .containsExactly(List.of("--id", "7zip.7zip", "-e"), List.of("--id", "VideoLAN.VLC", "-e"));
        verify(dispatchRepository).saveAll(savedRowsCaptor.capture());
        assertThat(savedRowsCaptor.getValue())
                .extracting(SoftwareBundleOnlineDispatch::getMachineId, SoftwareBundleOnlineDispatch::getStatus)
                .containsExactly(tuple("m-win", DeviceOnlineDispatchStatus.DISPATCHED));
    }

    private SoftwareBundleOnlineDispatchService serviceDispatchingWithChocoDisabled() {
        PackageManagerProperties chocoDisabled = new PackageManagerProperties();
        PackageManagerRegistry registry = new PackageManagerRegistry(
                List.of(new WingetPackageManagerHandler(), new ChocoPackageManagerHandler(chocoDisabled)), chocoDisabled);
        PackageManagerAvailability availability =
                new PackageManagerAvailability(chocoDisabled, machineRepository, tenantIdProvider);
        SoftwareBundleOnlineDispatcher dispatcher = new SoftwareBundleOnlineDispatcher(scriptRepository, registry,
                scriptExecutionRepository, softwareNatsPublisher, retryStore, availability, packageUpdateEligibility,
                packageUpdateDispatchService, autoUpdatePolicyService, chocoPackageOwnership);
        SoftwareBundleOnlineDispatchService dispatching = new SoftwareBundleOnlineDispatchService(
                dispatchRepository, machineRepository, bundleRepository, dispatcher);
        ReflectionTestUtils.setField(dispatching, "batchSize", 500);
        return dispatching;
    }

    private static SoftwareBundlePackage bundlePackage(PackageManagerType manager, String name) {
        return SoftwareBundlePackage.builder().packageManager(manager).packageName(name).build();
    }

    private static SoftwareBundleOnlineDispatch sentinel(String machineId) {
        return SoftwareBundleOnlineDispatch.builder()
                .tenantId(TENANT).machineId(machineId).bundleId(BUNDLE_ID)
                .status(DeviceOnlineDispatchStatus.NEW).build();
    }

    private static Machine machine(String machineId, DeviceStatus status) {
        Machine m = new Machine();
        m.setMachineId(machineId);
        m.setStatus(status);
        m.setTelemetryStatus(status == DeviceStatus.ONLINE ? TelemetryStatus.ONLINE : TelemetryStatus.OFFLINE);
        return m;
    }
}
