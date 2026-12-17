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
        MdmDeviceEventEntry sent = event(fields.sent(), request.getRequestedAt());
        sent.setByUserId(request.getRequestedBy());
        sentDetail(request).ifPresent(sent::setDetail);
        record(sent, started.after().getTenantId(), machineId, request);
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

    protected Optional<String> sentDetail(R request) {
        return Optional.empty();
    }

    protected Criteria requestedBy(Instant answeredAt) {
        return fields.requestedBy(answeredAt);
    }

    protected boolean answer(String tenantId, String machineId, Criteria request, MachineUpdate update,
                             MdmDeviceEventType step, Instant at) {
        return answer(tenantId, machineId, request, update, event(step, at));
    }

    protected boolean answer(String tenantId, String machineId, Criteria request, MachineUpdate update,
                             MdmDeviceEventType step, Instant at, String detail) {
        MdmDeviceEventEntry event = event(step, at);
        event.setDetail(detail);
        return answer(tenantId, machineId, request, update, event);
    }

    private boolean answer(String tenantId, String machineId, Criteria request, MachineUpdate update,
                           MdmDeviceEventEntry event) {
        Criteria guard = new Criteria().andOperator(Criteria.where(TENANT_ID_FIELD).is(tenantId), request);
        return machineWriter.update(machineId, guard, update)
                .map(written -> record(event, tenantId, machineId, requestOf(written.before())))
                .orElse(false);
    }

    private static MdmDeviceEventEntry event(MdmDeviceEventType step, Instant at) {
        return MdmDeviceEventEntry.builder().type(step).at(at).build();
    }

    private boolean record(MdmDeviceEventEntry event, String tenantId, String machineId, R request) {
        event.setId(requestStepId(request.getRequestId(), event.getType()));
        event.setTenantId(tenantId);
        event.setMachineId(machineId);
        eventRecorder.record(event);
        return true;
    }
}
