package com.openframe.api.service.rmm.software;

import com.openframe.api.dto.rmm.software.SoftwareCveSeverity;
import com.openframe.api.dto.rmm.software.SoftwareFilterInput;
import com.openframe.api.dto.rmm.software.SoftwareFilterOption;
import com.openframe.api.dto.rmm.software.SoftwareFilters;
import com.openframe.api.dto.rmm.software.SoftwareOnDeviceFilterInput;
import com.openframe.api.dto.rmm.software.SoftwareOnDeviceFilters;
import com.openframe.api.dto.rmm.software.SoftwareOnDeviceResponse;
import com.openframe.api.dto.rmm.software.SoftwareOnDeviceStatus;
import com.openframe.api.dto.rmm.software.SoftwareResponse;
import com.openframe.api.dto.rmm.software.SoftwareSource;
import com.openframe.api.dto.rmm.software.SoftwareVersionStatus;
import com.openframe.api.dto.rmm.software.SoftwareVulnerabilityFilterInput;
import com.openframe.api.dto.rmm.software.SoftwareVulnerabilityResponse;
import com.openframe.api.dto.shared.PageResult;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.core.exception.BadRequestException;
import com.openframe.api.service.rmm.fleet.DeviceHostInventoryLoader;
import com.openframe.api.service.rmm.fleet.FleetDeviceCountEnricher;
import com.openframe.api.service.rmm.fleet.FleetHostMachineResolver;
import com.openframe.api.service.rmm.fleet.HostInventory;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.chocolatey.ChocolateyStatus;
import com.openframe.data.document.device.chocolatey.MachineChocolatey;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.schedule.SoftwareSchedulePackage;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.software.SoftwareAction;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdateStatus;
import com.openframe.data.document.rmm.software.SoftwareBundlePackage;
import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.software.ChocoOwnershipRule;
import com.openframe.data.service.rmm.software.ChocoPackageOwnership;
import com.openframe.data.service.rmm.software.SoftwareSettingsService;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.nats.delivery.PackageAdoptReach;
import com.openframe.data.service.rmm.SoftwareScheduleTargetResolver;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.FleetSoftware;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.sdk.fleetmdm.model.SoftwareTitleRequest;
import com.openframe.sdk.fleetmdm.model.SoftwareTitle;
import com.openframe.sdk.fleetmdm.model.SoftwareTitleVersion;
import com.openframe.sdk.fleetmdm.model.SoftwareTitlesResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import com.openframe.data.document.packagesearch.PackageCatalogEntry;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.openframe.api.service.rmm.fleet.HostInventoryFixtures.hostSoftware;
import static com.openframe.api.service.rmm.fleet.HostInventoryFixtures.title;
import static com.openframe.api.service.rmm.fleet.HostInventoryFixtures.vulnerability;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SoftwareInventoryServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final int FIRST_PAGE = 0;
    private static final int PAGE_SIZE = 50;
    private static final String CVE_CRITICAL = "CVE-2024-0001";
    private static final String CVE_MEDIUM = "CVE-2024-0002";
    private static final SoftwareBundlePackage HIDDENBAR_CASK = SoftwareBundlePackage.builder()
            .packageManager(PackageManagerType.BREW).packageName("hiddenbar").brewPackageType(BrewPackageType.CASK)
            .build();

    @Mock private FleetMdmClient fleet;
    @Mock private FleetDeviceCountEnricher deviceCountEnricher;
    @Mock private FleetHostMachineResolver hostMachineResolver;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private com.openframe.data.repository.tool.IntegratedToolRepository integratedToolRepository;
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

    @Captor private ArgumentCaptor<List<SoftwareResponse>> pageRowsCaptor;
    @Captor private ArgumentCaptor<Function<FleetSoftware, Stream<String>>> keysOfCaptor;
    @Captor private ArgumentCaptor<Instant> nowCaptor;

    private SoftwareInventoryService service;

    @BeforeEach
    void setUp() {
        service = new SoftwareInventoryService(integratedToolRepository, deviceCountEnricher, hostMachineResolver,
                tenantIdProvider, deviceHostInventoryLoader, deviceSoftwareReadModelQuery, tenantSoftwareReadModelQuery,
                autoUpdateService, catalogStatus, tagAssignmentRepository, organizationRepository,
                softwareScheduleRepository, softwareScheduleTargetResolver,
                softwareAdoptionService, packageManagerAvailability, packageAdoptReach, chocoPackageOwnership);
        // Bypass @PostConstruct wireFleetClient — inject the mocked FleetMdmClient directly.
        ReflectionTestUtils.setField(service, "fleet", fleet);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void isSoftwareReadModelEnabled_flagOfTheConfig_returnedAsIs(boolean enabled) {
        // setup
        ReflectionTestUtils.setField(service, "softwareReadModel", enabled);

        // execution
        boolean result = service.isSoftwareReadModelEnabled();

        // verifications
        assertThat(result).isEqualTo(enabled);
    }

    @Test
    @DisplayName("listDevicesForSoftware: a non-numeric id short-circuits to empty without touching Fleet")
    void listDevices_nonNumericId_emptyNoFleet() {
        assertThat(service.listDevicesForSoftware("not-a-number", null, null, 0, 50, null).items()).isEmpty();
        verifyNoInteractions(fleet, hostMachineResolver);
    }

    @Test
    @DisplayName("listDevicesForSoftware: fans out per version, tags each host with its version, correlates to a Machine, and drops hosts not enrolled in OpenFrame")
    void listDevices_correlatesAndDropsUnenrolled() {
        SoftwareTitle title = new SoftwareTitle();
        title.setName("Google Chrome");
        SoftwareTitleVersion version = new SoftwareTitleVersion();
        version.setId(10L);
        version.setVersion("1.2.3");
        title.setVersions(List.of(version));

        Host enrolled = host(1L, "u1", "host-1");
        Host foreign = host(2L, "u2", "host-2");   // no matching Machine -> dropped

        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(enrolled, foreign));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setHostname("host-1");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(Map.of(1L, machine));

        PageResult<SoftwareOnDeviceResponse> result = service.listDevicesForSoftware("42", null, null, 0, 50, null);

        assertThat(result.items()).hasSize(1);
        SoftwareOnDeviceResponse row = result.items().get(0);
        assertThat(row.getDevice().getMachineId()).isEqualTo("m-1");
        assertThat(row.getSoftwareVersion()).isEqualTo("1.2.3");
        assertThat(row.getStatus()).isNotNull();
    }

    @Test
    @DisplayName("getSoftwareFilters: no titles -> valid empty facet lists (never null)")
    void getSoftwareFilters_noTitles_emptyFacets() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of());
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);

        SoftwareFilters filters = service.getSoftwareFilters(null, null);

        assertThat(filters.getSources()).isEmpty();
        assertThat(filters.getVersionStatuses()).isEmpty();
        assertThat(filters.getSeverities()).isEmpty();
        assertThat(filters.getAutoUpdateStatuses()).isEmpty();
    }

    @Test
    @DisplayName("listSoftware: sort by cveCount DESC is a client-side sort — highest CVE count first, ties by name")
    void listSoftware_sortByCveCount_desc_clientSideTiesByName() {
        SoftwareTitlesResponse response = org.mockito.Mockito.mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(
                titleWithCves("Bravo", 5),
                titleWithCves("Alpha", 5),
                titleWithCves("Chrome", 40)));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response); // meta null -> single page in the scan
        simulateEnricherSetsCount(1);

        PageResult<SoftwareResponse> result = service.listSoftware("", 0, 20, sort("cveCount", SortDirection.DESC), null, null);

        assertThat(result.items()).extracting(SoftwareResponse::getName)
                .containsExactly("Chrome", "Alpha", "Bravo"); // 40 first; the two 5s by name ascending
    }

    @Test
    @DisplayName("getSoftwareFilters: with titles → source facet counts each package-manager bucket; unknown fleet source falls back to UNMANAGED")
    void getSoftwareFilters_countsSourceBucketsAcrossTitles() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(
                titleWithSource("Chocolatey app 1", "chocolatey_packages"),
                titleWithSource("Chocolatey app 2", "chocolatey_packages"),
                titleWithSource("Homebrew tool",    "homebrew_packages"),
                titleWithSource("Winget app",       "winget_packages"),
                titleWithSource("Random pkg",       "programs")));      // unknown -> UNMANAGED
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);

        SoftwareFilters filters = service.getSoftwareFilters(null, null);

        // Each dimension is capped by SoftwareFilterOption; order follows enum ordinal so we assert as-map.
        java.util.Map<String, Integer> sourceCounts = filters.getSources().stream()
                .collect(java.util.stream.Collectors.toMap(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount));
        assertThat(sourceCounts).containsEntry(SoftwareSource.CHOCOLATEY.name(), 2);
        assertThat(sourceCounts).containsEntry(SoftwareSource.BREW.name(), 1);
        assertThat(sourceCounts).containsEntry(SoftwareSource.WINGET.name(), 1);
        assertThat(sourceCounts).containsEntry(SoftwareSource.UNMANAGED.name(), 1);
    }

    @Test
    @DisplayName("listSoftware: delegates devicesCount enrichment to FleetDeviceCountEnricher — whatever count the enricher sets is what the user sees, and Fleet's raw hosts_count is discarded in the process")
    void listSoftware_delegatesEnrichmentToEnricher() {
        // Fleet says 31 devices; enricher correlates down to 2 real Machines.
        SoftwareTitle raw = new SoftwareTitle();
        raw.setId(42L);
        raw.setName("Chrome");
        raw.setHostsCount(31);
        raw.setVersions(List.of());
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(raw));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);
        simulateEnricherSetsCount(2);

        PageResult<SoftwareResponse> result = service.listSoftware("", 0, 20, null, null, null);

        assertThat(result.items()).hasSize(1);
        // The critical invariant: user sees the enricher-provided count, not Fleet's raw 31.
        assertThat(result.items().get(0).getDevicesCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("getSoftwareFilters: bypasses devicesCount enrichment — facet counts don't need it, and firing N Fleet /hosts calls per facet request is wasteful")
    void getSoftwareFilters_doesNotFireEnrichment() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(
                titleWithSource("Chocolatey app", "chocolatey_packages")));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);

        service.getSoftwareFilters(null, null);

        // Invariant: facet reads must never fire the enricher — that would explode into N Fleet
        // /hosts lookups per facet request.
        org.mockito.Mockito.verifyNoInteractions(deviceCountEnricher);
    }

    // Simulate the enricher's side-effect: write count back via the passed countSetter.
    // Its correlation math is tested in FleetDeviceCountEnricherTest, not here.
    @SuppressWarnings("unchecked")
    private void simulateEnricherSetsCount(int count) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            java.util.function.BiConsumer<SoftwareResponse, Integer> setter = inv.getArgument(4);
            rows.forEach(row -> setter.accept(row, count));
            return null;
        }).when(deviceCountEnricher).enrichFromHostSoftware(anyList(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("listSoftware: an unknown sort field is a client error (BadRequest), not a Fleet call")
    void listSoftware_unknownSortField_throwsBadRequest() {
        BadRequestException ex = org.junit.jupiter.api.Assertions.assertThrows(BadRequestException.class,
                () -> service.listSoftware("", 0, 20, sort("bogus", SortDirection.ASC), null, null));

        assertThat(ex.getMessage()).contains("bogus").contains("cveCount");
        org.mockito.Mockito.verifyNoInteractions(fleet);
    }

    private static SortInput sort(String field, SortDirection direction) {
        SortInput s = new SortInput();
        s.setField(field);
        s.setDirection(direction);
        return s;
    }

    @Test
    @DisplayName("listDevicesForSoftware: a machine with several versions or several Fleet hosts is one row listing its versions")
    void listDevices_oneRowPerMachine_versionsJoined() {
        SoftwareTitle title = new SoftwareTitle();
        title.setName("pip");
        SoftwareTitleVersion older = new SoftwareTitleVersion();
        older.setId(10L);
        older.setVersion("21.2.4");
        SoftwareTitleVersion newer = new SoftwareTitleVersion();
        newer.setId(11L);
        newer.setVersion("26.1.2");
        title.setVersions(List.of(newer, older));
        when(fleet.getSoftwareTitle(103L)).thenReturn(title);
        // host 1 and host 2 are the same machine (a duplicate Fleet host); host 3 is another machine
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenAnswer(inv ->
                ((HostSearchRequest) inv.getArgument(0)).getSoftwareVersionId() == 10L
                        ? List.of(host(1L, "u1", "mac"), host(2L, "u1", "mac"))
                        : List.of(host(1L, "u1", "mac"), host(3L, "u3", "pc")));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        Machine mac = new Machine();
        mac.setMachineId("m-mac");
        mac.setHostname("mac");
        Machine pc = new Machine();
        pc.setMachineId("m-pc");
        pc.setHostname("pc");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(Map.of(1L, mac, 2L, mac, 3L, pc));

        PageResult<SoftwareOnDeviceResponse> result = service.listDevicesForSoftware("103", null, null, 0, 50, null);

        assertThat(result.items())
                .extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getSoftwareVersion)
                .containsExactlyInAnyOrder(tuple("m-mac", "21.2.4, 26.1.2"), tuple("m-pc", "26.1.2"));
        assertThat(result.filteredCount()).isEqualTo(2);
        int counted = service.getSoftwareDeviceFilters("103", null, null).getStatuses().stream()
                .mapToInt(SoftwareFilterOption::getCount).sum();
        assertThat(counted).isEqualTo(2);
    }

    @Test
    @DisplayName("listDevicesForSoftware: the status filter keeps only devices whose status is selected")
    void listDevices_statusFilter() {
        SoftwareTitle title = new SoftwareTitle();
        title.setName("Google Chrome");
        SoftwareTitleVersion version = new SoftwareTitleVersion();
        version.setId(10L);
        version.setVersion("1.2.3");
        title.setVersions(List.of(version));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(host(1L, "u1", "host-1")));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setHostname("host-1");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(Map.of(1L, machine));

        // The device is UP_TO_DATE or OUTDATED; a lifecycle status it cannot have filters it out.
        SoftwareOnDeviceFilterInput drop = new SoftwareOnDeviceFilterInput();
        drop.setStatuses(List.of(SoftwareOnDeviceStatus.SCHEDULED_UNINSTALL));
        assertThat(service.listDevicesForSoftware("42", drop, null, 0, 50, null).items()).isEmpty();

        // Selecting both possible static statuses keeps it.
        SoftwareOnDeviceFilterInput keep = new SoftwareOnDeviceFilterInput();
        keep.setStatuses(List.of(SoftwareOnDeviceStatus.UP_TO_DATE, SoftwareOnDeviceStatus.OUTDATED));
        assertThat(service.listDevicesForSoftware("42", keep, null, 0, 50, null).items()).hasSize(1);
    }

    @Test
    @DisplayName("softwareDeviceFilters: facets the devices-on-software list by status")
    void softwareDeviceFilters_facetsByStatus() {
        SoftwareTitle title = new SoftwareTitle();
        title.setName("Google Chrome");
        SoftwareTitleVersion version = new SoftwareTitleVersion();
        version.setId(10L);
        version.setVersion("1.2.3");
        title.setVersions(List.of(version));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.searchHosts(any(HostSearchRequest.class))).thenReturn(List.of(host(1L, "u1", "host-1")));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        Machine machine = new Machine();
        machine.setMachineId("m-1");
        machine.setHostname("host-1");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(Map.of(1L, machine));

        SoftwareOnDeviceFilters filters = service.getSoftwareDeviceFilters("42", null, null);

        assertThat(filters.getStatuses()).isNotEmpty();
        int total = filters.getStatuses().stream().mapToInt(SoftwareFilterOption::getCount).sum();
        assertThat(total).isEqualTo(1); // one correlated device → one status bucket, count 1
        // non-null in the schema: no device has a value for these, so empty, never null
        assertThat(filters.getInstalledBy()).isEmpty();
        assertThat(filters.getAutoUpdateStatuses()).isEmpty();
        assertThat(filters.getOrganizations()).isEmpty();
        assertThat(filters.getDeviceStatuses()).isEmpty();
    }

    @Test
    @DisplayName("listSoftware: titles the enricher correlates to zero live devices are hidden from the list")
    void listSoftware_dropsZeroDeviceTitles() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(
                titleWithSource("Keep", "homebrew_packages"),
                titleWithSource("Drop", "homebrew_packages")));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            java.util.function.BiConsumer<SoftwareResponse, Integer> setter = inv.getArgument(4);
            rows.forEach(row -> setter.accept(row, "Keep".equals(row.getName()) ? 1 : 0));
            return null;
        }).when(deviceCountEnricher).enrichFromHostSoftware(anyList(), any(), any(), any(), any());

        PageResult<SoftwareResponse> result = service.listSoftware("", 0, 20, null, null, null);

        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("Keep");
    }

    @Test
    @DisplayName("listSoftware: a host's software version is counted under the title that owns that version id")
    @SuppressWarnings("unchecked")
    void listSoftware_keysHostSoftwareByTitleOfItsVersion() {
        SoftwareTitle chrome = titleWithSource("Chrome", "homebrew_packages");
        chrome.setId(42L);
        chrome.getVersions().get(0).setId(7L);
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of(chrome));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);
        simulateEnricherSetsCount(1);

        service.listSoftware("", 0, 20, null, null, null);

        org.mockito.ArgumentCaptor<java.util.function.Function<FleetSoftware, java.util.stream.Stream<String>>> keysOf =
                org.mockito.ArgumentCaptor.forClass(java.util.function.Function.class);
        org.mockito.ArgumentCaptor<java.util.function.Function<SoftwareResponse, String>> rowKey =
                org.mockito.ArgumentCaptor.forClass(java.util.function.Function.class);
        org.mockito.Mockito.verify(deviceCountEnricher)
                .enrichFromHostSoftware(anyList(), any(), keysOf.capture(), rowKey.capture(), any());
        assertThat(keysOf.getValue().apply(installed(7L))).containsExactly("42");
        assertThat(keysOf.getValue().apply(installed(8L))).isEmpty();
        assertThat(rowKey.getValue().apply(SoftwareResponse.builder().id("42").build())).isEqualTo("42");
    }

    private static FleetSoftware installed(long versionId) {
        FleetSoftware software = new FleetSoftware();
        software.setId(versionId);
        return software;
    }

    private static SoftwareTitle titleWithSource(String name, String fleetSource) {
        SoftwareTitle t = new SoftwareTitle();
        t.setName(name);
        t.setSource(fleetSource);
        SoftwareTitleVersion v = new SoftwareTitleVersion();
        v.setVersion("1.0");
        t.setVersions(List.of(v));
        return t;
    }

    @Test
    @DisplayName("listVulnerabilitiesForSoftware: one CVE affecting many versions is a single row, versions aggregated")
    void listVulnerabilitiesForSoftware_dedupsByCve() {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setName("setuptools");
        title.setVersions(List.of(
                versionWithCve("10.0", "CVE-2026-59890"),
                versionWithCve("9.0", "CVE-2026-59890"),
                versionWithCve("58.0.4", "CVE-2026-59890")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.getVulnerability(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new com.openframe.sdk.fleetmdm.model.Vulnerability());

        PageResult<SoftwareVulnerabilityResponse> result =
                service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, null, true);

        assertThat(result.items()).hasSize(1);
        SoftwareVulnerabilityResponse row = result.items().get(0);
        assertThat(row.getCveId()).isEqualTo("CVE-2026-59890");
        // one row, versions aggregated in numeric (not lexicographic) order
        assertThat(row.getAffectedVersion()).isEqualTo("9.0, 10.0, 58.0.4");
    }

    @Test
    @DisplayName("listVulnerabilitiesForSoftware: a CVE Fleet has no record for (null enrichment) does not NPE")
    void listVulnerabilitiesForSoftware_nullEnrichment_noNpe() {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setName("setuptools");
        title.setVersions(List.of(versionWithCve("58.0.4", "CVE-2026-00000")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.getVulnerability(org.mockito.ArgumentMatchers.anyString())).thenReturn(null); // 404 from Fleet

        PageResult<SoftwareVulnerabilityResponse> result =
                service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, null, true);

        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).getCveId()).isEqualTo("CVE-2026-00000");
        assertThat(result.items().get(0).getSeverity()).isNull(); // no enrichment → no severity
    }

    private static SoftwareTitleVersion versionWithCve(String version, String cve) {
        SoftwareTitleVersion v = new SoftwareTitleVersion();
        v.setVersion(version);
        v.setVulnerabilities(List.of(cve));
        return v;
    }

    @Test
    void listSoftwareForDevice_titleWithCves_rowCarriesInstalledVersionAndHostScopedSummary() {
        // setup
        stubInventory(
                List.of(title(11L, "node", "homebrew_packages", "20.1", CVE_CRITICAL, CVE_MEDIUM)),
                List.of(hostSoftware("node", "20.1",
                        vulnerability(CVE_CRITICAL, 9.8, null), vulnerability(CVE_MEDIUM, 5.0, null))));

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items())
                .extracting(SoftwareResponse::getId, SoftwareResponse::getName, SoftwareResponse::getSource,
                        SoftwareResponse::getCurrentVersion, SoftwareResponse::getOlderVersionsCount)
                .containsExactly(tuple("11", "node", SoftwareSource.BREW, "20.1", 0));
        assertThat(result.items())
                .extracting(row -> row.getVulnerabilitySummary().getCveCount(),
                        row -> row.getVulnerabilitySummary().getHighestSeverity())
                .containsExactly(tuple(2, SoftwareCveSeverity.CRITICAL));
    }

    @Test
    void listSoftwareForDevice_titleWithoutCves_summaryIsNull() {
        // setup
        stubInventory(List.of(title(11L, "node", "homebrew_packages", "20.1")), List.of());

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getVulnerabilitySummary).containsOnlyNulls();
    }

    @Test
    void listSoftwareForDevice_sourcesFilter_keepsMatchingTitlesOnly() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "apps", "120.0"), title(11L, "node", "homebrew_packages", "20.1")),
                List.of());
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setSources(List.of(SoftwareSource.BREW));

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, filter, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("node");
    }

    @Test
    void listSoftwareForDevice_sourcesFilter_readsTheSourceTheCatalogSets() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "programs", "141.0"), title(11L, "Contoso Tool", "programs", "1.0")),
                List.of());
        catalogMatchesWingetOnDevice("Google Chrome");
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setSources(List.of(SoftwareSource.WINGET));

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, filter, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("Google Chrome");
    }

    @Test
    void listSoftwareForDevice_manageableOnly_keepsTheTitlesAManagerManages() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "programs", "141.0"), title(11L, "Contoso Tool", "programs", "1.0"),
                        title(12L, "node", "homebrew_packages", "20.1")),
                List.of());
        catalogMatchesWingetOnDevice("Google Chrome");
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setManageable(true);

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, filter, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("Google Chrome", "node");
    }

    @Test
    void listSoftwareForDevice_notManageable_keepsTheTitlesNoManagerManages() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "programs", "141.0"), title(11L, "Contoso Tool", "programs", "1.0"),
                        title(12L, "node", "homebrew_packages", "20.1")),
                List.of());
        catalogMatchesWingetOnDevice("Google Chrome");
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setManageable(false);

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, filter, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("Contoso Tool");
    }

    @Test
    void listSoftwareForDevice_minSeverityHigh_titlesBelowBandExcluded() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "apps", "120.0", CVE_CRITICAL),
                        title(11L, "node", "homebrew_packages", "20.1", CVE_MEDIUM)),
                List.of(hostSoftware("Google Chrome", "120.0", vulnerability(CVE_CRITICAL, 9.8, null)),
                        hostSoftware("node", "20.1", vulnerability(CVE_MEDIUM, 5.0, null))));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setMinSeverity(SoftwareCveSeverity.HIGH);

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, filter, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("Google Chrome");
    }

    @Test
    void listSoftwareForDevice_defaultOrder_byNameCaseInsensitive() {
        // setup
        stubInventory(
                List.of(title(12L, "zsh", "homebrew_packages", "5.9"),
                        title(10L, "Google Chrome", "apps", "120.0"),
                        title(11L, "node", "homebrew_packages", "20.1")),
                List.of());

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items())
                .extracting(SoftwareResponse::getName)
                .containsExactly("Google Chrome", "node", "zsh");
    }

    @Test
    void listSoftwareForDevice_pageRequested_everyFilteredRowCountedFromHostSoftwareNotPerRow() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "apps", "120.0"),
                        title(11L, "node", "homebrew_packages", "20.1"),
                        title(12L, "zsh", "homebrew_packages", "5.9")),
                List.of());

        // execution
        PageResult<SoftwareResponse> result = service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, 2, null);

        // verifications
        assertThat(result.hasNext()).isTrue();
        assertThat(result.filteredCount()).isEqualTo(3);
        verify(deviceCountEnricher).enrichFromHostSoftware(pageRowsCaptor.capture(), any(), any(), any(), any());
        assertThat(pageRowsCaptor.getValue())
                .extracting(SoftwareResponse::getName)
                .containsExactly("Google Chrome", "node", "zsh");
        verify(deviceCountEnricher, never()).enrich(anyList(), any(), any());
    }

    @Test
    void listSoftwareForDevice_sortDevicesCountDesc_orderedByFleetWideCount() {
        // setup
        stubInventory(
                List.of(title(10L, "Google Chrome", "apps", "120.0"),
                        title(11L, "node", "homebrew_packages", "20.1"),
                        title(12L, "zsh", "homebrew_packages", "5.9")),
                List.of());
        simulateEnricherSetsCounts(Map.of("Google Chrome", 1, "node", 5, "zsh", 3));
        SortInput sort = SortInput.builder().field("devicesCount").direction(SortDirection.DESC).build();

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, sort);

        // verifications
        assertThat(result.items())
                .extracting(SoftwareResponse::getName, SoftwareResponse::getDevicesCount)
                .containsExactly(tuple("node", 5), tuple("zsh", 3), tuple("Google Chrome", 1));
    }

    @Test
    void listSoftwareForDevice_pageRequested_devicesCountKeyedByCatalogTitleOfHostSoftwareVersion() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID))
                .thenReturn(HostInventory.of(List.of(title(10L, "Google Chrome", "apps", "120.0")), List.of()));
        SoftwareTitlesResponse catalog = catalog(10L, 7L);
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(catalog);
        FleetSoftware chromeVersion = installed(7L);

        // execution
        service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        verify(deviceCountEnricher).enrichFromHostSoftware(anyList(), any(), keysOfCaptor.capture(), any(), any());
        assertThat(keysOfCaptor.getValue().apply(chromeVersion)).containsExactly("10");
    }

    @Test
    void listSoftwareForDevice_emptyInventory_emptyPageWithoutCatalogOrCountLookups() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.empty());

        // execution
        PageResult<SoftwareResponse> result =
                service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);

        // verifications
        assertThat(result.items()).isEmpty();
        assertThat(result.filteredCount()).isZero();
        verify(fleet, never()).listSoftwareTitles(any(SoftwareTitleRequest.class));
        verifyNoInteractions(deviceCountEnricher);
    }

    @Test
    void listSoftwareForDevice_unknownSortField_throwsBadRequestBeforeLoadingInventory() {
        // setup
        SortInput sort = SortInput.builder().field("publisher").build();

        // execution
        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, sort));

        // verifications
        assertThat(ex.getMessage()).contains("publisher").contains("Sortable fields");
        verify(deviceHostInventoryLoader, never()).load(fleet, MACHINE_ID);
    }

    @Test
    void getDeviceSoftwareFilters_titlesWithMixedSourcesAndSeverities_countedPerValueWithoutCountLookups() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.of(
                List.of(title(10L, "Google Chrome", "apps", "120.0", CVE_CRITICAL),
                        title(11L, "node", "homebrew_packages", "20.1", CVE_MEDIUM),
                        title(12L, "zsh", "homebrew_packages", "5.9")),
                List.of(hostSoftware("Google Chrome", "120.0", vulnerability(CVE_CRITICAL, 9.8, null)),
                        hostSoftware("node", "20.1", vulnerability(CVE_MEDIUM, 5.0, null)))));

        // execution
        SoftwareFilters filters = service.getDeviceSoftwareFilters(MACHINE_ID, null);

        // verifications
        assertThat(filters.getSources())
                .extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("BREW", 2), tuple("UNMANAGED", 1));
        assertThat(filters.getSeverities())
                .extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("CRITICAL", 1), tuple("MEDIUM", 1));
        assertThat(filters.getVersionStatuses()).isEmpty();
        verifyNoInteractions(deviceCountEnricher);
        verify(fleet, never()).listSoftwareTitles(any(SoftwareTitleRequest.class));
    }

    @Test
    void getDeviceSoftwareFilters_searchApplied_onlyMatchingTitlesCounted() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.of(
                List.of(title(10L, "Google Chrome", "apps", "120.0"), title(11L, "node", "homebrew_packages", "20.1")),
                List.of()));

        // execution
        SoftwareFilters filters = service.getDeviceSoftwareFilters(MACHINE_ID, "chrome");

        // verifications
        assertThat(filters.getSources())
                .extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("UNMANAGED", 1));
    }

    @Test
    void getDeviceSoftwareFilters_emptyInventory_emptyFacets() {
        // setup
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.empty());

        // execution
        SoftwareFilters filters = service.getDeviceSoftwareFilters(MACHINE_ID, null);

        // verifications
        assertThat(filters.getSources()).isEmpty();
        assertThat(filters.getSeverities()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private void simulateEnricherSetsCounts(Map<String, Integer> countByName) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            java.util.function.BiConsumer<SoftwareResponse, Integer> setter = inv.getArgument(4);
            rows.forEach(row -> setter.accept(row, countByName.get(row.getName())));
            return null;
        }).when(deviceCountEnricher).enrichFromHostSoftware(anyList(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("softwareDevices status: a device on the highest version seen is UP_TO_DATE, the rest OUTDATED, in numeric order")
    void listDevices_statusAgainstTheHighestVersion() {
        stubDevices("homebrew_packages", device("m-1", "9.0"), device("m-2", "10.0"));

        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        assertThat(rows).extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getStatus)
                .containsExactlyInAnyOrder(tuple("m-1", SoftwareOnDeviceStatus.OUTDATED), tuple("m-2", SoftwareOnDeviceStatus.UP_TO_DATE));
    }

    @Test
    @DisplayName("softwareDevices status: with a catalog release out, a device on the highest installed version is OUTDATED too")
    void listDevices_statusAgainstTheCatalog() {
        stubDevices("homebrew_packages", device("m-1", "5.8.3"), device("m-2", "5.8.4"));
        catalogLatestIs("5.8.5");

        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        assertThat(rows).extracting(SoftwareOnDeviceResponse::getStatus)
                .containsOnly(SoftwareOnDeviceStatus.OUTDATED);
    }

    @Test
    @DisplayName("softwareDevices status: a device past a lagging catalog is UP_TO_DATE")
    void listDevices_devicePastTheCatalog_upToDate() {
        stubDevices("homebrew_packages", device("m-1", "5.8.5"));
        catalogLatestIs("5.8.4");

        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        assertThat(rows).extracting(SoftwareOnDeviceResponse::getStatus).containsExactly(SoftwareOnDeviceStatus.UP_TO_DATE);
    }

    @Test
    @DisplayName("software list: the policies set auto-update first, then the catalog fills the rows they do not cover")
    void listSoftware_policiesThenCatalog() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of());
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);

        service.listSoftware(null, 0, 20, null, null, null);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(autoUpdateService, catalogStatus);
        order.verify(autoUpdateService).applyToSoftware(anyList());
        order.verify(catalogStatus).apply(anyList());
    }

    @ParameterizedTest
    @MethodSource("sourcesAndTheirTitles")
    void listSoftware_sourcesFilter_keepsTheTitlesOfTheChosenSources(List<SoftwareSource> sources, List<String> expected) {
        // setup
        stubTitles(titleWithSource("git", "chocolatey_packages"), titleWithSource("node", "homebrew_packages"),
                titleWithSource("7zip", "winget_packages"), titleWithSource("Google Chrome", "programs"),
                titleWithSource("Contoso Tool", "programs"));
        catalogMatchesWinget("Google Chrome");
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setSources(sources);

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactlyElementsOf(expected);
    }

    @ParameterizedTest
    @MethodSource("autoUpdateStatusesAndTheirTitles")
    void listSoftware_autoUpdateStatusesFilter_keepsTheTitlesWithTheChosenStatuses(
            List<SoftwareAutoUpdateStatus> statuses, List<String> expected) {
        // setup
        stubTitles(titleWithSource("Google Chrome", "programs"), titleWithSource("Slack", "programs"),
                titleWithSource("Contoso Tool", "programs"), titleWithSource("uBlock", "chrome_extensions"));
        policiesSetAutoUpdate(Map.of("Google Chrome", SoftwareAutoUpdateStatus.ON));
        catalogSetsAutoUpdate(Map.of("Slack", SoftwareAutoUpdateStatus.OFF, "Contoso Tool", SoftwareAutoUpdateStatus.NO_PACKAGE));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setAutoUpdateStatuses(statuses);

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactlyElementsOf(expected);
    }

    @ParameterizedTest
    @MethodSource("osTypesAndTheirTitles")
    void listSoftware_osTypesFilter_keepsTheTitlesOfTheChosenSystems(List<OsType> osTypes, List<String> expected) {
        // setup
        stubTitles(titleWithSource("Google Chrome", "programs"), titleWithSource("node", "homebrew_packages"),
                titleWithSource("uBlock", "chrome_extensions"));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setOsTypes(osTypes);

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactlyElementsOf(expected);
        verify(autoUpdateService).applyToSoftware(result.items());
    }

    @ParameterizedTest
    @MethodSource("manageableWithOtherFiltersAndTheirTitles")
    void listSoftware_manageableWithAnotherFilter_bothNarrow(SoftwareFilterInput filter, List<String> expected) {
        // setup
        stubTitles(titleWithSource("git", "chocolatey_packages"), titleWithSource("node", "homebrew_packages"),
                titleWithSource("Google Chrome", "programs"), titleWithSource("Contoso Tool", "programs"));
        catalogMatchesWinget("Google Chrome");

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 20, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactlyElementsOf(expected);
    }

    @Test
    void listSoftware_sourcesFilterWithAPage_statusesSetOnEveryRowOnceAndTheTotalFollowsTheFilter() {
        // setup
        stubTitles(titleWithSource("node", "homebrew_packages"), titleWithSource("jq", "homebrew_packages"),
                titleWithSource("Contoso Tool", "programs"));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setSources(List.of(SoftwareSource.BREW));

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 1, null, null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("node");
        assertThat(result.filteredCount()).isEqualTo(2);
        verify(autoUpdateService).applyToSoftware(pageRowsCaptor.capture());
        assertThat(pageRowsCaptor.getValue()).hasSize(3);
    }

    @Test
    void listDevicesForSoftware_updateScheduledForTheSoftware_devicesOfTheScheduleAreScheduledUpdate() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "9.0"), device("m-2", "10.0"), device("m-3", "10.0"));
        SoftwareSchedule update = schedule(SoftwareAction.UPDATE, scheduledPackage("42", "xz"));
        stubUpcomingSchedules(update);
        when(softwareScheduleTargetResolver.resolveMachineIds(update)).thenReturn(List.of("m-1", "m-2", "m-9"));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getStatus)
                .containsExactly(tuple("m-1", SoftwareOnDeviceStatus.SCHEDULED_UPDATE),
                        tuple("m-2", SoftwareOnDeviceStatus.SCHEDULED_UPDATE),
                        tuple("m-3", SoftwareOnDeviceStatus.UP_TO_DATE));
    }

    @Test
    void listDevicesForSoftware_updateScheduledForTheManagingPackage_devicesOfTheScheduleAreScheduledUpdate() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "9.0"), device("m-2", "10.0"));
        PackageCatalogEntry xz = PackageCatalogEntry.builder().manager(PackageManagerType.BREW).packageId("xz").build();
        catalogManagesWith(xz);
        SoftwareSchedule update = schedule(SoftwareAction.UPDATE, scheduledPackage(null, "xz"));
        stubUpcomingSchedules(update);
        when(softwareScheduleTargetResolver.resolveMachineIds(update)).thenReturn(List.of("m-1"));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getStatus)
                .containsExactly(tuple("m-1", SoftwareOnDeviceStatus.SCHEDULED_UPDATE),
                        tuple("m-2", SoftwareOnDeviceStatus.UP_TO_DATE));
    }

    @Test
    void listDevicesForSoftware_schedulesOfOtherSoftwareOrInstall_statusesKeptWithoutResolvingTheirDevices() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "9.0"), device("m-2", "10.0"));
        PackageCatalogEntry xz = PackageCatalogEntry.builder().manager(PackageManagerType.BREW).packageId("xz").build();
        catalogManagesWith(xz);
        SoftwareSchedule install = schedule(SoftwareAction.INSTALL, scheduledPackage("42", "xz"));
        SoftwareSchedule otherSoftware = schedule(SoftwareAction.UPDATE, scheduledPackage("43", "jq"));
        SoftwareSchedule noPackages = SoftwareSchedule.builder().action(SoftwareAction.UPDATE).build();
        stubUpcomingSchedules(install, otherSoftware, noPackages);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getStatus)
                .containsExactly(SoftwareOnDeviceStatus.OUTDATED, SoftwareOnDeviceStatus.UP_TO_DATE);
        verify(softwareScheduleTargetResolver).resolveMachineIdsAwaitingDeviceTime(List.of());
        verifyNoMoreInteractions(softwareScheduleTargetResolver);
    }

    @Test
    void listDevicesForSoftware_noScheduleStubbed_onlyActiveSchedulesWithARunAheadAreAsked() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "9.0"));
        Instant before = Instant.now();

        // execution
        service.listDevicesForSoftware("42", null, null, 0, 50, null);

        // verifications
        verify(softwareScheduleRepository).findByTenantIdAndStatusAndNextRunAtGreaterThanOrderByNextRunAtAsc(
                eq("t1"), eq(ScriptStatus.ACTIVE), nowCaptor.capture());
        assertThat(nowCaptor.getValue()).isBetween(before, Instant.now());
    }

    @Test
    void listDevicesForSoftware_scheduledUpdateStatusFilter_onlyDevicesOfTheScheduleAndTheFacetCountsThem() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "9.0"), device("m-2", "9.0"), device("m-3", "10.0"));
        SoftwareSchedule update = schedule(SoftwareAction.UPDATE, scheduledPackage("42", "xz"));
        stubUpcomingSchedules(update);
        when(softwareScheduleTargetResolver.resolveMachineIds(update)).thenReturn(List.of("m-1"));
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setStatuses(List.of(SoftwareOnDeviceStatus.SCHEDULED_UPDATE));

        // execution
        PageResult<SoftwareOnDeviceResponse> result = service.listDevicesForSoftware("42", filter, null, 0, 50, null);
        SoftwareOnDeviceFilters facets = service.getSoftwareDeviceFilters("42", null, null);

        // verifications
        assertThat(result.items()).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-1");
        assertThat(result.filteredCount()).isEqualTo(1);
        assertThat(facets.getStatuses()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("UP_TO_DATE", 1), tuple("OUTDATED", 1), tuple("SCHEDULED_UPDATE", 1));
    }

    @Test
    @DisplayName("software detail: the policies set auto-update first, then the catalog fills the row")
    void findById_policiesThenCatalog() {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setName("xz");
        title.setSource("homebrew_packages");
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);

        assertThat(service.findById("42")).isPresent();

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(autoUpdateService, catalogStatus);
        order.verify(autoUpdateService).applyToSoftware(argThat(rows -> rows.size() == 1));
        order.verify(catalogStatus).apply(argThat(rows -> rows.size() == 1 && "xz".equals(rows.get(0).getName())));
    }

    @Test
    @DisplayName("managing package: the catalog package the statuses put on the title")
    void getManagingPackage_titleACatalogPackageManages_returnsThePackage() {
        PackageCatalogEntry xz = PackageCatalogEntry.builder().manager(PackageManagerType.BREW).packageId("xz").build();
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setName("xz");
        title.setSource("homebrew_packages");
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setManagingPackage(xz));
            return null;
        }).when(catalogStatus).apply(anyList());

        assertThat(service.getManagingPackage("42")).isSameAs(xz);
    }

    @Test
    @DisplayName("managing package: a title no package manager manages is a client error naming the title")
    void getManagingPackage_titleNoPackageManages_badRequestNamingTheTitle() {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setName("Adobe Acrobat");
        title.setSource("programs");
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);

        BadRequestException ex = assertThrows(BadRequestException.class, () -> service.getManagingPackage("42"));
        assertThat(ex.getMessage()).isEqualTo("No package manager manages Adobe Acrobat");
    }

    @Test
    @DisplayName("software filters: the facets count the statuses the policies and the catalog set")
    void getSoftwareFilters_policiesThenCatalog() {
        SoftwareTitlesResponse response = mock(SoftwareTitlesResponse.class);
        when(response.getSoftwareTitles()).thenReturn(List.of());
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);

        service.getSoftwareFilters(null, null);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(autoUpdateService, catalogStatus);
        order.verify(autoUpdateService).applyToSoftware(anyList());
        order.verify(catalogStatus).apply(anyList());
    }

    @Test
    @DisplayName("device software list and its filters: the device's policies first, then the catalog")
    void deviceSoftware_policiesThenCatalog() {
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.empty());

        service.listSoftwareForDevice(MACHINE_ID, null, null, FIRST_PAGE, PAGE_SIZE, null);
        service.getDeviceSoftwareFilters(MACHINE_ID, null);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(autoUpdateService, catalogStatus);
        order.verify(autoUpdateService).applyToSoftwareOnDevice(eq(MACHINE_ID), anyList());
        order.verify(catalogStatus).applyOnDevice(eq(MACHINE_ID), anyList(), anySet());
        order.verify(autoUpdateService).applyToSoftwareOnDevice(eq(MACHINE_ID), anyList());
        order.verify(catalogStatus).applyOnDevice(eq(MACHINE_ID), anyList(), anySet());
    }

    // null matches every row
    private void catalogMatchesWinget(String name) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.stream().filter(row -> name == null || name.equals(row.getName()))
                    .forEach(row -> row.setSource(SoftwareSource.WINGET));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    private void catalogMatchesWingetOnDevice(String name) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(1);
            rows.stream().filter(row -> name == null || name.equals(row.getName()))
                    .forEach(row -> row.setSource(SoftwareSource.WINGET));
            return null;
        }).when(catalogStatus).applyOnDevice(eq(MACHINE_ID), anyList(), anySet());
    }

    private void catalogManagesWith(PackageCatalogEntry managingPackage) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setManagingPackage(managingPackage));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    private void policiesSetAutoUpdate(Map<String, SoftwareAutoUpdateStatus> statusByName) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setAutoUpdate(statusByName.get(row.getName())));
            return null;
        }).when(autoUpdateService).applyToSoftware(anyList());
    }

    // as SoftwareCatalogStatus: a row the policies already set keeps its auto-update
    private void catalogSetsAutoUpdate(Map<String, SoftwareAutoUpdateStatus> statusByName) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.stream().filter(row -> row.getAutoUpdate() == null)
                    .forEach(row -> row.setAutoUpdate(statusByName.get(row.getName())));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    private void stubTitles(SoftwareTitle... titles) {
        SoftwareTitlesResponse response = new SoftwareTitlesResponse();
        response.setSoftwareTitles(List.of(titles));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);
        simulateEnricherSetsCount(1);
    }

    private void stubUpcomingSchedules(SoftwareSchedule... schedules) {
        when(softwareScheduleRepository.findByTenantIdAndStatusAndNextRunAtGreaterThanOrderByNextRunAtAsc(
                eq("t1"), eq(ScriptStatus.ACTIVE), any(Instant.class))).thenReturn(List.of(schedules));
    }

    private static SoftwareSchedule schedule(SoftwareAction action, SoftwareSchedulePackage scheduledPackage) {
        return SoftwareSchedule.builder().tenantId("t1").action(action).packages(List.of(scheduledPackage)).build();
    }

    private static SoftwareSchedulePackage scheduledPackage(String softwareId, String packageName) {
        return SoftwareSchedulePackage.builder()
                .packageManager(PackageManagerType.BREW).packageName(packageName).softwareId(softwareId).build();
    }

    private static Stream<Arguments> sourcesAndTheirTitles() {
        return Stream.of(
                Arguments.of(List.of(SoftwareSource.WINGET), List.of("7zip", "Google Chrome")),
                Arguments.of(List.of(SoftwareSource.BREW), List.of("node")),
                Arguments.of(List.of(SoftwareSource.CHOCOLATEY), List.of("git")),
                Arguments.of(List.of(SoftwareSource.UNMANAGED), List.of("Contoso Tool")),
                Arguments.of(List.of(SoftwareSource.BREW, SoftwareSource.UNMANAGED), List.of("node", "Contoso Tool")));
    }

    private static Stream<Arguments> autoUpdateStatusesAndTheirTitles() {
        return Stream.of(
                Arguments.of(List.of(SoftwareAutoUpdateStatus.ON), List.of("Google Chrome")),
                Arguments.of(List.of(SoftwareAutoUpdateStatus.OFF), List.of("Slack")),
                Arguments.of(List.of(SoftwareAutoUpdateStatus.NO_PACKAGE), List.of("Contoso Tool")),
                Arguments.of(List.of(SoftwareAutoUpdateStatus.ON, SoftwareAutoUpdateStatus.NO_PACKAGE),
                        List.of("Google Chrome", "Contoso Tool")));
    }

    private static Stream<Arguments> osTypesAndTheirTitles() {
        return Stream.of(
                Arguments.of(List.of(OsType.WINDOWS), List.of("Google Chrome")),
                Arguments.of(List.of(OsType.MAC_OS), List.of("node")),
                Arguments.of(List.of(OsType.WINDOWS, OsType.MAC_OS), List.of("Google Chrome", "node")));
    }

    private static Stream<Arguments> manageableWithOtherFiltersAndTheirTitles() {
        SoftwareFilterInput manageableBrewOrUnmanaged = new SoftwareFilterInput();
        manageableBrewOrUnmanaged.setManageable(true);
        manageableBrewOrUnmanaged.setSources(List.of(SoftwareSource.BREW, SoftwareSource.UNMANAGED));
        SoftwareFilterInput notManageableBrewOrUnmanaged = new SoftwareFilterInput();
        notManageableBrewOrUnmanaged.setManageable(false);
        notManageableBrewOrUnmanaged.setSources(List.of(SoftwareSource.BREW, SoftwareSource.UNMANAGED));
        SoftwareFilterInput manageableOnWindows = new SoftwareFilterInput();
        manageableOnWindows.setManageable(true);
        manageableOnWindows.setOsTypes(List.of(OsType.WINDOWS));
        return Stream.of(
                Arguments.of(manageableBrewOrUnmanaged, List.of("node")),
                Arguments.of(notManageableBrewOrUnmanaged, List.of("Contoso Tool")),
                Arguments.of(manageableOnWindows, List.of("git", "Google Chrome")));
    }

    // what SoftwareCatalogStatus does for a title the catalog carries: its newest release becomes the latest version
    private void catalogLatestIs(String version) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setLatestVersion(version));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    @Test
    @DisplayName("softwareDevices sort: by softwareVersion in numeric order, both directions; an unknown field is a client error before Fleet")
    void listDevices_sortBySoftwareVersion() {
        stubDevices("apps", device("m-1", "9.0"), device("m-2", "10.0"), device("m-3", "1.5"));

        assertThat(service.listDevicesForSoftware("42", null, null, 0, 50, sort("softwareVersion", SortDirection.ASC)).items())
                .extracting(SoftwareOnDeviceResponse::getSoftwareVersion).containsExactly("1.5", "9.0", "10.0");
        assertThat(service.listDevicesForSoftware("42", null, null, 0, 50, sort("softwareVersion", SortDirection.DESC)).items())
                .extracting(SoftwareOnDeviceResponse::getSoftwareVersion).containsExactly("10.0", "9.0", "1.5");
    }

    @Test
    void listDevices_unknownSortField_rejectedBeforeFleet() {
        assertThrows(BadRequestException.class,
                () -> service.listDevicesForSoftware("42", null, null, 0, 50, sort("hostname", SortDirection.ASC)));
        verifyNoInteractions(fleet);
    }

    @Test
    @DisplayName("softwareDevices installedBy: the package manager Fleet names; an app it only calls apps/programs is unknown, not Manually")
    void listDevices_installedBy() {
        stubDevices("homebrew_packages", device("m-1", "1.0"));
        assertThat(service.listDevicesForSoftware("42", null, null, 0, 50, null).items())
                .extracting(SoftwareOnDeviceResponse::getInstalledBy).containsExactly(SoftwareSource.BREW);

        stubDevices("apps", device("m-1", "1.0"));
        assertThat(service.listDevicesForSoftware("42", null, null, 0, 50, null).items().get(0).getInstalledBy()).isNull();
    }

    @Test
    void listDevicesForSoftware_programWingetMatches_wingetOnDevicesWhereWingetRuns() {
        // setup
        Machine present = withWinget(device("m-1", "1.0"), PackageManagerState.PRESENT);
        Machine unsupported = withWinget(device("m-2", "1.0"), PackageManagerState.UNSUPPORTED);
        Machine missing = withWinget(device("m-3", "1.0"), PackageManagerState.MISSING);
        Machine unreported = device("m-4", "1.0");
        stubDevices("programs", present, unsupported, missing, unreported);
        catalogMatchesWinget(null);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows)
                .extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getInstalledBy)
                .containsExactly(tuple("m-1", SoftwareSource.WINGET), tuple("m-2", null), tuple("m-3", null),
                        tuple("m-4", SoftwareSource.WINGET));
    }

    @Test
    void listDevicesForSoftware_installedByWingetFilter_onlyDevicesWingetManages() {
        // setup
        Machine present = withWinget(device("m-1", "1.0"), PackageManagerState.PRESENT);
        Machine unsupported = withWinget(device("m-2", "1.0"), PackageManagerState.UNSUPPORTED);
        stubDevices("programs", present, unsupported);
        catalogMatchesWinget(null);
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setInstalledBy(List.of(SoftwareSource.WINGET));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", filter, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-1");
    }

    @Test
    void listDevicesForSoftware_manageable_splitsTheDevicesByWhetherWingetManagesTheTitleThere() {
        // setup
        Machine present = withWinget(device("m-1", "1.0"), PackageManagerState.PRESENT);
        Machine unsupported = withWinget(device("m-2", "1.0"), PackageManagerState.UNSUPPORTED);
        stubDevices("programs", present, unsupported);
        catalogMatchesWinget(null);
        SoftwareOnDeviceFilterInput only = new SoftwareOnDeviceFilterInput();
        only.setManageable(true);
        SoftwareOnDeviceFilterInput rest = new SoftwareOnDeviceFilterInput();
        rest.setManageable(false);

        // execution
        List<SoftwareOnDeviceResponse> manageable = service.listDevicesForSoftware("42", only, null, 0, 50, null).items();
        List<SoftwareOnDeviceResponse> notManageable = service.listDevicesForSoftware("42", rest, null, 0, 50, null).items();

        // verifications
        assertThat(manageable).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-1");
        assertThat(notManageable).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-2");
    }

    @Test
    void listDevicesForSoftware_chocolateyTitle_installedByChocolateyOnlyOnDevicesOwningItsManagingPackage() {
        // setup
        Machine owner = device("m-1", "24.08");
        Machine notOwner = device("m-2", "24.09");
        stubDevices("chocolatey_packages", owner, notOwner);
        catalogManagesWith(chocoPackage("7zip"));
        chocoEnabledAndOwnedBy("7zip", owner);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows)
                .extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getInstalledBy,
                        SoftwareOnDeviceResponse::getAutoUpdate)
                .containsExactly(tuple("m-1", SoftwareSource.CHOCOLATEY, SoftwareAutoUpdateStatus.OFF),
                        tuple("m-2", null, null));
    }

    @Test
    void listDevicesForSoftware_installedByChocolateyFilter_onlyDevicesOwningTheManagingPackage() {
        // setup
        Machine owner = device("m-1", "24.08");
        Machine notOwner = device("m-2", "24.09");
        stubDevices("chocolatey_packages", owner, notOwner);
        catalogManagesWith(chocoPackage("7zip"));
        chocoEnabledAndOwnedBy("7zip", owner);
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setInstalledBy(List.of(SoftwareSource.CHOCOLATEY));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", filter, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-1");
    }

    @Test
    void listDevicesForSoftware_manageableOfAChocolateyTitle_splitsTheDevicesByOwnership() {
        // setup
        Machine owner = device("m-1", "24.08");
        Machine notOwner = device("m-2", "24.09");
        stubDevices("chocolatey_packages", owner, notOwner);
        catalogManagesWith(chocoPackage("7zip"));
        chocoEnabledAndOwnedBy("7zip", owner);
        SoftwareOnDeviceFilterInput rest = new SoftwareOnDeviceFilterInput();
        rest.setManageable(false);

        // execution
        List<SoftwareOnDeviceResponse> notManageable = service.listDevicesForSoftware("42", rest, null, 0, 50, null).items();

        // verifications
        assertThat(notManageable).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-2");
    }

    @Test
    void listDevicesForSoftware_chocolateyTitleWhileChocoIsDisabled_installedByChocolateyOnEveryDevice() {
        // setup
        stubDevices("chocolatey_packages", device("m-1", "24.08"), device("m-2", "24.09"));
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(false);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows)
                .extracting(row -> row.getDevice().getMachineId(), SoftwareOnDeviceResponse::getInstalledBy,
                        SoftwareOnDeviceResponse::getAutoUpdate)
                .containsExactly(tuple("m-1", SoftwareSource.CHOCOLATEY, SoftwareAutoUpdateStatus.OFF),
                        tuple("m-2", SoftwareSource.CHOCOLATEY, SoftwareAutoUpdateStatus.OFF));
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void listDevicesForSoftware_installedByChocolateyFilterWhileChocoIsDisabled_everyDeviceOfTheTitle() {
        // setup
        stubDevices("chocolatey_packages", device("m-1", "24.08"), device("m-2", "24.09"));
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(false);
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setInstalledBy(List.of(SoftwareSource.CHOCOLATEY));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", filter, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-1", "m-2");
    }

    @Test
    void listDevicesForSoftware_chocolateyTitleWithACatalogEntryWhileChocoIsDisabled_ownershipNotAsked() {
        // setup
        stubDevices("chocolatey_packages", device("m-1", "24.08"), device("m-2", "24.09"));
        catalogManagesWith(chocoPackage("7zip"));
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(false);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getInstalledBy)
                .containsExactly(SoftwareSource.CHOCOLATEY, SoftwareSource.CHOCOLATEY);
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void listDevicesForSoftware_chocolateyTitleWithoutACatalogEntryWhileChocoIsEnabled_installedByUnknown() {
        // setup
        stubDevices("chocolatey_packages", device("m-1", "24.08"), device("m-2", "24.09"));
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(true);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getInstalledBy).containsOnlyNulls();
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void listDevicesForSoftware_chocolateyTitleOnSeveralDevices_tenantSettingReadOnce() {
        // setup
        SoftwareSettingsService softwareSettingsService = mock(SoftwareSettingsService.class);
        when(softwareSettingsService.updatesExistingChocolateyPackages()).thenReturn(true);
        ChocoPackageOwnership ownership = new ChocoPackageOwnership(
                mock(MachineRepository.class), tenantIdProvider, softwareSettingsService);
        SoftwareInventoryService serviceReadingTheSetting = serviceWith(ownership);
        Machine first = withExistingChocoPackage(device("m-1", "24.08"), "7zip");
        Machine second = withExistingChocoPackage(device("m-2", "24.09"), "7zip");
        Machine third = withExistingChocoPackage(device("m-3", "24.07"), "7zip");
        stubDevices("chocolatey_packages", first, second, third);
        catalogManagesWith(chocoPackage("7zip"));
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(true);

        // execution
        List<SoftwareOnDeviceResponse> rows =
                serviceReadingTheSetting.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getInstalledBy)
                .containsExactly(SoftwareSource.CHOCOLATEY, SoftwareSource.CHOCOLATEY, SoftwareSource.CHOCOLATEY);
        verify(softwareSettingsService, times(1)).updatesExistingChocolateyPackages();
    }

    @Test
    void listDevicesForSoftware_programWingetMatches_chocoOwnershipNeverConsulted() {
        // setup
        stubDevices("programs", withWinget(device("m-1", "1.0"), PackageManagerState.PRESENT));
        catalogMatchesWinget(null);

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getInstalledBy).containsExactly(SoftwareSource.WINGET);
        verifyNoInteractions(chocoPackageOwnership);
    }

    @Test
    void listDevicesForSoftware_programWingetDoesNotMatch_installedByUnknown() {
        // setup
        stubDevices("programs", withWinget(device("m-1", "1.0"), PackageManagerState.PRESENT));

        // execution
        List<SoftwareOnDeviceResponse> rows = service.listDevicesForSoftware("42", null, null, 0, 50, null).items();

        // verifications
        assertThat(rows).extracting(SoftwareOnDeviceResponse::getInstalledBy).containsOnlyNulls();
    }

    @Test
    @DisplayName("softwareDevices filters: customer, device status, installedBy, tags and auto-update each narrow the list")
    void listDevices_filters() {
        Machine acme = device("m-1", "1.0");
        acme.setOrganizationId("org-acme");
        acme.setStatus(DeviceStatus.ONLINE);
        Machine globex = device("m-2", "1.0");
        globex.setOrganizationId("org-globex");
        globex.setStatus(DeviceStatus.OFFLINE);
        stubDevices("homebrew_packages", acme, globex);
        autoUpdateOn("m-1");

        SoftwareOnDeviceFilterInput byCustomer = new SoftwareOnDeviceFilterInput();
        byCustomer.setOrganizationIds(List.of("org-globex"));
        assertThat(machineIds(byCustomer)).containsExactly("m-2");

        SoftwareOnDeviceFilterInput byDeviceStatus = new SoftwareOnDeviceFilterInput();
        byDeviceStatus.setDeviceStatuses(List.of(DeviceStatus.ONLINE));
        assertThat(machineIds(byDeviceStatus)).containsExactly("m-1");

        SoftwareOnDeviceFilterInput byAutoUpdate = new SoftwareOnDeviceFilterInput();
        byAutoUpdate.setAutoUpdateStatuses(List.of(SoftwareAutoUpdateStatus.ON));
        assertThat(machineIds(byAutoUpdate)).containsExactly("m-1");

        SoftwareOnDeviceFilterInput byInstalledBy = new SoftwareOnDeviceFilterInput();
        byInstalledBy.setInstalledBy(List.of(SoftwareSource.WINGET));
        assertThat(machineIds(byInstalledBy)).isEmpty();

        SoftwareOnDeviceFilterInput byTag = new SoftwareOnDeviceFilterInput();
        byTag.setDeviceTagIds(List.of("tag-1"));
        when(tagAssignmentRepository.findByEntityIdInAndTagIdInAndEntityType(List.of("m-1", "m-2"), List.of("tag-1"), TagEntityType.DEVICE))
                .thenReturn(List.of(TagAssignment.builder().entityId("m-2").build()));
        assertThat(machineIds(byTag)).containsExactly("m-2");
    }

    @Test
    @DisplayName("softwareDevices: the auto-update filter sees every device, not only the page, and the count follows it")
    void listDevices_autoUpdateFilter_beforeThePage() {
        stubDevices("homebrew_packages", device("m-1", "1.0"), device("m-2", "1.0"), device("m-3", "1.0"));
        autoUpdateOn("m-3");
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setAutoUpdateStatuses(List.of(SoftwareAutoUpdateStatus.ON));

        PageResult<SoftwareOnDeviceResponse> page = service.listDevicesForSoftware("42", filter, null, 0, 1, null);

        assertThat(page.items()).extracting(row -> row.getDevice().getMachineId()).containsExactly("m-3");
        assertThat(page.filteredCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("softwareDeviceFilters: installedBy, auto-update, device status and customer are counted over the devices")
    void softwareDeviceFilters_allFacets() {
        Machine acme = device("m-1", "1.0");
        acme.setOrganizationId("org-acme");
        acme.setStatus(DeviceStatus.ONLINE);
        Machine alsoAcme = device("m-2", "1.0");
        alsoAcme.setOrganizationId("org-acme");
        alsoAcme.setStatus(DeviceStatus.OFFLINE);
        Machine lost = device("m-3", "1.0");
        lost.setOrganizationId("org-gone");
        lost.setStatus(DeviceStatus.ONLINE);
        stubDevices("homebrew_packages", acme, alsoAcme, lost);
        autoUpdateOn("m-1");
        Organization organization = new Organization();
        organization.setOrganizationId("org-acme");
        organization.setName("Acme");
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-acme", "org-gone"))).thenReturn(List.of(organization));

        SoftwareOnDeviceFilters filters = service.getSoftwareDeviceFilters("42", null, null);

        assertThat(filters.getInstalledBy()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("BREW", 3));
        assertThat(filters.getAutoUpdateStatuses()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("ON", 1), tuple("OFF", 2));
        assertThat(filters.getDeviceStatuses()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactlyInAnyOrder(tuple("ONLINE", 2), tuple("OFFLINE", 1));
        // a customer without a record still shows, by its id
        assertThat(filters.getOrganizations()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getLabel, SoftwareFilterOption::getCount)
                .containsExactly(tuple("org-acme", "Acme", 2), tuple("org-gone", "org-gone", 1));
    }

    @Test
    void softwareDeviceFilters_organizationWithoutName_labelledByItsId() {
        Machine machine = device("m-1", "1.0");
        machine.setOrganizationId("org-unnamed");
        stubDevices("apps", machine);
        Organization organization = new Organization();
        organization.setOrganizationId("org-unnamed");
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-unnamed"))).thenReturn(List.of(organization));

        assertThat(service.getSoftwareDeviceFilters("42", null, null).getOrganizations())
                .extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getLabel)
                .containsExactly(tuple("org-unnamed", "org-unnamed"));
    }

    @Test
    void softwareDeviceFilters_noOrganizationOnAnyDevice_noLookup() {
        stubDevices("apps", device("m-1", "1.0"));

        assertThat(service.getSoftwareDeviceFilters("42", null, null).getOrganizations()).isEmpty();
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void listSoftware_versionStatusesFilterWithAPage_keepsTheChosenStatusesAndTheTotalFollowsTheFilter() {
        // setup
        stubTitles(titleWithSource("node", "homebrew_packages"), titleWithSource("jq", "homebrew_packages"),
                titleWithSource("Contoso Tool", "programs"), titleWithSource("xz", "homebrew_packages"));
        catalogSetsVersionStatus(Map.of("node", SoftwareVersionStatus.UP_TO_DATE, "jq", SoftwareVersionStatus.OUTDATED,
                "Contoso Tool", SoftwareVersionStatus.UNKNOWN, "xz", SoftwareVersionStatus.UP_TO_DATE));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setVersionStatuses(List.of(SoftwareVersionStatus.UP_TO_DATE));

        // execution
        PageResult<SoftwareResponse> result = service.listSoftware(null, 0, 1, sort("name", SortDirection.ASC), null, filter);

        // verifications
        assertThat(result.items()).extracting(SoftwareResponse::getName).containsExactly("node");
        assertThat(result.filteredCount()).isEqualTo(2);
        verify(catalogStatus).apply(pageRowsCaptor.capture());
        assertThat(pageRowsCaptor.getValue()).hasSize(4);
    }

    @Test
    void getSoftwareFilters_filter_countsOnlyTheTitlesItKeeps() {
        // setup
        stubFacetTitles(titleWithSource("Google Chrome", "programs"), titleWithSource("node", "homebrew_packages"),
                titleWithSource("git", "chocolatey_packages"));
        catalogSetsVersionStatus(Map.of("Google Chrome", SoftwareVersionStatus.OUTDATED,
                "node", SoftwareVersionStatus.OUTDATED, "git", SoftwareVersionStatus.UP_TO_DATE));
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setOsTypes(List.of(OsType.WINDOWS));
        filter.setVersionStatuses(List.of(SoftwareVersionStatus.OUTDATED));

        // execution
        SoftwareFilters filters = service.getSoftwareFilters(filter, null);

        // verifications
        assertThat(filters.getSources()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("UNMANAGED", 1));
        assertThat(filters.getOsTypes()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("WINDOWS", 1));
    }

    @Test
    void getSoftwareFilters_minSeverity_onlyVulnerableTitlesAskedOfFleet() {
        // setup
        ArgumentCaptor<SoftwareTitleRequest> request = ArgumentCaptor.forClass(SoftwareTitleRequest.class);
        when(fleet.listSoftwareTitles(request.capture())).thenReturn(new SoftwareTitlesResponse());
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setMinSeverity(SoftwareCveSeverity.LOW);

        // execution
        service.getSoftwareFilters(filter, "chr");

        // verifications
        assertThat(request.getValue())
                .extracting(SoftwareTitleRequest::getQuery, SoftwareTitleRequest::getVulnerable)
                .containsExactly("chr", true);
    }

    @Test
    void getSoftwareFilters_titlesOfSeveralSystems_osFacetCountsTitlesPerSystem() {
        // setup
        stubFacetTitles(titleWithSource("Google Chrome", "programs"), titleWithSource("Slack", "programs"),
                titleWithSource("node", "homebrew_packages"));

        // execution
        SoftwareFilters filters = service.getSoftwareFilters(null, null);

        // verifications
        assertThat(filters.getOsTypes()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactlyInAnyOrder(tuple("WINDOWS", 2), tuple("MAC_OS", 1));
    }

    @Test
    void softwareDeviceFilters_filter_countsOnlyTheDevicesItKeeps() {
        // setup
        Machine acme = device("m-1", "1.0");
        acme.setOrganizationId("org-acme");
        acme.setStatus(DeviceStatus.ONLINE);
        Machine globex = device("m-2", "1.0");
        globex.setOrganizationId("org-globex");
        globex.setStatus(DeviceStatus.OFFLINE);
        Machine alsoGlobex = device("m-3", "1.0");
        alsoGlobex.setOrganizationId("org-globex");
        alsoGlobex.setStatus(DeviceStatus.ONLINE);
        stubDevices("homebrew_packages", acme, globex, alsoGlobex);
        autoUpdateOn("m-3");
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-globex"))).thenReturn(List.of());
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setOrganizationIds(List.of("org-globex"));

        // execution
        SoftwareOnDeviceFilters filters = service.getSoftwareDeviceFilters("42", filter, null);

        // verifications
        assertThat(filters.getDeviceStatuses()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactlyInAnyOrder(tuple("ONLINE", 1), tuple("OFFLINE", 1));
        assertThat(filters.getAutoUpdateStatuses()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("ON", 1), tuple("OFF", 1));
        assertThat(filters.getOrganizations()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("org-globex", 2));
    }

    @Test
    void softwareDeviceFilters_tagFilter_countsOnlyTheTaggedDevices() {
        // setup
        stubDevices("homebrew_packages", device("m-1", "1.0"), device("m-2", "1.0"));
        when(tagAssignmentRepository.findByEntityIdInAndTagIdInAndEntityType(List.of("m-1", "m-2"), List.of("tag-1"),
                TagEntityType.DEVICE)).thenReturn(List.of(TagAssignment.builder().entityId("m-2").build()));
        SoftwareOnDeviceFilterInput filter = new SoftwareOnDeviceFilterInput();
        filter.setDeviceTagIds(List.of("tag-1"));

        // execution
        SoftwareOnDeviceFilters filters = service.getSoftwareDeviceFilters("42", filter, null);

        // verifications
        assertThat(filters.getInstalledBy()).extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount)
                .containsExactly(tuple("BREW", 1));
    }

    @Test
    void listVulnerabilitiesForSoftware_sortByAffectedVersion_numericOrderBothDirectionsNullsLast() {
        // setup
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setVersions(List.of(versionWithCve("10.0", "CVE-A"), versionWithCve("9.2", "CVE-B"),
                versionWithCve(null, "CVE-C")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);

        // execution
        List<String> ascending = cveIds(service.listVulnerabilitiesForSoftware("42", null, null, 0, 50,
                "affectedVersion", true));
        List<String> descending = cveIds(service.listVulnerabilitiesForSoftware("42", null, null, 0, 50,
                "affectedVersion", false));

        // verifications
        assertThat(ascending).containsExactly("CVE-B", "CVE-A", "CVE-C");
        assertThat(descending).containsExactly("CVE-A", "CVE-B", "CVE-C");
    }

    @Test
    void listVulnerabilitiesForSoftware_unknownSortField_badRequestBeforeFleet() {
        // execution
        BadRequestException thrown = assertThrows(BadRequestException.class,
                () -> service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, "bogus", true));

        // verifications
        assertThat(thrown.getMessage()).contains("bogus").contains("affectedVersion");
        verifyNoInteractions(fleet);
    }

    private static List<String> cveIds(PageResult<SoftwareVulnerabilityResponse> page) {
        return page.items().stream().map(SoftwareVulnerabilityResponse::getCveId).toList();
    }

    private void stubFacetTitles(SoftwareTitle... titles) {
        SoftwareTitlesResponse response = new SoftwareTitlesResponse();
        response.setSoftwareTitles(List.of(titles));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(response);
    }

    private void catalogSetsVersionStatus(Map<String, SoftwareVersionStatus> statusByName) {
        org.mockito.Mockito.doAnswer(inv -> {
            List<SoftwareResponse> rows = inv.getArgument(0);
            rows.forEach(row -> row.setVersionStatus(statusByName.get(row.getName())));
            return null;
        }).when(catalogStatus).apply(anyList());
    }

    @Test
    @DisplayName("softwareVulnerabilities: the severities filter keeps only those bands; no filter keeps all")
    void listVulnerabilitiesForSoftware_severitiesFilter() {
        SoftwareTitle title = new SoftwareTitle();
        title.setId(42L);
        title.setVersions(List.of(versionWithCve("1.0", "CVE-HIGH"), versionWithCve("1.0", "CVE-LOW")));
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.getVulnerability("CVE-HIGH")).thenReturn(cvss(8.5));
        when(fleet.getVulnerability("CVE-LOW")).thenReturn(cvss(2.0));
        SoftwareVulnerabilityFilterInput high = new SoftwareVulnerabilityFilterInput();
        high.setSeverities(List.of(SoftwareCveSeverity.HIGH));

        assertThat(service.listVulnerabilitiesForSoftware("42", high, null, 0, 50, null, true).items())
                .extracting(SoftwareVulnerabilityResponse::getCveId).containsExactly("CVE-HIGH");
        assertThat(service.listVulnerabilitiesForSoftware("42", null, null, 0, 50, null, true).items()).hasSize(2);
    }

    @Test
    @DisplayName("deviceSoftware: the auto-update filter narrows the rows and the count, and the facet counts it")
    void listSoftwareForDevice_autoUpdateFilterAndFacet() {
        stubInventory(List.of(title(10L, "Google Chrome", "apps", "120.0"), title(11L, "node", "homebrew_packages", "20.1")), List.of());
        org.mockito.Mockito.doAnswer(call -> {
            List<SoftwareResponse> rows = call.getArgument(1);
            rows.stream().filter(row -> "node".equals(row.getName())).forEach(row -> row.setAutoUpdate(SoftwareAutoUpdateStatus.ON));
            return null;
        }).when(autoUpdateService).applyToSoftwareOnDevice(eq(MACHINE_ID), anyList());
        SoftwareFilterInput filter = new SoftwareFilterInput();
        filter.setAutoUpdateStatuses(List.of(SoftwareAutoUpdateStatus.ON));

        PageResult<SoftwareResponse> page = service.listSoftwareForDevice(MACHINE_ID, filter, null, 0, 1, null);

        assertThat(page.items()).extracting(SoftwareResponse::getName).containsExactly("node");
        assertThat(page.filteredCount()).isEqualTo(1);
        assertThat(service.getDeviceSoftwareFilters(MACHINE_ID, null).getAutoUpdateStatuses())
                .extracting(SoftwareFilterOption::getValue, SoftwareFilterOption::getCount).containsExactly(tuple("ON", 1));
    }

    @Test
    void withoutCopiesNotToAdopt_readModel_devicesWhoseCopyIsOnlyInTheUsersFolderLeftOut() {
        // setup
        ReflectionTestUtils.setField(service, "softwareReadModel", true);
        List<String> machineIds = List.of("m1", "m2", "m3");
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(deviceSoftwareReadModelQuery.machinesWithUserApplicationsOnlyCopy("t1", 42L, machineIds))
                .thenReturn(Set.of("m2"));
        when(deviceSoftwareReadModelQuery.caskTokensByMachineId("t1", machineIds)).thenReturn(Map.of());

        // execution
        List<String> result = service.withoutCopiesNotToAdopt("42", HIDDENBAR_CASK, machineIds);

        // verifications
        assertThat(result).containsExactly("m1", "m3");
    }

    @Test
    void withoutCopiesNotToAdopt_readModel_devicesWhereBrewInstalledThatCaskLeftOut() {
        // setup
        ReflectionTestUtils.setField(service, "softwareReadModel", true);
        List<String> machineIds = List.of("m1", "m2", "m3");
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(deviceSoftwareReadModelQuery.machinesWithUserApplicationsOnlyCopy("t1", 42L, machineIds))
                .thenReturn(Set.of());
        when(deviceSoftwareReadModelQuery.caskTokensByMachineId("t1", machineIds))
                .thenReturn(Map.of("m1", Set.of("hiddenbar", "zed"), "m2", Set.of("zed")));

        // execution
        List<String> result = service.withoutCopiesNotToAdopt("42", HIDDENBAR_CASK, machineIds);

        // verifications
        assertThat(result).containsExactly("m2", "m3");
    }

    @Test
    void withoutCopiesNotToAdopt_chocoPackage_noCaskLookedUp() {
        // setup
        ReflectionTestUtils.setField(service, "softwareReadModel", true);
        List<String> machineIds = List.of("m1");
        SoftwareBundlePackage chocoPackage = SoftwareBundlePackage.builder()
                .packageManager(PackageManagerType.CHOCO).packageName("7zip").build();
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(deviceSoftwareReadModelQuery.machinesWithUserApplicationsOnlyCopy("t1", 42L, machineIds))
                .thenReturn(Set.of());

        // execution
        List<String> result = service.withoutCopiesNotToAdopt("42", chocoPackage, machineIds);

        // verifications
        assertThat(result).containsExactly("m1");
        verify(deviceSoftwareReadModelQuery, never()).caskTokensByMachineId("t1", machineIds);
    }

    @Test
    void withoutCopiesNotToAdopt_fleetPath_everyDeviceStays() {
        // setup
        ReflectionTestUtils.setField(service, "softwareReadModel", false);
        List<String> machineIds = List.of("m1", "m2");

        // execution
        List<String> result = service.withoutCopiesNotToAdopt("42", HIDDENBAR_CASK, machineIds);

        // verifications
        assertThat(result).containsExactly("m1", "m2");
        verifyNoInteractions(deviceSoftwareReadModelQuery);
    }

    @Test
    void getDeviceSoftwareFilters_fleetPath_casksAmongTheDevicesRowsGoToTheCatalog() {
        // setup
        HostInventory inventory = HostInventory.of(List.of(
                title(10L, "Hidden Bar", "apps", "1.9"),
                title(11L, "HiddenBar", "homebrew_casks", "1.9")), List.of());
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(inventory);

        // execution
        service.getDeviceSoftwareFilters(MACHINE_ID, null);

        // verifications
        verify(catalogStatus).applyOnDevice(eq(MACHINE_ID), anyList(), eq(Set.of("hiddenbar")));
    }

    private List<String> machineIds(SoftwareOnDeviceFilterInput filter) {
        return service.listDevicesForSoftware("42", filter, null, 0, 50, null).items().stream()
                .map(row -> row.getDevice().getMachineId()).toList();
    }

    private void autoUpdateOn(String machineId) {
        org.mockito.Mockito.doAnswer(call -> {
            List<SoftwareOnDeviceResponse> rows = call.getArgument(1);
            rows.stream().filter(row -> machineId.equals(row.getDevice().getMachineId()))
                    .forEach(row -> row.setAutoUpdate(SoftwareAutoUpdateStatus.ON));
            return null;
        }).when(autoUpdateService).applyToDevices(eq("42"), anyList());
    }

    // one Fleet version per device; the version is carried on the machine's hostname for the stub below
    private void stubDevices(String fleetSource, Machine... machines) {
        SoftwareTitle title = new SoftwareTitle();
        title.setSource(fleetSource);
        List<SoftwareTitleVersion> versions = new java.util.ArrayList<>();
        Map<Long, Host> hostByVersion = new java.util.HashMap<>();
        Map<Long, Machine> machineByHost = new java.util.HashMap<>();
        for (int i = 0; i < machines.length; i++) {
            long id = i + 1L;
            SoftwareTitleVersion version = new SoftwareTitleVersion();
            version.setId(id);
            version.setVersion(machines[i].getHostname());
            versions.add(version);
            hostByVersion.put(id, host(id, "u" + id, machines[i].getHostname()));
            machineByHost.put(id, machines[i]);
        }
        title.setVersions(versions);
        when(fleet.getSoftwareTitle(42L)).thenReturn(title);
        when(fleet.searchHosts(any(HostSearchRequest.class)))
                .thenAnswer(call -> List.of(hostByVersion.get(call.<HostSearchRequest>getArgument(0).getSoftwareVersionId())));
        when(tenantIdProvider.getTenantId()).thenReturn("t1");
        when(hostMachineResolver.resolve(eq("t1"), anyList())).thenReturn(machineByHost);
    }

    private void chocoEnabledAndOwnedBy(String packageId, Machine... owners) {
        when(packageManagerAvailability.isEnabled(PackageManagerType.CHOCO)).thenReturn(true);
        when(chocoPackageOwnership.forCurrentTenant()).thenReturn(new ChocoOwnershipRule(false));
        Arrays.stream(owners).forEach(owner -> owner.setChocolatey(MachineChocolatey.builder()
                .status(ChocolateyStatus.MANAGED).packages(List.of(packageId)).build()));
    }

    private static Machine withExistingChocoPackage(Machine machine, String packageId) {
        machine.setChocolatey(MachineChocolatey.builder()
                .status(ChocolateyStatus.MANAGED).packages(List.of()).existingPackages(List.of(packageId)).build());
        return machine;
    }

    private SoftwareInventoryService serviceWith(ChocoPackageOwnership ownership) {
        SoftwareInventoryService built = new SoftwareInventoryService(integratedToolRepository, deviceCountEnricher,
                hostMachineResolver, tenantIdProvider, deviceHostInventoryLoader, deviceSoftwareReadModelQuery,
                tenantSoftwareReadModelQuery, autoUpdateService, catalogStatus, tagAssignmentRepository,
                organizationRepository, softwareScheduleRepository, softwareScheduleTargetResolver,
                softwareAdoptionService, packageManagerAvailability, packageAdoptReach, ownership);
        ReflectionTestUtils.setField(built, "fleet", fleet);
        return built;
    }

    private static PackageCatalogEntry chocoPackage(String id) {
        return PackageCatalogEntry.builder().manager(PackageManagerType.CHOCO).packageId(id).version("24.09").build();
    }

    private static Machine withWinget(Machine machine, PackageManagerState state) {
        machine.setPackageManagers(Map.of(PackageManagerType.WINGET, state));
        return machine;
    }

    private static Machine device(String machineId, String version) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        machine.setHostname(version);
        return machine;
    }

    private static com.openframe.sdk.fleetmdm.model.Vulnerability cvss(double score) {
        com.openframe.sdk.fleetmdm.model.Vulnerability vulnerability = new com.openframe.sdk.fleetmdm.model.Vulnerability();
        vulnerability.setCvssScore(score);
        return vulnerability;
    }

    private void stubInventory(List<HostSoftwareTitle> titles, List<FleetSoftware> hostSoftware) {
        when(deviceHostInventoryLoader.load(fleet, MACHINE_ID)).thenReturn(HostInventory.of(titles, hostSoftware));
        when(fleet.listSoftwareTitles(any(SoftwareTitleRequest.class))).thenReturn(new SoftwareTitlesResponse());
    }

    private static SoftwareTitlesResponse catalog(long titleId, long versionId) {
        SoftwareTitleVersion version = new SoftwareTitleVersion();
        version.setId(versionId);
        SoftwareTitle title = new SoftwareTitle();
        title.setId(titleId);
        title.setVersions(List.of(version));
        SoftwareTitlesResponse response = new SoftwareTitlesResponse();
        response.setSoftwareTitles(List.of(title));
        return response;
    }

    private static SoftwareTitle titleWithCves(String name, int cveCount) {
        SoftwareTitle t = new SoftwareTitle();
        t.setName(name);
        SoftwareTitleVersion v = new SoftwareTitleVersion();
        v.setVersion("1.0");
        v.setVulnerabilities(java.util.stream.IntStream.range(0, cveCount)
                .mapToObj(i -> "CVE-" + name + "-" + i).toList());
        t.setVersions(List.of(v));
        return t;
    }

    private static Host host(long id, String uuid, String hostname) {
        Host h = new Host();
        h.setId(id);
        h.setUuid(uuid);
        h.setHostname(hostname);
        return h;
    }
}
