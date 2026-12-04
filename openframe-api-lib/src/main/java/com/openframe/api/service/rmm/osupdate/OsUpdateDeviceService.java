package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateDevice;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import com.openframe.data.service.TenantIdProvider;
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
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final DeviceService deviceService;
    private final CursorPageAssembler cursorPageAssembler;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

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

    // The updates of one device with their status on it: the ones still pending first, then the installed ones.
    // Not paged: a device has its pending updates and the ones it installed within the history retention.
    public List<DeviceOsUpdateResponse> listDeviceUpdates(String machineId) {
        deviceService.verifyExists(machineId);
        List<OsUpdateDevice> osUpdateDevices = osUpdateDeviceRepository
                .findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                        tenantIdProvider.getTenantId(), machineId);
        if (osUpdateDevices.isEmpty()) {
            return List.of();
        }
        // All rows of one device are of its one platform.
        OsPlatform platform = osUpdateDevices.getFirst().getPlatform();
        List<String> identifiers = osUpdateDevices.stream()
                .map(OsUpdateDevice::getIdentifier)
                .toList();
        Map<String, OsUpdateResponse> osUpdateResponseByIdentifier =
                osUpdateService.findOsUpdateResponsesByIdentifier(platform, identifiers);
        List<String> identifiersWithoutOsUpdate = identifiers.stream()
                .filter(identifier -> !osUpdateResponseByIdentifier.containsKey(identifier))
                .toList();
        Map<String, String> historyTitleByIdentifier =
                deviceOsUpdateHistoryService.findTitlesByIdentifier(machineId, identifiersWithoutOsUpdate);
        return osUpdateDevices.stream()
                .map(osUpdateDevice -> toDeviceUpdateResponse(
                        osUpdateDevice, osUpdateResponseByIdentifier, historyTitleByIdentifier))
                .toList();
    }

    private DeviceOsUpdateResponse toDeviceUpdateResponse(OsUpdateDevice osUpdateDevice,
                                                          Map<String, OsUpdateResponse> osUpdateResponseByIdentifier,
                                                          Map<String, String> historyTitleByIdentifier) {
        String identifier = osUpdateDevice.getIdentifier();
        OsUpdateResponse osUpdateResponse = osUpdateResponseByIdentifier.get(identifier);
        String historyTitle = historyTitleByIdentifier.get(identifier);
        return osUpdateResponseMapper.toDeviceUpdateResponse(osUpdateDevice, osUpdateResponse, historyTitle);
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
