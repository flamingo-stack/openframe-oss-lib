package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceWipe;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.time.Instant;

import static com.openframe.data.service.machine.MachineFields.WIPE;
import static com.openframe.data.service.machine.MachineFields.WIPE_ERROR;
import static com.openframe.data.service.machine.MachineFields.WIPE_FAILED_AT;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUESTED_AT;
import static com.openframe.data.service.machine.MachineFields.WIPE_REQUEST_ID;
import static com.openframe.data.service.machine.MachineFields.WIPE_STATE;
import static com.openframe.data.service.machine.MachineFields.WIPE_WIPED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
public class DeviceWipeRecorder extends MdmRequestRecorder<DeviceWipe> {

    private final DeletedMachineCleanup machineCleanup;

    public DeviceWipeRecorder(MachineWriter machineWriter, MdmDeviceEventRecorder eventRecorder,
                              DeletedMachineCleanup machineCleanup) {
        super(machineWriter, eventRecorder, new MdmRequestFields<>("wipe", WIPE, WIPE_REQUEST_ID, WIPE_REQUESTED_AT,
                WIPE_STATE, DeviceWipeState.WIPE_PENDING, MdmDeviceEventType.WIPE_SENT));
        this.machineCleanup = machineCleanup;
    }

    @Override
    protected DeviceWipe requestOf(Machine machine) {
        return machine.getWipe();
    }

    public boolean recordWiped(String tenantId, String machineId, Instant wipedAt) {
        Criteria unfinished = requestedBy(wipedAt)
                .and(WIPE_STATE.path()).in(DeviceWipeState.WIPE_PENDING, DeviceWipeState.FAILED);
        Criteria alreadyCompleted = Criteria.where(WIPE_STATE.path()).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT.path()).is(wipedAt);
        Criteria completable = new Criteria().orOperator(unfinished, alreadyCompleted);
        MachineUpdate update = machineUpdate()
                .set(WIPE_STATE, DeviceWipeState.WIPED)
                .set(WIPE_WIPED_AT, wipedAt)
                .set(WIPE_FAILED_AT, null)
                .set(WIPE_ERROR, null);
        boolean wiped = answer(tenantId, machineId, completable, update, MdmDeviceEventType.WIPED, wipedAt, null);
        if (wiped) {
            machineCleanup.cleanUpWipedMachine(tenantId, machineId);
            log.info("Wiped machineId={} tenantId={}", machineId, tenantId);
        }
        return wiped;
    }

    public boolean recordFailed(String tenantId, String machineId, String error, Instant failedAt) {
        Criteria pending = requestedBy(failedAt)
                .and(WIPE_STATE.path()).is(DeviceWipeState.WIPE_PENDING);
        MachineUpdate update = machineUpdate()
                .set(WIPE_STATE, DeviceWipeState.FAILED)
                .set(WIPE_FAILED_AT, failedAt)
                .set(WIPE_ERROR, error);
        boolean failed = answer(tenantId, machineId, pending, update, MdmDeviceEventType.WIPE_FAILED, failedAt, error);
        if (failed) {
            log.info("Wipe of machineId={} tenantId={} failed: {}", machineId, tenantId, error);
        }
        return failed;
    }
}
