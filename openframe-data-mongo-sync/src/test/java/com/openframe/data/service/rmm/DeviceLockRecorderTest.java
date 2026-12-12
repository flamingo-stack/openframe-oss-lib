package com.openframe.data.service.rmm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceLockRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceLockRecorderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "m-1";
    private static final Instant AT = Instant.parse("2026-12-07T10:15:30Z");

    @Mock private MachineWriter machineWriter;

    @InjectMocks
    private DeviceLockRecorder recorder;

    @Test
    void recordLocked_lockOfTheDevice_completesIt() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordLocked_noMatchingLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }

    @Test
    void recordLockFailed_pendingLock_marksItFailed() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordLockFailed_noPendingLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }

    @Test
    void recordUnlocked_lockedOrStillPendingLock_clearsIt() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordUnlocked_noLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }

    private void givenWritten() {
        Optional<MachineWriteResult> machine = Optional.of(new MachineWriteResult(new Machine(), new Machine()));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(machine);
    }

    private void givenNothingWritten() {
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class))).thenReturn(Optional.empty());
    }
}
