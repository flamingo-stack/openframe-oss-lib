package com.openframe.data.service.rmm;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.openframe.data.service.machine.MachineFields.LOCK;
import static com.openframe.data.service.machine.MachineFields.LOCK_LOCKED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.LOCK_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.LOCK_STATE;
import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceLockRecorder {

    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);
    private static final String TENANT_ID_FIELD = "tenantId";

    private final MachineWriter machineWriter;

    public Optional<MachineWriteResult> recordRequested(String machineId, DeviceLock lock, Instant stillInFlightSince) {
        Criteria connected = Criteria.where(STATUS.path()).in(DeviceStatus.CONNECTED);
        Criteria notPending = Criteria.where(LOCK_STATE.path()).ne(DeviceLockState.LOCK_PENDING);
        Criteria noLongerInFlight = Criteria.where(LOCK_REQUESTED_AT.path()).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria lockable = new Criteria().andOperator(connected, noRequestInFlight);
        MachineUpdate update = machineUpdate().set(LOCK, lock);
        return machineWriter.update(machineId, lockable, update);
    }

    public void takeBack(String machineId, String requestId, DeviceLock previousLock) {
        Criteria stillThisRequest = Criteria.where(LOCK_REQUEST_ID.path()).is(requestId)
                .and(LOCK_STATE.path()).is(DeviceLockState.LOCK_PENDING);
        MachineUpdate update = machineUpdate().set(LOCK, previousLock);
        machineWriter.update(machineId, stillThisRequest, update);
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

    private static Criteria ofTenant(String tenantId, Criteria lock) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        return new Criteria().andOperator(tenant, lock);
    }
}
