package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.MdmRequest;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.service.machine.MachineField;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Duration;
import java.time.Instant;

import static com.openframe.data.service.machine.MachineFields.STATUS;

record MdmRequestFields<R extends MdmRequest, S>(String name,
                                                 MachineField<R> request,
                                                 MachineField<String> requestId,
                                                 MachineField<Instant> requestedAt,
                                                 MachineField<S> state,
                                                 S pending,
                                                 MdmDeviceEventType sent) {

    private static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    Criteria requestable(Instant stillInFlightSince) {
        Criteria connected = Criteria.where(STATUS.path()).in(DeviceStatus.CONNECTED);
        Criteria notPending = Criteria.where(state.path()).ne(pending);
        Criteria noLongerInFlight = Criteria.where(requestedAt.path()).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        return new Criteria().andOperator(connected, noRequestInFlight);
    }

    Criteria stillThisRequest(String id) {
        return Criteria.where(requestId.path()).is(id)
                .and(state.path()).is(pending);
    }

    Criteria requestedBy(Instant answeredAt) {
        Instant requestedUntil = answeredAt.plus(CLOCK_DRIFT);
        return Criteria.where(requestedAt.path()).lte(requestedUntil);
    }
}
