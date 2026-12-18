package com.openframe.api.service.device;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.event.DeviceNicknameUpdatedEvent;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.mapper.DeviceFilterOptionMapper;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.processor.DeviceStatusProcessor;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.audit.AuditDetailKey;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.filter.DeviceFacetDimension;
import com.openframe.data.document.device.filter.MachineQueryFilter;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagAssignment;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.repository.cursor.CursorPosition;
import com.openframe.data.repository.cursor.KeysetCursor;
import com.openframe.data.repository.device.MachineNameMatches;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.model.MachineIdView;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import com.openframe.data.service.rmm.software.DeviceSoftwareConnectivitySync;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import com.openframe.delivery.track.DeliveryTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.DEVICE_RENAME;
import static com.openframe.data.document.audit.AuditAction.DEVICE_STATUS_CHANGE;
import static com.openframe.data.service.machine.MachineFields.NICKNAME;
import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

/** Resolves and manages devices for dashboard and API operations. */
@Service
@Slf4j
@Validated
@RequiredArgsConstructor
public class DeviceService {

    // the API only ends a device's life; registration, promotion and the archive job own every other transition
    // WARNING: a command held for the device (a restart at the policy deadline) would reach it if the agent registers
    // again under the same machine id.
    private static final String DEVICE_GONE = "the device is gone";
    private static final Set<DeviceStatus> API_SETTABLE_STATUSES = EnumSet.of(DeviceStatus.DELETED, DeviceStatus.ARCHIVED);
    private static final List<String> SCHEDULE_EXCLUDED_STATUSES = Arrays.stream(DeviceStatus.values())
            .filter(status -> !DeviceStatus.CONNECTED.contains(status))
            .map(Enum::name)
            .toList();

    private final MachineRepository machineRepository;
    private final DeletedMachineCleanup deletedMachineCleanup;
    private final ApiAudit apiAudit;
    private final DeviceSoftwareConnectivitySync deviceSoftwareConnectivitySync;
    private final MachineWriter machineWriter;
    private final TagRepository tagRepository;
    private final TagAssignmentRepository tagAssignmentRepository;
    private final DeviceStatusProcessor deviceStatusProcessor;
    private final DeviceFilterOptionMapper deviceFilterOptionMapper;
    private final TenantIdProvider tenantIdProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final DeliveryTracker deliveryTracker;

    public Optional<Machine> findByMachineId(@NotBlank String machineId) {
        log.debug("Finding machine by ID: {}", machineId);
        Optional<Machine> result = machineRepository.findByMachineId(machineId);
        log.debug("Found machine: {}", result.isPresent());
        return result;
    }

    /**
     * One query for the whole set; machines that do not exist are simply absent from the result.
     */
    public List<Machine> findByMachineIds(Collection<String> machineIds) {
        log.debug("Finding machines by IDs: {}", machineIds);
        List<Machine> result = machineRepository.findByMachineIdIn(machineIds);
        log.debug("Found {} of {} machines", result.size(), machineIds.size());
        return result;
    }

    public Set<String> findMachineIdsWithStatusIn(Collection<String> machineIds, Collection<DeviceStatus> statuses) {
        return machineRepository.findMachineIdsByMachineIdInAndStatusIn(machineIds, statuses).stream()
                .map(MachineIdView::getMachineId)
                .collect(Collectors.toSet());
    }

