package com.openframe.data.service.rmm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.schedule.DeviceOnlineDispatchStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptMachineAssigned;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.schedule.SoftwareScheduleMachineAssigned;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.document.rmm.software.DeviceSoftware;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.data.repository.rmm.DeviceOnlineDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleMachineAssignedRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleOnlineDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsUpdateHistoryRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.software.DeviceSoftwareRepository;
import com.openframe.data.retry.RetryOnOptimisticLockingFailure;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.mdm.FleetHostDeletionRequests;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import com.openframe.publishing.transaction.MongoTransactionRunner.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.openframe.data.service.machine.MachineFields.DISK_ENCRYPTION;
import static com.openframe.data.service.machine.MachineFields.ENROLLMENT_ID;
import static com.openframe.data.service.machine.MachineFields.LOCK;
import static com.openframe.data.service.machine.MachineFields.MDM_ENROLLMENT;
import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineFields.WIPE;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static java.util.stream.Collectors.toSet;

/** Removes a deleted or wiped device's schedule memberships, software inventory and OS update data, and a deleted
 * device's MDM data. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeletedMachineCleanup {

    private final ScriptScheduleMachineAssignedRepository assignedRepository;
    private final ScriptScheduleRepository scheduleRepository;
    private final DeviceOnlineDispatchRepository onlineDeviceDispatchRepository;
    private final SoftwareScheduleMachineAssignedRepository softwareAssignedRepository;
    private final SoftwareScheduleRepository softwareScheduleRepository;
    private final SoftwareScheduleOnlineDispatchRepository softwareOnlineDispatchRepository;
    private final DeviceSoftwareRepository deviceSoftwareRepository;
    private final SoftwareProjectionTrigger projectionTrigger;
    private final MachineWriter machineWriter;
    private final ScheduleMutationTransaction scheduleTransaction;
    private final DeviceOsStateRepository deviceOsStateRepository;
    private final DeviceOsPendingUpdateRepository deviceOsPendingUpdateRepository;
    private final DeviceOsUpdateHistoryRepository deviceOsUpdateHistoryRepository;
    private final OsUpdateOnDeviceRepository osUpdateOnDeviceRepository;
    private final MdmDeviceEventRepository mdmDeviceEventRepository;
    private final WindowsProfileDeviceStatusRepository windowsProfileDeviceStatusRepository;
    private final FleetHostDeletionRequests fleetHostDeletionRequests;

    public record LifecycleChange(Machine machine, List<AuditEntry> scheduleRemovals) { }

    public void cleanUpDeletedMachine(String tenantId, String machineId) {
        if (tenantId == null || machineId == null) {
            return;
        }
        removeScriptSchedules(tenantId, machineId);
        removeSoftwareSchedules(tenantId, machineId);
        cleanUpInventory(tenantId, machineId);
    }

    public void cleanUpWipedMachine(String tenantId, String machineId) {
        scheduleTransaction.runWithoutResult(() -> cleanUpDeletedMachine(tenantId, machineId));
    }

    private void cleanUpInventory(String tenantId, String machineId) {
        if (tenantId == null || machineId == null) {
            return;
        }
        cleanUpSoftwareInventory(tenantId, machineId);
        removeOsUpdates(tenantId, machineId);
    }

    private void removeOsUpdates(String tenantId, String machineId) {
        long removedStates = deviceOsStateRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedPending = deviceOsPendingUpdateRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedHistory = deviceOsUpdateHistoryRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedOsUpdateOnDevices = osUpdateOnDeviceRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        if (removedStates > 0 || removedPending > 0 || removedHistory > 0 || removedOsUpdateOnDevices > 0) {
            log.info("Removed {} OS state(s), {} pending OS update row(s), {} OS update history row(s) and {} OS update "
                            + "device row(s) for machineId={} tenantId={}",
                    removedStates, removedPending, removedHistory, removedOsUpdateOnDevices, machineId, tenantId);
        }
    }

    /**
     * Runs again when Mongo reports a transient transaction error (a lock or ticket it could not get in time, a
     * failover). The transaction rolled back and the change reads everything it writes inside itself, so the next
     * run starts from the stored state. A write conflict is not retried: it becomes a ConflictException here.
     */
    @RetryOnOptimisticLockingFailure
    public LifecycleChange markDeleted(Machine expected) {
        return runLifecycleChange(expected, () -> deleteDevice(expected));
    }

    /** Retried on a transient transaction error, as {@link #markDeleted(Machine)} is. */
    @RetryOnOptimisticLockingFailure
    public Machine reenrollDeleted(Machine expected, MachineUpdate update) {
        update.set(ENROLLMENT_ID, UUID.randomUUID().toString());
        return runLifecycleChange(expected, () -> writeAndClearSchedules(expected, update)).machine();
    }

    private LifecycleChange deleteDevice(Machine expected) {
        MachineUpdate deletion = machineUpdate()
                .set(STATUS, DeviceStatus.DELETED)
                .set(MDM_ENROLLMENT, null)
                .set(DISK_ENCRYPTION, null)
                .set(LOCK, null)
                .set(WIPE, null);
        LifecycleChange deleted = writeAndClearSchedules(expected, deletion);
        String tenantId = deleted.machine().getTenantId();
        String machineId = deleted.machine().getMachineId();
        cleanUpInventory(tenantId, machineId);
        removeMdmData(tenantId, machineId);
        if (expected.getStatus() == DeviceStatus.WIPED) {
            fleetHostDeletionRequests.request(deleted.machine());
        }
        return deleted;
    }

    private void removeMdmData(String tenantId, String machineId) {
        if (tenantId == null || machineId == null) {
            return;
        }
        long removedEvents = mdmDeviceEventRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedProfiles = windowsProfileDeviceStatusRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        if (removedEvents > 0 || removedProfiles > 0) {
            log.info("Removed {} MDM event(s) and {} Windows profile status row(s) of deleted machineId={} tenantId={}",
                    removedEvents, removedProfiles, machineId, tenantId);
        }
    }

    private LifecycleChange runLifecycleChange(Machine expected, Transaction<LifecycleChange> change) {
        try {
            return scheduleTransaction.run(change);
        } catch (OptimisticLockingFailureException conflict) {
            throw statusChanged(expected);
        }
    }

    private LifecycleChange writeAndClearSchedules(Machine expected, MachineUpdate update) {
        String tenantId = expected.getTenantId();
        String machineId = expected.getMachineId();
        Criteria lifecycle = Criteria.where("tenantId").is(tenantId)
                .and(STATUS.path()).is(expected.getStatus())
                .and(ENROLLMENT_ID.path()).is(expected.getEnrollmentId());
        Machine updated = machineWriter.update(machineId, lifecycle, update)
                .map(MachineWriteResult::after)
                .orElseThrow(() -> statusChanged(expected));
        if (tenantId == null) {
            return new LifecycleChange(updated, List.of());
        }
        List<AuditEntry> scheduleRemovals = Stream.of(
                        removeScriptSchedules(tenantId, machineId), removeSoftwareSchedules(tenantId, machineId))
                .flatMap(List::stream)
                .toList();
        return new LifecycleChange(updated, scheduleRemovals);
    }

    private static ConflictException statusChanged(Machine expected) {
        return new ConflictException("Device " + expected.getMachineId() + " changed during schedule cleanup. Try again.");
    }

    private List<AuditEntry> removeScriptSchedules(String tenantId, String machineId) {
        if (tenantId == null || machineId == null) {
            return List.of();
        }
        List<String> scheduleIds = assignedRepository.findByTenantIdAndMachineId(tenantId, machineId).stream()
                .map(ScheduleScriptMachineAssigned::getScriptScheduleId)
                .toList();
        List<AuditEntry> scheduleRemovals = scheduleRepository.findByTenantIdAndIdIn(tenantId, scheduleIds).stream()
                .filter(DeletedMachineCleanup::listsDevices)
                .map(schedule -> removalOf(AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE, schedule.getId(), machineId))
                .toList();
        long removed = assignedRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedDispatch = onlineDeviceDispatchRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        if (removed > 0) {
            log.info("Removed device {} from {} schedule assignment(s) tenantId={}",
                    machineId, removed, tenantId);
        }
        if (removedDispatch > 0) {
            log.info("Removed first-online dispatch record(s) for machineId={}, count={}", machineId, removedDispatch);
        }
        return scheduleRemovals;
    }

    private List<AuditEntry> removeSoftwareSchedules(String tenantId, String machineId) {
        List<String> scheduleIds = softwareAssignedRepository.findByTenantIdAndMachineId(tenantId, machineId).stream()
                .map(SoftwareScheduleMachineAssigned::getSoftwareScheduleId)
                .toList();
        List<AuditEntry> scheduleRemovals = softwareScheduleRepository.findByTenantIdAndIdIn(tenantId, scheduleIds).stream()
                .filter(DeletedMachineCleanup::listsDevices)
                .map(schedule -> removalOf(AuditAction.SOFTWARE_SCHEDULE_DEVICES_REMOVE, schedule.getId(), machineId))
                .toList();
        long removedSoftware = softwareAssignedRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        long removedReconnect = softwareOnlineDispatchRepository.deleteByTenantIdAndMachineIdAndStatus(
                tenantId, machineId, DeviceOnlineDispatchStatus.NEW);
        if (removedSoftware > 0 || removedReconnect > 0) {
            log.info("Removed software schedule assignments and pending reconnects for machineId={} tenantId={}: assignments={}, reconnects={}",
                    machineId, tenantId, removedSoftware, removedReconnect);
        }
        return scheduleRemovals;
    }

    private static boolean listsDevices(ScheduleScript schedule) {
        return schedule.getStatus() != ScriptStatus.DELETED
                && schedule.getSelectionMode() == ScheduleDeviceSelectionMode.SPECIFIC;
    }

    private static boolean listsDevices(SoftwareSchedule schedule) {
        return schedule.getStatus() != ScriptStatus.DELETED
                && schedule.getSelectionMode() == ScheduleDeviceSelectionMode.SPECIFIC;
    }

    private static AuditEntry removalOf(AuditAction action, String scheduleId, String machineId) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(scheduleId)
                .details(Map.of("machineIds", List.of(machineId)))
                .build();
    }

    private void cleanUpSoftwareInventory(String tenantId, String machineId) {
        if (tenantId == null || machineId == null) {
            return;
        }
        List<DeviceSoftware> rows = deviceSoftwareRepository.findByTenantIdAndMachineId(tenantId, machineId);
        if (rows.isEmpty()) {
            return;
        }
        Set<Long> affectedTitles = rows.stream().map(DeviceSoftware::getSoftwareTitleId).filter(Objects::nonNull).collect(toSet());
        Set<String> affectedCves = rows.stream().map(DeviceSoftware::getVulnerabilities).filter(Objects::nonNull)
                .flatMap(List::stream).collect(toSet());

        long removed = deviceSoftwareRepository.deleteByTenantIdAndMachineId(tenantId, machineId);
        projectionTrigger.titlesChanged(tenantId, affectedTitles);
        projectionTrigger.cvesChanged(tenantId, affectedCves);

        int titleCount = affectedTitles.size();
        int cveCount = affectedCves.size();
        log.info("Removed {} device_software row(s) for machineId={} tenantId={}; re-projected {} title(s), {} CVE(s)",
                removed, machineId, tenantId, titleCount, cveCount);
    }
}
