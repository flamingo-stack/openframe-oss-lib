package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceCounts;
import com.openframe.api.dto.rmm.osupdate.OsUpdateDeviceScope;
import com.openframe.api.dto.rmm.osupdate.OsUpdateFilters;
import com.openframe.api.dto.rmm.osupdate.OsUpdateResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.exception.OsUpdateNotFoundException;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsUpdate;
import com.openframe.data.repository.rmm.osupdate.FailedOsUpdateInstall;
import com.openframe.data.repository.rmm.osupdate.OsUpdateDeviceCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateFilter;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOptionCount;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSort;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.springframework.util.CollectionUtils.isEmpty;

// WARNING: client-core has an OsUpdateService bean too; the name keeps both in one context
@Service("apiOsUpdateService")
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class OsUpdateService {

    private final OsUpdateRepository osUpdateRepository;
    private final DeviceOsPendingUpdateService deviceOsPendingUpdateService;
    private final DeviceOsUpdateHistoryService deviceOsUpdateHistoryService;
    private final DeviceService deviceService;
    private final CursorPageAssembler cursorPageAssembler;
    private final OsUpdateResponseMapper osUpdateResponseMapper;
    private final TenantIdProvider tenantIdProvider;

    // Empty organizations = every device.
    public OsUpdateDeviceScope findDeviceScope(List<String> organizationIds) {
        return isEmpty(organizationIds)
                ? OsUpdateDeviceScope.EVERY_DEVICE
                : new OsUpdateDeviceScope(deviceService.findDeviceIdsOfOrganizations(organizationIds));
    }

    // A scope of some devices: only the updates pending on or installed by them. No sort or a field the list
    // cannot sort by = the latest first seen first.
    public GenericQueryResult<OsUpdateResponse> listOsUpdates(OsUpdateFilter osUpdateFilter,
                                                              OsUpdateDeviceScope osUpdateDeviceScope,
                                                              SortInput sortInput,
                                                              CursorPaginationCriteria pagination) {
        CursorPaginationCriteria normalizedPagination = pagination.normalize();
        OsUpdateFilter scopedOsUpdateFilter = toScopedFilter(osUpdateFilter, osUpdateDeviceScope);
        OsUpdateSort osUpdateSort = toOsUpdateSort(sortInput);
        List<OsUpdate> fetchedOsUpdates = osUpdateRepository.findPage(tenantIdProvider.getTenantId(),
                scopedOsUpdateFilter, osUpdateSort, normalizedPagination.getCursor(),
                normalizedPagination.getLimit() + 1);
        return cursorPageAssembler.toPage(fetchedOsUpdates, normalizedPagination,
                osUpdate -> toResponse(osUpdate, osUpdateSort), OsUpdateResponse::getCursor);
    }

    // The options of a field count the updates of the filter without that field, so the dropdown keeps every
    // value it can switch to. filteredCount = the updates of the whole filter.
    public OsUpdateFilters getOsUpdateFilters(OsUpdateFilter osUpdateFilter,
                                              OsUpdateDeviceScope osUpdateDeviceScope) {
        String tenantId = tenantIdProvider.getTenantId();
        OsUpdateFilter scopedOsUpdateFilter = toScopedFilter(osUpdateFilter, osUpdateDeviceScope);
        List<OsUpdateOptionCount> classificationCounts =
                osUpdateRepository.countByClassification(tenantId, scopedOsUpdateFilter);
        List<OsUpdateOptionCount> severityCounts = osUpdateRepository.countBySeverity(tenantId, scopedOsUpdateFilter);
        long filteredCount = osUpdateRepository.count(tenantId, scopedOsUpdateFilter);
        return osUpdateResponseMapper.toOsUpdateFilters(classificationCounts, severityCounts, filteredCount);
    }

    public Optional<OsUpdateResponse> findOsUpdate(String osUpdateId) {
        Optional<OsUpdate> osUpdate = osUpdateRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), osUpdateId);
        OsUpdateSort defaultOsUpdateSort = osUpdateRepository.getDefaultSort();
        return osUpdate.map(foundOsUpdate -> toResponse(foundOsUpdate, defaultOsUpdateSort));
    }

    public OsUpdate getOsUpdate(String osUpdateId) {
        Optional<OsUpdate> osUpdate = osUpdateRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), osUpdateId);
        return osUpdate.orElseThrow(() -> new OsUpdateNotFoundException("OS update not found: " + osUpdateId));
    }

    // Pending: devices that list the update now, without the devices we cannot manage. Installed: devices whose
    // stored history has a successful install of it. Failed: pending devices whose latest install of it failed or
    // was aborted. Only Windows reports a history. Only the devices of the scope are counted.
    public Map<String, OsUpdateDeviceCounts> countDevices(Collection<String> osUpdateIds,
                                                          OsUpdateDeviceScope osUpdateDeviceScope) {
        List<OsUpdate> osUpdates = osUpdateRepository.findByTenantIdAndIdIn(tenantIdProvider.getTenantId(), osUpdateIds);
        if (osUpdates.isEmpty()) {
            return Map.of();
        }
        List<String> scopeMachineIds = osUpdateDeviceScope.getMachineIds();
        Map<OsPlatform, List<OsUpdate>> osUpdatesByPlatform = osUpdates.stream()
                .collect(Collectors.groupingBy(OsUpdate::getPlatform));
        Map<String, OsUpdateDeviceCounts> deviceCountsByOsUpdateId = new HashMap<>();
        osUpdatesByPlatform.forEach((platform, platformOsUpdates) -> deviceCountsByOsUpdateId.putAll(
                countDevicesOfPlatform(platform, platformOsUpdates, scopeMachineIds)));
        return deviceCountsByOsUpdateId;
    }

    private OsUpdateFilter toScopedFilter(OsUpdateFilter osUpdateFilter, OsUpdateDeviceScope osUpdateDeviceScope) {
        List<String> scopeMachineIds = osUpdateDeviceScope.getMachineIds();
        Collection<String> osUpdateIdsOfScope = findOsUpdateIdsOfScope(osUpdateFilter, scopeMachineIds);
        return osUpdateFilter.toBuilder()
                .osUpdateIds(osUpdateIdsOfScope)
                .build();
    }

    private OsUpdateSort toOsUpdateSort(SortInput sortInput) {
        if (sortInput == null || isBlank(sortInput.getField())) {
            return osUpdateRepository.getDefaultSort();
        }
        String field = sortInput.getField().trim();
        if (!osUpdateRepository.isSortableField(field)) {
            log.warn("Invalid sort field requested for OS updates: {}, using default", field);
            return osUpdateRepository.getDefaultSort();
        }
        boolean ascending = sortInput.getDirection() == SortDirection.ASC;
        return new OsUpdateSort(field, ascending);
    }

    // Null = every update.
    private Collection<String> findOsUpdateIdsOfScope(OsUpdateFilter osUpdateFilter, List<String> scopeMachineIds) {
        return scopeMachineIds == null ? osUpdateFilter.getOsUpdateIds() : findOsUpdateIdsOfMachines(scopeMachineIds);
    }

    // An identifier names one update within one platform; only Windows reports a history.
    private List<String> findOsUpdateIdsOfMachines(List<String> machineIds) {
        String tenantId = tenantIdProvider.getTenantId();
        Map<OsPlatform, Set<String>> identifiersByPlatform = new EnumMap<>(OsPlatform.class);
        deviceOsPendingUpdateService.listIdentifiersByPlatform(machineIds)
                .forEach(identifiersOfPlatform -> identifiersByPlatform
                        .computeIfAbsent(identifiersOfPlatform.getPlatform(), platform -> new HashSet<>())
                        .addAll(identifiersOfPlatform.getIdentifiers()));
        List<String> installedIdentifiers = deviceOsUpdateHistoryService.listInstalledIdentifiers(machineIds);
        if (!installedIdentifiers.isEmpty()) {
            identifiersByPlatform.computeIfAbsent(OsPlatform.WINDOWS, platform -> new HashSet<>())
                    .addAll(installedIdentifiers);
        }
        return identifiersByPlatform.entrySet().stream()
                .flatMap(platformIdentifiers -> osUpdateRepository.findByTenantIdAndPlatformAndIdentifierIn(
                        tenantId, platformIdentifiers.getKey(), platformIdentifiers.getValue()).stream())
                .map(OsUpdate::getId)
                .toList();
    }

    // An identifier names one update within one platform.
    private Map<String, OsUpdateDeviceCounts> countDevicesOfPlatform(OsPlatform platform, List<OsUpdate> osUpdates,
                                                                     List<String> scopeMachineIds) {
        List<String> identifiers = osUpdates.stream()
                .map(OsUpdate::getIdentifier)
                .toList();
        List<OsUpdateDeviceCount> pendingDeviceCounts =
                deviceOsPendingUpdateService.countDevicesByIdentifier(platform, identifiers, scopeMachineIds);
        List<OsUpdateDeviceCount> installedDeviceCounts = platform == OsPlatform.WINDOWS
                ? deviceOsUpdateHistoryService.countInstalledDevicesByIdentifier(identifiers, scopeMachineIds)
                : List.of();
        List<OsUpdateDeviceCount> failedDeviceCounts = platform == OsPlatform.WINDOWS
                ? countFailedDevicesByIdentifier(platform, identifiers, scopeMachineIds)
                : List.of();
        Map<String, Integer> pendingByIdentifier = toCountByIdentifier(pendingDeviceCounts);
        Map<String, Integer> installedByIdentifier = toCountByIdentifier(installedDeviceCounts);
        Map<String, Integer> failedByIdentifier = toCountByIdentifier(failedDeviceCounts);
        return osUpdates.stream()
                .collect(Collectors.toMap(OsUpdate::getId, osUpdate -> OsUpdateDeviceCounts.builder()
                        .pendingDeviceCount(pendingByIdentifier.getOrDefault(osUpdate.getIdentifier(), 0))
                        .installedDeviceCount(installedByIdentifier.getOrDefault(osUpdate.getIdentifier(), 0))
                        .failedDeviceCount(failedByIdentifier.getOrDefault(osUpdate.getIdentifier(), 0))
                        .build()));
    }

    private List<OsUpdateDeviceCount> countFailedDevicesByIdentifier(OsPlatform platform, List<String> identifiers,
                                                                    List<String> scopeMachineIds) {
        List<FailedOsUpdateInstall> failedOsUpdateInstalls =
                deviceOsUpdateHistoryService.listFailedInstalls(identifiers, scopeMachineIds);
        return deviceOsPendingUpdateService.countStillPendingDevicesByIdentifier(platform, failedOsUpdateInstalls);
    }

    private static Map<String, Integer> toCountByIdentifier(List<OsUpdateDeviceCount> deviceCounts) {
        return deviceCounts.stream()
                .collect(Collectors.toMap(
                        OsUpdateDeviceCount::getIdentifier,
                        deviceCount -> Math.toIntExact(deviceCount.getDeviceCount())));
    }

    private OsUpdateResponse toResponse(OsUpdate osUpdate, OsUpdateSort osUpdateSort) {
        String rawCursor = osUpdateRepository.encodeCursor(osUpdate, osUpdateSort);
        return osUpdateResponseMapper.toResponse(osUpdate, CursorCodec.encode(rawCursor));
    }
}
