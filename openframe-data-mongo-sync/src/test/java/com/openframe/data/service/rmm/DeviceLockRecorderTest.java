package com.openframe.data.service.rmm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.DeviceLockRecorder;
import com.openframe.data.service.mdm.MdmDeviceEventRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceLockRecorderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "m-1";
    private static final String REQUEST_ID = "lock-1";
    private static final String USER_ID = "user-1";
    private static final String MESSAGE = "Call IT on +1 555 0142";
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-07T10:15:00Z");
    private static final Instant AT = Instant.parse("2026-12-07T10:15:30Z");

    @Mock private MachineWriter machineWriter;
    @Mock private MdmDeviceEventRecorder eventRecorder;

    @Captor private ArgumentCaptor<MdmDeviceEventEntry> recorded;

    @InjectMocks
    private DeviceLockRecorder recorder;

    @Test
    void recordRequested_lockStored_recordsThatItWasSentWithItsMessage() {
        // setup
        DeviceLock lock = lock(DeviceLockState.LOCK_PENDING);
        MachineWriteResult written = new MachineWriteResult(machine(null), machine(lock));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.of(written));

        // execution
        MachineWriteResult started = recorder.recordRequested(MACHINE_ID, lock, REQUESTED_AT.minusSeconds(60));

        // verifications
        assertThat(started).isSameAs(written);
        verify(eventRecorder).record(recorded.capture());
        MdmDeviceEventEntry event = recorded.getValue();
        assertThat(event.getId()).isEqualTo("lock-1:LOCK_SENT");
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.LOCK_SENT);
        assertThat(event.getAt()).isEqualTo(REQUESTED_AT);
        assertThat(event.getByUserId()).isEqualTo(USER_ID);
        assertThat(event.getDetail()).isEqualTo(MESSAGE);
    }

    @Test
    void recordRequested_deviceChanged_recordsNothing() {
        // setup
        DeviceLock lock = lock(DeviceLockState.LOCK_PENDING);
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> recorder.recordRequested(MACHINE_ID, lock, REQUESTED_AT.minusSeconds(60)))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(eventRecorder);
    }

    @Test
    void takeBack_refusedLock_forgetsThatItWasSent() {
        // setup
        DeviceLock lock = lock(DeviceLockState.LOCK_PENDING);
        MachineWriteResult started = new MachineWriteResult(machine(null), machine(lock));

        // execution
        recorder.takeBack(started);

        // verifications
        verify(eventRecorder).forget(TENANT_ID, "lock-1:LOCK_SENT");
    }

    @Test
    void recordLocked_lockOfTheDevice_completesItAndRecordsIt() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
        assertRecorded(MdmDeviceEventType.LOCKED);
    }

    @Test
    void recordLocked_noMatchingLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
        verifyNoInteractions(eventRecorder);
    }

    @Test
    void recordLockFailed_pendingLock_marksItFailedAndRecordsIt() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isTrue();
        assertRecorded(MdmDeviceEventType.LOCK_FAILED);
    }

    @Test
    void recordLockFailed_withThePcsReason_recordsTheReasonAsTheStepDetail() {
        // setup
        givenWritten();

        // execution
        boolean failed = recorder.recordLockFailed(TENANT_ID, MACHINE_ID, "The lock task failed", AT);

        // verifications
        assertThat(failed).isTrue();
        verify(eventRecorder).record(recorded.capture());
        MdmDeviceEventEntry event = recorded.getValue();
        assertThat(event.getType()).isEqualTo(MdmDeviceEventType.LOCK_FAILED);
        assertThat(event.getDetail()).isEqualTo("The lock task failed");
    }

    @Test
    void recordLockFailed_noPendingLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isFalse();
        verifyNoInteractions(eventRecorder);
    }

    @Test
    void recordUnlocked_lockedOrStillPendingLock_clearsItAndRecordsIt() {
        // setup
        givenWritten();

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
        assertRecorded(MdmDeviceEventType.UNLOCKED);
    }

    @Test
    void recordUnlocked_noLock_recordsNothing() {
        // setup
        givenNothingWritten();

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
        verifyNoInteractions(eventRecorder);
    }

    private void assertRecorded(MdmDeviceEventType type) {
        verify(eventRecorder).record(recorded.capture());
        MdmDeviceEventEntry event = recorded.getValue();
        assertThat(event.getId()).isEqualTo(REQUEST_ID + ":" + type.name());
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getMachineId()).isEqualTo(MACHINE_ID);
        assertThat(event.getType()).isEqualTo(type);
        assertThat(event.getAt()).isEqualTo(AT);
        assertThat(event.getByUserId()).isNull();
        assertThat(event.getDetail()).isNull();
    }

    private void givenWritten() {
        MachineWriteResult written = new MachineWriteResult(machine(lock(DeviceLockState.LOCK_PENDING)), machine(null));
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.of(written));
    }

    private void givenNothingWritten() {
        when(machineWriter.update(eq(MACHINE_ID), any(Criteria.class), any(MachineUpdate.class)))
                .thenReturn(Optional.empty());
    }

    private static DeviceLock lock(DeviceLockState state) {
        return DeviceLock.builder()
                .requestId(REQUEST_ID)
                .state(state)
                .message(MESSAGE)
                .requestedBy(USER_ID)
                .requestedAt(REQUESTED_AT)
                .build();
    }

    private static Machine machine(DeviceLock lock) {
        Machine machine = new Machine();
        machine.setMachineId(MACHINE_ID);
        machine.setTenantId(TENANT_ID);
        machine.setLock(lock);
        return machine;
    }
}
