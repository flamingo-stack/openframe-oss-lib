package com.openframe.data.service.mdm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

import static com.openframe.data.service.machine.MachineFields.LOCK;
import static com.openframe.data.service.machine.MachineFields.LOCK_LOCKED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.LOCK_STATE;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static com.openframe.data.service.mdm.MdmRequestCriteria.CLOCK_DRIFT;
import static com.openframe.data.service.mdm.MdmRequestCriteria.ofTenant;
import static com.openframe.data.service.mdm.MdmRequestCriteria.requestable;
import static com.openframe.data.service.mdm.MdmRequestCriteria.stillThisRequest;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceLockRecorder implements MdmRequestRecorder<DeviceLock> {

    private final MachineWriter machineWriter;

    @Override
    public MachineWriteResult recordRequested(String machineId, DeviceLock lock, Instant stillInFlightSince) {
        Criteria lockable = requestable(LOCK_STATE, DeviceLockState.LOCK_PENDING, LOCK_REQUESTED_AT, stillInFlightSince);
        MachineUpdate update = machineUpdate().set(LOCK, lock);
        return machineWriter.update(machineId, lockable, update)
                .orElseThrow(() -> new ConflictException("The device has changed or its lock was requested less than a minute ago"));
    }

    @Override
    public void takeBack(MachineWriteResult started) {
        Machine requested = started.after();
        String machineId = requested.getMachineId();
        String requestId = requested.getLock().getRequestId();
        DeviceLock previousLock = started.before().getLock();
        takeBack(machineId, requestId, previousLock);
    }

    public void takeBack(String machineId, String requestId, DeviceLock previousLock) {
        Criteria pending = stillThisRequest(LOCK_REQUEST_ID, requestId, LOCK_STATE, DeviceLockState.LOCK_PENDING);
        MachineUpdate update = machineUpdate().set(LOCK, previousLock);
        machineWriter.update(machineId, pending, update);
    }

    public boolean recordLocked(String tenantId, String machineId, Instant lockedAt) {
        Instant requestedUntil = lockedAt.plus(CLOCK_DRIFT);
        Criteria pending = Criteria.where(LOCK_REQUESTED_AT.path()).lte(requestedUntil)
                .and(LOCK_STATE.path()).is(DeviceLockState.LOCK_PENDING);
        Criteria alreadyCompleted = Criteria.where(LOCK_STATE.path()).is(DeviceLockState.LOCKED)
                .and(LOCK_LOCKED_AT.path()).is(lockedAt);
        Criteria completable = new Criteria().orOperator(pending, alreadyCompleted);
        MachineUpdate update = machineUpdate()
                .set(LOCK_STATE, DeviceLockState.LOCKED)
                .set(LOCK_LOCKED_AT, lockedAt);
        boolean locked = machineWriter.update(machineId, ofTenant(tenantId, completable), update).isPresent();
        if (locked) {
            log.info("Locked machineId={} tenantId={}", machineId, tenantId);
        }
        return locked;
    }

    public boolean recordLockFailed(String tenantId, String machineId, Instant failedAt) {
        boolean cleared = clearLock(tenantId, machineId, failedAt, DeviceLockState.LOCK_PENDING);
        if (cleared) {
            log.info("Lock of machineId={} tenantId={} failed", machineId, tenantId);
        }
        return cleared;
    }

    public boolean recordUnlocked(String tenantId, String machineId, Instant unlockedAt) {
        boolean cleared = clearLock(tenantId, machineId, unlockedAt, DeviceLockState.LOCK_PENDING, DeviceLockState.LOCKED);
        if (cleared) {
            log.info("Unlocked machineId={} tenantId={}", machineId, tenantId);
        }
        return cleared;
    }

    private boolean clearLock(String tenantId, String machineId, Instant at, DeviceLockState... states) {
        Instant requestedUntil = at.plus(CLOCK_DRIFT);
        Criteria lock = Criteria.where(LOCK_REQUESTED_AT.path()).lte(requestedUntil)
                .and(LOCK_STATE.path()).in(List.of(states));
        MachineUpdate update = machineUpdate().set(LOCK, null);
        return machineWriter.update(machineId, ofTenant(tenantId, lock), update).isPresent();
    }
}
