package com.openframe.data.service.mdm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.service.machine.MachineFields.WIPE;
import static com.openframe.data.service.machine.MachineFields.WIPE_ERROR;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.WIPE_STATE;
import static com.openframe.data.service.machine.MachineFields.WIPE_WIPED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;
import static com.openframe.data.service.mdm.MdmRequestCriteria.CLOCK_DRIFT;
import static com.openframe.data.service.mdm.MdmRequestCriteria.ofTenant;
import static com.openframe.data.service.mdm.MdmRequestCriteria.requestable;
import static com.openframe.data.service.mdm.MdmRequestCriteria.stillThisRequest;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceWipeRecorder implements MdmRequestRecorder<DeviceWipe> {

    private final MachineWriter machineWriter;
    private final DeletedMachineCleanup machineCleanup;

    @Override
    public MachineWriteResult recordRequested(String machineId, DeviceWipe wipe, Instant stillInFlightSince) {
        Criteria wipeable = requestable(WIPE_STATE, DeviceWipeState.WIPE_PENDING, WIPE_REQUESTED_AT, stillInFlightSince);
        MachineUpdate update = machineUpdate().set(WIPE, wipe);
        return machineWriter.update(machineId, wipeable, update)
                .orElseThrow(() -> new ConflictException("The device has changed or its wipe was requested less than a minute ago"));
    }

    @Override
    public void takeBack(MachineWriteResult started) {
        Machine requested = started.after();
        String machineId = requested.getMachineId();
        String requestId = requested.getWipe().getRequestId();
        DeviceWipe previousWipe = started.before().getWipe();
        takeBack(machineId, requestId, previousWipe);
    }

    public void takeBack(String machineId, String requestId, DeviceWipe previousWipe) {
        Criteria pending = stillThisRequest(WIPE_REQUEST_ID, requestId, WIPE_STATE, DeviceWipeState.WIPE_PENDING);
        MachineUpdate update = machineUpdate().set(WIPE, previousWipe);
        machineWriter.update(machineId, pending, update);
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
}
