package com.openframe.data.repository.device;

import com.openframe.data.document.device.DeviceLock;
import com.openframe.data.document.device.DeviceLockState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class MdmMachineRepository {

    private static final String TENANT_ID_FIELD = "tenantId";
    private static final String MACHINE_ID_FIELD = "machineId";
    private static final String STATUS_FIELD = "status";
    private static final String UPDATED_AT_FIELD = "updatedAt";
    private static final String LOCK_FIELD = "lock";
    private static final String LOCK_REQUEST_ID_FIELD = "lock.requestId";
    private static final String LOCK_STATE_FIELD = "lock.state";
    private static final String LOCK_REQUESTED_AT_FIELD = "lock.requestedAt";
    private static final String LOCK_LOCKED_AT_FIELD = "lock.lockedAt";
    private static final String WIPE_FIELD = "wipe";
    private static final String WIPE_REQUEST_ID_FIELD = "wipe.requestId";
    private static final String WIPE_STATE_FIELD = "wipe.state";
    private static final String WIPE_REQUESTED_AT_FIELD = "wipe.requestedAt";
    private static final String WIPE_WIPED_AT_FIELD = "wipe.wipedAt";
    private static final String WIPE_ERROR_FIELD = "wipe.error";

    private final MongoTemplate mongoTemplate;

    public Optional<Machine> startLock(String machineId, DeviceLock pendingLock, Instant stillInFlightSince) {
        Criteria notPending = Criteria.where(LOCK_STATE_FIELD).ne(DeviceLockState.LOCK_PENDING);
        Criteria noLongerInFlight = Criteria.where(LOCK_REQUESTED_AT_FIELD).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria lockable = new Criteria().andOperator(connectedMachine(machineId), noRequestInFlight);
        Instant requestedAt = pendingLock.getRequestedAt();
        Update update = new Update().set(LOCK_FIELD, pendingLock).set(UPDATED_AT_FIELD, requestedAt);
        return start(lockable, update);
    }

    public void takeBackLock(String machineId, String requestId, DeviceLock previousLock) {
        Criteria stillThisRequest = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(LOCK_REQUEST_ID_FIELD).is(requestId)
                .and(LOCK_STATE_FIELD).is(DeviceLockState.LOCK_PENDING);
        takeBack(stillThisRequest, LOCK_FIELD, previousLock);
    }

    public Optional<Machine> completeLock(String tenantId, String machineId, Instant lockedAt, Instant requestedUntil) {
        Criteria pending = Criteria.where(LOCK_REQUESTED_AT_FIELD).lte(requestedUntil)
                .and(LOCK_STATE_FIELD).is(DeviceLockState.LOCK_PENDING);
        Criteria alreadyCompleted = Criteria.where(LOCK_STATE_FIELD).is(DeviceLockState.LOCKED)
                .and(LOCK_LOCKED_AT_FIELD).is(lockedAt);
        Criteria completable = new Criteria().orOperator(pending, alreadyCompleted);
        Update update = new Update()
                .set(LOCK_STATE_FIELD, DeviceLockState.LOCKED)
                .set(LOCK_LOCKED_AT_FIELD, lockedAt);
        return finish(tenantId, machineId, completable, update);
    }

    public Optional<Machine> clearLock(String tenantId, String machineId, Collection<DeviceLockState> states,
                                       Instant requestedUntil) {
        Criteria lock = Criteria.where(LOCK_REQUESTED_AT_FIELD).lte(requestedUntil)
                .and(LOCK_STATE_FIELD).in(states);
        Update update = new Update().unset(LOCK_FIELD);
        return finish(tenantId, machineId, lock, update);
    }

    public Optional<Machine> startWipe(String machineId, DeviceWipe pendingWipe, Instant stillInFlightSince) {
        Criteria notPending = Criteria.where(WIPE_STATE_FIELD).ne(DeviceWipeState.WIPE_PENDING);
        Criteria noLongerInFlight = Criteria.where(WIPE_REQUESTED_AT_FIELD).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria wipeable = new Criteria().andOperator(connectedMachine(machineId), noRequestInFlight);
        Instant requestedAt = pendingWipe.getRequestedAt();
        Update update = new Update().set(WIPE_FIELD, pendingWipe).set(UPDATED_AT_FIELD, requestedAt);
        return start(wipeable, update);
    }

    public void takeBackWipe(String machineId, String requestId, DeviceWipe previousWipe) {
        Criteria stillThisRequest = Criteria.where(MACHINE_ID_FIELD).is(machineId)
                .and(WIPE_REQUEST_ID_FIELD).is(requestId)
                .and(WIPE_STATE_FIELD).is(DeviceWipeState.WIPE_PENDING);
        takeBack(stillThisRequest, WIPE_FIELD, previousWipe);
    }

    public Optional<Machine> completeWipe(String tenantId, String machineId, Instant wipedAt, Instant requestedUntil) {
        Criteria unfinished = wipeRequestedUntil(requestedUntil)
                .and(WIPE_STATE_FIELD).in(DeviceWipeState.WIPE_PENDING, DeviceWipeState.FAILED);
        Criteria alreadyCompleted = Criteria.where(WIPE_STATE_FIELD).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT_FIELD).is(wipedAt);
        Criteria completable = new Criteria().orOperator(unfinished, alreadyCompleted);
        Update update = new Update()
                .set(WIPE_STATE_FIELD, DeviceWipeState.WIPED)
                .set(WIPE_WIPED_AT_FIELD, wipedAt)
                .unset(WIPE_ERROR_FIELD);
        return finish(tenantId, machineId, completable, update);
    }

    public Optional<Machine> failWipe(String tenantId, String machineId, String error, Instant requestedUntil) {
        Criteria pending = wipeRequestedUntil(requestedUntil)
                .and(WIPE_STATE_FIELD).is(DeviceWipeState.WIPE_PENDING);
        Update update = new Update()
                .set(WIPE_STATE_FIELD, DeviceWipeState.FAILED)
                .set(WIPE_ERROR_FIELD, error);
        return finish(tenantId, machineId, pending, update);
    }

    private static Criteria connectedMachine(String machineId) {
        return Criteria.where(MACHINE_ID_FIELD).is(machineId).and(STATUS_FIELD).in(DeviceStatus.CONNECTED);
    }

    private static Criteria wipeRequestedUntil(Instant requestedUntil) {
        return Criteria.where(WIPE_REQUESTED_AT_FIELD).lte(requestedUntil);
    }

    private Optional<Machine> start(Criteria startable, Update update) {
        Query query = new Query(startable);
        FindAndModifyOptions returnOld = FindAndModifyOptions.options().returnNew(false);
        Machine before = mongoTemplate.findAndModify(query, update, returnOld, Machine.class);
        return Optional.ofNullable(before);
    }

    private void takeBack(Criteria stillThisRequest, String field, Object previous) {
        Query query = new Query(stillThisRequest);
        Instant now = Instant.now();
        Update update = new Update().set(field, previous).set(UPDATED_AT_FIELD, now);
        mongoTemplate.updateFirst(query, update, Machine.class);
    }

    private Optional<Machine> finish(String tenantId, String machineId, Criteria action, Update update) {
        Criteria machine = Criteria.where(TENANT_ID_FIELD).is(tenantId).and(MACHINE_ID_FIELD).is(machineId);
        Criteria machineWithAction = new Criteria().andOperator(machine, action);
        Query query = new Query(machineWithAction);
        Instant now = Instant.now();
        update.set(UPDATED_AT_FIELD, now);
        FindAndModifyOptions returnNew = FindAndModifyOptions.options().returnNew(true);
        Machine finished = mongoTemplate.findAndModify(query, update, returnNew, Machine.class);
        return Optional.ofNullable(finished);
    }
}
