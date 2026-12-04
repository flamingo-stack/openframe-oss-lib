package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateOnDeviceServiceTest {

    private static final String OS_UPDATE_ID = "id-windows";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String FIELD_PENDING_SINCE = "pendingSince";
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
    void listDevices_moreDevicesThanThePage_pageOfTheLimitEachWithItsLastScanAndCursorAndANextPage() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(2).cursor("raw-0").build();
        OsUpdateOnDevice failed = row("machine-3", OsUpdateOnDeviceStatus.FAILED, PENDING_SINCE, null);
        OsUpdateOnDevice installed = row("machine-2", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        OsUpdateOnDevice beyondThePage = row("machine-1", OsUpdateOnDeviceStatus.INSTALLED, null, INSTALLED_AT);
        List<OsUpdateOnDevice> fetched = List.of(failed, installed, beyondThePage);
        DeviceOsState scannedState = DeviceOsState.builder().machineId("machine-3").lastScanAt(LAST_SCAN_AT).build();
        when(osUpdateService.getOsUpdate(OS_UPDATE_ID)).thenReturn(osUpdate);
        when(osUpdateOnDeviceRepository.getDefaultSort()).thenReturn(NEWEST_PENDING_FIRST);
        when(osUpdateOnDeviceRepository.findPage(
                osUpdate, FAILED_OF_ONE_ORGANIZATION, NEWEST_PENDING_FIRST, "raw-0", 3)).thenReturn(fetched);
        when(deviceOsStateService.listDeviceOsStates(List.of("machine-3", "machine-2", "machine-1")))
                .thenReturn(List.of(scannedState));
        when(osUpdateOnDeviceRepository.encodeCursor(failed, NEWEST_PENDING_FIRST)).thenReturn("raw-3");
        when(osUpdateOnDeviceRepository.encodeCursor(installed, NEWEST_PENDING_FIRST)).thenReturn("raw-2");
        OsUpdateOnDeviceResponse expectedFailed = OsUpdateOnDeviceResponse.builder()
                .machineId("machine-3")
                .status(OsUpdateOnDeviceStatus.FAILED)
                .pendingSince(PENDING_SINCE)
                .lastScanAt(LAST_SCAN_AT)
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
        when(osUpdateOnDeviceRepository.encodeCursor(installed, expectedSort)).thenReturn("raw-1");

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
        when(osUpdateOnDeviceRepository.encodeCursor(notInstalled, NEWEST_PENDING_FIRST)).thenReturn("raw-1");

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

        // execution
        OsUpdateDeviceFilters filters = osUpdateOnDeviceService.getDeviceFilters(OS_UPDATE_ID, FAILED_OF_ONE_ORGANIZATION);

        // verifications
        assertThat(filters.getFilteredCount()).isEqualTo(2);
        assertThat(filters.getNotManageableDeviceCount()).isEqualTo(3);
        assertThat(filters.getStatuses()).hasSize(4);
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
}
