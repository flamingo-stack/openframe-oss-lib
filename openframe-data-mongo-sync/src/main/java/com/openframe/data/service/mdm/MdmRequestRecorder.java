package com.openframe.data.service.mdm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MdmRequest;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;

import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

public abstract class MdmRequestRecorder<R extends MdmRequest> {

    private static final String TENANT_ID_FIELD = "tenantId";

    private final MachineWriter machineWriter;
    private final MdmRequestFields<R, ?> fields;

    MdmRequestRecorder(MachineWriter machineWriter, MdmRequestFields<R, ?> fields) {
        this.machineWriter = machineWriter;
        this.fields = fields;
    }

    public MachineWriteResult recordRequested(String machineId, R request, Instant stillInFlightSince) {
        MachineUpdate update = machineUpdate().set(fields.request(), request);
        return machineWriter.update(machineId, fields.requestable(stillInFlightSince), update)
                .orElseThrow(() -> new ConflictException(
                        "The device has changed or its " + fields.name() + " was requested less than a minute ago"));
    }

    public void takeBack(MachineWriteResult started) {
        Machine requested = started.after();
        String requestId = requestOf(requested).getRequestId();
        R previous = requestOf(started.before());
        takeBack(requested.getMachineId(), requestId, previous);
    }

    public void takeBack(String machineId, String requestId, R previous) {
        MachineUpdate update = machineUpdate().set(fields.request(), previous);
        machineWriter.update(machineId, fields.stillThisRequest(requestId), update);
    }

    protected abstract R requestOf(Machine machine);

    protected Criteria requestedBy(Instant answeredAt) {
        return fields.requestedBy(answeredAt);
    }

    protected boolean updateOfTenant(String tenantId, String machineId, Criteria request, MachineUpdate update) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        Criteria guard = new Criteria().andOperator(tenant, request);
        return machineWriter.update(machineId, guard, update).isPresent();
    }
}
