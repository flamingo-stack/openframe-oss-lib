package com.openframe.client.service.rmm;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.auth.AgentAudit.AutoUpdateOrder;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.ExecutionSource;
import com.openframe.data.document.rmm.script.PrivilegeLevel;
import com.openframe.data.document.rmm.script.RunningExecutionRows;
import com.openframe.data.document.rmm.script.Script;
import com.openframe.data.document.rmm.script.ScriptType;
import com.openframe.data.document.rmm.software.PackageAutoUpdatePolicy;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.nats.packageupdate.PackageAutoUpdateWithdrawal;
import com.openframe.data.nats.packageupdate.PackageUpdateDispatchService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.PackageAutoUpdatePolicyRepository;
import com.openframe.data.repository.rmm.ScriptRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.BrewPackageManagerHandler;
import com.openframe.data.service.rmm.software.PackageCatalogVersions;
import com.openframe.data.service.rmm.software.PackageManagerRegistry;
import com.openframe.data.nats.packageupdate.PackageUpdateEligibilityService;
import com.openframe.data.service.rmm.software.WingetPackageManagerHandler;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.answerVoid;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PackageAutoUpdateTriggerTest {

    private static final String TENANT = "t-1";
    private static final String LATEST = "152.0.7977.65";
    private static final String JOB = SoftwareExecutionId.forAutoUpdate(TENANT, PackageManagerType.BREW, "google-chrome", LATEST);
    private static final PackageUpdateSettings WAIT = PackageUpdateSettings.builder()
            .mode(PackageUpdateMode.WAIT).deadlineSeconds(604_800L).countdownSeconds(300).build();
    private static final PackageUpdateSettings FORCE = PackageUpdateSettings.builder()
            .mode(PackageUpdateMode.FORCE).countdownSeconds(60).build();

    private final PackageAutoUpdatePolicyRepository policyRepository = mock(PackageAutoUpdatePolicyRepository.class);
    private final PackageCatalogVersions catalogVersions = mock(PackageCatalogVersions.class);
    private final PackageUpdateEligibilityService eligibility = mock(PackageUpdateEligibilityService.class);
    private final ScriptRepository scriptRepository = mock(ScriptRepository.class);
    private final SoftwareActionResultRepository actionResultRepository = mock(SoftwareActionResultRepository.class);
    private final PackageUpdateDispatchService dispatchService = mock(PackageUpdateDispatchService.class);
    private final DeliveryTracker deliveryTracker = mock(DeliveryTracker.class);
    private final TenantIdProvider tenantIdProvider = mock(TenantIdProvider.class);
    private final MachinePlatformResolver machinePlatformResolver = mock(MachinePlatformResolver.class);
    private final MachineRepository machineRepository = mock(MachineRepository.class);
    private final AgentAudit agentAudit = mock(AgentAudit.class);

    private final PackageAutoUpdateTrigger trigger = new PackageAutoUpdateTrigger(policyRepository, catalogVersions,
            eligibility,
            new PackageManagerRegistry(List.of(new BrewPackageManagerHandler(), new WingetPackageManagerHandler())),
            scriptRepository, actionResultRepository, dispatchService, new PackageAutoUpdateWithdrawal(deliveryTracker), tenantIdProvider,
            machinePlatformResolver, agentAudit, machineRepository);

    @BeforeEach
    void setUp() {
        doAnswer(answerVoid((Object _, Runnable order) -> order.run())).when(agentAudit).orderAutoUpdate(any(), any());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
        when(machinePlatformResolver.supporting(anyList(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(catalogVersions.hasLatest(PackageManagerType.BREW, "google-chrome", BrewPackageType.CASK)).thenReturn(true);
        when(catalogVersions.latest(PackageManagerType.BREW, "google-chrome", BrewPackageType.CASK)).thenReturn(LATEST);
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__brew-update", ScriptType.SOFTWARE))
                .thenReturn(Optional.of(Script.builder().id("brew-update-id").privilegeLevel(PrivilegeLevel.USER)
                        .defaultTimeoutSeconds(1800).build()));
        when(actionResultRepository.findByTenantIdAndExecutionId(TENANT, JOB)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("a device that cannot run the package's manager is not offered to the order at all")
    void deviceThatCannotRunTheManager_neverOrdered() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(
                chrome("p1", "m1", "151.0.7922.98", WAIT),
                chrome("p2", "m2", "151.0.7922.98", WAIT)));
        when(machinePlatformResolver.supporting(List.of("m1", "m2"), PackageManagerType.BREW)).thenReturn(List.of("m1"));
        when(eligibility.eligibleConnectedMachines(SoftwareAction.UPDATE, List.of("m1"))).thenReturn(Set.of("m1"));
        when(dispatchService.dispatchAutoUpdate(any(), any(), any())).thenReturn("req-new");

        trigger.run();

        ArgumentCaptor<RunningExecutionRows> rows = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(dispatchService).dispatchAutoUpdate(rows.capture(), any(), any());
        assertThat(rows.getValue().getMachineIds()).containsExactly("m1");
    }

    @Test
    @DisplayName("a new catalog version: one AUTO_UPDATE job, an AUTO order to the outdated devices, their policies marked")
    void newVersion_ordersOutdatedDevices() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(
                chrome("p1", "m1", "151.0.7922.98", WAIT),
                chrome("p2", "m2", "151.0.7922.98", WAIT),
                chrome("p3", "m3", LATEST, WAIT)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of("m1", "m2"));
        when(dispatchService.dispatchAutoUpdate(any(), any(), any())).thenReturn("req-new");

        trigger.run();

        ArgumentCaptor<SoftwareActionResult> job = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(actionResultRepository).save(job.capture());
        assertThat(job.getValue()).satisfies(row -> {
            assertThat(row.getId()).isEqualTo(JOB);
            assertThat(row.getKind()).isEqualTo(SoftwareActionKind.AUTO_UPDATE);
            assertThat(row.getAction()).isEqualTo(SoftwareAction.UPDATE);
            assertThat(row.getVersion()).isEqualTo(LATEST);
            assertThat(row.getMachineIds()).containsExactly("m1", "m2");
            assertThat(row.getTotalMachineCount()).isEqualTo(2);
            assertThat(row.getInitiatedBy()).isNull();
        });
        ArgumentCaptor<RunningExecutionRows> order = ArgumentCaptor.forClass(RunningExecutionRows.class);
        verify(dispatchService).dispatchAutoUpdate(order.capture(), eq(BrewPackageType.CASK), eq(WAIT));
        assertThat(order.getValue()).satisfies(rows -> {
            assertThat(rows.getExecutionId()).isEqualTo(JOB);
            assertThat(rows.getMachineIds()).containsExactly("m1", "m2");
            assertThat(rows.getSource()).isEqualTo(ExecutionSource.PACKAGE_AUTO_UPDATE);
            assertThat(rows.getSoftwareAction()).isEqualTo(SoftwareAction.UPDATE);
            assertThat(rows.getScriptId()).isEqualTo("brew-update-id");
        });
        verify(policyRepository).markOrdered(List.of("p1", "p2"), LATEST, "req-new");
        AutoUpdateOrder auditedOrder = new AutoUpdateOrder(TENANT, JOB, "google-chrome", LATEST, List.of("m1", "m2"));
        verify(agentAudit).orderAutoUpdate(eq(auditedOrder), any());
    }

    @Test
    @DisplayName("every device already on the catalog version: nothing is ordered")
    void upToDate_nothingOrdered() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(chrome("p1", "m1", LATEST, WAIT)));

        trigger.run();

        verifyNoInteractions(eligibility, actionResultRepository, dispatchService);
    }

    @Test
    @DisplayName("a package the catalog does not carry (Chocolatey): nothing is ordered")
    void notInCatalog_nothingOrdered() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(PackageAutoUpdatePolicy.builder()
                .id("p1").tenantId(TENANT).machineId("m1").packageManager(PackageManagerType.CHOCO)
                .packageName("googlechrome").enabled(true).build()));
        when(catalogVersions.hasLatest(PackageManagerType.CHOCO, "googlechrome", null)).thenReturn(false);

        trigger.run();

        verifyNoInteractions(eligibility, actionResultRepository, dispatchService);
    }

    @Test
    @DisplayName("an update script missing for the tenant fails that package only: no job, no order, the next package still runs")
    void updateScriptNotSeeded_failsThatPackageOnly() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(
                PackageAutoUpdatePolicy.builder().id("p0").tenantId(TENANT).machineId("m0")
                        .packageManager(PackageManagerType.WINGET).packageName("Google.Chrome").enabled(true).build(),
                chrome("p1", "m1", "151", WAIT)));
        when(catalogVersions.hasLatest(PackageManagerType.WINGET, "Google.Chrome", null)).thenReturn(true);
        when(catalogVersions.latest(PackageManagerType.WINGET, "Google.Chrome", null)).thenReturn("142.0.7444.60");
        when(scriptRepository.findByTenantIdAndNameAndType(TENANT, "__software__winget-update", ScriptType.SOFTWARE))
                .thenReturn(Optional.empty());
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection()))
                .thenReturn(Set.of("m0", "m1"));

        trigger.run();

        verify(policyRepository, never()).markOrdered(eq(List.of("p0")), eq("142.0.7444.60"), any());
        verify(dispatchService).dispatchAutoUpdate(any(), eq(BrewPackageType.CASK), eq(WAIT));
        verify(policyRepository).markOrdered(eq(List.of("p1")), eq(LATEST), any());
    }

    @Test
    @DisplayName("a device whose agent cannot take the order, or that is no longer connected, is neither ordered nor marked")
    void ineligibleDevice_leftForLater() {
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(chrome("p1", "m1", "151", WAIT)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of());

        trigger.run();

        verify(dispatchService, never()).dispatchAutoUpdate(any(), any(), any());
        verify(policyRepository, never()).markOrdered(any(), any(), any());
    }

    @Test
    @DisplayName("what the engine still holds of the previous order is withdrawn before the new one, so a retry of it cannot replace the new order on the agent")
    void newVersion_withdrawsThePreviousOrderFirst() {
        PackageAutoUpdatePolicy previous = chrome("p1", "m1", "151", WAIT);
        previous.setRequestId("req-old");
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(previous, chrome("p2", "m2", "151", WAIT)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of("m1", "m2"));

        trigger.run();

        InOrder order = inOrder(deliveryTracker, dispatchService);
        order.verify(deliveryTracker).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-old"), eq("m1"), any());
        order.verify(deliveryTracker).cancel(eq(DeliveryType.PACKAGE_UPDATE), eq("req-old:deadline"), eq("m1"), any());
        order.verify(dispatchService).dispatchAutoUpdate(any(), any(), any());
        verify(deliveryTracker, times(2)).cancel(any(), any(), any(), any());   // p2 was never ordered: nothing to withdraw
    }

    @Test
    @DisplayName("a device not ordered in this pass keeps what the engine holds for it")
    void ineligibleDevice_keepsItsPreviousOrder() {
        PackageAutoUpdatePolicy previous = chrome("p1", "m1", "151", WAIT);
        previous.setRequestId("req-old");
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(previous));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of());

        trigger.run();

        verifyNoInteractions(deliveryTracker);
    }

    @Test
    @DisplayName("devices that reach a version later join its job; devices with other settings get their own order")
    void laterDevicesJoinTheJob_settingsGroupsOrderedApart() {
        SoftwareActionResult existing = SoftwareActionResult.builder()
                .id(JOB).tenantId(TENANT).executionId(JOB).kind(SoftwareActionKind.AUTO_UPDATE)
                .machineIds(List.of("m1")).totalMachineCount(1).build();
        when(actionResultRepository.findByTenantIdAndExecutionId(TENANT, JOB)).thenReturn(Optional.of(existing));
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(
                chrome("p2", "m2", "151", WAIT),
                chrome("p3", "m3", null, FORCE)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of("m2", "m3"));

        trigger.run();

        ArgumentCaptor<SoftwareActionResult> job = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(actionResultRepository).save(job.capture());
        assertThat(job.getValue().getMachineIds()).containsExactly("m1", "m2", "m3");
        assertThat(job.getValue().getTotalMachineCount()).isEqualTo(3);
        verify(dispatchService, times(2)).dispatchAutoUpdate(any(), eq(BrewPackageType.CASK), any());
        verify(dispatchService).dispatchAutoUpdate(any(), any(), eq(WAIT));
        verify(dispatchService).dispatchAutoUpdate(any(), any(), eq(FORCE));
        verify(policyRepository).markOrdered(eq(List.of("p2")), eq(LATEST), any());
        verify(policyRepository).markOrdered(eq(List.of("p3")), eq(LATEST), any());
    }

    @Test
    @DisplayName("devices joining a job add their customers; the customers already on the job are kept, not read again")
    void laterDevicesJoinTheJob_addTheirCustomersOnly() {
        SoftwareActionResult existing = SoftwareActionResult.builder()
                .id(JOB).tenantId(TENANT).executionId(JOB).kind(SoftwareActionKind.AUTO_UPDATE)
                .machineIds(List.of("m1")).organizationIds(List.of("org-old")).totalMachineCount(1).build();
        when(actionResultRepository.findByTenantIdAndExecutionId(TENANT, JOB)).thenReturn(Optional.of(existing));
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(chrome("p2", "m2", "151", WAIT)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of("m2"));
        stubCurrentCustomers(Map.of("m1", "org-now", "m2", "org-b"));

        trigger.run();

        ArgumentCaptor<SoftwareActionResult> job = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(actionResultRepository).save(job.capture());
        assertThat(job.getValue().getOrganizationIds()).containsExactly("org-b", "org-old");
        verify(machineRepository).findCurrentOrganizationIds(TENANT, List.of("m2"));
    }

    @Test
    @DisplayName("a job written before the stamp gets the customers of all its devices when a device joins")
    void unstampedJob_getsTheCustomersOfAllItsDevices() {
        SoftwareActionResult existing = SoftwareActionResult.builder()
                .id(JOB).tenantId(TENANT).executionId(JOB).kind(SoftwareActionKind.AUTO_UPDATE)
                .machineIds(List.of("m1")).totalMachineCount(1).build();
        when(actionResultRepository.findByTenantIdAndExecutionId(TENANT, JOB)).thenReturn(Optional.of(existing));
        when(policyRepository.findByTenantIdAndEnabledTrue(TENANT)).thenReturn(List.of(chrome("p2", "m2", "151", WAIT)));
        when(eligibility.eligibleConnectedMachines(eq(SoftwareAction.UPDATE), anyCollection())).thenReturn(Set.of("m2"));
        stubCurrentCustomers(Map.of("m1", "org-a", "m2", "org-b"));

        trigger.run();

        ArgumentCaptor<SoftwareActionResult> job = ArgumentCaptor.forClass(SoftwareActionResult.class);
        verify(actionResultRepository).save(job.capture());
        assertThat(job.getValue().getOrganizationIds()).containsExactly("org-a", "org-b");
    }

    private void stubCurrentCustomers(Map<String, String> customerByMachine) {
        when(machineRepository.findCurrentOrganizationIds(eq(TENANT), anyCollection())).thenAnswer(invocation -> {
            Collection<String> machineIds = invocation.getArgument(1);
            Map<String, String> found = new HashMap<>();
            machineIds.stream().filter(customerByMachine::containsKey)
                    .forEach(machineId -> found.put(machineId, customerByMachine.get(machineId)));
            return found;
        });
    }

    private static PackageAutoUpdatePolicy chrome(String id, String machineId, String lastVersion,
                                                  PackageUpdateSettings settings) {
        return PackageAutoUpdatePolicy.builder()
                .id(id).tenantId(TENANT).machineId(machineId)
                .packageManager(PackageManagerType.BREW).packageName("google-chrome").brewPackageType(BrewPackageType.CASK)
                .enabled(true).settings(settings).lastVersion(lastVersion)
                .build();
    }
}
