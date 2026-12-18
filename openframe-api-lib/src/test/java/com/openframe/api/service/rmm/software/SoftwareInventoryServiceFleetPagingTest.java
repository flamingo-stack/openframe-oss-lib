package com.openframe.api.service.rmm.software;

import com.openframe.api.dto.rmm.software.SoftwareFilterInput;
import com.openframe.api.dto.rmm.software.SoftwareFilters;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.api.dto.rmm.software.SoftwareOnDeviceResponse;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.service.rmm.software.SoftwareInventoryService.AutoUpdateTurnedOff;
import com.openframe.api.dto.rmm.software.SoftwareSource;
import com.openframe.api.dto.rmm.software.SoftwareVulnerabilityResponse;
import com.openframe.api.dto.shared.PageResult;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.service.rmm.fleet.DeviceHostInventoryLoader;
import com.openframe.api.service.rmm.fleet.FleetDeviceCountEnricher;
import com.openframe.api.service.rmm.fleet.FleetHostMachineResolver;
import com.openframe.api.service.rmm.fleet.HostInventory;
import com.openframe.data.document.packagesearch.PackageCatalogEntry;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.software.PackageUpdateMode;
import com.openframe.data.document.rmm.software.PackageUpdateSettings;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdateStatus;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.ChocoPackageOwnership;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.nats.delivery.PackageAdoptReach;
import com.openframe.data.service.rmm.SoftwareScheduleTargetResolver;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.FleetSoftware;
import com.openframe.sdk.fleetmdm.model.FleetVulnerability;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import com.openframe.sdk.fleetmdm.model.SoftwareTitle;
import com.openframe.sdk.fleetmdm.model.SoftwareTitleRequest;
import com.openframe.sdk.fleetmdm.model.SoftwareTitleVersion;
import com.openframe.sdk.fleetmdm.model.SoftwareTitlesResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static com.openframe.api.service.rmm.fleet.HostInventoryFixtures.title;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SoftwareInventoryServiceFleetPagingTest {

    private static final String MACHINE_ID = "machine-1";
    private static final PackageUpdateSettings WAIT = PackageUpdateSettings.builder()
            .mode(PackageUpdateMode.WAIT).deadlineSeconds(604_800L).countdownSeconds(300).build();

    @Mock private FleetMdmClient fleet;
    @Mock private FleetDeviceCountEnricher deviceCountEnricher;
    @Mock private FleetHostMachineResolver hostMachineResolver;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private IntegratedToolRepository integratedToolRepository;
    @Mock private DeviceHostInventoryLoader deviceHostInventoryLoader;
    @Mock private DeviceSoftwareReadModelQuery deviceSoftwareReadModelQuery;
    @Mock private TenantSoftwareReadModelQuery tenantSoftwareReadModelQuery;
    @Mock private SoftwareAutoUpdateService autoUpdateService;
    @Mock private SoftwareCatalogStatus catalogStatus;
    @Mock private TagAssignmentRepository tagAssignmentRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private SoftwareScheduleRepository softwareScheduleRepository;
    @Mock private SoftwareScheduleTargetResolver softwareScheduleTargetResolver;
    @Mock private SoftwareAdoptionService softwareAdoptionService;
    @Mock private PackageManagerAvailability packageManagerAvailability;
    @Mock private PackageAdoptReach packageAdoptReach;
    @Mock private ChocoPackageOwnership chocoPackageOwnership;

    private SoftwareInventoryService service;

    @BeforeEach
    void setUp() {
        service = new SoftwareInventoryService(integratedToolRepository, deviceCountEnricher, hostMachineResolver,
                tenantIdProvider, deviceHostInventoryLoader, deviceSoftwareReadModelQuery, tenantSoftwareReadModelQuery,
                autoUpdateService, catalogStatus, tagAssignmentRepository, organizationRepository,
                softwareScheduleRepository, softwareScheduleTargetResolver,
                softwareAdoptionService, packageManagerAvailability, packageAdoptReach, chocoPackageOwnership);
        ReflectionTestUtils.setField(service, "fleet", fleet);
        ReflectionTestUtils.setField(service, "fleetPaging", true);
    }

    @Test
    void listSoftware_onePageFromFleet_pagingSearchAndDevicesSortGoToFleet() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 31);
        ArgumentCaptor<SoftwareTitleRequest> request = ArgumentCaptor.forClass(SoftwareTitleRequest.class);
        when(fleet.listSoftwareTitles(request.capture())).thenReturn(titlesPage(45, true, chrome));

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware("chr", 2, 20, sort("devicesCount", SortDirection.DESC), true, null);

        // verifications
        assertThat(request.getValue())
                .extracting(SoftwareTitleRequest::getPage, SoftwareTitleRequest::getPerPage, SoftwareTitleRequest::getQuery,
                        SoftwareTitleRequest::getVulnerable, SoftwareTitleRequest::getOrderKey,
                        SoftwareTitleRequest::getOrderDirection)
                .containsExactly(2, 20, "chr", true, "hosts_count", "desc");
        assertThat(result.items()).extracting(SoftwareResponse::getId, SoftwareResponse::getDevicesCount)
                .containsExactly(tuple("42", 31));
        assertThat(result.filteredCount()).isEqualTo(45);
        assertThat(result.hasNext()).isTrue();
        assertThat(result.hasPrevious()).isTrue();
        verifyNoInteractions(deviceCountEnricher);
        verify(autoUpdateService).applyToSoftware(result.items());   // AUTO-UPDATE for the page only
    }

    @Test
    void listSoftware_fleetPage_adoptionCountLeftUnknown() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 31);
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(titlesPage(1, false, chrome));

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getAdoptionCount).containsOnlyNulls();
        verifyNoInteractions(packageAdoptReach, packageManagerAvailability);
    }

    @Test
    void listSoftware_catalogFilters_leftOutOfTheFleetPage() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 31);
        SoftwareTitle node = fleetTitle("node", 43L, 2);
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(titlesPage(2, false, chrome, node));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setSources(List.of(SoftwareSource.BREW));
        filter.setAutoUpdateStatuses(List.of(SoftwareAutoUpdateStatus.ON));
        filter.setOsTypes(List.of(OsType.MAC_OS));
        filter.setManageable(true);

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getId).containsExactly("42", "43");
        assertThat(result.filteredCount()).isEqualTo(2);
        verify(autoUpdateService).applyToSoftware(result.items());
    }

    @Test
    void turnOffAutoUpdate_unknownSoftware_notFound_nothingTurnedOff() {
        // execution / verifications
        assertThatThrownBy(() -> service.turnOffAutoUpdate("not-a-title", "admin@x"))
                .isInstanceOf(NotFoundException.class);
        verify(autoUpdateService, never()).turnOff(anyString(), anyString());
    }

    @Test
    void turnOffAutoUpdate_titleFleetDoesNotListYet_turnsOffItsPolicies() {
        // setup: on a device, so a policy names it, but not yet counted by Fleet
        when(autoUpdateService.hasPolicy("3522")).thenReturn(true);
        SoftwareResponse fromPolicy = SoftwareResponse.builder().id("3522").name("7zip.7zip").build();
        when(autoUpdateService.titleFromPolicies("3522")).thenReturn(fromPolicy);

        // execution
        SoftwareResponse result = service.turnOffAutoUpdate("3522", "admin@x").software();

        // verifications
        assertThat(result).isSameAs(fromPolicy);
        verify(autoUpdateService).turnOff("3522", "admin@x");
        verify(autoUpdateService).applyToSoftware(List.of(fromPolicy));
    }

    @Test
    void turnOffAutoUpdate_knownTitle_turnsOffThenReturnsIt() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 7);
        when(fleet.getSoftwareTitle(42L)).thenReturn(chrome);
        when(autoUpdateService.turnOff("42", "admin@x")).thenReturn(List.of("m-1"));

        // execution
        AutoUpdateTurnedOff result = service.turnOffAutoUpdate("42", "admin@x");

        // verifications
        assertThat(result.software().getName()).isEqualTo("Chrome");
        assertThat(result.machineIds()).containsExactly("m-1");
        verify(autoUpdateService, never()).titleFromPolicies(anyString());
    }

    @Test
    void turnOnAutoUpdate_titleACatalogPackageManages_turnsOnWithThePackageThenReturnsTheTitle() {
        // setup
        PackageCatalogEntry chrome = PackageCatalogEntry.builder()
                .manager(PackageManagerType.WINGET).packageId("Google.Chrome").build();
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("Chrome", 42L, 7));
        doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setManagingPackage(chrome));
            return null;
        }).when(catalogStatus).apply(anyList());
        List<String> machineIds = List.of("m1", "m2");
        when(autoUpdateService.turnOn("42", chrome, machineIds, WAIT, "admin@x"))
                .thenReturn(new SoftwareAutoUpdateService.DevicesChanged(machineIds, List.of()));

        // execution
        SoftwareResponse result = service.turnOnAutoUpdate("42", machineIds, WAIT, "admin@x").software();

        // verifications
        assertThat(result.getName()).isEqualTo("Chrome");
        InOrder order = inOrder(autoUpdateService);
        order.verify(autoUpdateService).turnOn("42", chrome, machineIds, WAIT, "admin@x");
        order.verify(autoUpdateService).applyToSoftware(List.of(result));
    }

    @Test
    void turnOnAutoUpdate_wingetTitle_machineIdsPassedUnchangedWithoutAskingChocoOwnership() {
        // setup
        PackageCatalogEntry chrome = PackageCatalogEntry.builder()
                .manager(PackageManagerType.WINGET).packageId("Google.Chrome").build();
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("Chrome", 42L, 7));
        catalogManagesWith(chrome);
        List<String> machineIds = List.of("m1", "m2", "m3");
        when(autoUpdateService.turnOn("42", chrome, machineIds, WAIT, "admin@x"))
                .thenReturn(new SoftwareAutoUpdateService.DevicesChanged(machineIds, List.of()));

        // execution
        service.turnOnAutoUpdate("42", machineIds, WAIT, "admin@x");

        // verifications
        verify(autoUpdateService).turnOn("42", chrome, machineIds, WAIT, "admin@x");
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void turnOnAutoUpdate_chocoTitle_policyOnlyForTheDevicesOwningThePackage() {
        // setup
        PackageCatalogEntry sevenZip = PackageCatalogEntry.builder()
                .manager(PackageManagerType.CHOCO).packageId("7zip").build();
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("7zip", 42L, 3));
        catalogManagesWith(sevenZip);
        List<String> machineIds = List.of("m1", "m2", "m3");
        List<String> owners = List.of("m1", "m3");
        when(chocoPackageOwnership.owners(machineIds, "7zip")).thenReturn(owners);
        when(autoUpdateService.turnOn("42", sevenZip, owners, WAIT, "admin@x"))
                .thenReturn(new SoftwareAutoUpdateService.DevicesChanged(owners, List.of()));

        // execution
        SoftwareInventoryService.AutoUpdateDevicesChanged result =
                service.turnOnAutoUpdate("42", machineIds, WAIT, "admin@x");

        // verifications
        assertThat(result.software().getName()).isEqualTo("7zip");
        assertThat(result.added()).containsExactly("m1", "m3");
        verify(autoUpdateService).turnOn("42", sevenZip, owners, WAIT, "admin@x");
        verify(autoUpdateService, never()).turnOn("42", sevenZip, machineIds, WAIT, "admin@x");
    }

    @Test
    void turnOnAutoUpdate_chocoTitleNoneOfTheGivenDevicesOwns_badRequestNothingTurnedOn() {
        // setup
        PackageCatalogEntry sevenZip = PackageCatalogEntry.builder()
                .manager(PackageManagerType.CHOCO).packageId("7zip").build();
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("7zip", 42L, 3));
        catalogManagesWith(sevenZip);
        List<String> machineIds = List.of("m1", "m2");
        when(chocoPackageOwnership.owners(machineIds, "7zip")).thenReturn(List.of());

        // execution
        BadRequestException refused = assertThrows(BadRequestException.class,
                () -> service.turnOnAutoUpdate("42", machineIds, WAIT, "admin@x"));

        // verifications
        assertThat(refused.getMessage()).isNotBlank();
        verify(autoUpdateService, never()).turnOn(anyString(), any(), anyList(), any(), anyString());
    }

    @Test
    void turnOnAutoUpdate_titleNoPackageManages_badRequestNothingTurnedOn() {
        // setup
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("Adobe Acrobat", 42L, 7));
        List<String> machineIds = List.of("m1");

        // execution / verifications
        assertThatThrownBy(() -> service.turnOnAutoUpdate("42", machineIds, WAIT, "admin@x"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No package manager manages Adobe Acrobat");
        verify(autoUpdateService, never()).turnOn(anyString(), any(), anyList(), any(), anyString());
    }

    @Test
    void turnOnAutoUpdate_notATitle_notFoundNothingTurnedOn() {
        // setup
        List<String> machineIds = List.of("m1");

        // execution / verifications
        assertThatThrownBy(() -> service.turnOnAutoUpdate("not-a-title", machineIds, WAIT, "admin@x"))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Software not found: not-a-title");
        verify(autoUpdateService, never()).turnOn(anyString(), any(), anyList(), any(), anyString());
    }

    @Test
    void listSoftware_cveCountSort_leftToFleetDefaultOrder() {
        // setup
        ArgumentCaptor<SoftwareTitleRequest> request = ArgumentCaptor.forClass(SoftwareTitleRequest.class);
        when(fleet.listSoftwareTitles(request.capture())).thenReturn(titlesPage(0, false));

        // execution
        service.listSoftware(null, 0, 20, sort("cveCount", SortDirection.DESC), null, null);

        // verifications
        assertThat(request.getValue().getOrderKey()).isNull();
        assertThat(request.getValue().getOrderDirection()).isNull();
    }

    @Test
    void getSoftwareFilters_emptyFacetsWithoutFleet() {
        // execution
        SoftwareFilters filters = service.getSoftwareFilters(null, null);

        // verifications
        assertThat(filters.getSources()).isEmpty();
        assertThat(filters.getVersionStatuses()).isEmpty();
        assertThat(filters.getSeverities()).isEmpty();
        assertThat(filters.getOsTypes()).isEmpty();
        verifyNoInteractions(fleet);
    }

    @Test
    void findById_devicesCountIsFleetsCount() {
        // setup
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("Chrome", 42L, 7));

        // execution + verifications
        assertThat(service.findById("42")).map(SoftwareResponse::getDevicesCount).contains(7);
        verifyNoInteractions(deviceCountEnricher);
    }

    @Test
    void getManagingPackage_titleACatalogPackageManages_returnsThePackage() {
        // setup
        PackageCatalogEntry chrome = PackageCatalogEntry.builder()
                .manager(PackageManagerType.WINGET).packageId("Google.Chrome").build();
        when(fleet.getSoftwareTitle(42L)).thenReturn(fleetTitle("Chrome", 42L, 7));
        doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setManagingPackage(chrome));
            return null;
        }).when(catalogStatus).apply(anyList());

        // execution
        PackageCatalogEntry result = service.getManagingPackage("42");

        // verifications
        assertThat(result).isSameAs(chrome);
    }

    @Test
    void getManagingPackage_notATitle_notFound() {
        // execution / verifications
        assertThatThrownBy(() -> service.getManagingPackage("not-a-title"))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Software not found: not-a-title");
    }

    @Test
    void listVulnerabilitiesForSoftware_detailsPerVersion_earliestDiscoveryWins() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 2);
        chrome.setVersions(List.of(versionWithCve(1L, "1.0", "CVE-A"), versionWithCve(2L, "2.0", "CVE-A")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(chrome);
        when(fleet.getSoftwareVersion(1L)).thenReturn(versionDetails(cveFound("CVE-A", "2026-09-02T00:00:00Z")));
        when(fleet.getSoftwareVersion(2L)).thenReturn(versionDetails(cveFound("CVE-A", "2026-09-01T00:00:00Z")));

        // execution
        PageResult<SoftwareVulnerabilityResponse> result =
                service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, null, true);

        // verifications
        assertThat(result.items())
                .extracting(SoftwareVulnerabilityResponse::getCveId, SoftwareVulnerabilityResponse::getAffectedVersion,
                        row -> row.getDiscoveredAt().toString())
                .containsExactly(tuple("CVE-A", "1.0, 2.0", "2026-09-01T00:00:00Z"));
        verify(fleet, never()).getVulnerability(anyString());
    }

    @Test
    void listVulnerabilitiesForSoftware_versionGoneFromFleet_rowWithoutDetails() {
        // setup
        SoftwareTitle setuptools = fleetTitle("setuptools", 42L, 1);
        setuptools.setVersions(List.of(versionWithCve(1L, "58.0.4", "CVE-2026-00000")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(setuptools);
        when(fleet.getSoftwareVersion(1L)).thenReturn(null);

        // execution
        PageResult<SoftwareVulnerabilityResponse> result =
                service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, null, true);

        // verifications
        assertThat(result.items()).extracting(SoftwareVulnerabilityResponse::getCveId, SoftwareVulnerabilityResponse::getDiscoveredAt)
                .containsExactly(tuple("CVE-2026-00000", null));
    }

    @Test
    void listDevicesForSoftware_hostsOfEveryVersionCorrelated() {
        // setup
        SoftwareTitle chrome = fleetTitle("Chrome", 42L, 2);
        chrome.setVersions(List.of(versionWithCve(10L, "1.0"), versionWithCve(11L, "2.0")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(chrome);
        when(fleet.searchHosts(any(HostSearchRequest.class)))
                .thenAnswer(inv -> List.of(host(((HostSearchRequest) inv.getArgument(0)).getSoftwareVersionId())));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(Map.of(10L, machine("m-10"), 11L, machine("m-11")));

        // execution
        PageResult<SoftwareOnDeviceResponse> result = service.listDevicesForSoftware("42", null, null, 0, 50, null);

        // verifications
        assertThat(result.items())
                .extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getSoftwareVersion)
                .containsExactly(tuple("m-10", "1.0"), tuple("m-11", "2.0"));
    }

    @Test
    void listMachineIdsForSoftware_readModelOff_readsTheReadModelAndNeverFleet() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(tenantSoftwareReadModelQuery.machineIdsForSoftware("t1", "42")).thenReturn(List.of());

        // execution
        List<String> result = service.listMachineIdsForSoftware("42");

        // verifications
        assertThat(result).isEmpty();
        verifyNoInteractions(fleet, hostMachineResolver);
    }

    @Test
    void listSoftwareForDevice_noFleetCallPerRow() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.of(
                List.of(title(10L, "Google Chrome", "apps", "120.0"),
                        title(11L, "node", "homebrew_packages", "20.1"),
                        title(12L, "zsh", "homebrew_packages", "5.9")),
                List.of()));

        // execution
        PageResult<SoftwareResponse> result = service.listSoftwareForDevice(MACHINE_ID, null, null, 0, 2, null);

        // verifications
        assertThat(result.items())
                .extracting(SoftwareResponse::getName, SoftwareResponse::getDevicesCount)
                .containsExactly(tuple("Google Chrome", null), tuple("node", null));
        assertThat(result.filteredCount()).isEqualTo(3);
        verifyNoInteractions(fleet, deviceCountEnricher);
    }

    @Test
    void listSoftwareForDevice_emptyInventory_noFleetLookups() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.empty());

        // execution
        PageResult<SoftwareResponse> result = service.listSoftwareForDevice(MACHINE_ID, null, null, 0, 20, null);

        // verifications
        assertThat(result.items()).isEmpty();
        verify(fleet, never()).getSoftwareTitle(anyLong());
    }

    private void catalogManagesWith(PackageCatalogEntry managingPackage) {
        doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setManagingPackage(managingPackage));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    private static SortInput sort(String field, SortDirection direction) {
        SortInput sort = new SortInput();
        sort.setField(field);
        sort.setDirection(direction);
        return sort;
    }

    private static SoftwareTitle fleetTitle(String name, Long id, int hostsCount) {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(id);
        title.setName(name);
        title.setHostsCount(hostsCount);
        title.setVersions(List.of());
        return title;
    }

    private static SoftwareTitleVersion versionWithCve(Long id, String version, String... cves) {
        SoftwareTitleVersion titleVersion = new SoftwareTitleVersion();
        titleVersion.setId(id);
        titleVersion.setVersion(version);
        titleVersion.setVulnerabilities(List.of(cves));
        return titleVersion;
    }

    private static FleetSoftware versionDetails(FleetVulnerability... cves) {
        FleetSoftware software = new FleetSoftware();
        software.setVulnerabilities(List.of(cves));
        return software;
    }

    private static FleetVulnerability cveFound(String cve, String createdAt) {
        FleetVulnerability vulnerability = new FleetVulnerability();
        vulnerability.setCve(cve);
        vulnerability.setCreatedAt(createdAt);
        return vulnerability;
    }

    private static SoftwareTitlesResponse titlesPage(int count, boolean hasNext, SoftwareTitle... titles) {
        SoftwareTitlesResponse.Meta meta = new SoftwareTitlesResponse.Meta();
        meta.setHasNextResults(hasNext);
        SoftwareTitlesResponse response = new SoftwareTitlesResponse();
        response.setSoftwareTitles(List.of(titles));
        response.setCount(count);
        response.setMeta(meta);
        return response;
    }

    private static Host host(long id) {
        Host host = new Host();
        host.setId(id);
        return host;
    }

    private static Machine machine(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }
}
