package com.openframe.data.service.rmm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineFields.WIPE;
import static com.openframe.data.service.machine.MachineFields.WIPE_ERROR;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.WIPE_STATE;
import static com.openframe.data.service.machine.MachineFields.WIPE_WIPED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceWipeRecorder {

    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);
    private static final String TENANT_ID_FIELD = "tenantId";

    private final MachineWriter machineWriter;
    private final DeletedMachineCleanup machineCleanup;

    public Optional<MachineWriteResult> recordRequested(String machineId, DeviceWipe wipe, Instant stillInFlightSince) {
        Criteria connected = Criteria.where(STATUS.path()).in(DeviceStatus.CONNECTED);
        Criteria notPending = Criteria.where(WIPE_STATE.path()).ne(DeviceWipeState.WIPE_PENDING);
        Criteria noLongerInFlight = Criteria.where(WIPE_REQUESTED_AT.path()).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        Criteria wipeable = new Criteria().andOperator(connected, noRequestInFlight);
        MachineUpdate update = machineUpdate().set(WIPE, wipe);
        return machineWriter.update(machineId, wipeable, update);
    }

    public void takeBack(String machineId, String requestId, DeviceWipe previousWipe) {
        Criteria stillThisRequest = Criteria.where(WIPE_REQUEST_ID.path()).is(requestId)
                .and(WIPE_STATE.path()).is(DeviceWipeState.WIPE_PENDING);
        MachineUpdate update = machineUpdate().set(WIPE, previousWipe);
        machineWriter.update(machineId, stillThisRequest, update);
    }

    public boolean recordWiped(String tenantId, String machineId, Instant wipedAt) {
        Instant requestedUntil = wipedAt.plus(CLOCK_DRIFT);
        Criteria unfinished = Criteria.where(WIPE_REQUESTED_AT.path()).lte(requestedUntil)
                .and(WIPE_STATE.path()).in(DeviceWipeState.WIPE_PENDING, DeviceWipeState.FAILED);
        Criteria alreadyCompleted = Criteria.where(WIPE_STATE.path()).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT.path()).is(wipedAt);
        Criteria completable = new Criteria().orOperator(unfinished, alreadyCompleted);
        MachineUpdate update = machineUpdate()
                .set(WIPE_STATE, DeviceWipeState.WIPED)
                .set(WIPE_WIPED_AT, wipedAt)
                .set(WIPE_ERROR, null);
        boolean wiped = machineWriter.update(machineId, ofTenant(tenantId, completable), update).isPresent();
        if (wiped) {
            machineCleanup.cleanUpWipedMachine(tenantId, machineId);
            log.info("Wiped machineId={} tenantId={}", machineId, tenantId);
        }
        return wiped;
    }

    public boolean recordFailed(String tenantId, String machineId, String error, Instant failedAt) {
        Instant requestedUntil = failedAt.plus(CLOCK_DRIFT);
        Criteria pending = Criteria.where(WIPE_REQUESTED_AT.path()).lte(requestedUntil)
                .and(WIPE_STATE.path()).is(DeviceWipeState.WIPE_PENDING);
        MachineUpdate update = machineUpdate()
                .set(WIPE_STATE, DeviceWipeState.FAILED)
                .set(WIPE_ERROR, error);
        boolean failed = machineWriter.update(machineId, ofTenant(tenantId, pending), update).isPresent();
        if (failed) {
            log.info("Wipe of machineId={} tenantId={} failed: {}", machineId, tenantId, error);
        }
        return failed;
    }

    private static Criteria ofTenant(String tenantId, Criteria wipe) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        return new Criteria().andOperator(tenant, wipe);
    }
}
