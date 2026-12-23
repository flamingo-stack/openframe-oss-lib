package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dataloader.DeviceOsProductTypeDataLoader;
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
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.DeviceOsGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.DeviceOsPendingUpdateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsUpdateHistoryService;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsDataFetcher {

    private static final String DEVICE_STABILITY_DATA_LOADER = "deviceOsUpdateStabilityDataLoader";

    private final DeviceOsStateService deviceOsStateService;
    private final DeviceOsPendingUpdateService deviceOsPendingUpdateService;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final OsUpdateOnDeviceService osUpdateOnDeviceService;
    private final DeviceOsGraphQLMapper deviceOsGraphQLMapper;

    @DgsQuery
    @RequiresPermission(Permissions.DEVICES_VIEW)
    public DeviceOsStateResponse deviceOsState(@InputArgument String machineId) {
        return deviceOsStateService.findOsState(machineId);
    }

    @DgsData(parentType = "DeviceOsState", field = "endOfSupportAt")
    public LocalDate endOfSupportAt(DgsDataFetchingEnvironment dfe) {
        DeviceOsStateResponse deviceOsStateResponse = dfe.getSource();
        return deviceOsStateService.findEndOfSupportAt(deviceOsStateResponse);
    }

    @DgsData(parentType = "DeviceOsState", field = "supportEnded")
    public Boolean supportEnded(DgsDataFetchingEnvironment dfe) {
        DeviceOsStateResponse deviceOsStateResponse = dfe.getSource();
        return deviceOsStateService.findSupportEnded(deviceOsStateResponse);
    }

    @DgsData(parentType = "Machine", field = "osProductType")
    public CompletableFuture<OsProductType> osProductType(DgsDataFetchingEnvironment dfe) {
        Machine machine = dfe.getSource();
        DataLoader<String, OsProductType> deviceOsProductTypeDataLoader =
                dfe.getDataLoader(DeviceOsProductTypeDataLoader.NAME);
        return deviceOsProductTypeDataLoader.load(machine.getMachineId());
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public List<DeviceOsPendingUpdateResponse> deviceOsPendingUpdates(@InputArgument String machineId) {
        return deviceOsPendingUpdateService.listPendingUpdates(machineId);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public List<DeviceOsUpdateResponse> deviceOsUpdates(@InputArgument String machineId) {
        return osUpdateOnDeviceService.listDeviceUpdates(machineId);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public GenericConnection<GenericEdge<DeviceOsUpdateResponse>> deviceOsUpdatesConnection(
            @InputArgument String machineId, @InputArgument DeviceOsUpdateFilterInput filter,
            @InputArgument SortInput sort, @InputArgument Integer first, @InputArgument String after) {
        CursorPaginationCriteria pagination = deviceOsGraphQLMapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<DeviceOsUpdateResponse> deviceOsUpdates =
                osUpdateOnDeviceService.listDeviceUpdates(machineId, filter, sort, pagination);
        return deviceOsGraphQLMapper.toDeviceOsUpdateConnection(deviceOsUpdates);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public DeviceOsUpdateFilters deviceOsUpdateFilters(@InputArgument String machineId,
                                                       @InputArgument DeviceOsUpdateFilterInput filter) {
        return osUpdateOnDeviceService.getDeviceUpdateFilters(machineId, filter);
    }

    @DgsData(parentType = "DeviceOsUpdate", field = "stability")
    public CompletableFuture<OsUpdateStabilityResponse> stability(DgsDataFetchingEnvironment dfe) {
        DeviceOsUpdateResponse deviceOsUpdate = dfe.getSource();
        DeviceOsUpdateStabilityKey key = DeviceOsUpdateStabilityKey.builder()
                .machineId(deviceOsUpdate.getMachineId())
                .identifier(deviceOsUpdate.getIdentifier())
                .build();
        DataLoader<DeviceOsUpdateStabilityKey, OsUpdateStabilityResponse> deviceStabilityDataLoader =
                dfe.getDataLoader(DEVICE_STABILITY_DATA_LOADER);
        return deviceStabilityDataLoader.load(key);
    }

    @DgsQuery
    @RequiresPermission(Permissions.SOFTWARE_VIEW)
    public GenericConnection<GenericEdge<DeviceOsUpdateHistoryEntryResponse>> deviceOsUpdateHistory(
            @InputArgument String machineId, @InputArgument Integer first, @InputArgument String after) {
        CursorPaginationCriteria pagination = deviceOsGraphQLMapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<DeviceOsUpdateHistoryEntryResponse> updateHistory =
                deviceOsUpdateHistoryService.listUpdateHistory(machineId, pagination);
        return deviceOsGraphQLMapper.toConnection(updateHistory);
    }
}
