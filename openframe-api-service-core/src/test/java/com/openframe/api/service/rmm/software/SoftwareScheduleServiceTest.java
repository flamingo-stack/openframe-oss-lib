package com.openframe.api.service.rmm.software;

import com.openframe.api.dto.rmm.software.CreateSoftwareScheduleInput;
import com.openframe.api.dto.rmm.software.PackageUpdateSettingsInput;
import com.openframe.api.dto.rmm.software.SoftwareAutoUpdateInput;
import com.openframe.api.dto.rmm.software.SoftwareSchedulePackageInput;
import com.openframe.api.dto.rmm.software.SoftwareScheduleResponse;
import com.openframe.api.dto.rmm.software.UpdateSoftwareScheduleInput;
import com.openframe.api.service.rmm.software.SoftwareScheduleService;
import com.openframe.audit.AuditRecorder;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageCatalogEntry;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceCriteria;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import com.openframe.data.document.rmm.schedule.ScheduleTimeReference;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.schedule.SoftwareScheduleMachineAssigned;
import com.openframe.data.document.rmm.schedule.SoftwareSchedulePackage;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.repository.rmm.SoftwareScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.ScheduleMutationTransaction;
import com.openframe.data.service.rmm.SoftwareScheduleTargetResolver;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.publishing.transaction.MongoTransactionRunner.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SoftwareScheduleServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String SCHEDULE_ID = "65f4a8000000000000000001";
    private static final String ACTOR = "andrii@flamingo.cx";
    private static final List<ScriptStatus> UNIQUE_STATUSES =
            List.of(ScriptStatus.ACTIVE, ScriptStatus.ARCHIVED);
    private static final String CHOCO_DISABLED = "Package manager is disabled: CHOCO";

    private SoftwareScheduleRepository scheduleRepository;
    private SoftwareScheduleMachineAssignedRepository assignedRepository;
    private SoftwareScheduleTargetResolver targetResolver;
    private TenantIdProvider tenantIdProvider;
    private PackageManagerAvailability packageManagerAvailability;
    private SoftwareInventoryService softwareInventoryService;
    private MachineRepository machineRepository;
    private ScheduleMutationTransaction transaction;
    private SoftwareScheduleService service;

    private CreateSoftwareScheduleInput createInput;

    @BeforeEach
    void setUp() {
        scheduleRepository = mock(SoftwareScheduleRepository.class);
        assignedRepository = mock(SoftwareScheduleMachineAssignedRepository.class);
        targetResolver = mock(SoftwareScheduleTargetResolver.class);
        tenantIdProvider = mock(TenantIdProvider.class);
        packageManagerAvailability = mock(PackageManagerAvailability.class);
        softwareInventoryService = mock(SoftwareInventoryService.class);
        machineRepository = mock(MachineRepository.class);
        transaction = mock(ScheduleMutationTransaction.class);
        when(transaction.run(any())).thenAnswer(invocation -> invocation.<Transaction<?>>getArgument(0).execute());
        service = new SoftwareScheduleService(scheduleRepository, assignedRepository, targetResolver, tenantIdProvider,
                packageManagerAvailability, new SoftwarePackageSelectionResolver(softwareInventoryService), machineRepository,
                transaction, mock(AuditRecorder.class));

        when(machineRepository.findOnPrimaryByTenantIdAndMachineIdIn(eq(TENANT_ID), any())).thenAnswer(invocation ->
                invocation.<Collection<String>>getArgument(1).stream().map(SoftwareScheduleServiceTest::managedMachine).toList());

        when(machineRepository.reserveForSoftwareAssignments(eq(TENANT_ID), any(), eq(DeviceStatus.CONNECTED)))
                .thenAnswer(invocation -> (long) invocation.<Collection<String>>getArgument(1).size());

        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        // Saves are identity so assertions can read back what the service built.
        when(scheduleRepository.save(any(SoftwareSchedule.class))).thenAnswer(inv -> {
            SoftwareSchedule s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(SCHEDULE_ID);
            }
            return s;
        });

        createInput = new CreateSoftwareScheduleInput();
        createInput.setName("Nightly Slack");
        createInput.setAction(SoftwareAction.INSTALL);
        createInput.setPackages(List.of(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK)));
        createInput.setStartAt(Instant.parse("2026-09-15T02:00:00Z"));
        createInput.setMachineIds(List.of("m1", "m2"));
    }

    private static SoftwareSchedulePackageInput pkg(PackageManagerType manager, String name, BrewPackageType type) {
        SoftwareSchedulePackageInput p = new SoftwareSchedulePackageInput();
        p.setPackageManager(manager);
        p.setPackageName(name);
        p.setBrewPackageType(type);
        return p;
    }

    @Test
    void createRejectsUnknownOrDeletedTargetsBeforeWriting() {
        // setup
        Machine deleted = managedMachine("m2");
        deleted.setStatus(DeviceStatus.DELETED);
        when(machineRepository.findOnPrimaryByTenantIdAndMachineIdIn(eq(TENANT_ID), any())).thenReturn(List.of(deleted));

        // execution
        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Devices must be managed by this tenant")
                .hasMessageContaining("m1")
                .hasMessageContaining("m2");

        // verifications
        verify(scheduleRepository, never()).save(any());
        verify(assignedRepository, never()).saveAll(any());
    }

    private static Machine managedMachine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setStatus(DeviceStatus.MANAGED);
        return machine;
    }

    @Test
    @DisplayName("create: SERVER schedule seeds nextRunAt=startAt and persists device assignments")
    void createServerSeedsNextRunAtAndAssignsDevices() {
        when(scheduleRepository.existsByTenantIdAndNameAndStatusIn(TENANT_ID, "Nightly Slack", UNIQUE_STATUSES))
                .thenReturn(false);

        SoftwareScheduleResponse response = service.create(createInput, ACTOR);

        ArgumentCaptor<SoftwareSchedule> captor = ArgumentCaptor.forClass(SoftwareSchedule.class);
        verify(scheduleRepository).save(captor.capture());
        SoftwareSchedule saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(saved.getTimeReference()).isEqualTo(ScheduleTimeReference.SERVER);
        assertThat(saved.getNextRunAt()).isEqualTo(Instant.parse("2026-09-15T02:00:00Z"));
        assertThat(saved.getStatus()).isEqualTo(ScriptStatus.ACTIVE);
        assertThat(saved.getCreatedBy()).isEqualTo(ACTOR);
        assertThat(saved.getPackages()).singleElement()
                .satisfies(p -> {
                    assertThat(p.getPackageName()).isEqualTo("slack");
                    assertThat(p.getBrewPackageType()).isEqualTo(BrewPackageType.CASK);
                });
        assertThat(response.getId()).isEqualTo(SCHEDULE_ID);

        verify(assignedRepository).deleteByTenantIdAndSoftwareScheduleId(TENANT_ID, SCHEDULE_ID);
        ArgumentCaptor<List<SoftwareScheduleMachineAssigned>> rows = ArgumentCaptor.forClass(List.class);
        verify(assignedRepository).saveAll(rows.capture());
        assertThat(rows.getValue()).extracting(SoftwareScheduleMachineAssigned::getMachineId)
                .containsExactly("m1", "m2");
    }

    @Test
    @DisplayName("create: a device whose agent reported no usable package manager is rejected before anything is saved")
    void createUnmanageableDeviceRejected() {
        doThrow(new BadRequestException("These devices have no supported package manager: [m2]"))
                .when(packageManagerAvailability).requireSoftwareManageable(List.of("m1", "m2"), List.of(PackageManagerType.BREW));

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("m2");
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
        verify(assignedRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("create: DEVICE_LOCAL leaves nextRunAt null (timezone-driven)")
    void createDeviceLocalNullNextRunAt() {
        createInput.setTimeReference(ScheduleTimeReference.DEVICE_LOCAL);

        service.create(createInput, ACTOR);

        ArgumentCaptor<SoftwareSchedule> captor = ArgumentCaptor.forClass(SoftwareSchedule.class);
        verify(scheduleRepository).save(captor.capture());
        assertThat(captor.getValue().getNextRunAt()).isNull();
        assertThat(captor.getValue().getTimeReference()).isEqualTo(ScheduleTimeReference.DEVICE_LOCAL);
    }

    @Test
    @DisplayName("create: duplicate name conflicts")
    void createDuplicateNameConflicts() {
        when(scheduleRepository.existsByTenantIdAndNameAndStatusIn(TENANT_ID, "Nightly Slack", UNIQUE_STATUSES))
                .thenReturn(true);

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(ConflictException.class);
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    @DisplayName("create: off-grid startAt is rejected")
    void createOffGridRejected() {
        createInput.setStartAt(Instant.parse("2026-09-15T02:07:00Z"));

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class);
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    @DisplayName("create: repeat that is not a whole slot is rejected")
    void createBadRepeatRejected() {
        createInput.setRepeat(1000L);

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("create: a brew package without a type is rejected, a winget one needs none")
    void createBrewWithoutTypeRejected() {
        createInput.setPackages(List.of(pkg(PackageManagerType.WINGET, "vscode", null), pkg(PackageManagerType.BREW, "slack", null)));

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("[slack]");
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    void create_adoptAction_badRequestAndNothingSaved() {
        // setup
        createInput.setAction(SoftwareAction.ADOPT);

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> service.create(createInput, ACTOR));

        // verifications
        assertThat(refused.getMessage()).isEqualTo("ADOPT is not a bundle or schedule action: use adoptSoftware");
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
    }

    @Test
    void update_adoptAction_badRequestAndNothingSaved() {
        // setup
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existingActive()));
        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Renamed");
        input.setAction(SoftwareAction.ADOPT);
        input.setPackages(List.of(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK)));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> service.update(input, ACTOR));

        // verifications
        assertThat(refused.getMessage()).isEqualTo("ADOPT is not a bundle or schedule action: use adoptSoftware");
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
    }

    @Test
    @DisplayName("update: a brew package without a type is rejected")
    void updateBrewWithoutTypeRejected() {
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existingActive()));
        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Renamed");
        input.setAction(SoftwareAction.UPDATE);
        input.setPackages(List.of(pkg(PackageManagerType.BREW, "slack", null)));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));

        assertThatThrownBy(() -> service.update(input, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("[slack]");
        verify(scheduleRepository, never()).save(any());
    }

    @Test
    @DisplayName("create: empty machineIds clears assignment without saving rows")
    void createNoDevices() {
        createInput.setMachineIds(List.of());

        service.create(createInput, ACTOR);

        verify(assignedRepository).deleteByTenantIdAndSoftwareScheduleId(TENANT_ID, SCHEDULE_ID);
        verify(assignedRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("update: null machineIds leaves the assignment untouched")
    void updateKeepsDevicesWhenMachineIdsNull() {
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        when(scheduleRepository.existsByTenantIdAndNameAndIdNotAndStatusIn(
                eq(TENANT_ID), anyString(), eq(SCHEDULE_ID), eq(UNIQUE_STATUSES))).thenReturn(false);

        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Renamed");
        input.setAction(SoftwareAction.UPDATE);
        input.setPackages(List.of(pkg(PackageManagerType.WINGET, "vscode", null)));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));
        input.setMachineIds(null);

        service.update(input, ACTOR);

        verify(scheduleRepository).save(any(SoftwareSchedule.class));
        verify(assignedRepository, never()).deleteByTenantIdAndSoftwareScheduleId(anyString(), anyString());
        verify(assignedRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("delete: soft-deletes by flipping status to DELETED")
    void deleteSoftDeletes() {
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));

        String id = service.delete(SCHEDULE_ID);

        assertThat(id).isEqualTo(SCHEDULE_ID);
        assertThat(existing.getStatus()).isEqualTo(ScriptStatus.DELETED);
        verify(scheduleRepository).save(existing);
    }

    @Test
    @DisplayName("get: a soft-deleted schedule is invisible (NotFound)")
    void getDeletedThrows() {
        SoftwareSchedule deleted = existingActive();
        deleted.setStatus(ScriptStatus.DELETED);
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(deleted));

        assertThatThrownBy(() -> service.get(SCHEDULE_ID)).isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("setDeviceCriteria: switches the schedule to CRITERIA and stores the rule")
    void setDeviceCriteria_switchesToCriteria() {
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        ScheduleDeviceCriteria criteria = ScheduleDeviceCriteria.builder()
                .organizationIds(List.of("org-1")).build();

        service.setDeviceCriteria(SCHEDULE_ID, criteria, ACTOR);

        ArgumentCaptor<SoftwareSchedule> saved = ArgumentCaptor.forClass(SoftwareSchedule.class);
        verify(scheduleRepository).save(saved.capture());
        assertThat(saved.getValue().getSelectionMode()).isEqualTo(ScheduleDeviceSelectionMode.CRITERIA);
        assertThat(saved.getValue().getDeviceCriteria()).isEqualTo(criteria);
    }

    @Test
    @DisplayName("getMachineIds: delegates to the target resolver (CRITERIA resolved live)")
    void getMachineIds_delegatesToResolver() {
        SoftwareSchedule existing = existingActive();
        existing.setSelectionMode(ScheduleDeviceSelectionMode.CRITERIA);
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        when(targetResolver.resolveMachineIds(existing)).thenReturn(List.of("m-7", "m-8"));

        assertThat(service.getMachineIds(SCHEDULE_ID)).containsExactly("m-7", "m-8");
    }

    @Test
    @DisplayName("create UPDATE: the update settings and auto-update are stored and returned, a forced install keeps no deadline")
    void createUpdateStoresAndReturnsSettings() {
        when(scheduleRepository.existsByTenantIdAndNameAndStatusIn(TENANT_ID, "Nightly Slack", UNIQUE_STATUSES))
                .thenReturn(false);
        createInput.setAction(SoftwareAction.UPDATE);
        createInput.setUpdateSettings(settingsInput(PackageUpdateMode.FORCE, 3_600L, 60));
        SoftwareAutoUpdateInput autoUpdate = new SoftwareAutoUpdateInput();
        autoUpdate.setEnabled(true);
        createInput.setAutoUpdate(autoUpdate);

        SoftwareScheduleResponse response = service.create(createInput, ACTOR);

        ArgumentCaptor<SoftwareSchedule> captor = ArgumentCaptor.forClass(SoftwareSchedule.class);
        verify(scheduleRepository).save(captor.capture());
        SoftwareSchedule saved = captor.getValue();
        assertThat(saved.getUpdateSettings().getMode()).isEqualTo(PackageUpdateMode.FORCE);
        assertThat(saved.getUpdateSettings().getDeadlineSeconds()).isNull();
        assertThat(saved.getUpdateSettings().getCountdownSeconds()).isEqualTo(60);
        assertThat(saved.getAutoUpdate().isEnabled()).isTrue();
        assertThat(saved.getAutoUpdate().getSettings()).isNull();
        assertThat(response.getUpdateSettings()).isEqualTo(saved.getUpdateSettings());
        assertThat(response.getAutoUpdate()).isEqualTo(saved.getAutoUpdate());
    }

    @Test
    @DisplayName("create INSTALL with update settings: rejected before anything is saved")
    void createInstallWithUpdateSettingsRejected() {
        when(scheduleRepository.existsByTenantIdAndNameAndStatusIn(TENANT_ID, "Nightly Slack", UNIQUE_STATUSES))
                .thenReturn(false);
        createInput.setUpdateSettings(settingsInput(PackageUpdateMode.WAIT, null, 300));

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("updateSettings");
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
    }

    @Test
    @DisplayName("update UPDATE without settings: the full replacement resets them to the screen's defaults, auto-update off")
    void updateWithoutSettingsResetsToDefaults() {
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        when(scheduleRepository.existsByTenantIdAndNameAndIdNotAndStatusIn(
                eq(TENANT_ID), anyString(), eq(SCHEDULE_ID), eq(UNIQUE_STATUSES))).thenReturn(false);
        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Nightly Slack");
        input.setAction(SoftwareAction.UPDATE);
        input.setPackages(List.of(pkg(PackageManagerType.WINGET, "vscode", null)));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));

        SoftwareScheduleResponse response = service.update(input, ACTOR);

        assertThat(existing.getUpdateSettings().getMode()).isEqualTo(PackageUpdateMode.WAIT);
        assertThat(existing.getUpdateSettings().getDeadlineSeconds()).isEqualTo(604_800L);
        assertThat(existing.getUpdateSettings().getCountdownSeconds()).isEqualTo(300);
        assertThat(existing.getAutoUpdate().isEnabled()).isFalse();
        assertThat(response.getUpdateSettings()).isEqualTo(existing.getUpdateSettings());
    }

    @Test
    @DisplayName("create: a package given only by its Software is stored as the package that manages the title")
    void createSoftwareIdOnlyStoresTheManagingPackage() {
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(wingetChrome());
        createInput.setAction(SoftwareAction.UPDATE);
        createInput.setPackages(List.of(bySoftware("title-7")));

        service.create(createInput, ACTOR);

        verifyPackageLookupPrecedesAssignmentTransaction();

        ArgumentCaptor<SoftwareSchedule> captor = ArgumentCaptor.forClass(SoftwareSchedule.class);
        verify(scheduleRepository).save(captor.capture());
        assertThat(captor.getValue().getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName,
                        SoftwareSchedulePackage::getBrewPackageType, SoftwareSchedulePackage::getSoftwareId)
                .containsExactly(tuple(PackageManagerType.WINGET, "Google.Chrome", null, "title-7"));
        verify(packageManagerAvailability)
                .requireSoftwareManageable(List.of("m1", "m2"), List.of(PackageManagerType.WINGET));
    }

    @Test
    @DisplayName("update: a package given only by its Software is stored as the package that manages the title")
    void updateSoftwareIdOnlyStoresTheManagingPackage() {
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(wingetChrome());
        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Nightly Slack");
        input.setAction(SoftwareAction.UPDATE);
        input.setPackages(List.of(bySoftware("title-7")));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));

        input.setMachineIds(List.of("m1"));

        service.update(input, ACTOR);

        verifyPackageLookupPrecedesAssignmentTransaction();

        assertThat(existing.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName,
                        SoftwareSchedulePackage::getBrewPackageType, SoftwareSchedulePackage::getSoftwareId)
                .containsExactly(tuple(PackageManagerType.WINGET, "Google.Chrome", null, "title-7"));
    }

    @Test
    @DisplayName("create: a Software no package manager manages is rejected before anything is saved")
    void createSoftwareNoPackageManagesRejected() {
        when(softwareInventoryService.getManagingPackage("title-7"))
                .thenThrow(new BadRequestException("No package manager manages Adobe Acrobat"));
        createInput.setPackages(List.of(bySoftware("title-7")));

        assertThatThrownBy(() -> service.create(createInput, ACTOR))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No package manager manages Adobe Acrobat");
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
    }

    @Test
    void create_chocoPackageWhileChocoIsDisabled_badRequestAndNothingSaved() {
        // setup
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);
        createInput.setPackages(List.of(pkg(PackageManagerType.WINGET, "Google.Chrome", null),
                pkg(PackageManagerType.CHOCO, "7zip", null)));

        // execution
        BadRequestException refused =
                assertThrows(BadRequestException.class, () -> chocoDisabled.create(createInput, ACTOR));

        // verifications
        assertThat(refused.getMessage()).isEqualTo(CHOCO_DISABLED);
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
        verify(assignedRepository, never()).saveAll(any());
        verify(transaction, never()).run(any());
    }

    @Test
    void create_chocoPackageWhileChocoIsEnabled_scheduleSaved() {
        // setup
        SoftwareScheduleService chocoEnabled = serviceWithChoco(true);
        createInput.setPackages(List.of(pkg(PackageManagerType.CHOCO, "7zip", null)));

        // execution
        SoftwareScheduleResponse response = chocoEnabled.create(createInput, ACTOR);

        // verifications
        verify(scheduleRepository).save(any(SoftwareSchedule.class));
        assertThat(response.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName)
                .containsExactly(tuple(PackageManagerType.CHOCO, "7zip"));
    }

    @Test
    void create_brewAndWingetPackagesWhileChocoIsDisabled_scheduleSaved() {
        // setup
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);
        createInput.setPackages(List.of(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.WINGET, "Google.Chrome", null)));

        // execution
        SoftwareScheduleResponse response = chocoDisabled.create(createInput, ACTOR);

        // verifications
        verify(scheduleRepository).save(any(SoftwareSchedule.class));
        assertThat(response.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName)
                .containsExactly(tuple(PackageManagerType.BREW, "slack"),
                        tuple(PackageManagerType.WINGET, "Google.Chrome"));
    }

    @Test
    void update_chocoPackageWhileChocoIsDisabled_badRequestAndNothingSaved() {
        // setup
        SoftwareSchedule existing = existingWithChocoPackage();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);
        UpdateSoftwareScheduleInput input = updateInput(pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> chocoDisabled.update(input, ACTOR));

        // verifications
        assertThat(refused.getMessage()).isEqualTo(CHOCO_DISABLED);
        verify(scheduleRepository, never()).save(any(SoftwareSchedule.class));
        assertThat(existing.getName()).isEqualTo("Nightly Slack");
    }

    @Test
    void update_chocoPackageWhileChocoIsEnabled_scheduleSaved() {
        // setup
        SoftwareSchedule existing = existingActive();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoEnabled = serviceWithChoco(true);
        UpdateSoftwareScheduleInput input = updateInput(pkg(PackageManagerType.CHOCO, "7zip", null));

        // execution
        chocoEnabled.update(input, ACTOR);

        // verifications
        verify(scheduleRepository).save(existing);
        assertThat(existing.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName)
                .containsExactly(tuple(PackageManagerType.CHOCO, "7zip"));
    }

    @Test
    void update_chocoPackageReplacedByWingetWhileChocoIsDisabled_scheduleSaved() {
        // setup
        SoftwareSchedule existing = existingWithChocoPackage();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);
        UpdateSoftwareScheduleInput input = updateInput(pkg(PackageManagerType.BREW, "slack", BrewPackageType.CASK),
                pkg(PackageManagerType.WINGET, "7zip.7zip", null));

        // execution
        chocoDisabled.update(input, ACTOR);

        // verifications
        verify(scheduleRepository).save(existing);
        assertThat(existing.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName)
                .containsExactly(tuple(PackageManagerType.BREW, "slack"), tuple(PackageManagerType.WINGET, "7zip.7zip"));
    }

    @Test
    void get_scheduleWithAChocoPackageWhileChocoIsDisabled_returned() {
        // setup
        SoftwareSchedule existing = existingWithChocoPackage();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);

        // execution
        SoftwareScheduleResponse response = chocoDisabled.get(SCHEDULE_ID);

        // verifications
        assertThat(response.getPackages())
                .extracting(SoftwareSchedulePackage::getPackageManager, SoftwareSchedulePackage::getPackageName)
                .containsExactly(tuple(PackageManagerType.CHOCO, "7zip"));
    }

    @Test
    void archive_scheduleWithAChocoPackageWhileChocoIsDisabled_archived() {
        // setup
        SoftwareSchedule existing = existingWithChocoPackage();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);

        // execution
        SoftwareScheduleResponse response = chocoDisabled.archive(SCHEDULE_ID);

        // verifications
        assertThat(response.getStatus()).isEqualTo(ScriptStatus.ARCHIVED);
        verify(scheduleRepository).save(existing);
    }

    @Test
    void delete_scheduleWithAChocoPackageWhileChocoIsDisabled_softDeleted() {
        // setup
        SoftwareSchedule existing = existingWithChocoPackage();
        when(scheduleRepository.findByTenantIdAndId(TENANT_ID, SCHEDULE_ID)).thenReturn(Optional.of(existing));
        SoftwareScheduleService chocoDisabled = serviceWithChoco(false);

        // execution
        chocoDisabled.delete(SCHEDULE_ID);

        // verifications
        assertThat(existing.getStatus()).isEqualTo(ScriptStatus.DELETED);
        verify(scheduleRepository).save(existing);
    }

    private SoftwareScheduleService serviceWithChoco(boolean chocoEnabled) {
        PackageManagerProperties properties = new PackageManagerProperties();
        properties.setChocoEnabled(chocoEnabled);
        PackageManagerAvailability availability =
                new PackageManagerAvailability(properties, machineRepository, tenantIdProvider);
        return new SoftwareScheduleService(scheduleRepository, assignedRepository, targetResolver, tenantIdProvider,
                availability, new SoftwarePackageSelectionResolver(softwareInventoryService), machineRepository,
                transaction, mock(AuditRecorder.class));
    }

    private static UpdateSoftwareScheduleInput updateInput(SoftwareSchedulePackageInput... packages) {
        UpdateSoftwareScheduleInput input = new UpdateSoftwareScheduleInput();
        input.setId(SCHEDULE_ID);
        input.setName("Renamed");
        input.setAction(SoftwareAction.INSTALL);
        input.setPackages(List.of(packages));
        input.setStartAt(Instant.parse("2026-09-16T03:30:00Z"));
        return input;
    }

    private static SoftwareSchedule existingWithChocoPackage() {
        SoftwareSchedule schedule = existingActive();
        schedule.setPackages(List.of(SoftwareSchedulePackage.builder()
                .packageManager(PackageManagerType.CHOCO).packageName("7zip").build()));
        return schedule;
    }

    private void verifyPackageLookupPrecedesAssignmentTransaction() {
        InOrder order = inOrder(softwareInventoryService, transaction);
        order.verify(softwareInventoryService).getManagingPackage("title-7");
        order.verify(transaction).run(any());
    }

    private static SoftwareSchedulePackageInput bySoftware(String softwareId) {
        SoftwareSchedulePackageInput p = new SoftwareSchedulePackageInput();
        p.setSoftwareId(softwareId);
        return p;
    }

    private static PackageCatalogEntry wingetChrome() {
        return PackageCatalogEntry.builder().manager(PackageManagerType.WINGET).packageId("Google.Chrome").build();
    }

    private static PackageUpdateSettingsInput settingsInput(PackageUpdateMode mode, Long deadlineSeconds, int countdownSeconds) {
        PackageUpdateSettingsInput input = new PackageUpdateSettingsInput();
        input.setMode(mode);
        input.setDeadlineSeconds(deadlineSeconds);
        input.setCountdownSeconds(countdownSeconds);
        return input;
    }

    private static SoftwareSchedule existingActive() {
        return SoftwareSchedule.builder()
                .id(SCHEDULE_ID).tenantId(TENANT_ID).name("Nightly Slack")
                .action(SoftwareAction.INSTALL)
                .timeReference(ScheduleTimeReference.SERVER)
                .startAt(Instant.parse("2026-09-15T02:00:00Z"))
                .status(ScriptStatus.ACTIVE)
                .build();
    }
}
