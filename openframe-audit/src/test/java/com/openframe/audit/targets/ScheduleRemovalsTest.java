package com.openframe.audit.targets;

import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.SCRIPT_SCHEDULE_DEVICES_REMOVE;
import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_REMOVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ScheduleRemovalsTest {

    @Test
    void of_deviceInScriptAndSoftwareSchedules_removalOfTheDeviceUnderTheActionOfEachScheduleKind() {
        // setup
        Machine machine = new Machine();
        machine.setMachineId("m-1");

        // execution
        List<AuditEntry> removals =
                ScheduleRemovals.of(new LifecycleChange(machine, List.of("script-1"), List.of("soft-1")));

        // verifications
        assertThat(removals)
                .extracting(AuditEntry::getAction, AuditEntry::getTargetId, AuditEntry::getDeviceId)
                .containsExactly(tuple(SCRIPT_SCHEDULE_DEVICES_REMOVE, "script-1", "m-1"),
                        tuple(SOFTWARE_SCHEDULE_DEVICES_REMOVE, "soft-1", "m-1"));
    }
}
