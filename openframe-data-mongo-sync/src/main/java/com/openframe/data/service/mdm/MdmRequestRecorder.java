package com.openframe.data.service.mdm;

import com.openframe.core.exception.ConflictException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.MdmRequest;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineUpdate;
import com.openframe.data.service.machine.MachineWriteResult;
import com.openframe.data.service.machine.MachineWriter;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Instant;
import java.util.Optional;

import static com.openframe.data.document.mdm.MdmDeviceEventEntry.requestStepId;
import static com.openframe.data.service.machine.MachineUpdate.machineUpdate;

public abstract class MdmRequestRecorder<R extends MdmRequest> {

    private static final String TENANT_ID_FIELD = "tenantId";

    private final MachineWriter machineWriter;
    private final MdmDeviceEventRecorder eventRecorder;
    private final MdmRequestFields<R, ?> fields;

    MdmRequestRecorder(MachineWriter machineWriter, MdmDeviceEventRecorder eventRecorder,
                       MdmRequestFields<R, ?> fields) {
        this.machineWriter = machineWriter;
        this.eventRecorder = eventRecorder;
        this.fields = fields;
    }

    public MachineWriteResult recordRequested(String machineId, R request, Instant stillInFlightSince) {
        MachineUpdate update = machineUpdate().set(fields.request(), request);
        MachineWriteResult started = machineWriter.update(machineId, fields.requestable(stillInFlightSince), update)
                .orElseThrow(() -> new ConflictException(
                        "The device has changed or its " + fields.name() + " was requested less than a minute ago"));
        String tenantId = started.after().getTenantId();
        recordStep(tenantId, machineId, request, fields.sent(), request.getRequestedAt(), request.getRequestedBy(),
                sentDetail(request));
        return started;
    }

    public void takeBack(MachineWriteResult started) {
        Machine requested = started.after();
        String requestId = requestOf(requested).getRequestId();
        R previous = requestOf(started.before());
        takeBack(requested.getMachineId(), requestId, previous);
        eventRecorder.forget(requested.getTenantId(), requestStepId(requestId, fields.sent()));
    }

    public void takeBack(String machineId, String requestId, R previous) {
        MachineUpdate update = machineUpdate().set(fields.request(), previous);
        machineWriter.update(machineId, fields.stillThisRequest(requestId), update);
    }

    protected abstract R requestOf(Machine machine);

    protected String sentDetail(R request) {
        return null;
    }

    protected Criteria requestedBy(Instant answeredAt) {
        return fields.requestedBy(answeredAt);
    }

    protected boolean answer(String tenantId, String machineId, Criteria request, MachineUpdate update,
                             MdmDeviceEventType step, Instant at, String detail) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        Criteria guard = new Criteria().andOperator(tenant, request);
        Optional<MachineWriteResult> written = machineWriter.update(machineId, guard, update);
        if (written.isEmpty()) {
            return false;
        }
        R answered = requestOf(written.get().before());
        recordStep(tenantId, machineId, answered, step, at, null, detail);
        return true;
    }

    private void recordStep(String tenantId, String machineId, R request, MdmDeviceEventType step, Instant at,
                            String byUserId, String detail) {
        MdmDeviceEventEntry event = MdmDeviceEventEntry.builder()
                .id(requestStepId(request.getRequestId(), step))
                .tenantId(tenantId)
                .machineId(machineId)
                .type(step)
                .at(at)
                .byUserId(byUserId)
                .detail(detail)
                .build();
        eventRecorder.record(event);
    }
}
