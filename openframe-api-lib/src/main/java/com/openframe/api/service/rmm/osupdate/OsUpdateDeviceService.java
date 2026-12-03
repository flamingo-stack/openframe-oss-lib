package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;

// WARNING: client-core has an OsUpdateDeviceService bean too; the name keeps both in one context
@Slf4j
@Service("apiOsUpdateDeviceService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateDeviceService {

    private final OsUpdateService osUpdateService;
    private final OsUpdateDeviceRepository osUpdateDeviceRepository;
    private final DeviceOsStateService deviceOsStateService;
    private final CursorPageAssembler cursorPageAssembler;
    private final OsUpdateResponseMapper osUpdateResponseMapper;

    // The devices the update is pending on or installed on. A device that has no value in the sort field comes
    // after the ones that have it.
    public GenericQueryResult<OsUpdateDeviceResponse> listDevices(String osUpdateId,
                                                                  OsUpdateDeviceFilter osUpdateDeviceFilter,
                                                                  SortInput sortInput,
                                                                  CursorPaginationCriteria pagination) {
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        OsUpdateSort osUpdateSort = toOsUpdateSort(sortInput);
        List<OsUpdateDevice> fetchedOsUpdateDevices = osUpdateDeviceRepository.findPage(
                osUpdate, osUpdateDeviceFilter, osUpdateSort, normalizedPagination.getCursor(),
                normalizedPagination.getLimit() + 1);
        Map<String, DeviceOsState> deviceOsStateByMachineId = findDeviceOsStatesByMachineId(fetchedOsUpdateDevices);
        return cursorPageAssembler.toPage(fetchedOsUpdateDevices, normalizedPagination,
                osUpdateDevice -> toResponse(osUpdateDevice, deviceOsStateByMachineId, osUpdateSort),
                OsUpdateDeviceResponse::getCursor);
    }

    // The options of the status filter count the devices of the filter without its statuses, so the dropdown
    // keeps every status it can switch to.
    public OsUpdateDeviceFilters getDeviceFilters(String osUpdateId, OsUpdateDeviceFilter osUpdateDeviceFilter) {
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        OsPlatform platform = osUpdate.getPlatform();
        String identifier = osUpdate.getIdentifier();
        List<String> identifiers = List.of(identifier);
        List<String> organizationIds = osUpdateDeviceFilter.getOrganizationIds();
        List<OsUpdateDeviceStatusCount> statusCounts =
                osUpdateService.countDevicesByStatus(platform, identifiers, organizationIds);
        long notManageableDeviceCount = deviceOsStateService.countNotManageableDevices(platform, organizationIds);
        return osUpdateResponseMapper.toOsUpdateDeviceFilters(
                statusCounts, osUpdateDeviceFilter, notManageableDeviceCount);
    }

    private OsUpdateSort toOsUpdateSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return osUpdateDeviceRepository.getDefaultSort();
        }
        String field = sortInput.getField().trim();
        if (!osUpdateDeviceRepository.isSortableField(field)) {
            log.warn("Invalid sort field requested for the devices of an OS update: {}, using default", field);
            return osUpdateDeviceRepository.getDefaultSort();
        }
        boolean ascending = sortInput.getDirection() == SortDirection.ASC;
        return new OsUpdateSort(field, ascending);
    }

    private Map<String, DeviceOsState> findDeviceOsStatesByMachineId(List<OsUpdateDevice> osUpdateDevices) {
        if (osUpdateDevices.isEmpty()) {
            return Map.of();
        }
        List<String> machineIds = osUpdateDevices.stream()
                .map(OsUpdateDevice::getMachineId)
                .toList();
        List<DeviceOsState> deviceOsStates = deviceOsStateService.listDeviceOsStates(machineIds);
        return deviceOsStates.stream()
                .collect(Collectors.toMap(DeviceOsState::getMachineId, Function.identity()));
    }

    private OsUpdateDeviceResponse toResponse(OsUpdateDevice osUpdateDevice,
                                              Map<String, DeviceOsState> deviceOsStateByMachineId,
                                              OsUpdateSort osUpdateSort) {
        DeviceOsState deviceOsState = deviceOsStateByMachineId.get(osUpdateDevice.getMachineId());
        Instant lastScanAt = deviceOsState == null ? null : deviceOsState.getLastScanAt();
        String rawCursor = osUpdateDeviceRepository.encodeCursor(osUpdateDevice, osUpdateSort);
        return osUpdateResponseMapper.toDeviceResponse(osUpdateDevice, lastScanAt, CursorCodec.encode(rawCursor));
    }
}
