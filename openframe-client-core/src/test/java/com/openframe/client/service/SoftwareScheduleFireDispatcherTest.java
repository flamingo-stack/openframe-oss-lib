package com.openframe.client.service;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.SentRuns;
import com.openframe.client.service.rmm.ScriptDeliveryRetryStore;
import com.openframe.client.service.rmm.SoftwareScheduleFireDispatcher;
import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.schedule.SoftwareSchedulePackage;
import com.openframe.data.document.rmm.script.DeliveryChannel;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptShell;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdate;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.nats.rmm.model.ScriptMessage;
import com.openframe.data.nats.rmm.publisher.SoftwareNatsPublisher;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScriptExecutionRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import com.openframe.data.service.rmm.software.BrewPackageManagerHandler;
import com.openframe.data.service.rmm.software.PackageAutoUpdatePolicyService;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import com.openframe.data.service.rmm.software.WingetPackageManagerHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SoftwareScheduleFireDispatcherTest {

    private static final String TENANT = "t-1";
    private static final Instant RUN_AT = Instant.parse("2026-12-21T09:00:00Z");

    private final ScriptRepository scriptRepository = mock(ScriptRepository.class);
    private final PackageManagerRegistry registry =
            new PackageManagerRegistry(List.of(new BrewPackageManagerHandler(), new WingetPackageManagerHandler()));
    private final ScriptExecutionRepository scriptExecutionRepository = mock(ScriptExecutionRepository.class);
    private final SoftwareNatsPublisher softwareNatsPublisher = mock(SoftwareNatsPublisher.class);
    private final ScriptDeliveryRetryStore retryStore = mock(ScriptDeliveryRetryStore.class);
    private final MachineRepository machineRepository = mock(MachineRepository.class);
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);
    private final PackageManagerProperties packageManagerProperties = new PackageManagerProperties();
    private final PackageManagerAvailability packageManagerAvailability =
            new PackageManagerAvailability(packageManagerProperties, machineRepository, tenantIdProvider);
    private final MachinePlatformResolver platformResolver =
            new MachinePlatformResolver(machineRepository, tenantIdProvider, packageManagerAvailability);

    private final PackageUpdateEligibilityService packageUpdateEligibility = mock(PackageUpdateEligibilityService.class);
    private final PackageUpdateDispatchService packageUpdateDispatchService = mock(PackageUpdateDispatchService.class);

    private final PackageAutoUpdatePolicyService autoUpdatePolicyService = mock(PackageAutoUpdatePolicyService.class);
    private final SoftwareActionResultRepository actionResultRepository = mock(SoftwareActionResultRepository.class);
    private final AgentAudit agentAudit = mock(AgentAudit.class);

    private final SoftwareScheduleFireDispatcher dispatcher = new SoftwareScheduleFireDispatcher(
            scriptRepository, registry, scriptExecutionRepository, softwareNatsPublisher, retryStore, platformResolver,
            packageUpdateEligibility, packageUpdateDispatchService, autoUpdatePolicyService, actionResultRepository,
            machineRepository, agentAudit);

    private SentRuns sentRuns;

    @BeforeEach
    void setUp() {
        doAnswer(answerVoid((Object _, Object _, Supplier<SentRuns> work) -> sentRuns = work.get()))
                .when(agentAudit).runSoftwareSchedule(any(), any(), any());
        when(agentAudit.parentEventId()).thenReturn("event-parent");
        when(agentAudit.rootEventId()).thenReturn("event-root");
    }

    @Test
    @DisplayName("fires a brew install to its macOS targets: QUEUED rows, one software-pipe message per machine, each armed for SOFTWARE-channel retry")
    void dispatch_fansOutQueuedSoftware() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-1", OsType.MAC_OS), machine("m-2", OsType.MAC_OS)));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-install", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(brewScript()));

        SoftwareSchedule schedule = SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.INSTALL)
                .packages(List.of(SoftwareSchedulePackage.builder()
                        .packageManager(PackageManagerType.BREW).packageName("slack").brewPackageType(BrewPackageType.CASK)
                        .build()))
                .build();

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-1", "m-2"));

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(rows.capture());
        RunningExecutionRows req = rows.getValue();
        assertThat(req.getMachineIds()).containsExactly("m-1", "m-2");
        assertThat(req.getSource()).isEqualTo(ExecutionSource.SCHEDULED);
        assertThat(req.getPackageName()).isEqualTo("slack");
        String executionId = req.getExecutionId();

        ArgumentCaptor<ScriptMessage> msgs = ArgumentCaptor.forClass(ScriptMessage.class);
        verify(softwareNatsPublisher, times(2)).publishSoftware(any(), msgs.capture());
        assertThat(msgs.getAllValues()).allSatisfy(m -> assertThat(m.getArgs()).containsExactly("--cask", "slack"));
        verify(retryStore).store(eq(executionId), eq("m-1"), eq(DeliveryChannel.SOFTWARE), any());
        verify(retryStore).store(eq(executionId), eq("m-2"), eq(DeliveryChannel.SOFTWARE), any());
        assertThat(req.getParentEventId()).isEqualTo("event-parent");
        assertThat(req.getRootEventId()).isEqualTo("event-root");
    }

    @Test
    @DisplayName("a winget package skips the Windows device that cannot run winget, even though Chocolatey manages that device")
    void dispatch_deviceThatCannotRunTheManager_isNotATarget() {
        packageManagerProperties.setChocoEnabled(true);
        Machine server = machine("m-server", OsType.WINDOWS);
        server.setPackageManagers(Map.of(PackageManagerType.WINGET, PackageManagerState.UNSUPPORTED,
                PackageManagerType.CHOCO, PackageManagerState.PRESENT));
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-win", OsType.WINDOWS), server));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__winget-install", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(script("winget-install-id", OsType.WINDOWS)));
        SoftwareSchedule schedule = SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.INSTALL)
                .packages(List.of(SoftwareSchedulePackage.builder()
                        .packageManager(PackageManagerType.WINGET).packageName("vscode").build()))
                .build();

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-win", "m-server"));

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(rows.capture());
        assertThat(rows.getValue().getMachineIds()).containsExactly("m-win");
        verify(softwareNatsPublisher, never()).publishSoftware(eq("m-server"), any());
        assertThat(sentRuns.machineIds()).containsExactly("m-win");
    }

    @Test
    @DisplayName("mixed brew+winget schedule routes each package to its own OS — brew→macOS, winget→Windows")
    void dispatch_mixedOs_routesPerPackage() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-mac", OsType.MAC_OS), machine("m-win", OsType.WINDOWS)));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-install", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(script("brew-install-id", OsType.MAC_OS)));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__winget-install", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(script("winget-install-id", OsType.WINDOWS)));

        SoftwareSchedule schedule = SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.INSTALL)
                .packages(List.of(
                        SoftwareSchedulePackage.builder().packageManager(PackageManagerType.BREW).packageName("slack").brewPackageType(BrewPackageType.CASK).build(),
                        SoftwareSchedulePackage.builder().packageManager(PackageManagerType.WINGET).packageName("vscode").build()))
                .build();

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-mac", "m-win"));

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository, times(2)).saveQueued(rows.capture());
        RunningExecutionRows brew = rowFor(rows.getAllValues(), "slack");
        RunningExecutionRows winget = rowFor(rows.getAllValues(), "vscode");
        assertThat(brew.getMachineIds()).containsExactly("m-mac");   // brew only to macOS
        assertThat(winget.getMachineIds()).containsExactly("m-win"); // winget only to Windows

        verify(softwareNatsPublisher).publishSoftware(eq("m-mac"), any());
        verify(softwareNatsPublisher).publishSoftware(eq("m-win"), any());
    }

    @Test
    @DisplayName("update: feature-enabled devices get a package-update order with the schedule's update settings, the rest the script, under the schedule's execution id")
    void dispatch_update_splitsOrderAndScriptTargets() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-1", OsType.MAC_OS), machine("m-2", OsType.MAC_OS)));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-update", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(script("brew-update-id", OsType.MAC_OS)));
        when(packageUpdateEligibility.eligibleMachines(SoftwareAction.UPDATE, List.of("m-1", "m-2")))
                .thenReturn(Set.of("m-1"));
        PackageUpdateSettings settings = PackageUpdateSettings.builder()
                .mode(PackageUpdateMode.FORCE).countdownSeconds(120).build();
        SoftwareAutoUpdate autoUpdate = SoftwareAutoUpdate.builder().enabled(true).build();

        SoftwareSchedule schedule = SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.UPDATE)
                .packages(List.of(SoftwareSchedulePackage.builder()
                        .packageManager(PackageManagerType.BREW).packageName("slack").brewPackageType(BrewPackageType.CASK)
                        .softwareId("title-7")
                        .build()))
                .updateSettings(settings)
                .autoUpdate(autoUpdate)
                .build();

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-1", "m-2"));

        String executionId = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");
        ArgumentCaptor<RunningExecutionRows> order = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(packageUpdateDispatchService).dispatchAdminUpdate(order.capture(), eq(BrewPackageType.CASK), eq(settings));
        // auto-update only where the order goes: the script path cannot run it
        ArgumentCaptor<RunningExecutionRows> autoUpdateRows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(autoUpdatePolicyService).turnOn(autoUpdateRows.capture(), eq(BrewPackageType.CASK), eq("title-7"),
                eq(autoUpdate), eq(settings));
        assertThat(autoUpdateRows.getValue().getMachineIds()).containsExactly("m-1");
        assertThat(order.getValue().getExecutionId()).isEqualTo(executionId);
        assertThat(order.getValue().getMachineIds()).containsExactly("m-1");
        assertThat(order.getValue().getScriptId()).isEqualTo("brew-update-id");
        assertThat(order.getValue().getSource()).isEqualTo(ExecutionSource.SCHEDULED);
        assertThat(order.getValue().getSoftwareScheduleId()).isEqualTo("ss-1");
        assertThat(order.getValue().getInitiatedBy()).isEqualTo("user-1");

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(rows.capture());
        assertThat(rows.getValue().getExecutionId()).isEqualTo(executionId);
        assertThat(rows.getValue().getMachineIds()).containsExactly("m-2");
        verify(softwareNatsPublisher).publishSoftware(eq("m-2"), any());
        verify(softwareNatsPublisher, never()).publishSoftware(eq("m-1"), any());
        assertThat(sentRuns).isEqualTo(new SentRuns(List.of("m-1", "m-2"), List.of(executionId), List.of("slack")));
    }

    @Test
    @DisplayName("update: every device feature-enabled → orders only, no script rows")
    void dispatch_update_allEligible_noScript() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(List.of(machine("m-1", OsType.MAC_OS)));
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-update", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(script("brew-update-id", OsType.MAC_OS)));
        when(packageUpdateEligibility.eligibleMachines(SoftwareAction.UPDATE, List.of("m-1"))).thenReturn(Set.of("m-1"));

        SoftwareSchedule schedule = SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.UPDATE)
                .packages(List.of(SoftwareSchedulePackage.builder()
                        .packageManager(PackageManagerType.BREW).packageName("slack").brewPackageType(BrewPackageType.CASK)
                        .build()))
                .build();

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-1"));

        ArgumentCaptor<RunningExecutionRows> order = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(packageUpdateDispatchService).dispatchAdminUpdate(order.capture(), eq(BrewPackageType.CASK), any());
        assertThat(order.getValue().getMachineIds()).containsExactly("m-1");
        verify(scriptExecutionRepository, never()).saveQueued(any());
        verify(softwareNatsPublisher, never()).publishSoftware(any(), any());
    }

    @Test
    @DisplayName("each run of a repeating schedule is its own job: the next run reaches the devices of the earlier one")
    void dispatch_nextRun_getsItsOwnExecutionIdAndReachesEveryDevice() {
        givenBrewMacs("m-1", "m-2");
        SoftwareSchedule schedule = brewSchedule();
        Instant nextRunAt = RUN_AT.plusSeconds(7 * 24 * 3600);

        dispatcher.dispatch(schedule, RUN_AT, List.of("m-1"));
        dispatcher.dispatch(schedule, nextRunAt, List.of("m-1", "m-2"));

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository, times(2)).saveQueued(rows.capture());
        assertThat(rows.getAllValues()).extracting(RunningExecutionRows::getExecutionId).containsExactly(
                SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack"),
                SoftwareExecutionId.forScheduleRun("ss-1", nextRunAt, PackageManagerType.BREW, "slack"));
        assertThat(rows.getAllValues().get(1).getMachineIds()).containsExactly("m-1", "m-2");
        verify(softwareNatsPublisher, times(2)).publishSoftware(eq("m-1"), any());
        verify(softwareNatsPublisher).publishSoftware(eq("m-2"), any());
    }

    @Test
    @DisplayName("a run started again for the same time sends only to the devices it has not reached yet")
    void dispatch_sameRunAgain_skipsDevicesAlreadyInTheRun() {
        givenBrewMacs("m-1", "m-2");
        String executionId = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");
        when(scriptExecutionRepository.findByTenantIdAndExecutionId(TENANT, executionId))
                .thenReturn(List.of(ScriptExecution.builder().executionId(executionId).machineId("m-1").build()));

        dispatcher.dispatch(brewSchedule(), RUN_AT, List.of("m-1", "m-2"));

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(scriptExecutionRepository).saveQueued(rows.capture());
        assertThat(rows.getValue().getMachineIds()).containsExactly("m-2");
        verify(softwareNatsPublisher, never()).publishSoftware(eq("m-1"), any());
        verify(softwareNatsPublisher).publishSoftware(eq("m-2"), any());
        assertThat(sentRuns.machineIds()).containsExactly("m-2");
    }

    @Test
    @DisplayName("a run every device already has writes and sends nothing")
    void dispatch_everyDeviceAlreadyInTheRun_sendsNothing() {
        givenBrewMacs("m-1");
        String executionId = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");
        when(scriptExecutionRepository.findByTenantIdAndExecutionId(TENANT, executionId))
                .thenReturn(List.of(ScriptExecution.builder().executionId(executionId).machineId("m-1").build()));

        dispatcher.dispatch(brewSchedule(), RUN_AT, List.of("m-1"));

        verify(scriptExecutionRepository, never()).saveQueued(any());
        verify(softwareNatsPublisher, never()).publishSoftware(any(), any());
        verify(actionResultRepository, never()).save(any());
        assertThat(sentRuns.machineIds()).isEmpty();
    }

    @Test
    @DisplayName("a run gets its own Software Actions row: the run's id, time, schedule and devices")
    void dispatch_recordsTheRunAsASoftwareAction() {
        givenBrewMacs("m-1", "m-2");
        when(machineRepository.findCurrentOrganizationIds(eq(TENANT), any()))
                .thenReturn(Map.of("m-1", "org-a", "m-2", "org-b"));

        dispatcher.dispatch(brewSchedule(), RUN_AT, List.of("m-1", "m-2"));

        ArgumentCaptor<SoftwareActionResult> saved = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(actionResultRepository).save(saved.capture());
        SoftwareActionResult run = saved.getValue();
        String executionId = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");
        assertThat(run.getId()).isEqualTo(executionId);
        assertThat(run.getExecutionId()).isEqualTo(executionId);
        assertThat(run.getScheduleId()).isEqualTo("ss-1");
        assertThat(run.getScheduledAt()).isEqualTo(RUN_AT);
        assertThat(run.getDispatchedAt()).isNotNull();
        assertThat(run.getMode()).isEqualTo(SoftwareBundleMode.SCHEDULED);
        assertThat(run.getAction()).isEqualTo(SoftwareAction.INSTALL);
        assertThat(run.getKind()).isEqualTo(SoftwareActionKind.INSTALL);
        assertThat(run.getInitiatedBy()).isEqualTo("user-1");
        assertThat(run.getMachineIds()).containsExactly("m-1", "m-2");
        assertThat(run.getTotalMachineCount()).isEqualTo(2);
        assertThat(run.getOrganizationIds()).containsExactly("org-a", "org-b");
    }

    @Test
    @DisplayName("the first run of a scheduled bundle joins the row the bundle wrote, adding only the devices it lacked")
    void dispatch_runWithAnExistingRow_addsItsDevicesToIt() {
        givenBrewMacs("m-1", "m-2");
        String executionId = SoftwareExecutionId.forScheduleRun("ss-1", RUN_AT, PackageManagerType.BREW, "slack");
        SoftwareActionResult written = SoftwareActionResult.builder()
                .id(executionId).tenantId(TENANT).executionId(executionId).status(SoftwareActionStatus.SCHEDULED)
                .machineIds(List.of("m-1")).organizationIds(List.of("org-a")).totalMachineCount(1).build();
        when(actionResultRepository.findByTenantIdAndExecutionId(TENANT, executionId)).thenReturn(Optional.of(written));
        when(machineRepository.findCurrentOrganizationIds(eq(TENANT), any()))
                .thenReturn(Map.of("m-1", "org-a", "m-2", "org-b"));

        dispatcher.dispatch(brewSchedule(), RUN_AT, List.of("m-1", "m-2"));

        verify(actionResultRepository).save(written);
        assertThat(written.getMachineIds()).containsExactly("m-1", "m-2");
        assertThat(written.getTotalMachineCount()).isEqualTo(2);
        assertThat(written.getOrganizationIds()).containsExactly("org-a", "org-b");
        assertThat(written.getStatus()).isEqualTo(SoftwareActionStatus.SCHEDULED);
        assertThat(written.getDispatchedAt()).isNotNull();
    }

    private void givenBrewMacs(String... machineIds) {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machineRepository.findByTenantIdAndMachineIdIn(eq(TENANT), any()))
                .thenReturn(Arrays.stream(machineIds).map(id -> machine(id, OsType.MAC_OS)).toList());
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-install", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(brewScript()));
    }

    private static SoftwareSchedule brewSchedule() {
        return SoftwareSchedule.builder()
                .id("ss-1").tenantId(TENANT).createdBy("user-1").action(SoftwareAction.INSTALL)
                .packages(List.of(SoftwareSchedulePackage.builder()
                        .packageManager(PackageManagerType.BREW).packageName("slack").brewPackageType(BrewPackageType.CASK)
                        .build()))
                .build();
    }

    private static RunningExecutionRows rowFor(List<RunningExecutionRows> rows, String packageName) {
        return rows.stream().filter(r -> packageName.equals(r.getPackageName())).findFirst().orElseThrow();
    }

    private static Script brewScript() {
        return script("brew-install-id", OsType.MAC_OS);
    }

    private static Script script(String id, OsType supported) {
        return Script.builder()
                .id(id).type(ScriptType.SOFTWARE)
                .scriptBody("run \"$@\"").shell(ScriptShell.BASH)
                .privilegeLevel(PrivilegeLevel.USER).defaultTimeoutSeconds(1800)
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
