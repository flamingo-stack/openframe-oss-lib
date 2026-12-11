package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import static com.openframe.data.service.machine.MachineFields.MDM_ENROLLMENT;
import static com.openframe.data.service.machine.MachineFields.MDM_ENROLLMENT_STATE;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceMdmEnrollmentRecorder {

    private static final String TENANT_ID_FIELD = "tenantId";

    private final MachineWriter machineWriter;

    // Written only over the state it was derived from, so a stale read cannot roll a newer state back
    public boolean record(String tenantId, String machineId, DeviceMdmEnrollmentState previousState,
                          DeviceMdmEnrollment enrollment) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        Criteria stillPrevious = Criteria.where(MDM_ENROLLMENT_STATE.path()).is(previousState);
        Criteria guard = new Criteria().andOperator(tenant, stillPrevious);
        MachineUpdate update = machineUpdate().set(MDM_ENROLLMENT, enrollment);
        boolean recorded = machineWriter.update(machineId, guard, update).isPresent();
        if (recorded) {
            log.info("MDM enrollment of machineId={} tenantId={} is now {}", machineId, tenantId, enrollment.getState());
        }
        return recorded;
    }
}
