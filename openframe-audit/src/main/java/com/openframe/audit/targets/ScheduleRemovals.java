package com.openframe.audit.targets;

import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditDetailKey.MACHINE_IDS;

public final class ScheduleRemovals {

    private ScheduleRemovals() {
    }

    public static List<AuditEntry> of(LifecycleChange change) {
        String machineId = change.machine().getMachineId();
        Stream<AuditEntry> scriptRemovals = change.scriptScheduleIds().stream()
                .map(scheduleId -> removalOf(SCRIPT_SCHEDULE_DEVICES_REMOVE, scheduleId, machineId));
        Stream<AuditEntry> softwareRemovals = change.softwareScheduleIds().stream()
                .map(scheduleId -> removalOf(SOFTWARE_SCHEDULE_DEVICES_REMOVE, scheduleId, machineId));
        return Stream.concat(scriptRemovals, softwareRemovals).toList();
    }

    private static AuditEntry removalOf(AuditAction action, String scheduleId, String machineId) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(scheduleId)
                .deviceId(machineId)
                .details(Map.of(MACHINE_IDS.getKey(), List.of(machineId)))
                .build();
    }
}
