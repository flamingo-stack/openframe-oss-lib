package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.GenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsPendingUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateHistoryEntryResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.mapper.DeviceOsGraphQLMapper;
import com.openframe.api.service.rmm.osupdate.DeviceOsPendingUpdateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsUpdateHistoryService;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.time.LocalDate;
import java.util.List;

@DgsComponent
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceOsDataFetcher {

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
    public GenericConnection<GenericEdge<DeviceOsUpdateHistoryEntryResponse>> deviceOsUpdateHistory(
            @InputArgument String machineId, @InputArgument Integer first, @InputArgument String after) {
        CursorPaginationCriteria pagination = deviceOsGraphQLMapper.toCursorPaginationCriteria(first, after);
        GenericQueryResult<DeviceOsUpdateHistoryEntryResponse> updateHistory =
                deviceOsUpdateHistoryService.listUpdateHistory(machineId, pagination);
        return deviceOsGraphQLMapper.toConnection(updateHistory);
    }
}
