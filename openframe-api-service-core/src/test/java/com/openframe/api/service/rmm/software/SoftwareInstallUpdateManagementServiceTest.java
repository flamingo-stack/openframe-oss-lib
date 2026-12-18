package com.openframe.api.service.rmm.software;

import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.rmm.software.SoftwareDispatchResult;
import com.openframe.api.dto.rmm.software.SoftwareManagementInput;
import com.openframe.api.dto.rmm.software.SoftwarePackageInput;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.rmm.script.ScriptService;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.chocolatey.ChocolateyStatus;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageCatalogEntry;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.document.rmm.software.SoftwareScriptCode;
import com.openframe.data.nats.delivery.PackageAdoptReach;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import com.openframe.data.service.rmm.software.BrewPackageManagerHandler;
import com.openframe.data.service.rmm.software.ChocoPackageManagerHandler;
import com.openframe.data.service.rmm.software.ChocoPackageOwnership;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import com.openframe.data.service.rmm.software.WingetPackageManagerHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SoftwareInstallUpdateManagementServiceTest {

    private static final String USER = "user-1";
    private static final List<String> MACHINES = List.of("m1", "m2");

    private static final String TENANT = "t1";
    private static final String FEED_URL = "https://feed.openframe.build/choco/index.json";
    private static final List<String> WINDOWS_MACHINES = List.of("w1", "w2", "w3");

    @Mock private PackageManagerRegistry registry;
    @Mock private ScriptService scriptService;
    @Mock private SoftwareDispatchService softwareDispatchService;
    @Mock private MachineRepository machineRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private PackageUpdateEligibilityService packageUpdateEligibility;
    @Mock private PackageUpdateDispatchService packageUpdateDispatchService;
    @Mock private DeviceService deviceService;
    @Mock private SoftwareInventoryService softwareInventoryService;
    @Mock private SoftwareActionResultRepository softwareActionResultRepository;
    @Mock private PackageAdoptReach packageAdoptReach;
    @Mock private ChocoPackageOwnership chocoPackageOwnership;

    @Captor private ArgumentCaptor<RunningExecutionRows> orderRowsCaptor;
    @Captor private ArgumentCaptor<SoftwareActionResult> actionRowCaptor;

    private final PackageManagerProperties packageManagerProperties = new PackageManagerProperties();

    private SoftwareInstallUpdateManagementService service;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        PackageManagerAvailability packageManagerAvailability =
                new PackageManagerAvailability(packageManagerProperties, machineRepository, tenantIdProvider);
        MachinePlatformResolver platformResolver =
                new MachinePlatformResolver(machineRepository, tenantIdProvider, packageManagerAvailability);
        service = new SoftwareInstallUpdateManagementService(registry, scriptService, softwareDispatchService,
                platformResolver, packageUpdateEligibility, packageUpdateDispatchService, deviceService,
                new SoftwarePackageSelectionResolver(softwareInventoryService), softwareActionResultRepository,
                tenantIdProvider, packageAdoptReach, softwareInventoryService, packageManagerAvailability,
                mock(AuditedMethodRunner.class, CALLS_REAL_METHODS), chocoPackageOwnership);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
    }

    private void brewHandlerRegistered() {
        when(registry.handlerFor(PackageManagerType.BREW)).thenReturn(new BrewPackageManagerHandler());
    }

    private void allMacTargets() {
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m1", OsType.MAC_OS), machine("m2", OsType.MAC_OS)));
    }

    @Test
    @DisplayName("install: each package dispatched with the right script + args; system script resolved once; one execution id per package")
    void install_dispatchesPerPackage() {
        brewHandlerRegistered();
        allMacTargets();
        ScriptResponse installScript = systemScript("brew-install-id");
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_INSTALL)).thenReturn(installScript);

        SoftwareManagementInput input = input(
                pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.BREW, "wireshark", BrewPackageType.FORMULA));

        List<SoftwareDispatchResult> results = service.install(input, USER, ExecutionSource.MANUAL);

        // System script resolved once for both brew packages (cached).
        verify(scriptService, times(1)).getSoftwareScript(SoftwareScriptCode.BREW_INSTALL);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> argsCaptor = ArgumentCaptor.forClass(List.class);
        verify(softwareDispatchService, times(2))
                .dispatch(any(), eq(installScript), eq(MACHINES), argsCaptor.capture(), eq(USER),
                        eq(ExecutionSource.MANUAL), eq(PackageManagerType.BREW), any(), eq(SoftwareAction.INSTALL));
        assertThat(argsCaptor.getAllValues().get(0)).containsExactly("--cask", "slack");
        assertThat(argsCaptor.getAllValues().get(1)).containsExactly("wireshark");

        assertThat(results).extracting(SoftwareDispatchResult::getPackageName)
                .containsExactly("slack", "wireshark");
        assertThat(results).extracting(SoftwareDispatchResult::getExecutionId)
                .doesNotContainNull().doesNotHaveDuplicates().hasSize(2);
        assertThat(results).allSatisfy(r ->
                assertThat(r.getPackageManager()).isEqualTo(PackageManagerType.BREW));
    }

    @Test
    @DisplayName("update: routes to the BREW_UPDATE system script and propagates the caller's ExecutionSource (e.g. AI_ASSISTANT for MingoAI)")
    void update_usesUpdateScript_andPropagatesSource() {
        brewHandlerRegistered();
        allMacTargets();
        ScriptResponse updateScript = systemScript("brew-update-id");
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_UPDATE)).thenReturn(updateScript);

        service.update(input(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK)), USER,
                ExecutionSource.AI_ASSISTANT);

        verify(scriptService).getSoftwareScript(SoftwareScriptCode.BREW_UPDATE);
        verify(softwareDispatchService).dispatch(any(), eq(updateScript), eq(MACHINES),
                eq(List.of("--cask", "slack")), eq(USER), eq(ExecutionSource.AI_ASSISTANT),
                eq(PackageManagerType.BREW), eq("slack"), eq(SoftwareAction.UPDATE));
        verifyNoInteractions(packageUpdateDispatchService);
    }

    @Test
    @DisplayName("install: a winget package skips the Windows device that cannot run winget, even though Chocolatey manages that device")
    void install_deviceThatCannotRunTheManager_isNotATarget() {
        brewHandlerRegistered();
        packageManagerProperties.setChocoEnabled(true);
        Machine server = machine("m-server", OsType.WINDOWS);
        server.setPackageManagers(Map.of(PackageManagerType.WINGET, PackageManagerState.UNSUPPORTED,
                PackageManagerType.CHOCO, PackageManagerState.PRESENT));
        server.setChocolatey(MachineChocolatey.builder().status(ChocolateyStatus.MANAGED).ours(true).build());
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-mac", OsType.MAC_OS), machine("m-win", OsType.WINDOWS), server));
        ScriptResponse brew = script("brew-install-id", OsType.MAC_OS);
        ScriptResponse winget = script("winget-install-id", OsType.WINDOWS);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_INSTALL)).thenReturn(brew);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_INSTALL)).thenReturn(winget);
        SoftwareManagementInput mixed = new SoftwareManagementInput();
        mixed.setMachineIds(List.of("m-mac", "m-win", "m-server"));
        mixed.setPackages(List.of(
                pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.WINGET, "vscode", null)));

        service.install(mixed, USER, ExecutionSource.MANUAL);

        verify(softwareDispatchService).dispatch(any(), eq(winget), eq(List.of("m-win")), anyList(), eq(USER),
                eq(ExecutionSource.MANUAL), eq(PackageManagerType.WINGET), eq("vscode"), eq(SoftwareAction.INSTALL));
    }

    @Test
    @DisplayName("install: a mixed brew+winget bundle routes each package to its own OS — brew→macOS, winget→Windows")
    void install_mixedOs_routesPerPackage() {
        brewHandlerRegistered();
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-mac", OsType.MAC_OS), machine("m-win", OsType.WINDOWS)));
        ScriptResponse brew = script("brew-install-id", OsType.MAC_OS);
        ScriptResponse winget = script("winget-install-id", OsType.WINDOWS);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_INSTALL)).thenReturn(brew);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_INSTALL)).thenReturn(winget);

        SoftwareManagementInput mixed = new SoftwareManagementInput();
        mixed.setMachineIds(List.of("m-mac", "m-win"));
        mixed.setPackages(List.of(
                pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.WINGET, "vscode", null)));

        service.install(mixed, USER, ExecutionSource.MANUAL);

        verify(softwareDispatchService).dispatch(any(), eq(brew), eq(List.of("m-mac")), anyList(), eq(USER),
                eq(ExecutionSource.MANUAL), eq(PackageManagerType.BREW), eq("slack"), eq(SoftwareAction.INSTALL));
        verify(softwareDispatchService).dispatch(any(), eq(winget), eq(List.of("m-win")), anyList(), eq(USER),
                eq(ExecutionSource.MANUAL), eq(PackageManagerType.WINGET), eq("vscode"), eq(SoftwareAction.INSTALL));
    }

    @Test
    @DisplayName("install: a package with no OS-compatible device is skipped, while a compatible one still dispatches")
    void install_incompatiblePackage_skipped() {
        brewHandlerRegistered();
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        // Only a macOS device is assigned — the winget package has nowhere to go.
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-mac", OsType.MAC_OS)));
        ScriptResponse brew = script("brew-install-id", OsType.MAC_OS);
        ScriptResponse winget = script("winget-install-id", OsType.WINDOWS);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_INSTALL)).thenReturn(brew);
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_INSTALL)).thenReturn(winget);

        SoftwareManagementInput in = new SoftwareManagementInput();
        in.setMachineIds(List.of("m-mac"));
        in.setPackages(List.of(
                pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.WINGET, "vscode", null)));

        List<SoftwareDispatchResult> results = service.install(in, USER, ExecutionSource.MANUAL);

        assertThat(results).extracting(SoftwareDispatchResult::getPackageName).containsExactly("slack");
        verify(softwareDispatchService).dispatch(any(), eq(brew), eq(List.of("m-mac")), anyList(), eq(USER),
                eq(ExecutionSource.MANUAL), eq(PackageManagerType.BREW), eq("slack"), eq(SoftwareAction.INSTALL));
        verify(softwareDispatchService, never()).dispatch(any(), eq(winget), anyList(), anyList(), any(), any(),
                any(), any(), any());
    }

    @Test
    @DisplayName("update: feature-enabled devices take the order path, the rest the script path, under one shared execution id")
    void update_mixedFleet_splitsTargets_sharedExecutionId() {
        brewHandlerRegistered();
        allMacTargets();
        ScriptResponse updateScript = systemScript("brew-update-id");
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_UPDATE)).thenReturn(updateScript);
        when(packageUpdateEligibility.eligibleMachines(SoftwareAction.UPDATE, MACHINES))
                .thenReturn(Set.of("m1"));   // m1 order, m2 legacy

        service.update(input(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK)), USER, ExecutionSource.MANUAL);

        ArgumentCaptor<String> scriptExec = ArgumentCaptor.forClass(String.class);
        verify(softwareDispatchService).dispatch(scriptExec.capture(), eq(updateScript), eq(List.of("m2")),
                anyList(), eq(USER), eq(ExecutionSource.MANUAL), eq(PackageManagerType.BREW), eq("slack"),
                eq(SoftwareAction.UPDATE));

        ArgumentCaptor<RunningExecutionRows> order = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(packageUpdateDispatchService).dispatchAdminUpdateNow(order.capture(), eq(BrewPackageType.CASK));

        RunningExecutionRows rows = order.getValue();
        assertThat(rows.getExecutionId()).isEqualTo(scriptExec.getValue());   // one row on the screen
        assertThat(rows.getMachineIds()).containsExactly("m1");
        assertThat(rows.getScriptId()).isEqualTo("brew-update-id");
        assertThat(rows.getInitiatedBy()).isEqualTo(USER);
        assertThat(rows.getSource()).isEqualTo(ExecutionSource.MANUAL);
        assertThat(rows.getPackageManager()).isEqualTo(PackageManagerType.BREW);
        assertThat(rows.getPackageName()).isEqualTo("slack");
        assertThat(rows.getSoftwareAction()).isEqualTo(SoftwareAction.UPDATE);
        verify(deviceService).verifyDispatchable(List.of("m1"));   // the script path checks m2 itself

        ArgumentCaptor<SoftwareActionResult> action = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(softwareActionResultRepository).save(action.capture());
        SoftwareActionResult row = action.getValue();
        assertThat(row.getId()).isEqualTo(rows.getExecutionId());
        assertThat(row.getExecutionId()).isEqualTo(rows.getExecutionId());
        assertThat(row.getTenantId()).isEqualTo(TENANT);
        assertThat(row.getKind()).isEqualTo(SoftwareActionKind.UPDATE);
        assertThat(row.getPackageName()).isEqualTo("slack");
        assertThat(row.getStatus()).isEqualTo(SoftwareActionStatus.IN_PROGRESS);
        assertThat(row.getMode()).isEqualTo(SoftwareBundleMode.NOW);
        assertThat(row.getMachineIds()).containsExactly("m1", "m2");
        assertThat(row.getTotalMachineCount()).isEqualTo(2);
        assertThat(row.getInitiatedBy()).isEqualTo(USER);
        assertThat(row.getDispatchedAt()).isNotNull();
    }

    @Test
    @DisplayName("update: a feature-enabled device that is not dispatchable is refused and nothing is sent for the package")
    void update_orderTargetNotDispatchable_nothingSent() {
        brewHandlerRegistered();
        allMacTargets();
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_UPDATE)).thenReturn(systemScript("brew-update-id"));
        when(packageUpdateEligibility.eligibleMachines(SoftwareAction.UPDATE, MACHINES)).thenReturn(Set.of("m1"));
        doThrow(new BadRequestException("Machine is not in a dispatchable state: m1"))
                .when(deviceService).verifyDispatchable(List.of("m1"));

        assertThatThrownBy(() -> service.update(
                        input(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK)), USER, ExecutionSource.MANUAL))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(softwareDispatchService, packageUpdateDispatchService, softwareActionResultRepository);
    }

    @Test
    @DisplayName("update: a package given only by its Software is dispatched as the package that manages the title")
    void update_softwareIdOnly_dispatchesTheManagingPackage() {
        brewHandlerRegistered();
        allMacTargets();
        ScriptResponse updateScript = systemScript("brew-update-id");
        when(scriptService.getSoftwareScript(SoftwareScriptCode.BREW_UPDATE)).thenReturn(updateScript);
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(PackageCatalogEntry.builder()
                .manager(PackageManagerType.BREW).packageId("slack").brewType(BrewPackageType.CASK).build());
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");

        List<SoftwareDispatchResult> results = service.update(input(bySoftware), USER, ExecutionSource.PACKAGE_UPDATE);

        verify(softwareDispatchService).dispatch(any(), eq(updateScript), eq(MACHINES),
                eq(List.of("--cask", "slack")), eq(USER), eq(ExecutionSource.PACKAGE_UPDATE),
                eq(PackageManagerType.BREW), eq("slack"), eq(SoftwareAction.UPDATE));
        assertThat(results)
                .extracting(SoftwareDispatchResult::getPackageManager, SoftwareDispatchResult::getPackageName)
                .containsExactly(tuple(PackageManagerType.BREW, "slack"));
    }

    @Test
    void update_chocoPackageOnScriptPath_scriptSentOnlyToOwningDevices() {
        // setup
        ScriptResponse chocoUpdate = stubChocoUpdateOnWindowsMachines();
        when(chocoPackageOwnership.owners(WINDOWS_MACHINES, "7zip")).thenReturn(List.of("w1", "w3"));
        SoftwareManagementInput input = input(List.of("m-mac", "w1", "w2", "w3"), pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        List<SoftwareDispatchResult> results = service.update(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(chocoUpdate), eq(List.of("w1", "w3")),
                eq(List.of("7zip", FEED_URL)), eq(USER), eq(ExecutionSource.MANUAL), eq(PackageManagerType.CHOCO),
                eq("7zip"), eq(SoftwareAction.UPDATE));
        verifyNoInteractions(packageUpdateDispatchService);
        verify(softwareActionResultRepository).save(actionRowCaptor.capture());
        assertThat(actionRowCaptor.getValue().getMachineIds()).containsExactly("w1", "w3");
        assertThat(results)
                .extracting(SoftwareDispatchResult::getPackageManager, SoftwareDispatchResult::getPackageName)
                .containsExactly(tuple(PackageManagerType.CHOCO, "7zip"));
    }

    @Test
    void update_chocoPackageOnOrderPath_orderSentOnlyToOwningDevices() {
        // setup
        stubChocoUpdateOnWindowsMachines();
        List<String> machineIds = List.of("m-mac", "w1", "w2", "w3");
        when(packageUpdateEligibility.eligibleMachines(SoftwareAction.UPDATE, machineIds))
                .thenReturn(Set.of("w1", "w2", "w3"));
        when(chocoPackageOwnership.owners(WINDOWS_MACHINES, "7zip")).thenReturn(List.of("w2"));
        SoftwareManagementInput input = input(machineIds, pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        service.update(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(deviceService).verifyDispatchable(List.of("w2"));
        verify(packageUpdateDispatchService).dispatchAdminUpdateNow(orderRowsCaptor.capture(), isNull());
        assertThat(orderRowsCaptor.getValue())
                .extracting(RunningExecutionRows::getMachineIds, RunningExecutionRows::getPackageManager,
                        RunningExecutionRows::getPackageName, RunningExecutionRows::getSoftwareAction)
                .containsExactly(List.of("w2"), PackageManagerType.CHOCO, "7zip", SoftwareAction.UPDATE);
        verifyNoInteractions(softwareDispatchService);
        verify(softwareActionResultRepository).save(actionRowCaptor.capture());
        assertThat(actionRowCaptor.getValue().getMachineIds()).containsExactly("w2");
    }

    @Test
    void update_chocoPackageOwnedByNoDevice_packageSkippedLikeAPackageWithoutACompatibleDevice() {
        // setup
        stubChocoUpdateOnWindowsMachines();
        when(chocoPackageOwnership.owners(WINDOWS_MACHINES, "7zip")).thenReturn(List.of());
        SoftwareManagementInput input = input(List.of("m-mac", "w1", "w2", "w3"), pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        List<SoftwareDispatchResult> results = service.update(input, USER, ExecutionSource.MANUAL);

        // verifications
        assertThat(results).isEmpty();
        verifyNoInteractions(softwareDispatchService, packageUpdateDispatchService, softwareActionResultRepository);
        verify(deviceService, never()).verifyDispatchable(anyList());
    }

    @Test
    void update_chocoAndWingetPackages_onlyTheChocoOneIsNarrowedToOwners() {
        // setup
        ScriptResponse chocoUpdate = stubChocoUpdateOnWindowsMachines();
        ScriptResponse wingetUpdate = script("winget-update-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_UPDATE)).thenReturn(wingetUpdate);
        when(chocoPackageOwnership.owners(WINDOWS_MACHINES, "7zip")).thenReturn(List.of("w3"));
        SoftwareManagementInput input = input(WINDOWS_MACHINES,
                pkg(PackageManagerType.CHOCO, "7zip", null),
                pkg(PackageManagerType.WINGET, "Mozilla.Firefox", null));

        // execution
        service.update(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(chocoUpdate), eq(List.of("w3")),
                eq(List.of("7zip", FEED_URL)), eq(USER), eq(ExecutionSource.MANUAL), eq(PackageManagerType.CHOCO),
                eq("7zip"), eq(SoftwareAction.UPDATE));
        verify(softwareDispatchService).dispatch(anyString(), eq(wingetUpdate), eq(WINDOWS_MACHINES),
                eq(List.of("--id", "Mozilla.Firefox", "-e")), eq(USER), eq(ExecutionSource.MANUAL),
                eq(PackageManagerType.WINGET), eq("Mozilla.Firefox"), eq(SoftwareAction.UPDATE));
        verify(chocoPackageOwnership, never()).owners(WINDOWS_MACHINES, "Mozilla.Firefox");
    }

    @Test
    void update_wingetPackage_ownershipNeverConsulted() {
        // setup
        stubWindowsMachines();
        ScriptResponse wingetUpdate = script("winget-update-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_UPDATE)).thenReturn(wingetUpdate);
        SoftwareManagementInput input = input(WINDOWS_MACHINES, pkg(PackageManagerType.WINGET, "Mozilla.Firefox", null));

        // execution
        service.update(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(wingetUpdate), eq(WINDOWS_MACHINES),
                eq(List.of("--id", "Mozilla.Firefox", "-e")), eq(USER), eq(ExecutionSource.MANUAL),
                eq(PackageManagerType.WINGET), eq("Mozilla.Firefox"), eq(SoftwareAction.UPDATE));
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void install_chocoPackage_sentToEveryUsableDeviceWithoutConsultingOwnership() {
        // setup
        stubWindowsMachines();
        ScriptResponse chocoInstall = script("choco-install-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.CHOCO)).thenReturn(new ChocoPackageManagerHandler(packageManagerProperties));
        when(scriptService.getSoftwareScript(SoftwareScriptCode.CHOCO_INSTALL)).thenReturn(chocoInstall);
        SoftwareManagementInput input = input(List.of("m-mac", "w1", "w2", "w3"), pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        service.install(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(chocoInstall), eq(WINDOWS_MACHINES),
                eq(List.of("7zip", FEED_URL)), eq(USER), eq(ExecutionSource.MANUAL), eq(PackageManagerType.CHOCO),
                eq("7zip"), eq(SoftwareAction.INSTALL));
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void install_chocoPackage_deviceThatNeverReportedItsManagersIsNotATarget() {
        // setup
        packageManagerProperties.setChocoEnabled(true);
        packageManagerProperties.getChoco().setFeedUrl(FEED_URL);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("w-silent", OsType.WINDOWS), managedChocoMachine("w1")));
        ScriptResponse chocoInstall = script("choco-install-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.CHOCO)).thenReturn(new ChocoPackageManagerHandler(packageManagerProperties));
        when(scriptService.getSoftwareScript(SoftwareScriptCode.CHOCO_INSTALL)).thenReturn(chocoInstall);
        SoftwareManagementInput input = input(List.of("w-silent", "w1"), pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        service.install(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(chocoInstall), eq(List.of("w1")),
                eq(List.of("7zip", FEED_URL)), eq(USER), eq(ExecutionSource.MANUAL), eq(PackageManagerType.CHOCO),
                eq("7zip"), eq(SoftwareAction.INSTALL));
    }

    @Test
    void install_wingetPackage_deviceThatNeverReportedItsManagersIsStillATarget() {
        // setup
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("w-silent", OsType.WINDOWS), managedChocoMachine("w1")));
        ScriptResponse wingetInstall = script("winget-install-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.WINGET)).thenReturn(new WingetPackageManagerHandler());
        when(scriptService.getSoftwareScript(SoftwareScriptCode.WINGET_INSTALL)).thenReturn(wingetInstall);
        SoftwareManagementInput input = input(List.of("w-silent", "w1"), pkg(PackageManagerType.WINGET, "7zip.7zip", null));

        // execution
        service.install(input, USER, ExecutionSource.MANUAL);

        // verifications
        verify(softwareDispatchService).dispatch(anyString(), eq(wingetInstall), eq(List.of("w-silent", "w1")),
                eq(List.of("--id", "7zip.7zip", "-e")), eq(USER), eq(ExecutionSource.MANUAL),
                eq(PackageManagerType.WINGET), eq("7zip.7zip"), eq(SoftwareAction.INSTALL));
    }

    private ScriptResponse stubChocoUpdateOnWindowsMachines() {
        stubWindowsMachines();
        ScriptResponse chocoUpdate = script("choco-update-id", OsType.WINDOWS);
        when(registry.handlerFor(PackageManagerType.CHOCO)).thenReturn(new ChocoPackageManagerHandler(packageManagerProperties));
        when(scriptService.getSoftwareScript(SoftwareScriptCode.CHOCO_UPDATE)).thenReturn(chocoUpdate);
        return chocoUpdate;
    }

    private void stubWindowsMachines() {
        packageManagerProperties.setChocoEnabled(true);
        packageManagerProperties.getChoco().setFeedUrl(FEED_URL);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-mac", OsType.MAC_OS), managedChocoMachine("w1"),
                        managedChocoMachine("w2"), managedChocoMachine("w3")));
    }

    private static Machine managedChocoMachine(String machineId) {
        Machine windows = machine(machineId, OsType.WINDOWS);
        windows.setPackageManagers(Map.of(PackageManagerType.WINGET, PackageManagerState.PRESENT,
                PackageManagerType.CHOCO, PackageManagerState.PRESENT));
        windows.setChocolatey(MachineChocolatey.builder().status(ChocolateyStatus.MANAGED).ours(true).build());
        return windows;
    }

    private static SoftwareManagementInput input(List<String> machineIds, SoftwarePackageInput... packages) {
        SoftwareManagementInput input = new SoftwareManagementInput();
        input.setMachineIds(machineIds);
        input.setPackages(List.of(packages));
        return input;
    }

    private static SoftwareManagementInput input(SoftwarePackageInput... packages) {
        SoftwareManagementInput input = new SoftwareManagementInput();
        input.setMachineIds(MACHINES);
        input.setPackages(List.of(packages));
        return input;
    }

    private static SoftwarePackageInput pkg(PackageManagerType manager, String id, BrewPackageType type) {
        SoftwarePackageInput p = new SoftwarePackageInput();
        p.setPackageManager(manager);
        p.setPackageName(id);
        p.setBrewPackageType(type);
        return p;
    }

    private static ScriptResponse systemScript(String id) {
        return script(id, OsType.MAC_OS);
    }

    private static ScriptResponse script(String id, OsType supported) {
        return ScriptResponse.builder()
                .id(id)
                .privilegeLevel(PrivilegeLevel.ADMIN)
                .defaultTimeoutSeconds(600)
                .supportedPlatforms(List.of(supported))
                .build();
    }

    private static Machine machine(String machineId, OsType osType) {
        Machine m = new Machine();
        m.setMachineId(machineId);
        m.setOsType(osType);
        return m;
    }
}
