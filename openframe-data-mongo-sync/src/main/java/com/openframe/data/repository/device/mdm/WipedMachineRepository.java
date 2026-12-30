package com.openframe.data.repository.device.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceWipeState;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;

import static com.openframe.data.service.machine.MachineFields.STATUS;
import static com.openframe.data.service.machine.MachineFields.WIPE_STATE;
import static com.openframe.data.service.machine.MachineFields.WIPE_WIPED_AT;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Repository
@RequiredArgsConstructor
public class WipedMachineRepository {

    private static final String TENANT_ID = "tenantId";

    private final MachineWriter machineWriter;

    public boolean markWiped(String tenantId, String machineId, Instant wipedAt, Collection<DeviceStatus> keptStatuses) {
        Criteria stillWiped = Criteria.where(TENANT_ID).is(tenantId)
                .and(WIPE_STATE.path()).is(DeviceWipeState.WIPED)
                .and(WIPE_WIPED_AT.path()).is(wipedAt)
                .and(STATUS.path()).nin(keptStatuses);
        return machineWriter.update(machineId, stillWiped, machineUpdate().set(STATUS, DeviceStatus.WIPED)).isPresent();
    }
}