    // Empty machineIds = 0. A device that never sent a heartbeat is not online.
    public int countOnlineDevices(Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return 0;
        }
        long onlineDeviceCount = machineRepository
                .countByMachineIdInAndTelemetryStatus(machineIds, TelemetryStatus.ONLINE);
        return Math.toIntExact(onlineDeviceCount);
    }

    public Machine getByMachineId(@NotBlank String machineId) {
        return findByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
    }

    public void verifyExists(String machineId) {
        getByMachineId(machineId);
    }

    // The devices of these organizations in the tenant, whatever their status but DELETED.
    public List<String> findDeviceIdsOfOrganizations(Collection<String> organizationIds) {
        MachineQueryFilter machineQueryFilter = MachineQueryFilter.builder()
                .organizationIds(List.copyOf(organizationIds))
                .build();
        return machineRepository.findMachineIdsByCriteria(tenantIdProvider.getTenantId(), machineQueryFilter, null);
    }

    public void verifyDispatchable(List<String> machineIds) {
        machineIds.forEach(this::verifyDispatchable);
    }

    public void verifyDispatchable(String machineId) {
        Machine machine = getByMachineId(machineId);
        if (!DeviceStatus.CONNECTED.contains(machine.getStatus())) {
            throw new BadRequestException(
                    "Machine is not in a dispatchable state (must be a managed device): " + machineId);
        }
    }

    public CountedGenericQueryResult<Machine> queryDevices(DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search,
                                                  SortInput sort) {
        log.debug("Querying devices with filter: {}, pagination: {}, search: {}, sort: {}",
                filterOptions, paginationCriteria, search, sort);
        return paginate(machineFilter(filterOptions, null, null), search, paginationCriteria, sort);
    }

    public List<Machine> findDevicesAfter(DeviceFilterCriteria filterOptions, String afterMachineId, int limit) {
        String tenantId = tenantIdProvider.getTenantId();
        MachineQueryFilter filter = machineFilter(filterOptions, null, null);
        return machineRepository.findMachinesAfter(tenantId, filter, afterMachineId, limit);
    }

    public MachineNameMatches findMatchingNames(DeviceFilterCriteria filterOptions) {
        String tenantId = tenantIdProvider.getTenantId();
        MachineQueryFilter filter = machineFilter(filterOptions, null, null);
        return machineRepository.findMatchingNames(tenantId, filter);
    }

    public CountedGenericQueryResult<Machine> queryAssignedDevices(Collection<String> machineIds,
                                                  DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search,
                                                  SortInput sort) {
        Collection<String> scope = machineIds == null ? List.of() : machineIds;
        return paginate(scheduleDeviceFilter(filterOptions, null, scope), search, paginationCriteria, sort);
    }

    public CountedGenericQueryResult<Machine> queryDevicesAmong(Collection<String> machineIds,
                                                  DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search,
                                                  SortInput sort) {
        Collection<String> scope = machineIds == null ? List.of() : machineIds;
        MachineQueryFilter filter = machineFilter(filterOptions, null, scope);
        return paginate(filter, search, paginationCriteria, sort);
    }

    public DeviceFilters getDeviceFiltersAmong(Collection<String> machineIds,
                                               DeviceFilterCriteria filterOptions, String search) {
        Collection<String> scope = machineIds == null ? List.of() : machineIds;
        MachineQueryFilter filter = machineFilter(filterOptions, null, scope);
        return deviceFilters(filter, search);
    }

    public List<String> findDeviceIdsAmong(Collection<String> machineIds,
                                           DeviceFilterCriteria filterOptions, String search) {
        Collection<String> scope = machineIds == null ? List.of() : machineIds;
        MachineQueryFilter filter = machineFilter(filterOptions, null, scope);
        String tenantId = tenantIdProvider.getTenantId();
        return machineRepository.findMachineIds(tenantId, filter, search);
    }

    public CountedGenericQueryResult<Machine> queryDevicesForPlatforms(Collection<OsType> osTypes,
                                                  DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search,
                                                  SortInput sort) {
        return paginate(machineFilter(filterOptions, osTypes, null), search, paginationCriteria, sort);
    }

    public CountedGenericQueryResult<Machine> queryAvailableDevicesForSchedule(Collection<OsType> platformNames,
                                                  Collection<String> assignedMachineIds,
                                                  DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search) {
        return queryAvailableDevicesForSchedule(platformNames, assignedMachineIds, filterOptions, paginationCriteria,
                search, null);
    }

    // restrictToMachineIds: null = every device, an empty collection = no device
    public CountedGenericQueryResult<Machine> queryAvailableDevicesForSchedule(Collection<OsType> platformNames,
                                                  Collection<String> assignedMachineIds,
                                                  DeviceFilterCriteria filterOptions,
                                                  CursorPaginationCriteria paginationCriteria,
                                                  String search,
                                                  Collection<String> restrictToMachineIds) {
        String tenantId = tenantIdProvider.getTenantId();
        MachineQueryFilter filter = scheduleDeviceFilter(filterOptions, platformNames, restrictToMachineIds);
        CursorPaginationCriteria normalized = paginationCriteria.normalize();
        CursorPosition position = KeysetCursor.parseDecoded(normalized.getCursor());

        long totalFilteredCount = machineRepository.countMachines(tenantId, filter, search);
        List<Machine> fetched = machineRepository.findAvailableForScheduleWithCursor(tenantId, filter, search,
                assignedMachineIds, position, normalized.isBackward(), normalized.getLimit() + 1);
        CursorPage<Machine> page = CursorPage.assemble(fetched, normalized);

        PageInfo pageInfo = buildPageInfo(page,
                machine -> machineRepository.availableForScheduleKeysetCursor(machine, assignedMachineIds));
        return CountedGenericQueryResult.<Machine>builder()
                .items(page.items())
                .pageInfo(pageInfo)
                .filteredCount((int) totalFilteredCount)
                .build();
    }

    public DeviceFilters getAssignedDeviceFilters(Collection<String> machineIds,
                                                  DeviceFilterCriteria filterOptions, String search) {
        Collection<String> scope = machineIds == null ? List.of() : machineIds;
        return deviceFilters(scheduleDeviceFilter(filterOptions, null, scope), search);
    }

    public DeviceFilters getAvailableDeviceFilters(Collection<OsType> platformNames,
                                                   DeviceFilterCriteria filterOptions, String search) {
        return getAvailableDeviceFilters(platformNames, filterOptions, search, null);
    }

    public DeviceFilters getAvailableDeviceFilters(Collection<OsType> platformNames,
                                                   DeviceFilterCriteria filterOptions, String search,
                                                   Collection<String> restrictToMachineIds) {
        return deviceFilters(scheduleDeviceFilter(filterOptions, platformNames, restrictToMachineIds), search);
    }

    private DeviceFilters deviceFilters(MachineQueryFilter filter, String search) {
        String tenantId = tenantIdProvider.getTenantId();
        return DeviceFilters.builder()
                .statuses(deviceFilterOptionMapper.selfLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.STATUS)))
                .connectivity(deviceFilterOptionMapper.selfLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.CONNECTIVITY)))
                .clientOutdated(deviceFilterOptionMapper.selfLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.CLIENT_OUTDATED)))
                .deviceTypes(deviceFilterOptionMapper.selfLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.DEVICE_TYPE)))
                .osTypes(deviceFilterOptionMapper.selfLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.OS_TYPE)))
                .organizationIds(deviceFilterOptionMapper.organizationLabeled(machineRepository.facet(tenantId, filter, search, DeviceFacetDimension.ORGANIZATION_ID)))
                .tagKeys(List.of())
                // The pickers' Mongo facets have no directory dimension: the two filters apply, their counts are []
                .directorySources(List.of())
                .userLinks(List.of())
                .filteredCount((int) machineRepository.countMachines(tenantId, filter, search))
                .build();
    }

    public List<String> findDeviceIdsForPlatforms(Collection<OsType> platformNames,
                                                  DeviceFilterCriteria filterOptions, String search) {
        return machineRepository.findMachineIds(tenantIdProvider.getTenantId(),
                scheduleDeviceFilter(filterOptions, platformNames, null), search);
    }

    public List<String> findAssignedDeviceIds(Collection<String> machineIds,
                                              DeviceFilterCriteria filterOptions, String search) {
        if (machineIds == null || machineIds.isEmpty()) {
            return List.of();
        }
        if (filterOptions == null && (search == null || search.isBlank())) {
            return List.copyOf(machineIds);
        }
        return machineRepository.findMachineIds(tenantIdProvider.getTenantId(),
                scheduleDeviceFilter(filterOptions, null, machineIds), search);
    }

    public List<String> findAllDeviceIds(DeviceFilterCriteria filterOptions, String search) {
        return findAllDeviceIds(filterOptions, search, null);
    }

    public List<String> findAllDeviceIds(DeviceFilterCriteria filterOptions, String search,
                                         Collection<String> restrictToMachineIds) {
        return machineRepository.findMachineIds(tenantIdProvider.getTenantId(),
                scheduleDeviceFilter(filterOptions, null, restrictToMachineIds), search);
    }

    private CountedGenericQueryResult<Machine> paginate(MachineQueryFilter filter, String search,
                                                        CursorPaginationCriteria paginationCriteria,
                                                        SortInput sort) {
        String tenantId = tenantIdProvider.getTenantId();
        CursorPaginationCriteria normalizedPagination = paginationCriteria.normalize();
        String sortField = validateSortField(sort != null ? sort.getField() : null);
        SortDirection sortDirection = (sort != null && sort.getDirection() != null) ?
                sort.getDirection() : SortDirection.DESC;
        String direction = sortDirection.name();
        CursorPosition position = KeysetCursor.parseDecoded(normalizedPagination.getCursor());

        long totalFilteredCount = machineRepository.countMachines(tenantId, filter, search);

        int limit = normalizedPagination.getLimit();
        List<Machine> fetched = machineRepository.findMachinesWithCursor(tenantId, filter, search,
                position, normalizedPagination.isBackward(), limit + 1, sortField, direction);
        CursorPage<Machine> page = CursorPage.assemble(fetched, normalizedPagination);

        PageInfo pageInfo = buildPageInfo(page,
                machine -> machineRepository.keysetCursor(machine, sortField, direction));

        return CountedGenericQueryResult.<Machine>builder()
                .items(page.items())
                .pageInfo(pageInfo)
                .filteredCount((int) totalFilteredCount)
                .build();
    }

    private PageInfo buildPageInfo(CursorPage<Machine> page, Function<Machine, KeysetCursor> keysetCursor) {
        List<Machine> items = page.items();
        String startCursor = items.isEmpty() ? null : keysetCursor.apply(items.getFirst()).encode();
        String endCursor = items.isEmpty() ? null : keysetCursor.apply(items.getLast()).encode();
        return PageInfo.builder()
                .hasNextPage(page.hasNextPage())
                .hasPreviousPage(page.hasPreviousPage())
                .startCursor(startCursor)
                .endCursor(endCursor)
                .build();
    }

    private MachineQueryFilter scheduleDeviceFilter(DeviceFilterCriteria filter,
                                                    Collection<OsType> osTypeScope,
                                                    Collection<String> restrictToMachineIds) {
        MachineQueryFilter out = machineFilter(filter, osTypeScope, restrictToMachineIds);
        out.setExcludeStatuses(SCHEDULE_EXCLUDED_STATUSES);
        return out;
    }

    private MachineQueryFilter machineFilter(DeviceFilterCriteria filter,
                                             Collection<OsType> osTypeScope,
                                             Collection<String> restrictToMachineIds) {
        MachineQueryFilter.MachineQueryFilterBuilder builder = MachineQueryFilter.builder();
        List<OsType> filterOsTypes = null;
        if (filter != null) {
            builder.statuses(filter.getStatuses() != null ? filter.getStatuses().stream().map(Enum::name).collect(Collectors.toList()) : null)
                    .connectivity(filter.getConnectivity() != null ? filter.getConnectivity().stream().map(Enum::name).collect(Collectors.toList()) : null)
                    .clientOutdated(filter.getClientOutdated())
                    .deviceTypes(filter.getDeviceTypes() != null ? filter.getDeviceTypes().stream().map(Enum::name).collect(Collectors.toList()) : null)
                    .organizationIds(filter.getOrganizationIds())
                    .manageableByPackageManagers(filter.getManageableByPackageManagers())
                    .pattern(filter.getPattern())
                    .hostnames(filter.getHostnames())
                    .nicknames(filter.getNicknames())
                    .tagKeys(filter.getTagKeys())
                    .tagValues(filter.getTagValues())
                    .directorySources(filter.getDirectorySources())
                    .directoryUserLinks(filter.getUserLinks())
                    .mdmStatuses(filter.getMdmStatuses())
                    .diskEncryptionStates(filter.getDiskEncryptionStates());
            filterOsTypes = filter.getOsTypes();
        }
        return builder.osTypes(resolveOsTypes(filterOsTypes, osTypeScope))
                .restrictToMachineIds(restrictToMachineIds)
                .build();
    }

    private static List<OsType> resolveOsTypes(Collection<OsType> filterOsTypes, Collection<OsType> osTypeScope) {
        if (filterOsTypes != null && !filterOsTypes.isEmpty()) {
            return new ArrayList<>(filterOsTypes);
        }
        return osTypeScope != null && !osTypeScope.isEmpty() ? new ArrayList<>(osTypeScope) : null;
    }

    // null on a side = no restriction from that side; both present = intersection (possibly empty).
    private static Collection<String> intersectMachineIds(List<String> tagMachineIds, Collection<String> restrict) {
        if (tagMachineIds == null && restrict == null) {
            return null;
        }
        if (tagMachineIds == null) {
            return restrict;
        }
        if (restrict == null) {
            return tagMachineIds;
        }
        Set<String> restrictSet = new HashSet<>(restrict);
        return tagMachineIds.stream().filter(restrictSet::contains).collect(Collectors.toList());
    }

    // null = no tag filter applied (no restriction); empty list = filter applied but nothing matched.
    private List<String> resolveTagFilterToMachineIds(DeviceFilterCriteria filter) {
        boolean hasTagKeys = filter.getTagKeys() != null && !filter.getTagKeys().isEmpty();
        boolean hasTagValues = filter.getTagValues() != null && !filter.getTagValues().isEmpty();

        if (!hasTagKeys && !hasTagValues) {
            return null;
        }

        Set<String> resolvedTagIds = new HashSet<>();
        if (hasTagKeys) {
            List<Tag> tagsByKey = tagRepository.findByKeyInAndEntityType(filter.getTagKeys(), TagEntityType.DEVICE);
            tagsByKey.forEach(tag -> resolvedTagIds.add(tag.getId()));
        }
        if (resolvedTagIds.isEmpty() && hasTagKeys) {
            return new ArrayList<>();
        }

        List<TagAssignment> assignments;
        if (!resolvedTagIds.isEmpty() && hasTagValues) {
            assignments = tagAssignmentRepository.findByTagIdInAndValuesContainingAnyAndEntityType(
                    new ArrayList<>(resolvedTagIds), filter.getTagValues(), TagEntityType.DEVICE);
        } else if (!resolvedTagIds.isEmpty()) {
            assignments = tagAssignmentRepository.findByTagIdInAndEntityType(
                    new ArrayList<>(resolvedTagIds), TagEntityType.DEVICE);
        } else if (hasTagValues) {
            assignments = tagAssignmentRepository.findByValuesContainingAnyAndEntityType(
                    filter.getTagValues(), TagEntityType.DEVICE);
        } else {
            return new ArrayList<>();
        }

        return assignments.stream()
                .map(TagAssignment::getEntityId)
                .distinct()
                .collect(Collectors.toList());
    }

    @Audited(action = DEVICE_STATUS_CHANGE, targetId = "#machineId",
            details = @AuditDetail(key = AuditDetailKey.STATUS, value = "#status"))
    public void updateStatusByMachineId(@NotBlank String machineId, @NotNull DeviceStatus status) {
        log.info("Updating device status. machineId={}, newStatus={}", machineId, status);
        if (!API_SETTABLE_STATUSES.contains(status)) {
            throw new BadRequestException("Device status can only be set to DELETED or ARCHIVED, got " + status);
        }
        Machine machine = machineRepository.findOnPrimaryByMachineId(machineId)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        if (machine.getStatus() == status) {
            if (status == DeviceStatus.DELETED) {
                apiAudit.recordScheduleRemovals(deletedMachineCleanup.markDeleted(machine));
            }
            log.info("Device {} already has status {}", machineId, status);
            return;
        }
        Machine updated = writeDeviceStatus(machine, status);
        log.info("Device {} status updated to {}", machineId, status);

        try {
            deviceStatusProcessor.postProcessStatusUpdated(updated);
        } catch (Exception e) {
            log.error("Post-processor failed for machineId={}: {}", machineId, e.getMessage(), e);
        }
    }

    private Machine writeDeviceStatus(Machine machine, DeviceStatus status) {
        String machineId = machine.getMachineId();
        if (status == DeviceStatus.DELETED) {
            LifecycleChange deleted = deletedMachineCleanup.markDeleted(machine);
            apiAudit.recordScheduleRemovals(deleted);
            deliveryTracker.cancelAllOf(machineId, DEVICE_GONE);
            return deleted.machine();
        }

        boolean inFleet = !DeviceStatus.FROZEN.contains(status);
        boolean wasInFleet = !DeviceStatus.FROZEN.contains(machine.getStatus());
        if (wasInFleet != inFleet) {
            deviceSoftwareConnectivitySync.onConnectivityChanged(machine.getTenantId(), machineId, inFleet);
        }
        return machineWriter.update(machineId, machineUpdate().set(STATUS, status))
                .map(MachineWriteResult::after)
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
    }

    @Audited(action = DEVICE_RENAME, targetId = "#machineId")
    public Machine updateNickname(@NotBlank String machineId, String nickname) {
        log.info("Updating device nickname. machineId={}", machineId);
        MachineWriteResult result = machineWriter
                .update(machineId, machineUpdate().set(NICKNAME, normalizeNickname(nickname)))
                .orElseThrow(() -> new DeviceNotFoundException("Device not found: " + machineId));
        eventPublisher.publishEvent(new DeviceNicknameUpdatedEvent(this, machineId));
        log.info("Device {} nickname updated", machineId);
        return result.after();
    }

    private String normalizeNickname(String nickname) {
        if (nickname == null) {
            return null;
        }
        String trimmed = nickname.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String validateSortField(String field) {
        if (field == null || field.trim().isEmpty()) {
            return machineRepository.getDefaultSortField();
        }
        String trimmedField = field.trim();
        if (!machineRepository.isSortableField(trimmedField)) {
            log.warn("Invalid sort field requested for devices: {}, using default", field);
            return machineRepository.getDefaultSortField();
        }
        return trimmedField;
    }
}
