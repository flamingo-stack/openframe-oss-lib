package com.openframe.api.service.rmm.schedule;

import com.openframe.api.dto.CountedGenericQueryResult;
import com.openframe.api.dto.rmm.schedule.CreateScriptScheduleInput;
import com.openframe.api.dto.rmm.schedule.ScheduledScriptCustomParamsInput;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleFilterInput;
import com.openframe.api.dto.rmm.schedule.ScriptScheduleResponse;
import com.openframe.api.dto.rmm.schedule.UpdateScriptScheduleInput;
import com.openframe.api.dto.rmm.script.ScriptEnvVarInput;
import com.openframe.api.dto.rmm.script.ScriptResponse;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.shared.SortDirection;
import com.openframe.api.dto.shared.SortInput;
import com.openframe.api.mapper.ScriptScheduleMapper;
import com.openframe.api.service.rmm.script.ScriptService;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.script.ScriptEnvVar;
import com.openframe.data.document.rmm.schedule.ScheduleOfflineBehavior;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.schedule.ScheduleTimeReference;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.filter.ScriptScheduleQueryFilter;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScheduleDeviceLocalDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_CREATE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DELETE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.NAME;
import static com.openframe.data.document.audit.AuditDetailKey.OFFLINE_BEHAVIOR;
import static com.openframe.data.document.audit.AuditDetailKey.RECONNECT_WINDOW_SECONDS;
import static com.openframe.data.document.audit.AuditDetailKey.REPEAT;
import static com.openframe.data.document.audit.AuditDetailKey.SCRIPT_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.SELECTION_MODE;
import static com.openframe.data.document.audit.AuditDetailKey.START_AT;
import static com.openframe.data.document.audit.AuditDetailKey.SUPPORTED_PLATFORMS;
import static com.openframe.data.document.audit.AuditDetailKey.TIME_REFERENCE;
import static com.openframe.data.document.audit.AuditDetailKey.TRIGGER;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleScriptService {

    private static final String SCHEDULE_DELETED = "schedule deleted";
    private static final String SCHEDULE_ARCHIVED = "schedule archived";
    private static final List<ScriptStatus> NAME_UNIQUE_STATUSES =
            List.of(ScriptStatus.ACTIVE, ScriptStatus.ARCHIVED);

    private final ScriptScheduleRepository scheduleRepository;
    private final ScriptScheduleMapper scheduleMapper;
    private final ScriptService scriptService;
    private final TenantIdProvider tenantIdProvider;
    private final ScheduleDeviceLocalDispatchRepository deviceLocalDispatchRepository;
    private final DeviceOnlineDispatchRepository onlineDeviceDispatchRepository;
    private final ScheduleDeliveryRefresher deliveryRefresher;

    /**
     * Create a new schedule in the current tenant.
     *
     * @throws ConflictException if a schedule with the same name already exists.
     */
    @Audited(action = SCRIPT_SCHEDULE_CREATE, targetId = "#result.id", targetName = "#input.name",
            details = {
                    @AuditDetail(key = START_AT, value = "#input.startAt", onlyWhenNoResult = true),
                    @AuditDetail(key = REPEAT, value = "#input.repeat", onlyWhenNoResult = true),
                    @AuditDetail(key = TRIGGER, value = "#input.trigger", onlyWhenNoResult = true),
                    @AuditDetail(key = SCRIPT_IDS, value = "#input.scriptIds", onlyWhenNoResult = true),
                    @AuditDetail(key = SUPPORTED_PLATFORMS,
                            value = "#input.supportedPlatforms", onlyWhenNoResult = true),
                    @AuditDetail(key = OFFLINE_BEHAVIOR, value = "#input.offlineBehavior", onlyWhenNoResult = true),
                    @AuditDetail(key = RECONNECT_WINDOW_SECONDS,
                            value = "#input.reconnectWindowSeconds", onlyWhenNoResult = true),
                    @AuditDetail(key = TIME_REFERENCE, value = "#input.timeReference", onlyWhenNoResult = true)})
    public ScriptScheduleResponse create(CreateScriptScheduleInput input, String createdBy) {
        String tenantId = tenantIdProvider.getTenantId();

        requireNameAvailable(input.getName());

        ScheduleScriptTrigger trigger = defaultTrigger(input.getTrigger());
        ScheduleTimeReference timeReference = defaultTimeReference(input.getTimeReference());
        validateTiming(trigger, input.getStartAt(), input.getRepeat());
        validateOfflineBehavior(trigger, input.getOfflineBehavior(),
                input.getReconnectWindowSeconds(), input.getRepeat());
        validateOsTypes(input.getSupportedPlatforms(), input.getScriptIds());
        validateCustomParams(input.getScriptIds(), input.getScriptCustomParams());

        Map<String, List<ScriptEnvVar>> scriptDefaults = scriptDefaultsByScriptId(input.getScriptIds());
        ScheduleScript entity = scheduleMapper.toEntity(tenantId, input, scriptDefaults);
        entity.setCreatedBy(createdBy);
        entity.setNextRunAt(seedNextRunAt(trigger, timeReference, entity.getStartAt()));
        ScheduleScript saved = scheduleRepository.save(entity);
        log.info("Created script schedule id={} name='{}' tenantId={}", saved.getId(), saved.getName(), tenantId);
        return scheduleMapper.toResponse(saved);
    }

    public void requireNameAvailable(String name) {
        if (scheduleRepository.existsByTenantIdAndNameAndStatusIn(
                tenantIdProvider.getTenantId(), name, NAME_UNIQUE_STATUSES)) {
            throw new ConflictException("Script schedule with name '" + name + "' already exists");
        }
    }

    public ScheduleScript requireExisting(String id) {
        return loadOrThrow(tenantIdProvider.getTenantId(), id);
    }

    /**
     * Get a single schedule by id within the current tenant.
     *
     * @throws NotFoundException if it does not exist, belongs to a different tenant, or is soft-deleted.
     */
    public ScriptScheduleResponse get(String id) {
        return scheduleMapper.toResponse(loadVisibleOrThrow(tenantIdProvider.getTenantId(), id));
    }

    /** Optional, non-throwing lookup — empty for a missing, soft-deleted, or other-tenant schedule. */
    public Optional<ScriptScheduleResponse> findById(String id) {
        return scheduleRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), id)
                .filter(schedule -> schedule.getStatus() != ScriptStatus.DELETED)
                .map(scheduleMapper::toResponse);
    }

    /** Batch lookup of schedules by id in the current tenant. Unknown ids are simply absent. */
    public List<ScriptScheduleResponse> getSchedulesByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return scheduleRepository.findByTenantIdAndIdIn(tenantIdProvider.getTenantId(), ids).stream()
                .map(scheduleMapper::toResponse)
                .toList();
    }

    /**
     * Cursor-paginated list of schedules in the current tenant, with
     * optional filter / search / sort. Default order is newest-first (by
     * {@code _id} desc). Uses the "fetch limit + 1" trick to detect further pages.
     */
    public CountedGenericQueryResult<ScriptScheduleResponse> list(ScriptScheduleFilterInput filter,
                                                                  String search,
                                                                  SortInput sort,
                                                                  CursorPaginationCriteria pagination) {
        String tenantId = tenantIdProvider.getTenantId();
        CursorPaginationCriteria normalized = pagination.normalize();
        int limit = normalized.getLimit();

        String sortField = resolveSortField(sort);
        Sort.Direction sortDirection = resolveSortDirection(sort);
        ScriptScheduleQueryFilter queryFilter = toQueryFilter(filter);

        long filteredCount = scheduleRepository.countForTenant(tenantId, queryFilter, search);

        List<ScheduleScript> page = scheduleRepository.findPageForTenant(
                tenantId, queryFilter, search, sortField, sortDirection,
                normalized.getCursor(), normalized.isBackward(), limit + 1);

        boolean hasMore = page.size() > limit;
        List<ScheduleScript> items = hasMore ? page.subList(0, limit) : page;

        if (normalized.isBackward()) {
            items = items.reversed();
        }

        List<ScriptScheduleResponse> views = items.stream().map(scheduleMapper::toResponse).toList();

        return CountedGenericQueryResult.<ScriptScheduleResponse>builder()
                .items(views)
                .pageInfo(buildPageInfo(items, hasMore, normalized, sortField))
                .filteredCount((int) filteredCount)
                .build();
    }

    private String resolveSortField(SortInput sort) {
        if (sort == null || sort.getField() == null || sort.getField().isBlank()) {
            return scheduleRepository.getDefaultSortField();
        }
        String requested = sort.getField().trim();
        if (!scheduleRepository.isSortableField(requested)) {
            log.warn("Invalid sort field requested for script schedules: '{}' — falling back to default", requested);
            return scheduleRepository.getDefaultSortField();
        }
        return requested;
    }

    private static Sort.Direction resolveSortDirection(SortInput sort) {
        if (sort != null && sort.getDirection() == SortDirection.ASC) {
            return Sort.Direction.ASC;
        }
        return Sort.Direction.DESC;
    }

    private static ScriptScheduleQueryFilter toQueryFilter(ScriptScheduleFilterInput input) {
        if (input == null) {
            return null;
        }
        return ScriptScheduleQueryFilter.builder()
                .statuses(input.getStatuses())
                .supportedPlatforms(input.getSupportedPlatforms())
                .createdByIds(input.getAuthorIds())
                .startAtFrom(input.getStartAtFrom())
                .startAtTo(input.getStartAtTo())
                .build();
    }

    @Audited(action = SCRIPT_SCHEDULE_UPDATE, targetId = "#input.id",
            details = {
                    @AuditDetail(key = NAME, value = "#input.name", onlyWhenNoResult = true),
                    @AuditDetail(key = START_AT, value = "#input.startAt", onlyWhenNoResult = true),
                    @AuditDetail(key = REPEAT, value = "#input.repeat", onlyWhenNoResult = true),
                    @AuditDetail(key = TRIGGER, value = "#input.trigger", onlyWhenNoResult = true),
                    @AuditDetail(key = SCRIPT_IDS, value = "#input.scriptIds", onlyWhenNoResult = true),
                    @AuditDetail(key = SUPPORTED_PLATFORMS,
                            value = "#input.supportedPlatforms", onlyWhenNoResult = true),
                    @AuditDetail(key = OFFLINE_BEHAVIOR, value = "#input.offlineBehavior", onlyWhenNoResult = true),
                    @AuditDetail(key = RECONNECT_WINDOW_SECONDS,
                            value = "#input.reconnectWindowSeconds", onlyWhenNoResult = true),
                    @AuditDetail(key = TIME_REFERENCE, value = "#input.timeReference", onlyWhenNoResult = true),
                    @AuditDetail(key = SELECTION_MODE, value = "#input.selectionMode", onlyWhenNoResult = true)})
    public ScriptScheduleResponse update(UpdateScriptScheduleInput input) {
        String id = input.getId();
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript existing = loadVisibleOrThrow(tenantId, id);

        if (!input.getName().equals(existing.getName())
                && scheduleRepository.existsByTenantIdAndNameAndIdNotAndStatusIn(
                        tenantId, input.getName(), id, NAME_UNIQUE_STATUSES)) {
            throw new ConflictException("Script schedule with name '" + input.getName() + "' already exists");
        }

        ScheduleScriptTrigger trigger = defaultTrigger(input.getTrigger());
        ScheduleTimeReference timeReference = defaultTimeReference(input.getTimeReference());
        validateTiming(trigger, input.getStartAt(), input.getRepeat());
        validateOfflineBehavior(trigger, input.getOfflineBehavior(),
                input.getReconnectWindowSeconds(), input.getRepeat());
        validateOsTypes(input.getSupportedPlatforms(), input.getScriptIds());
        validateCustomParams(input.getScriptIds(), input.getScriptCustomParams());

        Instant priorStartAt = existing.getStartAt();
        Long priorRepeat = existing.getRepeat();
        Map<String, List<ScriptEnvVar>> scriptDefaults = scriptDefaultsByScriptId(input.getScriptIds());
        scheduleMapper.updateEntity(existing, input, scriptDefaults);
        rescheduleAfterUpdate(existing, trigger, timeReference, priorStartAt, priorRepeat, tenantId);

        ScheduleScript saved = scheduleRepository.save(existing);
        deliveryRefresher.refreshForSchedule(saved.getId());
        log.info("Updated script schedule id={} tenantId={}", saved.getId(), tenantId);
        return scheduleMapper.toResponse(saved);
    }

    private void rescheduleAfterUpdate(ScheduleScript schedule, ScheduleScriptTrigger trigger,
                                       ScheduleTimeReference timeReference, Instant priorStartAt, Long priorRepeat,
                                       String tenantId) {
        boolean startAtChanged = !Objects.equals(priorStartAt, schedule.getStartAt());

        if (trigger == ScheduleScriptTrigger.DATE_TIME && timeReference == ScheduleTimeReference.SERVER) {
            if (startAtChanged) {
                schedule.setNextRunAt(schedule.getStartAt());
            }
            return;
        }

        schedule.setNextRunAt(null);
        boolean timingChanged = startAtChanged || !Objects.equals(priorRepeat, schedule.getRepeat());
        if (trigger == ScheduleScriptTrigger.DATE_TIME && timeReference == ScheduleTimeReference.DEVICE_LOCAL && timingChanged) {
            clearDeviceLocalFires(schedule.getId(), tenantId);
        }
    }

    private void clearDeviceLocalFires(String scheduleId, String tenantId) {
        long cleared = deviceLocalDispatchRepository.deleteByScheduleId(scheduleId);
        if (cleared > 0) {
            log.info("Cleared {} device-local fire record(s) after timing change scheduleId={} tenantId={}", cleared, scheduleId, tenantId);
        }
        long clearedReconnect = onlineDeviceDispatchRepository.deleteByTenantIdAndScheduleId(tenantId, scheduleId);
        if (clearedReconnect > 0) {
            log.info("Cleared {} reconnect-retry sentinel(s) after timing change scheduleId={} tenantId={}", clearedReconnect, scheduleId, tenantId);
        }
    }

    /**
     * Soft-delete a schedule: transition status to {@link ScriptStatus#DELETED}.
     * Idempotent on already-deleted schedules.
     *
     * @return the id of the deleted schedule.
     * @throws NotFoundException if the id does not exist in the tenant.
     */
    @Audited(action = SCRIPT_SCHEDULE_DELETE, targetId = "#id")
    public String delete(String id) {
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript existing = loadOrThrow(tenantId, id);

        if (existing.getStatus() == ScriptStatus.DELETED) {
            log.debug("Script schedule id={} tenantId={} already soft-deleted, no-op", id, tenantId);
            return existing.getId();
        }

        existing.setStatus(ScriptStatus.DELETED);
        existing.setStatusChangedAt(Instant.now());
        scheduleRepository.save(existing);
        deliveryRefresher.cancelForSchedule(id, SCHEDULE_DELETED);
        log.info("Soft-deleted script schedule id={} tenantId={}", id, tenantId);
        return existing.getId();
    }

    /** Archive a schedule. Idempotent on already-archived schedules. */
    public ScriptScheduleResponse archive(String id) {
        return transitionTo(id, ScriptStatus.ARCHIVED);
    }

    /** Restore an archived schedule back to {@link ScriptStatus#ACTIVE}. Idempotent. */
    public ScriptScheduleResponse unarchive(String id) {
        return transitionTo(id, ScriptStatus.ACTIVE);
    }

    private ScriptScheduleResponse transitionTo(String id, ScriptStatus target) {
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript existing = loadVisibleOrThrow(tenantId, id);

        if (existing.getStatus() == target) {
            log.debug("Script schedule id={} tenantId={} already {}, no-op", id, tenantId, target);
            return scheduleMapper.toResponse(existing);
        }

        existing.setStatus(target);
        existing.setStatusChangedAt(Instant.now());
        ScheduleScript saved = scheduleRepository.save(existing);
        if (target == ScriptStatus.ARCHIVED) {
            deliveryRefresher.cancelForSchedule(id, SCHEDULE_ARCHIVED);
        }
        log.info("Script schedule id={} tenantId={} status changed to {}", id, tenantId, target);
        return scheduleMapper.toResponse(saved);
    }

    private static ScheduleScriptTrigger defaultTrigger(ScheduleScriptTrigger trigger) {
        return trigger != null ? trigger : ScheduleScriptTrigger.DATE_TIME;
    }

    private static ScheduleTimeReference defaultTimeReference(ScheduleTimeReference timeReference) {
        return timeReference != null ? timeReference : ScheduleTimeReference.SERVER;
    }

    private static Instant seedNextRunAt(ScheduleScriptTrigger trigger, ScheduleTimeReference timeReference, Instant startAt) {
        if (trigger != ScheduleScriptTrigger.DATE_TIME || timeReference == ScheduleTimeReference.DEVICE_LOCAL) {
            return null;
        }
        return startAt;
    }

    private static void validateTiming(ScheduleScriptTrigger trigger, Instant startAt, Long repeatSeconds) {
        if (trigger == ScheduleScriptTrigger.DEVICE_ONLINE) {
            if (startAt != null || repeatSeconds != null) {
                throw new BadRequestException("A DEVICE_ONLINE schedule is event-triggered and must not set startAt or repeat");
            }
            return;
        }
        if (startAt == null) {
            throw new BadRequestException("A scheduled (DATE_TIME) schedule requires a run date and time (startAt)");
        }
        ScheduleGrid.validateGrid(startAt, repeatSeconds);
    }

    private static void validateOfflineBehavior(ScheduleScriptTrigger trigger,
                                                ScheduleOfflineBehavior offlineBehavior,
                                                Long reconnectWindowSeconds, Long repeatSeconds) {
        if (offlineBehavior != ScheduleOfflineBehavior.RETRY_ON_RECONNECT) {
            return;
        }
        if (trigger != ScheduleScriptTrigger.DATE_TIME) {
            throw new BadRequestException("RETRY_ON_RECONNECT is only valid for a DATE_TIME schedule");
        }
        if (reconnectWindowSeconds == null || reconnectWindowSeconds <= 0) {
            throw new BadRequestException(
                    "RETRY_ON_RECONNECT requires a positive reconnect window (reconnectWindowSeconds)");
        }
        if (repeatSeconds != null && reconnectWindowSeconds >= repeatSeconds) {
            throw new BadRequestException(
                    "reconnectWindowSeconds (" + reconnectWindowSeconds
                            + ") must be less than the schedule's repeat interval (" + repeatSeconds + " seconds)");
        }
    }

    private void validateOsTypes(List<OsType> schedulePlatforms, List<String> scriptIds) {
        if (schedulePlatforms == null || schedulePlatforms.isEmpty()
                || scriptIds == null || scriptIds.isEmpty()) {
            return;
        }

        List<String> incompatible = scriptService.getScriptsByIds(scriptIds).stream()
                .filter(s -> {
                    List<OsType> supported = s.getSupportedPlatforms();
                    return supported != null && !supported.isEmpty()
                            && !new HashSet<>(supported).containsAll(schedulePlatforms);
                })
                .map(ScriptResponse::getName)
                .toList();

        if (!incompatible.isEmpty()) {
            throw new BadRequestException("Scripts do not support the schedule's platform(s) " + schedulePlatforms + ": " + incompatible);
        }
    }

    private void validateCustomParams(List<String> scriptIds, List<ScheduledScriptCustomParamsInput> customParams) {
        if (customParams == null || customParams.isEmpty()) {
            return;
        }
        Set<String> scheduleScriptIds = scriptIds == null ? Set.of() : new HashSet<>(scriptIds);
        Set<String> seen = new HashSet<>();
        for (ScheduledScriptCustomParamsInput cp : customParams) {
            String scriptId = cp.getScriptId();
            if (!scheduleScriptIds.contains(scriptId)) {
                throw new BadRequestException("Custom params reference scriptId not in this schedule: " + scriptId);
            }
            if (!seen.add(scriptId)) {
                throw new BadRequestException("Duplicate custom params for scriptId: " + scriptId);
            }
        }
    }

    private ScheduleScript loadOrThrow(String tenantId, String id) {
        return scheduleRepository.findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new NotFoundException("Script schedule not found: " + id));
    }

    private ScheduleScript loadVisibleOrThrow(String tenantId, String id) {
        ScheduleScript schedule = loadOrThrow(tenantId, id);
        if (schedule.getStatus() == ScriptStatus.DELETED) {
            throw new NotFoundException("Script schedule not found: " + id);
        }
        return schedule;
    }

    /**
     * Cursors are built from the ENTITIES (not the mapped views) and via the repository,
     * because the cursor must encode the active sort value alongside the id — the keyset
     * predicate on the other side has to match it exactly.
     */
    private PageInfo buildPageInfo(List<ScheduleScript> items, boolean hasMore,
                                   CursorPaginationCriteria criteria, String sortField) {
        String startCursor = items.isEmpty() ? null
                : CursorCodec.encode(scheduleRepository.encodeCursor(items.getFirst(), sortField));
        String endCursor = items.isEmpty() ? null
                : CursorCodec.encode(scheduleRepository.encodeCursor(items.getLast(), sortField));

        boolean hasNextPage = criteria.isBackward() ? criteria.hasCursor() : hasMore;
        boolean hasPreviousPage = criteria.isBackward() ? hasMore : criteria.hasCursor();

        return PageInfo.builder()
                .hasNextPage(hasNextPage)
                .hasPreviousPage(hasPreviousPage)
                .startCursor(startCursor)
                .endCursor(endCursor)
                .build();
    }

    private Map<String, List<ScriptEnvVar>> scriptDefaultsByScriptId(List<String> scriptIds) {
        if (scriptIds == null || scriptIds.isEmpty()) {
            return Map.of();
        }
        List<ScriptResponse> scripts = scriptService.getScriptsByIds(scriptIds);
        return scripts.stream()
                .filter(s -> s.getId() != null)
                .collect(Collectors.toMap(
                        ScriptResponse::getId,
                        s -> toEntityEnvVars(s.getEnvVars()),
                        (a, b) -> a));
    }

    private static List<ScriptEnvVar> toEntityEnvVars(List<ScriptEnvVarInput> input) {
        if (input == null) {
            return List.of();
        }
        return input.stream()
                .map(ScheduleScriptService::toEntityEnvVar)
                .toList();
    }

    private static ScriptEnvVar toEntityEnvVar(ScriptEnvVarInput v) {
        String name = v.getName();
        String value = v.getValue();
        boolean secret = v.isSecret();
        return ScriptEnvVar.builder()
                .name(name)
                .value(value)
                .secret(secret)
                .build();
    }
}
