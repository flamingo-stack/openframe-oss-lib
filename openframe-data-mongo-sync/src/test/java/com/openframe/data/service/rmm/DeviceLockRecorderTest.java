package com.openframe.data.service.rmm;

import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.repository.device.MdmMachineRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceLockRecorderTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String MACHINE_ID = "m-1";
    private static final Instant AT = Instant.parse("2026-12-07T10:15:30Z");
    private static final Instant REQUESTED_UNTIL = Instant.parse("2026-12-07T10:15:35Z");

    @Mock private MdmMachineRepository mdmMachineRepository;

    @InjectMocks
    private DeviceLockRecorder recorder;

    @Test
    void recordLocked_lockOfTheDevice_completesIt() {
        // setup
        when(mdmMachineRepository.completeLock(TENANT_ID, MACHINE_ID, AT, REQUESTED_UNTIL)).thenReturn(Optional.of(new Machine()));

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordLocked_noMatchingLock_recordsNothing() {
        // setup
        when(mdmMachineRepository.completeLock(TENANT_ID, MACHINE_ID, AT, REQUESTED_UNTIL)).thenReturn(Optional.empty());

        // execution / verifications
        assertThat(recorder.recordLocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }

    @Test
    void recordLockFailed_clearsOnlyAPendingLock() {
        // setup
        when(mdmMachineRepository.clearLock(TENANT_ID, MACHINE_ID, EnumSet.of(DeviceLockState.LOCK_PENDING), REQUESTED_UNTIL))
                .thenReturn(Optional.of(new Machine()));

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordLockFailed_noPendingLock_recordsNothing() {
        // setup
        when(mdmMachineRepository.clearLock(TENANT_ID, MACHINE_ID, EnumSet.of(DeviceLockState.LOCK_PENDING), REQUESTED_UNTIL))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThat(recorder.recordLockFailed(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }

    @Test
    void recordUnlocked_clearsALockedOrStillPendingLock() {
        // setup
        when(mdmMachineRepository.clearLock(TENANT_ID, MACHINE_ID,
                EnumSet.of(DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED), REQUESTED_UNTIL))
                .thenReturn(Optional.of(new Machine()));

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isTrue();
    }

    @Test
    void recordUnlocked_noLock_recordsNothing() {
        // setup
        when(mdmMachineRepository.clearLock(TENANT_ID, MACHINE_ID,
                EnumSet.of(DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED), REQUESTED_UNTIL))
                .thenReturn(Optional.empty());

        // execution / verifications
        assertThat(recorder.recordUnlocked(TENANT_ID, MACHINE_ID, AT)).isFalse();
    }
}
