package com.openframe.audit.targets;

import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.SOFTWARE_SCHEDULE_DEVICES_REMOVE;
import static org.assertj.core.api.Assertions.assertThat;

class ScheduleRemovalsTest {

    @Test
    void of_deviceRemovedFromSchedule_buildsSuccessfulRemovalOfThatDeviceFromThatSchedule() {
        // preparation
        Machine machine = new Machine();
        machine.setMachineId("m-1");

        // execution
        List<AuditEntry> removals = ScheduleRemovals.of(new LifecycleChange(machine, List.of(), List.of("soft-1")));

        // verifications
        assertThat(removals)
                .singleElement()
                .extracting(AuditEntry::getAction, AuditEntry::getOutcome, AuditEntry::getTargetId,
                        AuditEntry::getDetails)
                .containsExactly(SOFTWARE_SCHEDULE_DEVICES_REMOVE, AuditOutcome.SUCCESS, "soft-1",
                        Map.of("machineIds", List.of("m-1")));
    }
}
