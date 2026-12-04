package com.openframe.api.service.rmm.software;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.api.dto.rmm.software.CreateSoftwareScheduleInput;
import com.openframe.api.dto.rmm.software.PackageUpdateSettingsInput;
import com.openframe.api.dto.rmm.software.SoftwareAutoUpdateInput;
import com.openframe.api.dto.rmm.software.SoftwareBundleResponse;
import com.openframe.api.dto.rmm.software.SoftwareBundleScheduleInput;
import com.openframe.api.dto.rmm.software.SoftwarePackageInput;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.dto.rmm.software.SoftwareScheduleResponse;
import com.openframe.api.dto.rmm.software.SubmitSoftwareBundleInput;
import com.openframe.api.dto.rmm.software.TurnOnSoftwareAutoUpdateInput;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageCatalogEntry;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareActionKind;
import com.openframe.data.document.rmm.software.SoftwareActionResult;
import com.openframe.data.document.rmm.software.SoftwareActionStatus;
import com.openframe.data.document.rmm.software.SoftwareBundle;
import com.openframe.data.document.rmm.software.SoftwareBundleMode;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.rmm.software.SoftwareBundleStatus;
import com.openframe.data.document.rmm.software.SoftwareExecutionId;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.SoftwareActionResultRepository;
import com.openframe.data.repository.rmm.SoftwareBundleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareBundleRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.MachinePlatformResolver;
import com.openframe.data.service.rmm.software.PackageCatalogVersions;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.openframe.data.document.audit.AuditAction.SOFTWARE_UPDATE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_INSTALL;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SoftwareBundleServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "user-1";
    private static final String BUNDLE_ID = "b1";
    private static final long RECONNECT_WINDOW = 604800L;
    private static final PackageUpdateSettings AUTO_UPDATE_SETTINGS = PackageUpdateSettings.builder()
            .mode(PackageUpdateMode.WAIT).deadlineSeconds(3600L).countdownSeconds(120).build();
    private static final PackageCatalogEntry WINGET_CHROME = PackageCatalogEntry.builder()
            .manager(PackageManagerType.WINGET).packageId("Google.Chrome").build();
    private static final PackageCatalogEntry CHOCO_SEVEN_ZIP = PackageCatalogEntry.builder()
            .manager(PackageManagerType.CHOCO).packageId("7zip").build();
    private static final String CHOCO_DISABLED = "Package manager is disabled: CHOCO";
    private static final Instant NIGHTLY_START = Instant.parse("2026-09-15T02:00:00Z");

    @Mock private SoftwareBundleRepository bundleRepository;
    @Mock private SoftwareBundleOnlineDispatchRepository onlineDispatchRepository;
    @Mock private SoftwareScheduleService softwareScheduleService;
    @Mock private SoftwareActionResultRepository softwareActionResultRepository;
    @Mock private MachinePlatformResolver machinePlatformResolver;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private PackageManagerAvailability packageManagerAvailability;
    @Mock private SoftwareInventoryService softwareInventoryService;
    @Mock private PackageCatalogVersions packageCatalogVersions;
    @Mock private MachineRepository machineRepository;

    @Captor private ArgumentCaptor<SoftwareBundle> softwareBundleCaptor;
    @Captor private ArgumentCaptor<List<SoftwareActionResult>> softwareActionResultsCaptor;

    private AuditedMethodRunner auditedMethodRunner;
    private SoftwareBundleService service;

    @BeforeEach
    void setUp() {
        auditedMethodRunner = mock(AuditedMethodRunner.class, CALLS_REAL_METHODS);
        service = new SoftwareBundleService(bundleRepository, onlineDispatchRepository, softwareScheduleService,
                softwareActionResultRepository, machinePlatformResolver, tenantIdProvider, packageManagerAvailability,
                new SoftwarePackageSelectionResolver(softwareInventoryService), softwareInventoryService,
                packageCatalogVersions, auditedMethodRunner);
        ReflectionTestUtils.setField(service, "pendingTtl", Duration.ofHours(1));
        ReflectionTestUtils.setField(service, "scheduleReconnectWindowSeconds", RECONNECT_WINDOW);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
    }

    @Test
    @DisplayName("delete: a PENDING bundle is removed")
    void delete_pending_ok() {
        SoftwareBundle pending = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(pending));

        assertThat(service.delete(BUNDLE_ID, USER)).isTrue();
        verify(bundleRepository).delete(pending);
    }

    @Test
    @DisplayName("delete: a COMPLETED bundle returns false and is left untouched (history is immutable)")
    void delete_completed_returnsFalseUntouched() {
        SoftwareBundle completed = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        completed.setStatus(SoftwareBundleStatus.COMPLETED);
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(completed));

        assertThat(service.delete(BUNDLE_ID, USER)).isFalse();
        verify(bundleRepository, never()).delete(any());
    }

    @Test
    @DisplayName("delete: an unknown/already-reaped id returns true (idempotent, never throws)")
    void delete_unknown_returnsTrue() {
        when(bundleRepository.findByTenantIdAndId(TENANT, "gone")).thenReturn(Optional.empty());

        assertThat(service.delete("gone", USER)).isTrue();
        verify(bundleRepository, never()).delete(any());
    }

    @Test
    @DisplayName("submit NOW: validates, arms sentinels, fills one executionId per package, marks COMPLETED")
    void submit_now_ok() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1", "m2"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any()))
                .thenReturn(java.util.Map.of("m1", OsType.MAC_OS, "m2", OsType.MAC_OS));
        when(onlineDispatchRepository.findByTenantIdAndMachineIdAndBundleId(eq(TENANT), anyString(), eq(BUNDLE_ID)))
                .thenReturn(Optional.empty());

        SoftwareBundleResponse res = service.submit(submitInput(brewPkg("slack"), brewPkg("chrome")), USER);

        assertThat(auditedCall().action()).isEqualTo(SOFTWARE_INSTALL);

        verify(onlineDispatchRepository, times(2)).save(any());
        ArgumentCaptor<SoftwareBundle> saved = ArgumentCaptor.forClass(SoftwareBundle.class);
        verify(bundleRepository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
        assertThat(saved.getValue().getExecutionIds()).hasSize(2);
        assertThat(saved.getValue().getExpireAt()).isNull();
        assertThat(res.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SoftwareActionResult>> results = ArgumentCaptor.forClass(List.class);
        verify(softwareActionResultRepository).saveAll(results.capture());
        assertThat(results.getValue()).hasSize(2).allSatisfy(r -> {
            assertThat(r.getBundleId()).isEqualTo(BUNDLE_ID);
            assertThat(r.getScheduleId()).isNull();
            assertThat(r.getStatus()).isEqualTo(SoftwareActionStatus.IN_PROGRESS);
            assertThat(r.getMode()).isEqualTo(SoftwareBundleMode.NOW);
            assertThat(r.getMachineIds()).containsExactlyInAnyOrder("m1", "m2"); // both macOS -> both compatible with brew
            assertThat(r.getId()).isEqualTo(r.getExecutionId());
            assertThat(r.getVersion()).isEqualTo("1.2.3"); // catalog version recorded on the action
            assertThat(r.getKind()).isEqualTo(SoftwareActionKind.INSTALL);
        });
    }

    @Test
    @DisplayName("submit: re-submitting a COMPLETED bundle returns it unchanged, no second dispatch")
    void submit_completed_idempotent() {
        SoftwareBundle completed = pending(SoftwareBundleMode.NOW, null, List.of("m1"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        completed.setStatus(SoftwareBundleStatus.COMPLETED);
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(completed));

        SoftwareBundleResponse res = service.submit(submitInput(brewPkg("slack")), USER);

        assertThat(res.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(onlineDispatchRepository, softwareScheduleService);
    }

    @Test
    @DisplayName("submit: a device whose OS no package can run fails, naming that device")
    void submit_incompatibleDevice_rejected() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m-win"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any())).thenReturn(java.util.Map.of("m-win", OsType.WINDOWS));

        assertThatThrownBy(() -> service.submit(submitInput(brewPkg("slack")), USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("m-win");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(onlineDispatchRepository);
        assertThat(auditedCall().detailsFromResult().apply(null)).containsEntry("packages", List.of("slack"));
    }

    @Test
    @DisplayName("submit: a device whose agent reported no usable package manager fails, naming that device")
    void submit_unmanageableDevice_rejected() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m-intel"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        doThrow(new BadRequestException("These devices have no supported package manager: [m-intel]"))
                .when(packageManagerAvailability).requireSoftwareManageable(List.of("m-intel"), List.of(PackageManagerType.BREW));

        assertThatThrownBy(() -> service.submit(submitInput(brewPkg("slack")), USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("m-intel");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(machinePlatformResolver, onlineDispatchRepository);
    }

    @Test
    void submit_adoptAction_badRequestAndNothingSaved() {
        // setup
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        SoftwarePackageInput slack = brewPkg("slack");
        SubmitSoftwareBundleInput input = submitInput(slack);
        input.setAction(SoftwareAction.ADOPT);

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> service.submit(input, USER));

        // verifications
        assertThat(refused.getMessage()).isEqualTo("ADOPT is not a bundle or schedule action: use adoptSoftware");
        verify(bundleRepository, never()).save(any(SoftwareBundle.class));
        verifyNoInteractions(onlineDispatchRepository, softwareScheduleService);
    }

    @Test
    @DisplayName("submit: a brew package without brewPackageType is rejected")
    void submit_brewNoType_rejected() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"),
                SoftwareBundlePackage.builder().packageManager(PackageManagerType.BREW).packageName("x").build());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));

        SoftwarePackageInput noType = new SoftwarePackageInput();
        noType.setPackageManager(PackageManagerType.BREW);
        noType.setPackageName("slack"); // brewPackageType missing

        assertThatThrownBy(() -> service.submit(submitInput(noType), USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("brewPackageType");
        verify(bundleRepository, never()).save(any());
    }

    @Test
    @DisplayName("submit UPDATE without settings: the screen's defaults are stored and returned, auto-update off")
    void submit_update_defaultSettingsStoredAndReturned() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any())).thenReturn(java.util.Map.of("m1", OsType.MAC_OS));
        when(onlineDispatchRepository.findByTenantIdAndMachineIdAndBundleId(eq(TENANT), anyString(), eq(BUNDLE_ID)))
                .thenReturn(Optional.empty());
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"));
        input.setAction(SoftwareAction.UPDATE);

        SoftwareBundleResponse res = service.submit(input, USER);

        assertThat(auditedCall().action()).isEqualTo(SOFTWARE_UPDATE);
        ArgumentCaptor<SoftwareBundle> saved = ArgumentCaptor.forClass(SoftwareBundle.class);
        verify(bundleRepository).save(saved.capture());
        assertThat(saved.getValue().getUpdateSettings()).satisfies(s -> {
            assertThat(s.getMode()).isEqualTo(PackageUpdateMode.WAIT);
            assertThat(s.getDeadlineSeconds()).isEqualTo(604_800L);
            assertThat(s.getCountdownSeconds()).isEqualTo(300);
        });
        assertThat(saved.getValue().getAutoUpdate().isEnabled()).isFalse();
        assertThat(res.getUpdateSettings()).isEqualTo(saved.getValue().getUpdateSettings());
        assertThat(res.getAutoUpdate()).isEqualTo(saved.getValue().getAutoUpdate());
    }

    @Test
    @DisplayName("submit INSTALL with update settings: rejected before anything is saved or dispatched")
    void submit_installWithUpdateSettings_rejectedNothingSaved() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any())).thenReturn(java.util.Map.of("m1", OsType.MAC_OS));
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"));
        input.setUpdateSettings(settingsInput(PackageUpdateMode.FORCE, null, 60));

        assertThatThrownBy(() -> service.submit(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("updateSettings");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(onlineDispatchRepository, softwareActionResultRepository, softwareScheduleService);
    }

    @Test
    @DisplayName("submit SCHEDULED UPDATE: the settings and each package's Software travel to the schedule it creates")
    void submit_scheduledUpdate_settingsForwardedToTheSchedule() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any())).thenReturn(java.util.Map.of("m1", OsType.MAC_OS));
        when(softwareScheduleService.create(any(), eq(USER))).thenReturn(SoftwareScheduleResponse.builder().id("s1").build());
        SoftwarePackageInput slack = brewPkg("slack");
        slack.setSoftwareId("title-7");
        SubmitSoftwareBundleInput input = submitInput(slack);
        input.setAction(SoftwareAction.UPDATE);
        SoftwareBundleScheduleInput schedule = new SoftwareBundleScheduleInput();
        schedule.setStartAt(Instant.parse("2026-09-15T02:00:00Z"));
        input.setSchedule(schedule);
        PackageUpdateSettingsInput settings = settingsInput(PackageUpdateMode.WAIT, 86_400L, 120);
        SoftwareAutoUpdateInput autoUpdate = new SoftwareAutoUpdateInput();
        autoUpdate.setEnabled(true);
        input.setUpdateSettings(settings);
        input.setAutoUpdate(autoUpdate);

        SoftwareBundleResponse response = service.submit(input, USER);

        assertThat(auditedCall())
                .returns(SOFTWARE_SCHEDULE_CREATE, AuditCall::action)
                .returns(true, AuditCall::targetIdInResult)
                .returns("s1", call -> call.targetIdFromResult().apply(response));
        ArgumentCaptor<CreateSoftwareScheduleInput> created = ArgumentCaptor.forClass(CreateSoftwareScheduleInput.class);
        verify(softwareScheduleService).create(created.capture(), eq(USER));
        assertThat(created.getValue().getUpdateSettings()).isSameAs(settings);
        assertThat(created.getValue().getAutoUpdate()).isSameAs(autoUpdate);
        assertThat(created.getValue().getPackages()).singleElement()
                .satisfies(p -> assertThat(p.getSoftwareId()).isEqualTo("title-7"));
    }

    @Test
    @DisplayName("submit: a package given only by its Software is stored as the package that manages the title")
    void submit_softwareIdOnly_storesTheManagingPackage() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(any())).thenReturn(java.util.Map.of("m1", OsType.MAC_OS));
        when(onlineDispatchRepository.findByTenantIdAndMachineIdAndBundleId(eq(TENANT), anyString(), eq(BUNDLE_ID)))
                .thenReturn(Optional.empty());
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(PackageCatalogEntry.builder()
                .manager(PackageManagerType.BREW).packageId("slack").brewType(BrewPackageType.CASK).build());
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");
        SubmitSoftwareBundleInput input = submitInput(bySoftware);
        input.setAction(SoftwareAction.UPDATE);

        service.submit(input, USER);

        ArgumentCaptor<SoftwareBundle> saved = ArgumentCaptor.forClass(SoftwareBundle.class);
        verify(bundleRepository).save(saved.capture());
        assertThat(saved.getValue().getPackages())
                .extracting(SoftwareBundlePackage::getPackageManager, SoftwareBundlePackage::getPackageName,
                        SoftwareBundlePackage::getBrewPackageType, SoftwareBundlePackage::getSoftwareId)
                .containsExactly(tuple(PackageManagerType.BREW, "slack", BrewPackageType.CASK, "title-7"));
    }

    @Test
    @DisplayName("submit: a Software no package manager manages is rejected before anything is saved")
    void submit_softwareNoPackageManages_rejectedNothingSaved() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7"))
                .thenThrow(new BadRequestException("No package manager manages Adobe Acrobat"));
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");

        assertThatThrownBy(() -> service.submit(submitInput(bySoftware), USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No package manager manages Adobe Acrobat");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(onlineDispatchRepository, softwareActionResultRepository, softwareScheduleService);
        assertThat(auditedCall().detailsFromResult().apply(null)).containsEntry("packages", List.of("title-7"));
    }

    @Test
    void submit_nowPackageGivenOnlyBySoftware_storedWithTheLatestCatalogVersion() {
        // setup
        stubPendingBundleOnOneMac();
        stubNoSentinelYet();
        PackageCatalogEntry slackCask = PackageCatalogEntry.builder()
                .manager(PackageManagerType.BREW).packageId("slack").brewType(BrewPackageType.CASK).build();
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(slackCask);
        when(packageCatalogVersions.hasShownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK)).thenReturn(true);
        when(packageCatalogVersions.shownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK)).thenReturn("4.41.2");
        SoftwarePackageInput bySoftware = new SoftwarePackageInput();
        bySoftware.setSoftwareId("title-7");
        SubmitSoftwareBundleInput input = submitInput(bySoftware);
        input.setAction(SoftwareAction.UPDATE);

        // execution
        service.submit(input, USER);

        // verifications
        verify(bundleRepository).save(softwareBundleCaptor.capture());
        assertThat(softwareBundleCaptor.getValue().getPackages())
                .extracting(SoftwareBundlePackage::getVersion)
                .containsExactly("4.41.2");
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getVersion)
                .containsExactly("4.41.2");
    }

    @Test
    void submit_nowCatalogPackageWithoutAVersion_storedWithTheLatestCatalogVersion() {
        // setup
        stubPendingBundleOnOneMac();
        stubNoSentinelYet();
        when(packageCatalogVersions.hasShownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK)).thenReturn(true);
        when(packageCatalogVersions.shownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK)).thenReturn("4.41.2");
        SubmitSoftwareBundleInput input = submitInput(brewPkgWithoutVersion("slack"));

        // execution
        service.submit(input, USER);

        // verifications
        verify(bundleRepository).save(softwareBundleCaptor.capture());
        assertThat(softwareBundleCaptor.getValue().getPackages())
                .extracting(SoftwareBundlePackage::getVersion)
                .containsExactly("4.41.2");
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getVersion)
                .containsExactly("4.41.2");
    }

    @Test
    void submit_nowPackageTheCatalogDoesNotKnow_versionStaysNull() {
        // setup
        stubPendingBundleOnOneMac();
        stubNoSentinelYet();
        when(packageCatalogVersions.hasShownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK)).thenReturn(false);
        SubmitSoftwareBundleInput input = submitInput(brewPkgWithoutVersion("slack"));

        // execution
        service.submit(input, USER);

        // verifications
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getVersion)
                .containsOnlyNulls();
        verify(packageCatalogVersions, never()).shownLatest(PackageManagerType.BREW, "slack", BrewPackageType.CASK);
    }

    @Test
    void submit_nowPackageWithAVersion_versionKeptAndTheCatalogNotAsked() {
        // setup
        stubPendingBundleOnOneMac();
        stubNoSentinelYet();
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"));

        // execution
        service.submit(input, USER);

        // verifications
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getVersion)
                .containsExactly("1.2.3");
        verifyNoInteractions(packageCatalogVersions);
    }

    @Test
    void submit_scheduledPackageWithoutAVersion_versionStaysNullAndTheCatalogNotAsked() {
        // setup
        stubPendingBundleOnOneMac();
        SoftwareScheduleResponse created = SoftwareScheduleResponse.builder().id("s1").build();
        when(softwareScheduleService.create(any(CreateSoftwareScheduleInput.class), eq(USER))).thenReturn(created);
        SoftwareBundleScheduleInput schedule = new SoftwareBundleScheduleInput();
        schedule.setStartAt(Instant.parse("2026-09-15T02:00:00Z"));
        SubmitSoftwareBundleInput input = submitInput(brewPkgWithoutVersion("slack"));
        input.setSchedule(schedule);

        // execution
        service.submit(input, USER);

        // verifications
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getVersion)
                .containsOnlyNulls();
        verifyNoInteractions(packageCatalogVersions);
    }

    @Test
    void submit_nowWingetUnsupportedOnTheWindowsDevice_storesOnlyTheSentPackage() {
        stubPendingBundle(List.of("m-mac", "m-win"));
        when(machinePlatformResolver.osTypesByMachineId(List.of("m-mac", "m-win")))
                .thenReturn(Map.of("m-mac", OsType.MAC_OS, "m-win", OsType.WINDOWS));
        when(packageManagerAvailability.supporting(List.of("m-mac"), PackageManagerType.BREW)).thenReturn(List.of("m-mac"));
        when(packageManagerAvailability.supporting(List.of("m-win"), PackageManagerType.WINGET)).thenReturn(List.of());
        SoftwarePackageInput chrome = new SoftwarePackageInput();
        chrome.setPackageManager(PackageManagerType.WINGET);
        chrome.setPackageName("Google.Chrome");
        chrome.setVersion("131.0");

        SoftwareBundleResponse response = service.submit(submitInput(brewPkg("slack"), chrome), USER);

        assertThat(auditedCall().detailsFromResult().apply(response))
                .containsEntry("packages", List.of("slack"))
                .containsEntry("executionIds",
                        List.of(SoftwareExecutionId.forBundle(BUNDLE_ID, PackageManagerType.BREW, "slack")));
    }

    @Test
    void submit_nowUpdateWithAutoUpdateOn_storesTheSettingsAndAutoUpdateButNoAction() {
        stubPendingBundle(List.of("m1"));
        SubmitSoftwareBundleInput input = updateWithAutoUpdate(true);
        input.setUpdateSettings(settingsInput(PackageUpdateMode.WAIT, 86_400L, 120));

        SoftwareBundleResponse response = service.submit(input, USER);

        assertThat(auditedCall().detailsFromResult().apply(response))
                .containsEntry("updateMode", PackageUpdateMode.WAIT)
                .containsEntry("deadlineSeconds", 86_400L)
                .containsEntry("countdownSeconds", 120)
                .containsEntry("autoUpdate", true)
                .doesNotContainKey("softwareAction");
    }

    @Test
    void submit_nowUpdateWithAutoUpdateOff_storesNoAutoUpdate() {
        stubPendingBundle(List.of("m1"));

        SoftwareBundleResponse response = service.submit(updateWithAutoUpdate(false), USER);

        assertThat(auditedCall().detailsFromResult().apply(response)).extractingByKey("autoUpdate").isNull();
    }

    @Test
    void submit_scheduleRefused_eventKeepsTheAskedNameTimingAndAction() {
        stubPendingBundle(List.of("m1"));
        when(softwareScheduleService.create(any(CreateSoftwareScheduleInput.class), eq(USER)))
                .thenThrow(new ConflictException("Software schedule with name 'Nightly Slack' already exists"));
        SubmitSoftwareBundleInput input = nightlySlackSchedule();

        assertThatThrownBy(() -> service.submit(input, USER))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Software schedule with name 'Nightly Slack' already exists");

        AuditCall call = auditedCall();
        assertThat(call.targetNameOf().apply(null)).isEqualTo("Nightly Slack");
        assertThat(call.detailsFromResult().apply(null))
                .containsEntry("softwareAction", SoftwareAction.INSTALL)
                .containsEntry("startAt", NIGHTLY_START)
                .containsEntry("repeat", 86_400L);
    }

    @Test
    void submit_scheduleCreated_eventLeavesTheTimingToTheSchedule() {
        stubPendingBundle(List.of("m1"));
        when(softwareScheduleService.create(any(CreateSoftwareScheduleInput.class), eq(USER)))
                .thenReturn(SoftwareScheduleResponse.builder().id("s1").build());

        SoftwareBundleResponse response = service.submit(nightlySlackSchedule(), USER);

        assertThat(auditedCall().detailsFromResult().apply(response)).doesNotContainKeys("startAt", "repeat");
    }

    @Test
    void submit_nowOnOneDevice_targetsThatDevice() {
        stubPendingBundle(List.of("m1"));

        service.submit(submitInput(brewPkg("slack")), USER);

        assertThat(auditedCall().targetIdBeforeCall().get()).isEqualTo("m1");
    }

    @Test
    void submit_nowOnSeveralDevices_storedWithoutATargetDevice() {
        stubPendingBundle(List.of("m1", "m2"));

        service.submit(submitInput(brewPkg("slack")), USER);

        assertThat(auditedCall().targetIdBeforeCall().get()).isNull();
    }

    @Test
    @DisplayName("turnOnAutoUpdate: the bundle's devices and the settings go to the Software, the bundle is COMPLETED, no update runs")
    void turnOnAutoUpdate_pendingBundleWithDevices_turnsOnForItsDevicesAndCompletesTheBundle() {
        SoftwareBundle draft = pending(null, null, List.of("m1", "m2"));
        draft.setExpireAt(Instant.now().plusSeconds(3600));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(WINGET_CHROME);
        when(machinePlatformResolver.osTypesByMachineId(List.of("m1", "m2")))
                .thenReturn(java.util.Map.of("m1", OsType.WINDOWS, "m2", OsType.WINDOWS));
        SoftwareResponse chrome = SoftwareResponse.builder().id("title-7").name("Chrome").build();
        when(softwareInventoryService.turnOnAutoUpdate("title-7", List.of("m1", "m2"), AUTO_UPDATE_SETTINGS, USER))
                .thenReturn(new SoftwareInventoryService.AutoUpdateDevicesChanged(chrome, List.of("m1", "m2"), List.of()));

        SoftwareResponse result = service.turnOnAutoUpdate(turnOnInput(), USER);

        assertThat(result).isSameAs(chrome);
        ArgumentCaptor<SoftwareBundle> saved = ArgumentCaptor.forClass(SoftwareBundle.class);
        verify(bundleRepository).save(saved.capture());
        SoftwareBundle completed = saved.getValue();
        assertThat(completed.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
        assertThat(completed.getCompletedAt()).isNotNull();
        assertThat(completed.getUpdatedAt()).isEqualTo(completed.getCompletedAt());
        assertThat(completed.getExpireAt()).isNull();
        verifyNoInteractions(onlineDispatchRepository, softwareActionResultRepository, softwareScheduleService);
        AuditCall call = auditedCall();
        assertThat(call.targetNameOf().apply(result)).isEqualTo("Chrome");
        assertThat(call.detailsFromResult().apply(result))
                .containsEntry("updateMode", PackageUpdateMode.WAIT)
                .containsEntry("deadlineSeconds", 3600L)
                .containsEntry("countdownSeconds", 120);
    }

    @Test
    @DisplayName("turnOnAutoUpdate: a bundle without devices is rejected, nothing is turned on")
    void turnOnAutoUpdate_bundleWithoutDevices_rejectedNothingTurnedOn() {
        SoftwareBundle draft = pending(null, null, List.of());
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        assertThatThrownBy(() -> service.turnOnAutoUpdate(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Cannot turn on auto-update from software bundle b1: no devices assigned");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(softwareInventoryService);
        assertThat(auditedCall().targetNameOf().apply(null)).isNull();
    }

    @Test
    @DisplayName("turnOnAutoUpdate: a COMPLETED bundle is rejected, nothing is turned on")
    void turnOnAutoUpdate_completedBundle_rejectedNothingTurnedOn() {
        SoftwareBundle completed = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        completed.setStatus(SoftwareBundleStatus.COMPLETED);
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(completed));
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        assertThatThrownBy(() -> service.turnOnAutoUpdate(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Software bundle b1 is COMPLETED and can no longer be modified or run");
        verify(bundleRepository, never()).save(any());
        verifyNoInteractions(softwareInventoryService);
    }

    @Test
    @DisplayName("turnOnAutoUpdate: a Software no package manager manages is rejected, the bundle stays PENDING")
    void turnOnAutoUpdate_softwareNoPackageManages_rejectedBundleLeftPending() {
        SoftwareBundle draft = pending(null, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7"))
                .thenThrow(new BadRequestException("No package manager manages Adobe Acrobat"));
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        assertThatThrownBy(() -> service.turnOnAutoUpdate(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No package manager manages Adobe Acrobat");
        verify(softwareInventoryService, never())
                .turnOnAutoUpdate(anyString(), anyList(), any(PackageUpdateSettings.class), anyString());
        verify(bundleRepository, never()).save(any());
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.PENDING);
    }

    @Test
    @DisplayName("turnOnAutoUpdate: a device whose OS the Software's package cannot run is rejected, nothing is turned on")
    void turnOnAutoUpdate_deviceOfAnotherOs_rejectedNothingTurnedOn() {
        SoftwareBundle draft = pending(null, null, List.of("m-win", "m-mac"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(WINGET_CHROME);
        when(machinePlatformResolver.osTypesByMachineId(List.of("m-win", "m-mac")))
                .thenReturn(java.util.Map.of("m-win", OsType.WINDOWS, "m-mac", OsType.MAC_OS));
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        assertThatThrownBy(() -> service.turnOnAutoUpdate(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("[m-mac]");
        verify(softwareInventoryService, never())
                .turnOnAutoUpdate(anyString(), anyList(), any(PackageUpdateSettings.class), anyString());
        verify(bundleRepository, never()).save(any());
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.PENDING);
    }

    @Test
    @DisplayName("turnOnAutoUpdate: a device without a usable package manager is rejected, nothing is turned on")
    void turnOnAutoUpdate_unmanageableDevice_rejectedNothingTurnedOn() {
        SoftwareBundle draft = pending(null, null, List.of("m-intel"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(WINGET_CHROME);
        doThrow(new BadRequestException("These devices have no supported package manager: [m-intel]"))
                .when(packageManagerAvailability)
                .requireSoftwareManageable(List.of("m-intel"), List.of(PackageManagerType.WINGET));
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        assertThatThrownBy(() -> service.turnOnAutoUpdate(input, USER))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("[m-intel]");
        verify(softwareInventoryService, never())
                .turnOnAutoUpdate(anyString(), anyList(), any(PackageUpdateSettings.class), anyString());
        verify(bundleRepository, never()).save(any());
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.PENDING);
    }

    @Test
    void submit_chocoPackageWhileChocoIsDisabled_badRequestAndNothingSaved() {
        // setup
        stubPendingBundle(List.of("m-win"));
        SoftwareBundleService chocoDisabled = serviceWithChoco(false);
        SubmitSoftwareBundleInput input = submitInput(windowsPkg(PackageManagerType.WINGET, "Google.Chrome"),
                windowsPkg(PackageManagerType.CHOCO, "7zip"));

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> chocoDisabled.submit(input, USER));

        // verifications
        assertThat(refused.getMessage()).isEqualTo(CHOCO_DISABLED);
        verify(bundleRepository, never()).save(any(SoftwareBundle.class));
        verifyNoInteractions(onlineDispatchRepository, softwareActionResultRepository, softwareScheduleService);
    }

    @Test
    void submit_scheduledChocoPackageWhileChocoIsDisabled_badRequestAndNoScheduleCreated() {
        // setup
        stubPendingBundle(List.of("m-win"));
        SoftwareBundleService chocoDisabled = serviceWithChoco(false);
        SoftwareBundleScheduleInput schedule = new SoftwareBundleScheduleInput();
        schedule.setStartAt(NIGHTLY_START);
        SubmitSoftwareBundleInput input = submitInput(windowsPkg(PackageManagerType.CHOCO, "7zip"));
        input.setSchedule(schedule);

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class, () -> chocoDisabled.submit(input, USER));

        // verifications
        assertThat(refused.getMessage()).isEqualTo(CHOCO_DISABLED);
        verify(bundleRepository, never()).save(any(SoftwareBundle.class));
        verifyNoInteractions(onlineDispatchRepository, softwareActionResultRepository, softwareScheduleService);
    }

    @Test
    void submit_chocoPackageWhileChocoIsEnabled_actionStored() {
        // setup
        stubPendingBundle(List.of("m-win"));
        SoftwareBundleService chocoEnabled = serviceWithChoco(true);
        SubmitSoftwareBundleInput input = submitInput(windowsPkg(PackageManagerType.CHOCO, "7zip"));

        // execution
        SoftwareBundleResponse response = chocoEnabled.submit(input, USER);

        // verifications
        assertThat(response.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getPackageManager, SoftwareActionResult::getPackageName)
                .containsExactly(tuple(PackageManagerType.CHOCO, "7zip"));
    }

    @Test
    void submit_brewAndWingetPackagesWhileChocoIsDisabled_actionsStored() {
        // setup
        stubPendingBundle(List.of("m1"));
        SoftwareBundleService chocoDisabled = serviceWithChoco(false);
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"),
                windowsPkg(PackageManagerType.WINGET, "Google.Chrome"));

        // execution
        SoftwareBundleResponse response = chocoDisabled.submit(input, USER);

        // verifications
        assertThat(response.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
        verify(softwareActionResultRepository).saveAll(softwareActionResultsCaptor.capture());
        assertThat(softwareActionResultsCaptor.getValue())
                .extracting(SoftwareActionResult::getPackageManager, SoftwareActionResult::getPackageName)
                .containsExactly(tuple(PackageManagerType.BREW, "slack"),
                        tuple(PackageManagerType.WINGET, "Google.Chrome"));
    }

    @Test
    void turnOnAutoUpdate_softwareManagedByChocoWhileChocoIsDisabled_badRequestAndNothingTurnedOn() {
        // setup
        SoftwareBundle draft = pending(null, null, List.of("m-win"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(CHOCO_SEVEN_ZIP);
        SoftwareBundleService chocoDisabled = serviceWithChoco(false);
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        // execution
        BadRequestException refused =
                assertThrows(BadRequestException.class, () -> chocoDisabled.turnOnAutoUpdate(input, USER));

        // verifications
        assertThat(refused.getMessage()).isEqualTo(CHOCO_DISABLED);
        verify(softwareInventoryService, never())
                .turnOnAutoUpdate(anyString(), anyList(), any(PackageUpdateSettings.class), anyString());
        verify(bundleRepository, never()).save(any(SoftwareBundle.class));
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.PENDING);
    }

    @Test
    void turnOnAutoUpdate_softwareManagedByChocoWhileChocoIsEnabled_turnedOn() {
        // setup
        SoftwareBundle draft = pending(null, null, List.of("m-win"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(CHOCO_SEVEN_ZIP);
        SoftwareResponse sevenZip = SoftwareResponse.builder().id("title-7").name("7-Zip").build();
        SoftwareInventoryService.AutoUpdateDevicesChanged changed =
                new SoftwareInventoryService.AutoUpdateDevicesChanged(sevenZip, List.of("m-win"), List.of());
        when(softwareInventoryService.turnOnAutoUpdate("title-7", List.of("m-win"), AUTO_UPDATE_SETTINGS, USER))
                .thenReturn(changed);
        SoftwareBundleService chocoEnabled = serviceWithChoco(true);
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        // execution
        SoftwareResponse result = chocoEnabled.turnOnAutoUpdate(input, USER);

        // verifications
        assertThat(result).isSameAs(sevenZip);
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
    }

    @Test
    void turnOnAutoUpdate_softwareManagedByWingetWhileChocoIsDisabled_turnedOn() {
        // setup
        SoftwareBundle draft = pending(null, null, List.of("m-win"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(softwareInventoryService.getManagingPackage("title-7")).thenReturn(WINGET_CHROME);
        SoftwareResponse chrome = SoftwareResponse.builder().id("title-7").name("Chrome").build();
        SoftwareInventoryService.AutoUpdateDevicesChanged changed =
                new SoftwareInventoryService.AutoUpdateDevicesChanged(chrome, List.of("m-win"), List.of());
        when(softwareInventoryService.turnOnAutoUpdate("title-7", List.of("m-win"), AUTO_UPDATE_SETTINGS, USER))
                .thenReturn(changed);
        SoftwareBundleService chocoDisabled = serviceWithChoco(false);
        TurnOnSoftwareAutoUpdateInput input = turnOnInput();

        // execution
        SoftwareResponse result = chocoDisabled.turnOnAutoUpdate(input, USER);

        // verifications
        assertThat(result).isSameAs(chrome);
        assertThat(draft.getStatus()).isEqualTo(SoftwareBundleStatus.COMPLETED);
    }

    private SoftwareBundleService serviceWithChoco(boolean chocoEnabled) {
        PackageManagerProperties properties = new PackageManagerProperties();
        properties.setChocoEnabled(chocoEnabled);
        PackageManagerAvailability availability =
                new PackageManagerAvailability(properties, machineRepository, tenantIdProvider);
        SoftwareBundleService bundleService = new SoftwareBundleService(bundleRepository, onlineDispatchRepository,
                softwareScheduleService, softwareActionResultRepository, machinePlatformResolver, tenantIdProvider,
                availability, new SoftwarePackageSelectionResolver(softwareInventoryService), softwareInventoryService,
                packageCatalogVersions, auditedMethodRunner);
        ReflectionTestUtils.setField(bundleService, "pendingTtl", Duration.ofHours(1));
        ReflectionTestUtils.setField(bundleService, "scheduleReconnectWindowSeconds", RECONNECT_WINDOW);
        return bundleService;
    }

    private static SoftwarePackageInput windowsPkg(PackageManagerType manager, String name) {
        SoftwarePackageInput p = new SoftwarePackageInput();
        p.setPackageManager(manager);
        p.setPackageName(name);
        p.setVersion("1.2.3");
        return p;
    }

    private static TurnOnSoftwareAutoUpdateInput turnOnInput() {
        TurnOnSoftwareAutoUpdateInput input = new TurnOnSoftwareAutoUpdateInput();
        input.setSoftwareId("title-7");
        input.setBundleId(BUNDLE_ID);
        input.setSettings(settingsInput(PackageUpdateMode.WAIT, 3600L, 120));
        return input;
    }

    private static PackageUpdateSettingsInput settingsInput(PackageUpdateMode mode, Long deadlineSeconds, int countdownSeconds) {
        PackageUpdateSettingsInput input = new PackageUpdateSettingsInput();
        input.setMode(mode);
        input.setDeadlineSeconds(deadlineSeconds);
        input.setCountdownSeconds(countdownSeconds);
        return input;
    }

    private AuditCall auditedCall() {
        ArgumentCaptor<AuditCall> call = ArgumentCaptor.forClass(AuditCall.class);
        verify(auditedMethodRunner).run(call.capture(), any());
        return call.getValue();
    }

    private static SubmitSoftwareBundleInput submitInput(SoftwarePackageInput... packages) {
        SubmitSoftwareBundleInput input = new SubmitSoftwareBundleInput();
        input.setId(BUNDLE_ID);
        input.setAction(SoftwareAction.INSTALL);
        input.setPackages(List.of(packages));
        return input;
    }

    private static SubmitSoftwareBundleInput nightlySlackSchedule() {
        SoftwareBundleScheduleInput schedule = new SoftwareBundleScheduleInput();
        schedule.setName("Nightly Slack");
        schedule.setStartAt(NIGHTLY_START);
        schedule.setRepeat(86_400L);
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"));
        input.setSchedule(schedule);
        return input;
    }

    private static SubmitSoftwareBundleInput updateWithAutoUpdate(boolean enabled) {
        SoftwareAutoUpdateInput autoUpdate = new SoftwareAutoUpdateInput();
        autoUpdate.setEnabled(enabled);
        SubmitSoftwareBundleInput input = submitInput(brewPkg("slack"));
        input.setAction(SoftwareAction.UPDATE);
        input.setAutoUpdate(autoUpdate);
        return input;
    }

    private static SoftwarePackageInput brewPkg(String name) {
        SoftwarePackageInput p = new SoftwarePackageInput();
        p.setPackageManager(PackageManagerType.BREW);
        p.setPackageName(name);
        p.setBrewPackageType(BrewPackageType.CASK);
        p.setVersion("1.2.3");
        return p;
    }

    private static SoftwarePackageInput brewPkgWithoutVersion(String name) {
        SoftwarePackageInput p = brewPkg(name);
        p.setVersion(null);
        return p;
    }

    private void stubPendingBundleOnOneMac() {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, List.of("m1"));
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
        when(machinePlatformResolver.osTypesByMachineId(List.of("m1"))).thenReturn(Map.of("m1", OsType.MAC_OS));
    }

    private void stubPendingBundle(List<String> machineIds) {
        SoftwareBundle draft = pending(SoftwareBundleMode.NOW, null, machineIds);
        when(bundleRepository.findByTenantIdAndId(TENANT, BUNDLE_ID)).thenReturn(Optional.of(draft));
    }

    private void stubNoSentinelYet() {
        when(onlineDispatchRepository.findByTenantIdAndMachineIdAndBundleId(TENANT, "m1", BUNDLE_ID))
                .thenReturn(Optional.empty());
    }

    private static SoftwareBundle pending(SoftwareBundleMode mode, Instant startAt, List<String> machineIds,
                                          SoftwareBundlePackage... packages) {
        return SoftwareBundle.builder()
                .id(BUNDLE_ID)
                .tenantId(TENANT)
                .action(SoftwareAction.INSTALL)
                .mode(mode)
                .status(SoftwareBundleStatus.PENDING)
                .machineIds(machineIds)
                .packages(List.of(packages))
                .startAt(startAt)
                .build();
    }
}
