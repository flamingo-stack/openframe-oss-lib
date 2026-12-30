package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateScanState;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOrganizationDeviceCount;
import com.openframe.data.document.organization.Organization;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.openframe.api.dto.rmm.osupdate.DeviceOsReportResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceWithHostnameResponse;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

@ExtendWith(MockitoExtension.class)
class OsUpdateOnDeviceServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String INSTALLED_IDENTIFIER = "0d1e2f3a-5555-4666-8777-112233445566:1";
    private static final String OS_UPDATE_ID = "id-windows";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String FIELD_PENDING_SINCE = "pendingSince";
    private static final List<String> EVERY_STATUS_NAME =
            List.of("NOT_INSTALLED", "INSTALLING", "FAILED", "RESTART_PENDING", "INSTALLED");
    private static final String FIELD_INSTALLED_AT = "installedAt";
    private static final Instant PENDING_SINCE = Instant.parse("2026-11-18T07:02:11Z");
    private static final Instant INSTALLED_AT = Instant.parse("2026-11-20T02:10:00Z");
    private static final Instant LAST_SCAN_AT = Instant.parse("2026-11-21T08:44:00Z");
    private static final OsUpdateSort NEWEST_PENDING_FIRST = new OsUpdateSort(FIELD_PENDING_SINCE, false);
    private static final OsUpdateDeviceFilter FAILED_OF_ONE_ORGANIZATION = OsUpdateDeviceFilter.builder()
            .statuses(List.of(OsUpdateOnDeviceStatus.FAILED))
            .organizationIds(List.of("org-1"))
            .build();

    @Mock private OsUpdateService osUpdateService;
    @Mock private OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    @Mock private DeviceOsStateService deviceOsStateService;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    @Mock private DeviceService deviceService;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private OrganizationRepository organizationRepository;
    @Spy private CursorPageAssembler cursorPageAssembler = new CursorPageAssembler();
    @Spy private OsUpdateResponseMapper osUpdateResponseMapper = new OsUpdateResponseMapper();

    @InjectMocks private OsUpdateOnDeviceService osUpdateOnDeviceService;

    private final OsUpdate osUpdate = OsUpdate.builder()
            .id(OS_UPDATE_ID)
            .tenantId("tenant-1")
            .platform(OsPlatform.WINDOWS)
            .identifier(IDENTIFIER)
            .build();

    @Test
    void listDevices_moreDevicesThanThePage_pageOfTheLimitEachWithItsScanAndCursorAndANextPage() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).cursor("raw-0").build();
        OsUpdateOnDevice failed = row("machine-3", OsUpdateOnDeviceStatus.FAILED, PENDING_SINCE, null);
        OsUpdateOnDevice installed = row("machine-2", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateOnDevice beyondThePage = row("machine-1", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        List<OsUpdateOnDevice> fetched = List.of(failed, installed, beyondThePage);
        DeviceOsState scannedState = DeviceOsState.builder().machineId("machine-3").lastScanAt(LAST_SCAN_AT)
                .scanState(OsUpdateScanState.AGING).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateOnDeviceRepository.getDefaultSort()).thenReturn(NEWEST_PENDING_FIRST);
        when(osUpdateOnDeviceRepository.findPage(
                osUpdate, FAILED_OF_ONE_ORGANIZATION, NEWEST_PENDING_FIRST, "raw-0", 3)).thenReturn(fetched);
        when(deviceOsStateService.listDeviceOsStates(List.of("machine-3", "machine-2", "machine-1")))
                .thenReturn(List.of(scannedState));
        when(osUpdateOnDeviceRepository.encodeCursor(failed, scannedState, NEWEST_PENDING_FIRST)).thenReturn("raw-3");
        when(osUpdateOnDeviceRepository.encodeCursor(installed, null, NEWEST_PENDING_FIRST)).thenReturn("raw-2");
        OsUpdateOnDeviceResponse expectedFailed = OsUpdateOnDeviceResponse.builder()
                .machineId("machine-3")
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(PENDING_SINCE)
                .lastScanAt(LAST_SCAN_AT)
                .scanState(OsUpdateScanState.AGING)
                .cursor(CursorCodec.encode("raw-3"))
                .build();
        OsUpdateOnDeviceResponse expectedInstalled = OsUpdateOnDeviceResponse.builder()
                .machineId("machine-2")
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(INSTALLED_AT)
                .lastScanAt(null)
                .cursor(CursorCodec.encode("raw-2"))
                .build();
        PageInfo expectedPageInfo = PageInfo.builder()
                .hasNextPage(true)
                .hasPreviousPage(true)
                .startCursor(CursorCodec.encode("raw-3"))
                .endCursor(CursorCodec.encode("raw-2"))
                .build();

        // execution
        GenericQueryResult<OsUpdateOnDeviceResponse> devices =
                osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, FAILED_OF_ONE_ORGANIZATION, null, pagination);

        // verifications
        assertThat(devices.getItems()).containsExactly(expectedFailed, expectedInstalled);
        assertThat(devices.getPageInfo()).isEqualTo(expectedPageInfo);
    }

    @Test
    void listDevices_sortByInstallTimeAscending_thatSortGoesToThePageAndToTheCursors() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        SortInput oldestInstalledFirst = new SortInput();
        oldestInstalledFirst.setField(" installedAt ");
        oldestInstalledFirst.setDirection(SortDirection.ASC);
        OsUpdateSort expectedSort = new OsUpdateSort(FIELD_INSTALLED_AT, true);
        OsUpdateOnDevice installed = row("machine-1", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateOnDeviceRepository.isSortableField(FIELD_INSTALLED_AT)).thenReturn(true);
        when(osUpdateOnDeviceRepository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, expectedSort, null, 21))
                .thenReturn(List.of(installed));
        when(deviceOsStateService.listDeviceOsStates(List.of("machine-1"))).thenReturn(List.of());
        when(osUpdateOnDeviceRepository.encodeCursor(installed, null, expectedSort)).thenReturn("raw-1");

        // execution
        GenericQueryResult<OsUpdateOnDeviceResponse> devices = osUpdateOnDeviceService.listDevices(
                OS_UPDATE_ID, OsUpdateDeviceFilter.NONE, oldestInstalledFirst, pagination);

        // verifications
        assertThat(devices.getItems()).extracting(OsUpdateOnDeviceResponse::getCursor)
                .containsExactly(CursorCodec.encode("raw-1"));
        assertThat(devices.getPageInfo().isHasNextPage()).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {" ", "machineId"})
    void listDevices_noSortFieldOrOneTheListCannotSortBy_defaultSort(String field) {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        SortInput sortInput = new SortInput();
        sortInput.setField(field);
        sortInput.setDirection(SortDirection.ASC);
        OsUpdateOnDevice notInstalled = row("machine-1", OsUpdateOnDeviceStatus.NOT_INSTALLED, PENDING_SINCE, null);
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateOnDeviceRepository.getDefaultSort()).thenReturn(NEWEST_PENDING_FIRST);
        when(osUpdateOnDeviceRepository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, null, 21))
                .thenReturn(List.of(notInstalled));
        when(deviceOsStateService.listDeviceOsStates(List.of("machine-1"))).thenReturn(List.of());
        when(osUpdateOnDeviceRepository.encodeCursor(notInstalled, null, NEWEST_PENDING_FIRST)).thenReturn("raw-1");

        // execution
        GenericQueryResult<OsUpdateOnDeviceResponse> devices =
                osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE, sortInput, pagination);

        // verifications
        assertThat(devices.getItems()).extracting(OsUpdateOnDeviceResponse::getMachineId).containsExactly("machine-1");
    }

    @Test
    void listDevices_updateOnNoDevice_emptyPageAndNoOsStateRead() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateOnDeviceRepository.getDefaultSort()).thenReturn(NEWEST_PENDING_FIRST);
        when(osUpdateOnDeviceRepository.findPage(osUpdate, OsUpdateDeviceFilter.NONE, NEWEST_PENDING_FIRST, null, 21))
                .thenReturn(List.of());

        // execution
        GenericQueryResult<OsUpdateOnDeviceResponse> devices =
                osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE, null, pagination);

        // verifications
        assertThat(devices.getItems()).isEmpty();
        verifyNoInteractions(deviceOsStateService);
    }

    @Test
    void listDevices_noSuchUpdateInTheTenant_osUpdateNotFoundAndNoDeviceRead() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID))
                .thenThrow(new OsUpdateNotFoundException("OS update not found: " + OS_UPDATE_ID));

        // execution
        OsUpdateNotFoundException ex = assertThrows(OsUpdateNotFoundException.class,
                () -> osUpdateOnDeviceService.listDevices(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE, null, pagination));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("OS update not found: " + OS_UPDATE_ID);
        verifyNoInteractions(osUpdateOnDeviceRepository, deviceOsStateService);
    }

    @Test
    void getDeviceFilters_statusCountsOfTheUpdate_optionsWithTheFilteredCountAndTheDevicesWeCannotManage() {
        // setup
        List<String> identifiers = List.of(IDENTIFIER);
        List<String> organizationIds = List.of("org-1");
        List<OsUpdateOnDeviceStatusCount> statusCounts = List.of(
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, 2L),
                new OsUpdateOnDeviceStatusCount(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, 19L));
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, identifiers, organizationIds))
                .thenReturn(statusCounts);
        when(deviceOsStateService.countNotManageableDevices(OsPlatform.WINDOWS, organizationIds)).thenReturn(3L);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByOrganization(
                OsPlatform.WINDOWS, IDENTIFIER, List.of("FAILED"), TENANT_ID)).thenReturn(List.of());
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-1"))).thenReturn(List.of());

        // execution
        OsUpdateDeviceFilters filters = osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, FAILED_OF_ONE_ORGANIZATION);

        // verifications
        assertThat(filters.getFilteredCount()).isEqualTo(2);
        assertThat(filters.getNotManageableDeviceCount()).isEqualTo(3);
        assertThat(filters.getStatuses()).hasSize(5);
    }

    @Test
    void getDeviceFilters_devicesOfTwoOrganizationsAndSomeOfNone_organizationOptionsWithoutTheOrganizationFilter() {
        // setup
        OsUpdateDeviceFilter filter = OsUpdateDeviceFilter.builder().organizationIds(List.of("org-1")).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, List.of(IDENTIFIER), List.of("org-1")))
                .thenReturn(List.of());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByOrganization(
                OsPlatform.WINDOWS, IDENTIFIER, EVERY_STATUS_NAME, TENANT_ID))
                .thenReturn(List.of(
                        new OsUpdateOrganizationDeviceCount("org-1", 4L),
                        new OsUpdateOrganizationDeviceCount("org-2", 9L),
                        new OsUpdateOrganizationDeviceCount(null, 2L)));
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-1", "org-2"))).thenReturn(List.of(
                Organization.builder().organizationId("org-1").name("Globex").build(),
                Organization.builder().organizationId("org-2").name("Acme").build()));

        // execution
        OsUpdateDeviceFilters filters = osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, filter);

        // verifications
        assertThat(filters.getOrganizationIds())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getLabel,
                        OsUpdateFilterOption::getCount)
                .containsExactly(tuple("org-2", "Acme", 9), tuple("org-1", "Globex", 4));
    }

    @Test
    void getDeviceFilters_organizationOfTheFilterWithoutDevicesOfTheUpdate_stillAnOptionWithNoDevice() {
        // setup
        OsUpdateDeviceFilter filter = OsUpdateDeviceFilter.builder().organizationIds(List.of("org-3")).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, List.of(IDENTIFIER), List.of("org-3")))
                .thenReturn(List.of());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByOrganization(
                OsPlatform.WINDOWS, IDENTIFIER, EVERY_STATUS_NAME, TENANT_ID))
                .thenReturn(List.of());
        when(organizationRepository.findByOrganizationIdIn(Set.of("org-3"))).thenReturn(List.of());

        // execution
        OsUpdateDeviceFilters filters = osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, filter);

        // verifications
        assertThat(filters.getOrganizationIds())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(tuple("org-3", 0));
    }

    @Test
    void getDeviceFilters_noDeviceInAnyOrganization_noOrganizationOptionAndNoOrganizationRead() {
        // setup
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateService.countDevicesByStatus(OsPlatform.WINDOWS, List.of(IDENTIFIER), null))
                .thenReturn(List.of());
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.countDevicesByOrganization(
                OsPlatform.WINDOWS, IDENTIFIER, EVERY_STATUS_NAME, TENANT_ID))
                .thenReturn(List.of(new OsUpdateOrganizationDeviceCount(null, 2L)));

        // execution
        OsUpdateDeviceFilters filters =
                osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE);

        // verifications
        assertThat(filters.getOrganizationIds()).isEmpty();
        verifyNoInteractions(organizationRepository);
    }

    @Test
    void listDeviceUpdatesPage_moreUpdatesThanThePage_pageOfTheLimitByTheSortWithCursorsAndANextPage() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(1).cursor("raw-0").build();
        SortInput oldestFirst = SortInput.builder().field("date").direction(SortDirection.ASC).build();
        OsUpdateSort expectedSort = new OsUpdateSort("date", true);
        List<OsUpdateOnDeviceStatus> failedOrInstalled =
                List.of(OsUpdateOnDeviceStatus.FAILED, OsUpdateOnDeviceStatus.INSTALLED);
        DeviceOsUpdateFilterInput filterInput = DeviceOsUpdateFilterInput.builder().statuses(failedOrInstalled).build();
        OsUpdateOnDevice installed = deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateOnDevice beyondThePage =
                deviceRow(INSTALLED_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.isSortableFieldOfDevice("date")).thenReturn(true);
        when(osUpdateOnDeviceRepository.findPageOfDevice(
                TENANT_ID, MACHINE_ID, failedOrInstalled, expectedSort, "raw-0", 2))
                .thenReturn(List.of(installed, beyondThePage));
        when(osUpdateService.findOsUpdateResponsesByIdentifier(
                OsPlatform.WINDOWS, List.of(IDENTIFIER, INSTALLED_IDENTIFIER))).thenReturn(Map.of());
        when(deviceOsUpdateHistoryService.findTitlesByIdentifier(MACHINE_ID, List.of(IDENTIFIER, INSTALLED_IDENTIFIER)))
                .thenReturn(Map.of(IDENTIFIER, "Security Intelligence Update (KB2267602)"));
        when(osUpdateOnDeviceRepository.encodeCursor(installed, expectedSort)).thenReturn("raw-1");
        when(osUpdateOnDeviceRepository.encodeCursor(beyondThePage, expectedSort)).thenReturn("raw-2");
        DeviceOsUpdateResponse expectedInstalled = DeviceOsUpdateResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .title("Security Intelligence Update (KB2267602)")
                .kbArticleIds(List.of("2267602"))
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(INSTALLED_AT)
                .cursor(CursorCodec.encode("raw-1"))
                .build();

        // execution
        GenericQueryResult<DeviceOsUpdateResponse> deviceUpdates =
                osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, filterInput, oldestFirst, pagination);

        // verifications
        assertThat(deviceUpdates.getItems()).containsExactly(expectedInstalled);
        assertThat(deviceUpdates.getPageInfo().isHasNextPage()).isTrue();
        assertThat(deviceUpdates.getPageInfo().getEndCursor()).isEqualTo(CursorCodec.encode("raw-1"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {" ", "installedAt"})
    void listDeviceUpdatesPage_noSortFieldOrOneTheListCannotSortBy_defaultSortAndEveryStatus(String field) {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        SortInput sortInput = SortInput.builder().field(field).direction(SortDirection.ASC).build();
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.getDefaultSortOfDevice()).thenReturn(latestFirst);
        when(osUpdateOnDeviceRepository.findPageOfDevice(
                TENANT_ID, MACHINE_ID, List.of(OsUpdateOnDeviceStatus.values()), latestFirst, null, 21))
                .thenReturn(List.of());

        // execution
        GenericQueryResult<DeviceOsUpdateResponse> deviceUpdates =
                osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, null, sortInput, pagination);

        // verifications
        assertThat(deviceUpdates.getItems()).isEmpty();
        assertThat(deviceUpdates.getPageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void listDeviceUpdatesPage_deviceThatIsNotManageable_onlyItsInstalledUpdatesRead() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        OsUpdateSort latestFirst = new OsUpdateSort("date", false);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(true);
        when(osUpdateOnDeviceRepository.getDefaultSortOfDevice()).thenReturn(latestFirst);
        when(osUpdateOnDeviceRepository.findPageOfDevice(
                TENANT_ID, MACHINE_ID, List.of(OsUpdateOnDeviceStatus.INSTALLED), latestFirst, null, 21))
                .thenReturn(List.of());

        // execution
        GenericQueryResult<DeviceOsUpdateResponse> deviceUpdates =
                osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, null, null, pagination);

        // verifications
        assertThat(deviceUpdates.getItems()).isEmpty();
    }

    @Test
    void listDeviceUpdatesPage_deviceThatIsNotManageableAndOnlyPendingStatusesAsked_emptyPageWithoutReadingRows() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        DeviceOsUpdateFilterInput failedOnly =
                DeviceOsUpdateFilterInput.builder().statuses(List.of(OsUpdateOnDeviceStatus.FAILED)).build();
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(true);
        when(osUpdateOnDeviceRepository.getDefaultSortOfDevice()).thenReturn(new OsUpdateSort("date", false));

        // execution
        GenericQueryResult<DeviceOsUpdateResponse> deviceUpdates =
                osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, failedOnly, null, pagination);

        // verifications
        assertThat(deviceUpdates.getItems()).isEmpty();
        assertThat(deviceUpdates.getPageInfo().isHasNextPage()).isFalse();
        verify(osUpdateOnDeviceRepository, never()).findPageOfDevice(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void listDeviceUpdatesPage_unknownDevice_deviceNotFoundPassedOnWithoutReadingItsUpdates() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(20).build();
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        // execution
        assertThrows(DeviceNotFoundException.class,
                () -> osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, null, null, pagination));

        // verifications
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    @Test
    void getDeviceUpdateFilters_updatesInTwoStatuses_everyStatusCountedAndTheFilteredCountOfTheAskedOnes() {
        // setup
        OsUpdateOnDevice failed = deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, PENDING_SINCE, null);
        OsUpdateOnDevice installed =
                deviceRow(INSTALLED_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateOnDevice otherInstalled = deviceRow("other:1", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        DeviceOsUpdateFilterInput failedOnly =
                DeviceOsUpdateFilterInput.builder().statuses(List.of(OsUpdateOnDeviceStatus.FAILED)).build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of(failed, installed, otherInstalled));

        // execution
        DeviceOsUpdateFilters filters = osUpdateOnDeviceService.getDeviceUpdateFilters(MACHINE_ID, failedOnly);

        // verifications
        assertThat(filters.getStatuses())
                .extracting(OsUpdateFilterOption::getValue, OsUpdateFilterOption::getCount)
                .containsExactly(
                        tuple("NOT_INSTALLED", 0), tuple("INSTALLING", 0), tuple("FAILED", 1),
                        tuple("RESTART_PENDING", 0), tuple("INSTALLED", 2));
        assertThat(filters.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void getDeviceUpdateFilters_deviceThatIsNotManageable_onlyItsInstalledUpdatesCounted() {
        // setup
        OsUpdateOnDevice stalePending =
                deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, PENDING_SINCE, null);
        OsUpdateOnDevice installed =
                deviceRow(INSTALLED_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of(stalePending, installed));
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(true);

        // execution
        DeviceOsUpdateFilters filters = osUpdateOnDeviceService.getDeviceUpdateFilters(MACHINE_ID, null);

        // verifications
        assertThat(filters.getStatuses()).extracting(OsUpdateFilterOption::getCount).containsExactly(0, 0, 0, 0, 1);
        assertThat(filters.getFilteredCount()).isEqualTo(1);
    }

    @Test
    void getDeviceFilters_noSuchUpdateInTheTenant_osUpdateNotFoundAndNothingCounted() {
        // setup
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID))
                .thenThrow(new OsUpdateNotFoundException("OS update not found: " + OS_UPDATE_ID));

        // execution
        OsUpdateNotFoundException ex = assertThrows(OsUpdateNotFoundException.class,
                () -> osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, OsUpdateDeviceFilter.NONE));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("OS update not found: " + OS_UPDATE_ID);
        verifyNoInteractions(osUpdateOnDeviceRepository, deviceOsStateService);
    }

    @Test
    void listDeviceUpdates_updateOfTheTenantAndOneOnlyTheHistoryNames_rowsInTheOrderReadEachWithItsUpdateOrTitle() {
        // setup
        OsUpdateOnDevice failed = deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.FAILED, PENDING_SINCE, null);
        OsUpdateOnDevice installed =
                deviceRow(INSTALLED_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateResponse osUpdateResponse = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName("2026-11 Cumulative Update for Windows 11 (KB5068861)")
                .build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of(failed, installed));
        when(osUpdateService.findOsUpdateResponsesByIdentifier(
                OsPlatform.WINDOWS, List.of(IDENTIFIER, INSTALLED_IDENTIFIER)))
                .thenReturn(Map.of(IDENTIFIER, osUpdateResponse));
        when(deviceOsUpdateHistoryService.findTitlesByIdentifier(MACHINE_ID, List.of(INSTALLED_IDENTIFIER)))
                .thenReturn(Map.of(INSTALLED_IDENTIFIER, "Security Intelligence Update (KB2267602)"));
        DeviceOsUpdateResponse expectedFailed = DeviceOsUpdateResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(IDENTIFIER)
                .osUpdate(osUpdateResponse)
                .title("2026-11 Cumulative Update for Windows 11 (KB5068861)")
                .kbArticleIds(List.of("5068861"))
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(PENDING_SINCE)
                .build();
        DeviceOsUpdateResponse expectedInstalled = DeviceOsUpdateResponse.builder()
                .machineId(MACHINE_ID)
                .identifier(INSTALLED_IDENTIFIER)
                .osUpdate(null)
                .title("Security Intelligence Update (KB2267602)")
                .kbArticleIds(List.of("2267602"))
                .status(OsUpdateOnDeviceStatus.INSTALLED)
                .installedAt(INSTALLED_AT)
                .build();

        // execution
        List<DeviceOsUpdateResponse> deviceUpdates = osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID);

        // verifications
        assertThat(deviceUpdates).containsExactly(expectedFailed, expectedInstalled);
    }

    @Test
    void listDeviceUpdates_deviceThatIsNotManageable_onlyItsInstalledRows() {
        // setup
        OsUpdateOnDevice stalePending = deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.NOT_INSTALLED, PENDING_SINCE, null);
        OsUpdateOnDevice staleRestartPending =
                deviceRow("restart-pending:1", OsUpdateOnDeviceStatus.RESTART_PENDING, PENDING_SINCE, null);
        OsUpdateOnDevice installed =
                deviceRow(INSTALLED_IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of(stalePending, staleRestartPending, installed));
        when(deviceOsStateService.isNotManageable(MACHINE_ID)).thenReturn(true);
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, List.of(INSTALLED_IDENTIFIER)))
                .thenReturn(Map.of());
        when(deviceOsUpdateHistoryService.findTitlesByIdentifier(MACHINE_ID, List.of(INSTALLED_IDENTIFIER)))
                .thenReturn(Map.of());

        // execution
        List<DeviceOsUpdateResponse> deviceUpdates = osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID);

        // verifications
        assertThat(deviceUpdates).extracting(DeviceOsUpdateResponse::getIdentifier)
                .containsExactly(INSTALLED_IDENTIFIER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void listDeviceUpdates_updateOfTheTenantWithoutAName_titleOfTheHistory(String displayName) {
        // setup
        OsUpdateOnDevice installed = deviceRow(IDENTIFIER, OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateResponse namelessOsUpdateResponse = OsUpdateResponse.builder()
                .id(OS_UPDATE_ID)
                .identifier(IDENTIFIER)
                .displayName(displayName)
                .build();
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of(installed));
        when(osUpdateService.findOsUpdateResponsesByIdentifier(OsPlatform.WINDOWS, List.of(IDENTIFIER)))
                .thenReturn(Map.of(IDENTIFIER, namelessOsUpdateResponse));
        when(deviceOsUpdateHistoryService.findTitlesByIdentifier(MACHINE_ID, List.of(IDENTIFIER)))
                .thenReturn(Map.of(IDENTIFIER, "Security Intelligence Update (KB2267602)"));

        // execution
        List<DeviceOsUpdateResponse> deviceUpdates = osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID);

        // verifications
        assertThat(deviceUpdates).singleElement()
                .satisfies(deviceUpdate -> {
                    assertThat(deviceUpdate.getOsUpdate()).isSameAs(namelessOsUpdateResponse);
                    assertThat(deviceUpdate.getTitle()).isEqualTo("Security Intelligence Update (KB2267602)");
                });
    }

    @Test
    void listDeviceUpdates_deviceWithoutUpdates_emptyWithoutReadingTheUpdatesOrTheHistory() {
        // setup
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(osUpdateOnDeviceRepository.findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                TENANT_ID, MACHINE_ID)).thenReturn(List.of());

        // execution
        List<DeviceOsUpdateResponse> deviceUpdates = osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID);

        // verifications
        assertThat(deviceUpdates).isEmpty();
        verifyNoInteractions(osUpdateService, deviceOsUpdateHistoryService);
    }

    @Test
    void listDeviceUpdates_unknownDevice_deviceNotFoundPassedOnWithoutReadingItsUpdates() {
        // setup
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo("Device not found: " + MACHINE_ID);
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }

    private static OsUpdateOnDevice deviceRow(String identifier, OsUpdateOnDeviceStatus status, Instant pendingSince,
                                            Instant installedAt) {
        return OsUpdateOnDevice.builder()
                .id("row-" + identifier)
                .machineId(MACHINE_ID)
                .platform(OsPlatform.WINDOWS)
                .identifier(identifier)
                .status(status)
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .build();
    }

    private static OsUpdateOnDevice row(String machineId, OsUpdateOnDeviceStatus status, Instant pendingSince,
                                      Instant installedAt) {
        return OsUpdateOnDevice.builder()
                .id("row-" + machineId)
                .machineId(machineId)
                .status(status)
                .pendingSince(pendingSince)
                .installedAt(installedAt)
                .build();
    }

    @Test
    void listDevicesWithHostnames_pageOfDevices_eachWithTheHostnameOfItsMachineAndNoneForAGoneOne() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).build();
        PageInfo pageInfo = PageInfo.builder().hasNextPage(false).build();
        OsUpdateOnDeviceResponse knownDevice = OsUpdateOnDeviceResponse.builder().machineId(MACHINE_ID).build();
        OsUpdateOnDeviceResponse goneDevice = OsUpdateOnDeviceResponse.builder().machineId("machine-gone").build();
        GenericQueryResult<OsUpdateOnDeviceResponse> page = GenericQueryResult.<OsUpdateOnDeviceResponse>builder()
                .items(List.of(knownDevice, goneDevice))
                .pageInfo(pageInfo)
                .build();
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setHostname("DESKTOP-01");
        OsUpdateOnDeviceService spiedOsUpdateOnDeviceService = spy(osUpdateOnDeviceService);
        doReturn(page).when(spiedOsUpdateOnDeviceService)
                .listDevices(OS_UPDATE_ID, FAILED_OF_ONE_ORGANIZATION, null, pagination);
        when(deviceService.findByMachineIds(List.of(MACHINE_ID, "machine-gone"))).thenReturn(List.of(machine));

        // execution
        GenericQueryResult<OsUpdateOnDeviceWithHostnameResponse> result = spiedOsUpdateOnDeviceService
                .listDevicesWithHostnames(OS_UPDATE_ID, FAILED_OF_ONE_ORGANIZATION, null, pagination);

        // verifications
        assertThat(result.getPageInfo()).isSameAs(pageInfo);
        assertThat(result.getItems()).extracting(OsUpdateOnDeviceWithHostnameResponse::getOsUpdateOnDevice)
                .containsExactly(knownDevice, goneDevice);
        assertThat(result.getItems()).extracting(OsUpdateOnDeviceWithHostnameResponse::getHostname)
                .containsExactly("DESKTOP-01", null);
    }

    @Test
    void getDeviceOsReport_deviceThatReported_itsStateEndOfSupportAndUpdatesInOneAnswer() {
        // setup
        DeviceOsStateResponse osState = DeviceOsStateResponse.builder().osVersion("24H2").build();
        LocalDate endOfSupportAt = LocalDate.parse("2027-10-12");
        DeviceOsUpdateResponse deviceUpdate = DeviceOsUpdateResponse.builder().identifier(IDENTIFIER).build();
        OsUpdateOnDeviceService spiedOsUpdateOnDeviceService = spy(osUpdateOnDeviceService);
        when(deviceOsStateService.getOsState(MACHINE_ID)).thenReturn(osState);
        when(deviceOsStateService.findEndOfSupportAt(osState)).thenReturn(endOfSupportAt);
        when(deviceOsStateService.findSupportEnded(osState)).thenReturn(false);
        doReturn(List.of(deviceUpdate)).when(spiedOsUpdateOnDeviceService).listDeviceUpdates(MACHINE_ID);

        // execution
        DeviceOsReportResponse report = spiedOsUpdateOnDeviceService.getDeviceOsReport(MACHINE_ID);

        // verifications
        assertThat(report.getOsState()).isSameAs(osState);
        assertThat(report.getEndOfSupportAt()).isEqualTo(endOfSupportAt);
        assertThat(report.getSupportEnded()).isFalse();
        assertThat(report.getUpdates()).containsExactly(deviceUpdate);
    }

    @Test
    void getDeviceOsReport_deviceThatNeverReported_notFoundAndNoUpdatesRead() {
        // setup
        when(deviceOsStateService.getOsState(MACHINE_ID)).thenThrow(new NotFoundException("no report"));

        // execution
        assertThrows(NotFoundException.class, () -> osUpdateOnDeviceService.getDeviceOsReport(MACHINE_ID));

        // verifications
        verifyNoInteractions(osUpdateOnDeviceRepository);
    }
}
