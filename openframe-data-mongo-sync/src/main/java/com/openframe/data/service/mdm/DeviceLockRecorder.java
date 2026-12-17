package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.List;

import static com.openframe.data.service.machine.MachineFields.LOCK;
import static com.openframe.data.service.machine.MachineFields.LOCK_ERROR;
import static com.openframe.data.service.machine.MachineFields.LOCK_FAILED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_LOCKED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.LOCK_STATE;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
public class DeviceLockRecorder extends MdmRequestRecorder<DeviceLock> {

    public DeviceLockRecorder(MachineWriter machineWriter, MdmDeviceEventRecorder eventRecorder) {
        super(machineWriter, eventRecorder, new MdmRequestFields<>("lock", LOCK, LOCK_REQUEST_ID, LOCK_REQUESTED_AT,
                LOCK_STATE, DeviceLockState.LOCK_PENDING, MdmDeviceEventType.LOCK_SENT));
    }

    @Override
    protected DeviceLock requestOf(Machine machine) {
        return machine.getLock();
    }

    @Override
    protected Optional<String> sentDetail(DeviceLock lock) {
        return Optional.ofNullable(lock.getMessage());
    }

    public boolean recordLocked(String tenantId, String machineId, Instant lockedAt) {
        Criteria unfinished = requestedBy(lockedAt)
                .and(LOCK_STATE.path()).in(DeviceLockState.LOCK_PENDING, DeviceLockState.LOCK_FAILED);
        Criteria alreadyCompleted = Criteria.where(LOCK_STATE.path()).is(DeviceLockState.LOCKED)
                .and(LOCK_LOCKED_AT.path()).is(lockedAt);
        Criteria completable = new Criteria().orOperator(unfinished, alreadyCompleted);
        MachineUpdate update = machineUpdate()
                .set(LOCK_STATE, DeviceLockState.LOCKED)
                .set(LOCK_LOCKED_AT, lockedAt)
                .set(LOCK_FAILED_AT, null)
                .set(LOCK_ERROR, null);
        boolean locked = answer(tenantId, machineId, completable, update, MdmDeviceEventType.LOCKED, lockedAt);
        if (locked) {
            log.info("Locked machineId={} tenantId={}", machineId, tenantId);
        }
        return locked;
    }

    public boolean recordLockFailed(String tenantId, String machineId, Instant failedAt) {
        return recordLockFailed(tenantId, machineId, null, failedAt);
    }

    public boolean recordLockFailed(String tenantId, String machineId, String error, Instant failedAt) {
        Criteria pending = requestedBy(failedAt)
                .and(LOCK_STATE.path()).is(DeviceLockState.LOCK_PENDING);
        MachineUpdate update = machineUpdate()
                .set(LOCK_STATE, DeviceLockState.LOCK_FAILED)
                .set(LOCK_FAILED_AT, failedAt)
                .set(LOCK_ERROR, error);
        boolean failed = answer(tenantId, machineId, pending, update, MdmDeviceEventType.LOCK_FAILED, failedAt, error);
        if (failed) {
            log.info("Lock of machineId={} tenantId={} failed", machineId, tenantId);
        }
        return failed;
    }

    public boolean recordUnlocked(String tenantId, String machineId, Instant unlockedAt) {
        boolean cleared = clearLock(tenantId, machineId, unlockedAt,
                DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED, DeviceLockState.LOCK_FAILED);
        if (cleared) {
            log.info("Unlocked machineId={} tenantId={}", machineId, tenantId);
        }
        return cleared;
    }

    private boolean clearLock(String tenantId, String machineId, Instant at, DeviceLockState... states) {
        Criteria lock = requestedBy(at)
                .and(LOCK_STATE.path()).in(List.of(states));
        MachineUpdate update = machineUpdate().set(LOCK, null);
        return answer(tenantId, machineId, lock, update, MdmDeviceEventType.UNLOCKED, at);
    }
}
