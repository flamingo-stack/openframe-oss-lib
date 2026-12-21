package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dataloader.DeviceOsUpdateStabilityKey;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsPendingUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateHistoryEntryResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateStabilityResponse;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.mapper.DeviceOsGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.DeviceOsPendingUpdateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsUpdateHistoryService;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import org.dataloader.DataLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceOsDataFetcherTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String AFTER = "after-cursor";
    private static final String NOT_FOUND = "Device not found: " + MACHINE_ID;

    @Mock private DeviceOsStateService deviceOsStateService;
    @Mock private DeviceOsPendingUpdateService deviceOsPendingUpdateService;
    @Mock private DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;
    @Mock private DeviceOsGraphQLMapper deviceOsGraphQLMapper;
    @Mock private DgsDataFetchingEnvironment dfe;
    @Mock private DataLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> deviceStabilityDataLoader;
    @Mock private DataLoader<String, OsProductType> deviceOsProductTypeDataLoader;

    @InjectMocks private DeviceOsDataFetcher dataFetcher;

    @Test
    void deviceOsState_deviceThatReported_stateOfTheService() {
        // setup
        DeviceOsStateResponse state = DeviceOsStateResponse.builder().osVersion("11 24H2").build();
        when(deviceOsStateService.findOsState(MACHINE_ID)).thenReturn(state);

        // execution
        DeviceOsStateResponse found = dataFetcher.deviceOsState(MACHINE_ID);

        // verifications
        assertThat(found).isSameAs(state);
    }

    @Test
    void deviceOsState_deviceThatNeverReported_null() {
        // setup
        when(deviceOsStateService.findOsState(MACHINE_ID)).thenReturn(null);

        // execution
        DeviceOsStateResponse found = dataFetcher.deviceOsState(MACHINE_ID);

        // verifications
        assertThat(found).isNull();
    }

    @Test
    void deviceOsState_unknownDevice_deviceNotFoundPassedOn() {
        // setup
        when(deviceOsStateService.findOsState(MACHINE_ID)).thenThrow(new DeviceNotFoundException(NOT_FOUND));

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> dataFetcher.deviceOsState(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void endOfSupportAt_stateOfTheDevice_endOfSupportTheServiceFindsForIt() {
        // setup
        DeviceOsStateResponse state = DeviceOsStateResponse.builder().osVersion("11 24H2").build();
        LocalDate endOfSupportAt = LocalDate.parse("2026-10-13");
        when(dfe.getSource()).thenReturn(state);
        when(deviceOsStateService.findEndOfSupportAt(state)).thenReturn(endOfSupportAt);

        // execution
        LocalDate found = dataFetcher.endOfSupportAt(dfe);

        // verifications
        assertThat(found).isEqualTo(endOfSupportAt);
    }

    @Test
    void supportEnded_stateOfTheDevice_answerOfTheServiceForIt() {
        // setup
        DeviceOsStateResponse state = DeviceOsStateResponse.builder().osVersion("11 24H2").build();
        when(dfe.getSource()).thenReturn(state);
        when(deviceOsStateService.findSupportEnded(state)).thenReturn(true);

        // execution
        Boolean supportEnded = dataFetcher.supportEnded(dfe);

        // verifications
        assertThat(supportEnded).isTrue();
    }

    @Test
    void osProductType_machine_typeOfTheLoaderByItsMachineId() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        doReturn(machine).when(dfe).getSource();
        doReturn(deviceOsProductTypeDataLoader).when(dfe).getDataLoader("deviceOsProductTypeDataLoader");
        when(deviceOsProductTypeDataLoader.load(MACHINE_ID))
                .thenReturn(CompletableFuture.completedFuture(OsProductType.SERVER));

        // execution
        CompletableFuture<OsProductType> found = dataFetcher.osProductType(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(OsProductType.SERVER);
    }

    @Test
    void deviceOsPendingUpdates_knownDevice_pendingUpdatesOfTheService() {
        // setup
        List<DeviceOsPendingUpdateResponse> pendingUpdates =
                List.of(DeviceOsPendingUpdateResponse.builder().identifier("kb-1").build());
        when(deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID)).thenReturn(pendingUpdates);

        // execution
        List<DeviceOsPendingUpdateResponse> found = dataFetcher.deviceOsPendingUpdates(MACHINE_ID);

        // verifications
        assertThat(found).isSameAs(pendingUpdates);
    }

    @Test
    void deviceOsPendingUpdates_unknownDevice_deviceNotFoundPassedOn() {
        // setup
        when(deviceOsPendingUpdateService.listPendingUpdates(MACHINE_ID)).thenThrow(new DeviceNotFoundException(NOT_FOUND));

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> dataFetcher.deviceOsPendingUpdates(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void deviceOsUpdateHistory_firstAndAfter_pageOfTheServiceAsAConnection() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(5).cursor("raw").build();
        GenericQueryResult<DeviceOsUpdateHistoryEntryResponse> updateHistory =
                GenericQueryResult.<DeviceOsUpdateHistoryEntryResponse>builder().items(List.of()).build();
        GenericConnection<GenericEdge<DeviceOsUpdateHistoryEntryResponse>> connection =
                GenericConnection.<GenericEdge<DeviceOsUpdateHistoryEntryResponse>>builder().edges(List.of()).build();
        when(deviceOsGraphQLMapper.toCursorPaginationCriteria(5, AFTER)).thenReturn(pagination);
        when(deviceOsUpdateHistoryService.listUpdateHistory(MACHINE_ID, pagination)).thenReturn(updateHistory);
        when(deviceOsGraphQLMapper.toConnection(updateHistory)).thenReturn(connection);

        // execution
        GenericConnection<GenericEdge<DeviceOsUpdateHistoryEntryResponse>> found =
                dataFetcher.deviceOsUpdateHistory(MACHINE_ID, 5, AFTER);

        // verifications
        assertThat(found).isSameAs(connection);
    }

    @Test
    void deviceOsUpdateHistory_unknownDevice_deviceNotFoundPassedOn() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().build();
        when(deviceOsGraphQLMapper.toCursorPaginationCriteria(null, null)).thenReturn(pagination);
        when(deviceOsUpdateHistoryService.listUpdateHistory(MACHINE_ID, pagination))
                .thenThrow(new DeviceNotFoundException(NOT_FOUND));

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> dataFetcher.deviceOsUpdateHistory(MACHINE_ID, null, null));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void deviceOsUpdates_deviceWithUpdates_listOfTheServiceAsIs() {
        // setup
        List<DeviceOsUpdateResponse> deviceUpdates = List.of(
                DeviceOsUpdateResponse.builder().identifier("kb-1").build(),
                DeviceOsUpdateResponse.builder().identifier("kb-2").build());
        when(osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID)).thenReturn(deviceUpdates);

        // execution
        List<DeviceOsUpdateResponse> found = dataFetcher.deviceOsUpdates(MACHINE_ID);

        // verifications
        assertThat(found).isSameAs(deviceUpdates);
    }

    @Test
    void deviceOsUpdatesConnection_filterSortAndPaging_pageOfTheServiceAsAConnection() {
        // setup
        CursorPaginationCriteria pagination = CursorPaginationCriteria.builder().limit(5).cursor(AFTER).build();
        DeviceOsUpdateFilterInput filter = DeviceOsUpdateFilterInput.builder()
                .statuses(List.of(OsUpdateOnDeviceStatus.FAILED))
                .build();
        SortInput sort = SortInput.builder().field("date").direction(SortDirection.ASC).build();
        GenericQueryResult<DeviceOsUpdateResponse> deviceUpdates =
                GenericQueryResult.<DeviceOsUpdateResponse>builder().items(List.of()).build();
        GenericConnection<GenericEdge<DeviceOsUpdateResponse>> connection =
                GenericConnection.<GenericEdge<DeviceOsUpdateResponse>>builder().edges(List.of()).build();
        when(deviceOsGraphQLMapper.toCursorPaginationCriteria(5, AFTER)).thenReturn(pagination);
        when(osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID, filter, sort, pagination)).thenReturn(deviceUpdates);
        when(deviceOsGraphQLMapper.toDeviceOsUpdateConnection(deviceUpdates)).thenReturn(connection);

        // execution
        GenericConnection<GenericEdge<DeviceOsUpdateResponse>> found =
                dataFetcher.deviceOsUpdatesConnection(MACHINE_ID, filter, sort, 5, AFTER);

        // verifications
        assertThat(found).isSameAs(connection);
    }

    @Test
    void deviceOsUpdateFilters_filter_optionsTheServiceCountsForIt() {
        // setup
        DeviceOsUpdateFilters filters = DeviceOsUpdateFilters.builder().filteredCount(3).build();
        when(osUpdateOnDeviceService.getDeviceUpdateFilters(MACHINE_ID, null)).thenReturn(filters);

        // execution
        DeviceOsUpdateFilters found = dataFetcher.deviceOsUpdateFilters(MACHINE_ID, null);

        // verifications
        assertThat(found).isSameAs(filters);
    }

    @Test
    void deviceOsUpdates_unknownDevice_deviceNotFoundPassedOn() {
        // setup
        when(osUpdateOnDeviceService.listDeviceUpdates(MACHINE_ID))
                .thenThrow(new DeviceNotFoundException(NOT_FOUND));

        // execution
        DeviceNotFoundException ex = assertThrows(DeviceNotFoundException.class,
                () -> dataFetcher.deviceOsUpdates(MACHINE_ID));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void stability_updateOfADevice_stabilityOfTheLoaderByTheMachineAndTheUpdate() {
        // setup
        DeviceOsUpdateResponse deviceOsUpdate =
                DeviceOsUpdateResponse.builder().machineId("machine-1").identifier("kb-1").build();
        DeviceOsUpdateStabilityKey key =
                DeviceOsUpdateStabilityKey.builder().machineId("machine-1").identifier("kb-1").build();
        OsUpdateStabilityResponse stability = OsUpdateStabilityResponse.builder().score(9.5).build();
        doReturn(deviceOsUpdate).when(dfe).getSource();
        doReturn(deviceStabilityDataLoader).when(dfe).getDataLoader("deviceOsUpdateStabilityDataLoader");
        when(deviceStabilityDataLoader.load(key)).thenReturn(CompletableFuture.completedFuture(stability));

        // execution
        CompletableFuture<OsUpdateStabilityResponse> found = dataFetcher.stability(dfe);

        // verifications
        assertThat(found).isCompletedWithValue(stability);
    }
}
