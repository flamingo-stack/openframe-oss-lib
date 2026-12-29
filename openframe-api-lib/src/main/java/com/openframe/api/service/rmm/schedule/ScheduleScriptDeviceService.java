package com.openframe.api.service.rmm.schedule;

import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.DeviceFirstOnlineDispatch;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceCriteria;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptMachineAssigned;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.rmm.ScheduleDeviceTargetResolver;
import com.openframe.data.service.rmm.ScheduleMutationTransaction;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_ADD;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_SET;
import static com.openframe.data.document.audit.AuditDetailKey.ADDED;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;
import static com.openframe.data.document.audit.AuditDetailKey.REMOVED;
import static com.openframe.data.document.audit.AuditDetailKey.SWITCHED_FROM_CRITERIA;
import static java.util.stream.Collectors.toSet;

/** Manages the devices and rules that determine where a script schedule runs. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleScriptDeviceService {

    private final ScriptScheduleMachineAssignedRepository assignedRepository;
    private final ScriptScheduleRepository scheduleRepository;
    private final MachineRepository machineRepository;
    private final ScheduleDeviceTargetResolver targetResolver;
    private final TenantIdProvider tenantIdProvider;
    private final DeviceOnlineDispatchRepository onlineDeviceDispatchRepository;
    private final ScheduleDeliveryRefresher deliveryRefresher;
    private final ScheduleMutationTransaction scheduleTransaction;

    private static final String DEVICE_REMOVED = "device removed from the schedule";

    @Transactional
    @Audited(action = SCRIPT_SCHEDULE_DEVICES_SET, targetId = "#scheduleId", compare = false,
            storeIf = "!#result.isEmpty()",
            details = {
                    @AuditDetail(key = ADDED, value = "#result.added()"),
                    @AuditDetail(key = REMOVED, value = "#result.removed()"),
                    @AuditDetail(key = SWITCHED_FROM_CRITERIA, value = "#result.switchedFromCriteria() ? true : null"),
                    @AuditDetail(key = MACHINE_IDS, value = "#machineIds", onlyWhenNoResult = true)})
    public ScheduleDeviceChange setDevices(String scheduleId, List<String> machineIds, String actorUserId) {
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript schedule = requireVisibleSchedule(tenantId, scheduleId);   // throws NotFound if missing / DELETED

        Set<String> requested = machineIds == null ? Set.of()
                : new LinkedHashSet<>(machineIds);

        validateDevices(tenantId, schedule.getSupportedPlatforms(), requested);
        boolean switchedFromCriteria = ensureSpecificMode(schedule);

        Set<String> current = assignedRepository
                .findByTenantIdAndScriptScheduleId(tenantId, scheduleId).stream()
                .map(ScheduleScriptMachineAssigned::getMachineId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toCollection(HashSet::new));

        Set<String> toAdd = new LinkedHashSet<>(requested);
        toAdd.removeAll(current);
        Set<String> toRemove = new HashSet<>(current);
        toRemove.removeAll(requested);

        if (!toRemove.isEmpty()) {
            assignedRepository.deleteByTenantIdAndScriptScheduleIdAndMachineIdIn(tenantId, scheduleId, toRemove);
            disarmDeviceOnline(tenantId, scheduleId, toRemove);
            deliveryRefresher.cancelForMachines(scheduleId, toRemove, DEVICE_REMOVED);
        }
        if (!toAdd.isEmpty()) {
            List<ScheduleScriptMachineAssigned> rows = toAdd.stream()
                    .map(mid -> ScheduleScriptMachineAssigned.builder()
                            .tenantId(tenantId)
                            .scriptScheduleId(scheduleId)
                            .machineId(mid)
                            .createdBy(actorUserId)
                            .build())
                    .toList();
            assignedRepository.saveAll(rows);
            armDeviceOnline(tenantId, schedule, toAdd);
        }

        stampDeviceCustomers(tenantId, scheduleId);
        log.info("Set {} device(s) on script schedule id={} tenantId={} (+{} -{})",
                requested.size(), scheduleId, tenantId, toAdd.size(), toRemove.size());
        return new ScheduleDeviceChange(List.copyOf(toAdd), List.copyOf(toRemove), switchedFromCriteria);
    }

    /**
     * Incrementally assign devices to a schedule (idempotent — already-assigned ids are skipped).
     * Platform-validated: rejects devices whose OS doesn't match the schedule's supportedPlatforms.
     */
    @Transactional
    @Audited(action = SCRIPT_SCHEDULE_DEVICES_ADD, targetId = "#scheduleId", compare = false,
            storeIf = "!#result.isEmpty()",
            deviceId = "singleDevice(#result == null ? #machineIds : #result.added())",
            details = {
                    @AuditDetail(key = MACHINE_IDS, value = "#result == null ? #machineIds : #result.added()"),
                    @AuditDetail(key = SWITCHED_FROM_CRITERIA, value = "#result.switchedFromCriteria() ? true : null")})
    public ScheduleDeviceChange addDevices(String scheduleId, List<String> machineIds, String actorUserId) {
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript schedule = requireVisibleSchedule(tenantId, scheduleId);
        if (machineIds == null || machineIds.isEmpty()) {
            return new ScheduleDeviceChange(List.of(), List.of(), false);
        }
        Set<String> requested = new LinkedHashSet<>(machineIds);
        validateDevices(tenantId, schedule.getSupportedPlatforms(), requested);
        boolean switchedFromCriteria = ensureSpecificMode(schedule);

        Set<String> current = assignedRepository.findByTenantIdAndScriptScheduleId(tenantId, scheduleId).stream()
                .map(ScheduleScriptMachineAssigned::getMachineId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toCollection(HashSet::new));

        List<ScheduleScriptMachineAssigned> rows = requested.stream()
                .filter(mid -> !current.contains(mid))
                .map(mid -> ScheduleScriptMachineAssigned.builder()
                        .tenantId(tenantId)
                        .scriptScheduleId(scheduleId)
                        .machineId(mid)
                        .createdBy(actorUserId)
                        .build())
                .toList();
        if (!rows.isEmpty()) {
            assignedRepository.saveAll(rows);
            armDeviceOnline(tenantId, schedule, rows.stream().map(ScheduleScriptMachineAssigned::getMachineId).collect(toSet()));
        }
        stampDeviceCustomers(tenantId, scheduleId);
        log.info("Added {} device(s) to script schedule id={} tenantId={}", rows.size(), scheduleId, tenantId);
        List<String> added = rows.stream().map(ScheduleScriptMachineAssigned::getMachineId).toList();
        return new ScheduleDeviceChange(added, List.of(), switchedFromCriteria);
    }

    /** Removes selected devices from a script schedule that uses an explicit device list. */
    @Audited(action = SCRIPT_SCHEDULE_DEVICES_REMOVE, targetId = "#scheduleId", compare = false,
            storeIf = "!#result.isEmpty()",
            deviceId = "singleDevice(#result == null ? #machineIds : #result)",
            details = @AuditDetail(key = MACHINE_IDS, value = "#result == null ? #machineIds : #result"))
    public List<String> removeDevices(String scheduleId, List<String> machineIds, String actorUserId) {
        String tenantId = tenantIdProvider.getTenantId();
        if (machineIds == null || machineIds.isEmpty()) {
            requireVisibleSchedule(tenantId, scheduleId);
            return List.of();
        }
        Set<String> ids = new LinkedHashSet<>(machineIds);
        try {
            return scheduleTransaction.run(() -> removeSpecificAssignments(tenantId, scheduleId, ids));
        } catch (OptimisticLockingFailureException conflict) {
            requireSpecificSelection(tenantId, scheduleId);
            throw new ConflictException("The schedule changed while removing devices. Try again.");
        }
    }

    /**
     * A device-list schedule belongs to the customers of its devices: without them it reads as "every device" and a
     * person limited to some customers would not see a schedule made by an Admin for one of their customers
     * (review: SPECIFIC schedules without organizationIds). The devices are read as a system job, so a device the
     * caller cannot see still names its customer. With no device left the stored customers stay, so the
     * schedule stays visible to whoever could see it.
     */
    private void stampDeviceCustomers(String tenantId, String scheduleId) {
        Set<String> machineIds = assignedRepository.findByTenantIdAndScriptScheduleId(tenantId, scheduleId).stream()
                .map(ScheduleScriptMachineAssigned::getMachineId)
                .filter(java.util.Objects::nonNull)
                .collect(toSet());
        // every assigned device counts, also one the caller cannot see: the stamp is the schedule's, not the caller's view
        List<String> customers = machineIds.isEmpty() ? List.of()
                : CallerCustomers.asSystem(() -> machineRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds)).stream()
                        .map(Machine::getOrganizationId)
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .sorted()
                        .toList();
        if (!customers.isEmpty()) {
            scheduleRepository.setDeviceListCustomers(tenantId, scheduleId, customers, ScheduleDeviceSelectionMode.CRITERIA);
        }
    }

    public void requireSpecificSelection(String scheduleId) {
        requireSpecificSelection(tenantIdProvider.getTenantId(), scheduleId);
    }

    private List<String> removeSpecificAssignments(String tenantId, String scheduleId, Set<String> ids) {
        if (scheduleRepository.markSpecificAssignmentChange(tenantId, scheduleId, ScriptStatus.DELETED,
                ScheduleDeviceSelectionMode.CRITERIA) == 0) {
            requireSpecificSelection(tenantId, scheduleId);
            throw new ConflictException("The schedule changed while removing devices. Try again.");
        }
        Set<String> assigned = assignedRepository.findByTenantIdAndScriptScheduleId(tenantId, scheduleId).stream()
                .map(ScheduleScriptMachineAssigned::getMachineId)
                .collect(toSet());
        List<String> removed = ids.stream().filter(assigned::contains).toList();
        assignedRepository.deleteByTenantIdAndScriptScheduleIdAndMachineIdIn(tenantId, scheduleId, ids);
        disarmDeviceOnline(tenantId, scheduleId, ids);
        deliveryRefresher.cancelForMachines(scheduleId, ids, DEVICE_REMOVED);
        stampDeviceCustomers(tenantId, scheduleId);
        log.info("Removed {} device(s) from script schedule id={} tenantId={}", removed.size(), scheduleId, tenantId);
        return removed;
    }

    private void requireSpecificSelection(String tenantId, String scheduleId) {
        ScheduleScript schedule = scheduleRepository.findOnPrimaryByTenantIdAndId(tenantId, scheduleId)
                .filter(value -> value.getStatus() != ScriptStatus.DELETED)
                .orElseThrow(() -> new NotFoundException("Script schedule not found: " + scheduleId));
        if (schedule.getSelectionMode() == ScheduleDeviceSelectionMode.CRITERIA) {
            throw new ConflictException("This schedule selects devices by criteria. "
                    + "Change the criteria or switch to a device list in the dashboard to remove individual devices.");
        }
    }

    public void requireExistingDevices(Collection<String> machineIds) {
        requireExistingDevices(tenantIdProvider.getTenantId(), new LinkedHashSet<>(machineIds));
    }

    private void armDeviceOnline(String tenantId, ScheduleScript schedule, Collection<String> machineIds) {
        if (schedule.getTrigger() != ScheduleScriptTrigger.DEVICE_ONLINE || machineIds.isEmpty()) {
            return;
        }
        onlineDeviceDispatchRepository.deleteByTenantIdAndScheduleIdAndMachineIdIn(tenantId, schedule.getId(), machineIds);
        Instant now = Instant.now();
        List<DeviceFirstOnlineDispatch> rows = machineIds.stream()
                .map(mid -> DeviceFirstOnlineDispatch.builder()
                        .tenantId(tenantId)
                        .machineId(mid)
                        .scheduleId(schedule.getId())
                        .firstSeenAt(now)
                        .status(DeviceOnlineDispatchStatus.NEW)
                        .build())
                .toList();
        onlineDeviceDispatchRepository.saveAll(rows);
        log.info("Armed DEVICE_ONLINE dispatch for {} device(s) scheduleId={} tenantId={}", rows.size(), schedule.getId(), tenantId);
    }

    private void disarmDeviceOnline(String tenantId, String scheduleId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        onlineDeviceDispatchRepository.deleteByTenantIdAndScheduleIdAndMachineIdIn(tenantId, scheduleId, machineIds);
    }

    /**
     * The current target machineIds for a single schedule (empty if none / schedule missing).
     * Mode-aware: SPECIFIC schedules read their join rows, CRITERIA schedules resolve dynamically.
     */
    public List<String> getMachineIds(String scheduleId) {
        return getMachineIdsByScheduleIds(List.of(scheduleId)).getOrDefault(scheduleId, List.of());
    }

    /**
     * Target machineIds per schedule, resolved by each schedule's selection mode. SPECIFIC schedules
     * are batched over their join rows in one query; CRITERIA schedules are resolved individually
     * against the machines collection (so newly-registered matching devices are included).
     */
    public Map<String, List<String>> getMachineIdsByScheduleIds(Collection<String> scheduleIds) {
        if (scheduleIds == null || scheduleIds.isEmpty()) {
            return Map.of();
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<ScheduleScript> schedules = scheduleRepository.findByTenantIdAndIdIn(tenantId, scheduleIds);

        List<String> specificIds = schedules.stream()
                .filter(s -> s.getSelectionMode() != ScheduleDeviceSelectionMode.CRITERIA)
                .map(ScheduleScript::getId)
                .toList();

        Map<String, List<String>> result = new HashMap<>();
        if (!specificIds.isEmpty()) {
            List<ScheduleScriptMachineAssigned> rows = assignedRepository
                    .findByTenantIdAndScriptScheduleIdIn(tenantId, specificIds);
            Set<String> validMids = validAssignedMachineIds(tenantId, rows);
            for (ScheduleScriptMachineAssigned row : rows) {
                String sid = row.getScriptScheduleId();
                String mid = row.getMachineId();
                if (sid == null || mid == null || !validMids.contains(mid)) {
                    continue;
                }
                result.computeIfAbsent(sid, k -> new java.util.ArrayList<>()).add(mid);
            }
        }
        schedules.stream()
                .filter(s -> s.getSelectionMode() == ScheduleDeviceSelectionMode.CRITERIA)
                .forEach(s -> result.put(s.getId(), targetResolver.resolveTargetMachineIds(s)));
        return result;
    }

    /**
     * Target device count per schedule (the DEVICES column), resolved by mode without materialising the
     * device ids: SPECIFIC schedules are counted from their join rows in one batched query; CRITERIA
     * schedules use a count query each (no id list is fetched just to size it).
     */
    public Map<String, Integer> getMachineCountsByScheduleIds(Collection<String> scheduleIds) {
        if (scheduleIds == null || scheduleIds.isEmpty()) {
            return Map.of();
        }
        String tenantId = tenantIdProvider.getTenantId();
        List<ScheduleScript> schedules = scheduleRepository.findByTenantIdAndIdIn(tenantId, scheduleIds);

        List<String> specificIds = schedules.stream()
                .filter(s -> s.getSelectionMode() != ScheduleDeviceSelectionMode.CRITERIA)
                .map(ScheduleScript::getId)
                .toList();

        Map<String, Integer> result = new HashMap<>();
        if (!specificIds.isEmpty()) {
            List<ScheduleScriptMachineAssigned> rows = assignedRepository
                    .findByTenantIdAndScriptScheduleIdIn(tenantId, specificIds);
            Set<String> validMids = validAssignedMachineIds(tenantId, rows);
            Map<String, Integer> counts = new HashMap<>();
            for (ScheduleScriptMachineAssigned row : rows) {
                if (row.getScriptScheduleId() != null && row.getMachineId() != null
                        && validMids.contains(row.getMachineId())) {
                    counts.merge(row.getScriptScheduleId(), 1, Integer::sum);
                }
            }
            specificIds.forEach(id -> result.put(id, counts.getOrDefault(id, 0)));
        }
        schedules.stream()
                .filter(s -> s.getSelectionMode() == ScheduleDeviceSelectionMode.CRITERIA)
                .forEach(s -> result.put(s.getId(), (int) targetResolver.countCriteriaMachines(s)));
        return result;
    }

    /**
     * Switch a schedule to CRITERIA selection and store its rule (the "Select Devices by Criteria"
     * save). The target set is then resolved dynamically at read/dispatch time; existing SPECIFIC
     * join rows are left untouched and simply ignored while in CRITERIA mode.
     */
    @Transactional
    public void applyCriteria(String scheduleId, ScheduleDeviceCriteria criteria, String actorUserId) {
        String tenantId = tenantIdProvider.getTenantId();
        ScheduleScript schedule = requireVisibleSchedule(tenantId, scheduleId);
        Set<String> before = new HashSet<>(targetResolver.resolveTargetMachineIds(schedule));
        schedule.setSelectionMode(ScheduleDeviceSelectionMode.CRITERIA);
        schedule.setDeviceCriteria(criteria);
        scheduleRepository.save(schedule);
        armDeviceOnlineCriteriaMatches(tenantId, schedule);
        List<String> after = targetResolver.resolveTargetMachineIds(schedule);
        before.removeAll(after);
        if (!before.isEmpty()) {
            deliveryRefresher.cancelForMachines(scheduleId, before, DEVICE_REMOVED);
        }
        log.info("Applied device criteria to script schedule id={} tenantId={} by user={}: {}",
                scheduleId, tenantId, actorUserId, criteria);
    }

    private void armDeviceOnlineCriteriaMatches(String tenantId, ScheduleScript schedule) {
        if (schedule.getTrigger() != ScheduleScriptTrigger.DEVICE_ONLINE) {
            return;
        }
        List<String> matched = targetResolver.resolveTargetMachineIds(schedule);
        if (matched.isEmpty()) {
            return;
        }
        Set<String> alreadyArmed = onlineDeviceDispatchRepository
                .findByTenantIdAndScheduleId(tenantId, schedule.getId()).stream()
                .map(DeviceFirstOnlineDispatch::getMachineId)
                .collect(toSet());
        List<DeviceFirstOnlineDispatch> rows = matched.stream()
                .filter(mid -> !alreadyArmed.contains(mid))
                .map(mid -> DeviceFirstOnlineDispatch.builder()
                        .tenantId(tenantId)
                        .machineId(mid)
                        .scheduleId(schedule.getId())
                        .firstSeenAt(Instant.now())
                        .status(DeviceOnlineDispatchStatus.NEW)
                        .build())
                .toList();
        if (!rows.isEmpty()) {
            onlineDeviceDispatchRepository.saveAll(rows);
            log.info("Armed DEVICE_ONLINE (criteria) for {} matching device(s) scheduleId={} tenantId={}",
                    rows.size(), schedule.getId(), tenantId);
        }
    }

    /** Flip a schedule to SPECIFIC selection when devices are managed explicitly (idempotent). */
    private boolean ensureSpecificMode(ScheduleScript schedule) {
        ScheduleDeviceSelectionMode mode = schedule.getSelectionMode();
        if (mode != ScheduleDeviceSelectionMode.SPECIFIC) {
            schedule.setSelectionMode(ScheduleDeviceSelectionMode.SPECIFIC);
            scheduleRepository.save(schedule);
        }
        return mode == ScheduleDeviceSelectionMode.CRITERIA;
    }

    /**
     * Guards a device-assignment request. Two checks, in order:
     * <ol>
     *   <li><b>Existence + tenant scope</b> — every requested machineId must resolve to a device in
     *       the current tenant. {@code machineRepository.findByTenantIdAndMachineIdIn} only returns
     *       matching docs, so an unknown or cross-tenant id would otherwise be silently persisted as
     *       a {@link ScheduleScriptMachineAssigned} row; here it is rejected instead.</li>
     *   <li><b>Platform compatibility</b> (only when the schedule declares platforms) — each device's
     *       {@code Machine.osType} (e.g. "windows"/"macos") must match one of the schedule's
     *       {@code supportedPlatforms}, case-insensitively (osType is lowercase, {@link OsType}
     *       names are upper). A device with no known osType is allowed (can't determine). Prevents e.g.
     *       assigning a Windows device to a macOS schedule.</li>
     * </ol>
     * No-op when nothing is being assigned.
     */
    private void validateDevices(String tenantId, List<OsType> schedulePlatforms, Set<String> machineIds) {
        if (machineIds.isEmpty()) {
            return;
        }
        List<Machine> machines = requireExistingDevices(tenantId, machineIds);

        List<String> nonDispatchable = machines.stream()
                .filter(m -> !DeviceStatus.CONNECTED.contains(m.getStatus()))
                .map(m -> m.getHostname() != null ? m.getHostname() : m.getMachineId())
                .toList();
        if (!nonDispatchable.isEmpty()) {
            throw new BadRequestException(
                    "Device(s) are not in a dispatchable state (must be a managed device): " + nonDispatchable);
        }

        if (schedulePlatforms == null || schedulePlatforms.isEmpty()) {
            return;
        }
        Set<OsType> allowed = new HashSet<>(schedulePlatforms);

        // osType is now a typed enum — direct compare against the schedule's supported set. A
        // null osType (legacy pre-migration doc) is treated as "unknown → can't determine" and
        // is allowed through, matching the previous silent-pass-through behaviour.
        List<String> incompatible = machines.stream()
                .filter(m -> m.getOsType() != null && !allowed.contains(m.getOsType()))
                .map(m -> m.getHostname() != null ? m.getHostname() : m.getMachineId())
                .toList();

        if (!incompatible.isEmpty()) {
            throw new BadRequestException(
                    "Devices do not match the schedule's platform(s) " + allowed + ": " + incompatible);
        }
    }

    private List<Machine> requireExistingDevices(String tenantId, Set<String> machineIds) {
        if (machineIds.isEmpty()) {
            return List.of();
        }
        List<Machine> machines = machineRepository.findByTenantIdAndMachineIdIn(tenantId, machineIds);
        Set<String> resolved = machines.stream()
                .map(Machine::getMachineId)
                .filter(java.util.Objects::nonNull)
                .collect(toSet());
        List<String> unknown = machineIds.stream().filter(id -> !resolved.contains(id)).toList();
        if (!unknown.isEmpty()) {
            throw new BadRequestException("Unknown or inaccessible device(s) for this tenant: " + unknown);
        }
        return machines;
    }

    private ScheduleScript requireVisibleSchedule(String tenantId, String scheduleId) {
        return scheduleRepository.findByTenantIdAndId(tenantId, scheduleId)
                .filter(schedule -> schedule.getStatus() != ScriptStatus.DELETED)
                .orElseThrow(() -> new NotFoundException("Script schedule not found: " + scheduleId));
    }

    private Set<String> validAssignedMachineIds(String tenantId, List<ScheduleScriptMachineAssigned> rows) {
        Set<String> ids = rows.stream()
                .map(ScheduleScriptMachineAssigned::getMachineId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        if (ids.isEmpty()) {
            return Set.of();
        }
        return machineRepository.findByTenantIdAndMachineIdIn(tenantId, ids).stream()
                .filter(m -> DeviceStatus.CONNECTED.contains(m.getStatus()))
                .map(Machine::getMachineId)
                .collect(java.util.stream.Collectors.toSet());
    }
}
