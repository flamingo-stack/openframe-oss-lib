package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.DeviceOsReportResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsStateResponse;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilterInput;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.DeviceOsUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilterOption;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateOnDeviceWithHostnameResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDevice;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceStatusCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOrganizationDeviceCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

// Reads the status updates have on devices now (os_update_devices), from both sides: the devices of an update
// and the updates of a device.
// WARNING: client-core has an OsUpdateOnDeviceService bean too; the name keeps both in one context
@Slf4j
@Service("apiOsUpdateOnDeviceService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdateOnDeviceService {

    private final OsUpdateService osUpdateService;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final DeviceOsStateService deviceOsStateService;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final DeviceService deviceService;
    private final CursorPageAssembler cursorPageAssembler;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;
    private final OrganizationRepository organizationRepository;

    // The devices the update is pending on or installed on. A device that has no value in the sort field comes
    // after the ones that have it.
    public GenericQueryResult<OsUpdateOnDeviceResponse> listDevices(String osUpdateId,
                                                                  OsUpdateDeviceFilter osUpdateDeviceFilter,
                                                                  SortInput sortInput,
                                                                  CursorPaginationCriteria pagination) {
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        OsUpdateSort osUpdateSort = toOsUpdateSort(sortInput);
        List<OsUpdateOnDevice> fetchedOsUpdateOnDevices = osUpdateOnDeviceRepository.findPage(
                osUpdate, osUpdateDeviceFilter, osUpdateSort, normalizedPagination.getCursor(),
                normalizedPagination.getLimit() + 1);
        Map<String, DeviceOsState> deviceOsStateByMachineId = findDeviceOsStatesByMachineId(fetchedOsUpdateOnDevices);
        return cursorPageAssembler.toPage(fetchedOsUpdateOnDevices, normalizedPagination,
                osUpdateOnDevice -> toResponse(osUpdateOnDevice, deviceOsStateByMachineId, osUpdateSort),
                OsUpdateOnDeviceResponse::getCursor);
    }

    // The page of listDevices with the hostname of each device.
    public GenericQueryResult<OsUpdateOnDeviceWithHostnameResponse> listDevicesWithHostnames(
            String osUpdateId, OsUpdateDeviceFilter osUpdateDeviceFilter, SortInput sortInput,
            CursorPaginationCriteria pagination) {
        GenericQueryResult<OsUpdateOnDeviceResponse> osUpdateOnDevices =
                listDevices(osUpdateId, osUpdateDeviceFilter, sortInput, pagination);
        Map<String, String> hostnameByMachineId = findHostnamesByMachineId(osUpdateOnDevices.getItems());
        List<OsUpdateOnDeviceWithHostnameResponse> osUpdateOnDevicesWithHostnames = osUpdateOnDevices.getItems()
                .stream()
                .map(osUpdateOnDevice -> toWithHostname(osUpdateOnDevice, hostnameByMachineId))
                .toList();
        return GenericQueryResult.<OsUpdateOnDeviceWithHostnameResponse>builder()
                .items(osUpdateOnDevicesWithHostnames)
                .pageInfo(osUpdateOnDevices.getPageInfo())
                .build();
    }

    // The options of each filter count the devices of the filter without that filter, so the dropdown keeps every
    // value it can switch to. The organization options are the organizations that have a device of the update.
    public OsUpdateDeviceFilters getDeviceFilters(String osUpdateId, OsUpdateDeviceFilter osUpdateDeviceFilter) {
        OsUpdate osUpdate = osUpdateService.getOsUpdate(osUpdateId);
        OsPlatform platform = osUpdate.getPlatform();
        String identifier = osUpdate.getIdentifier();
        List<String> identifiers = List.of(identifier);
        List<String> organizationIds = osUpdateDeviceFilter.getOrganizationIds();
        List<OsUpdateOnDeviceStatusCount> statusCounts =
                osUpdateService.countDevicesByStatus(platform, identifiers, organizationIds);
        long notManageableDeviceCount = deviceOsStateService.countNotManageableDevices(platform, organizationIds);
        List<OsUpdateFilterOption> organizationOptions = findOrganizationOptions(
                platform, identifier, osUpdateDeviceFilter.getStatuses(), organizationIds);
        return osUpdateResponseMapper.toOsUpdateDeviceFilters(
                statusCounts, osUpdateDeviceFilter, notManageableDeviceCount, organizationOptions);
    }

    // The updates of one device by the filter and the sort: the page of listDeviceUpdates. The sort field is date:
    // when a FAILED update last failed, when the others were installed; default the latest first. Updates with no
    // date come last, whatever the direction.
    public GenericQueryResult<DeviceOsUpdateResponse> listDeviceUpdates(String machineId,
                                                                        DeviceOsUpdateFilterInput filterInput,
                                                                        SortInput sortInput,
                                                                        CursorPaginationCriteria pagination) {
        deviceService.verifyExists(machineId);
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        List<OsUpdateOnDeviceStatus> shownStatuses = toShownStatuses(machineId, filterInput);
        OsUpdateSort osUpdateSort = toDeviceUpdateSort(sortInput);
        List<OsUpdateOnDevice> fetchedOsUpdateOnDevices = shownStatuses.isEmpty()
                ? List.of()
                : osUpdateOnDeviceRepository.findPageOfDevice(tenantIdProvider.getTenantId(), machineId,
                        shownStatuses, osUpdateSort, normalizedPagination.getCursor(),
                        normalizedPagination.getLimit() + 1);
        List<DeviceOsUpdateResponse> fetchedDeviceUpdates =
                toDeviceUpdateResponses(machineId, fetchedOsUpdateOnDevices, osUpdateSort);
        return cursorPageAssembler.toPage(fetchedDeviceUpdates, normalizedPagination, Function.identity(),
                DeviceOsUpdateResponse::getCursor);
    }

    // The options count the updates of the device without the statuses of the filter.
    public DeviceOsUpdateFilters getDeviceUpdateFilters(String machineId, DeviceOsUpdateFilterInput filterInput) {
        deviceService.verifyExists(machineId);
        Map<OsUpdateOnDeviceStatus, Long> updateCountByStatus = findShownOsUpdateOnDevices(machineId).stream()
                .collect(Collectors.groupingBy(OsUpdateOnDevice::getStatus, Collectors.counting()));
        List<OsUpdateOnDeviceStatus> requestedStatuses = filterInput == null ? null : filterInput.getStatuses();
        return osUpdateResponseMapper.toDeviceOsUpdateFilters(updateCountByStatus, requestedStatuses);
    }

    // Throws NotFoundException when the device never sent an OS report.
    public DeviceOsReportResponse getDeviceOsReport(String machineId) {
        DeviceOsStateResponse deviceOsStateResponse = deviceOsStateService.getOsState(machineId);
        LocalDate endOfSupportAt = deviceOsStateService.findEndOfSupportAt(deviceOsStateResponse);
        Boolean supportEnded = deviceOsStateService.findSupportEnded(deviceOsStateResponse);
        List<DeviceOsUpdateResponse> deviceOsUpdateResponses = listDeviceUpdates(machineId);
        return DeviceOsReportResponse.builder()
                .osState(deviceOsStateResponse)
                .endOfSupportAt(endOfSupportAt)
                .supportEnded(supportEnded)
                .updates(deviceOsUpdateResponses)
                .build();
    }

    // The updates of one device with their status on it: the ones still pending first, then the installed ones.
    // Not paged: a device has its pending updates and the ones it installed within the history retention.
    public List<DeviceOsUpdateResponse> listDeviceUpdates(String machineId) {
        deviceService.verifyExists(machineId);
        List<OsUpdateOnDevice> osUpdateOnDevices = findShownOsUpdateOnDevices(machineId);
        return toDeviceUpdateResponses(machineId, osUpdateOnDevices, null);
    }

    // osUpdateSort null = the updates are not of a page: no cursor.
    private List<DeviceOsUpdateResponse> toDeviceUpdateResponses(String machineId,
                                                                 List<OsUpdateOnDevice> osUpdateOnDevices,
                                                                 OsUpdateSort osUpdateSort) {
        if (osUpdateOnDevices.isEmpty()) {
            return List.of();
        }
        // All rows of one device are of its one platform.
        OsPlatform platform = osUpdateOnDevices.getFirst().getPlatform();
        List<String> identifiers = osUpdateOnDevices.stream()
                .map(OsUpdateOnDevice::getIdentifier)
                .toList();
        Map<String, OsUpdateResponse> osUpdateResponseByIdentifier =
                osUpdateService.findOsUpdateResponsesByIdentifier(platform, identifiers);
        List<String> identifiersWithoutName = identifiers.stream()
                .filter(identifier -> hasNoName(osUpdateResponseByIdentifier.get(identifier)))
                .toList();
        Map<String, String> historyTitleByIdentifier =
                deviceOsUpdateHistoryService.findTitlesByIdentifier(machineId, identifiersWithoutName);
        return osUpdateOnDevices.stream()
                .map(osUpdateOnDevice -> toDeviceUpdateResponse(
                        osUpdateOnDevice, osUpdateResponseByIdentifier, historyTitleByIdentifier, osUpdateSort))
                .toList();
    }

    // The statuses of the filter the device shows. Empty = it shows none.
    // WARNING: as findShownOsUpdateOnDevices, a device that is not manageable shows its installed updates only.
    private List<OsUpdateOnDeviceStatus> toShownStatuses(String machineId, DeviceOsUpdateFilterInput filterInput) {
        List<OsUpdateOnDeviceStatus> requestedStatuses = filterInput == null || isEmpty(filterInput.getStatuses())
                ? List.of(OsUpdateOnDeviceStatus.values())
                : filterInput.getStatuses();
        if (!deviceOsStateService.isNotManageable(machineId)) {
            return requestedStatuses;
        }
        return requestedStatuses.contains(OsUpdateOnDeviceStatus.INSTALLED)
                ? List.of(OsUpdateOnDeviceStatus.INSTALLED)
                : List.of();
    }

    private List<OsUpdateFilterOption> findOrganizationOptions(OsPlatform platform, String identifier,
                                                               List<OsUpdateOnDeviceStatus> statuses,
                                                               List<String> requestedOrganizationIds) {
        String tenantId = tenantIdProvider.getTenantId();
        List<OsUpdateOnDeviceStatus> countedStatuses =
                isEmpty(statuses) ? List.of(OsUpdateOnDeviceStatus.values()) : statuses;
        List<String> statusNames = countedStatuses.stream()
                .map(Enum::name)
                .toList();
        List<OsUpdateOrganizationDeviceCount> organizationCounts =
                osUpdateOnDeviceRepository.countDevicesByOrganization(platform, identifier, statusNames, tenantId);
        Map<String, Long> deviceCountByOrganizationId = organizationCounts.stream()
                .filter(organizationCount -> organizationCount.getOrganizationId() != null)
                .collect(Collectors.toMap(OsUpdateOrganizationDeviceCount::getOrganizationId,
                        OsUpdateOrganizationDeviceCount::getDeviceCount));
        if (requestedOrganizationIds != null) {
            requestedOrganizationIds.forEach(
                    organizationId -> deviceCountByOrganizationId.putIfAbsent(organizationId, 0L));
        }
        if (deviceCountByOrganizationId.isEmpty()) {
            return List.of();
        }
        List<Organization> organizations =
                organizationRepository.findByOrganizationIdIn(deviceCountByOrganizationId.keySet());
        return osUpdateResponseMapper.toOrganizationOptions(deviceCountByOrganizationId, organizations);
    }

    private OsUpdateSort toDeviceUpdateSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return osUpdateOnDeviceRepository.getDefaultSortOfDevice();
        }
        String field = sortInput.getField().trim();
        if (!osUpdateOnDeviceRepository.isSortableFieldOfDevice(field)) {
            log.warn("Invalid sort field requested for the OS updates of a device: {}, using default", field);
            return osUpdateOnDeviceRepository.getDefaultSortOfDevice();
        }
        boolean ascending = sortInput.getDirection() == SortDirection.ASC;
        return new OsUpdateSort(field, ascending);
    }

    // WARNING: the report of a device saves its state before it replaces these rows, so the rows of a device
    // that became not manageable may still say "pending": only its installed ones are shown, as in every list
    // of pending updates.
    private List<OsUpdateOnDevice> findShownOsUpdateOnDevices(String machineId) {
        List<OsUpdateOnDevice> osUpdateOnDevices = osUpdateOnDeviceRepository
                .findByTenantIdAndMachineIdOrderByPendingSinceDescInstalledAtDescIdentifierAsc(
                        tenantIdProvider.getTenantId(), machineId);
        if (osUpdateOnDevices.isEmpty() || !deviceOsStateService.isNotManageable(machineId)) {
            return osUpdateOnDevices;
        }
        return osUpdateOnDevices.stream()
                .filter(osUpdateOnDevice -> osUpdateOnDevice.getStatus() == OsUpdateOnDeviceStatus.INSTALLED)
                .toList();
    }

    // The update is not one of the tenant's, or the tenant's one came without a name.
    private static boolean hasNoName(OsUpdateResponse osUpdateResponse) {
        return osUpdateResponse == null || isBlank(osUpdateResponse.getDisplayName());
    }

    private DeviceOsUpdateResponse toDeviceUpdateResponse(OsUpdateOnDevice osUpdateOnDevice,
                                                          Map<String, OsUpdateResponse> osUpdateResponseByIdentifier,
                                                          Map<String, String> historyTitleByIdentifier,
                                                          OsUpdateSort osUpdateSort) {
        String identifier = osUpdateOnDevice.getIdentifier();
        OsUpdateResponse osUpdateResponse = osUpdateResponseByIdentifier.get(identifier);
        String historyTitle = historyTitleByIdentifier.get(identifier);
        String cursor = osUpdateSort == null
                ? null
                : CursorCodec.encode(osUpdateOnDeviceRepository.encodeCursor(osUpdateOnDevice, osUpdateSort));
        return osUpdateResponseMapper.toDeviceUpdateResponse(osUpdateOnDevice, osUpdateResponse, historyTitle, cursor);
    }

    private OsUpdateSort toOsUpdateSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return osUpdateOnDeviceRepository.getDefaultSort();
        }
        String field = sortInput.getField().trim();
        if (!osUpdateOnDeviceRepository.isSortableField(field)) {
            log.warn("Invalid sort field requested for the devices of an OS update: {}, using default", field);
            return osUpdateOnDeviceRepository.getDefaultSort();
        }
        boolean ascending = sortInput.getDirection() == SortDirection.ASC;
        return new OsUpdateSort(field, ascending);
    }

    private Map<String, DeviceOsState> findDeviceOsStatesByMachineId(List<OsUpdateOnDevice> osUpdateOnDevices) {
        if (osUpdateOnDevices.isEmpty()) {
            return Map.of();
        }
        List<String> machineIds = osUpdateOnDevices.stream()
                .map(OsUpdateOnDevice::getMachineId)
                .toList();
        List<DeviceOsState> deviceOsStates = deviceOsStateService.listDeviceOsStates(machineIds);
        return deviceOsStates.stream()
                .collect(Collectors.toMap(DeviceOsState::getMachineId, Function.identity()));
    }

    private OsUpdateOnDeviceResponse toResponse(OsUpdateOnDevice osUpdateOnDevice,
                                              Map<String, DeviceOsState> deviceOsStateByMachineId,
                                              OsUpdateSort osUpdateSort) {
        DeviceOsState deviceOsState = deviceOsStateByMachineId.get(osUpdateOnDevice.getMachineId());
        String rawCursor = osUpdateOnDeviceRepository.encodeCursor(osUpdateOnDevice, deviceOsState, osUpdateSort);
        return osUpdateResponseMapper.toDeviceResponse(osUpdateOnDevice, deviceOsState, CursorCodec.encode(rawCursor));
    }

    private Map<String, String> findHostnamesByMachineId(List<OsUpdateOnDeviceResponse> osUpdateOnDeviceResponses) {
        if (osUpdateOnDeviceResponses.isEmpty()) {
            return Map.of();
        }
        List<String> machineIds = osUpdateOnDeviceResponses.stream()
                .map(OsUpdateOnDeviceResponse::getMachineId)
                .toList();
        List<Machine> machines = deviceService.findByMachineIds(machineIds);
        return machines.stream()
                .filter(machine -> machine.getHostname() != null)
                .collect(Collectors.toMap(Machine::getMachineId, Machine::getHostname, (first, second) -> first));
    }

    private static OsUpdateOnDeviceWithHostnameResponse toWithHostname(
            OsUpdateOnDeviceResponse osUpdateOnDeviceResponse, Map<String, String> hostnameByMachineId) {
        String hostname = hostnameByMachineId.get(osUpdateOnDeviceResponse.getMachineId());
        return OsUpdateOnDeviceWithHostnameResponse.builder()
                .osUpdateOnDevice(osUpdateOnDeviceResponse)
                .hostname(hostname)
                .build();
    }
}
