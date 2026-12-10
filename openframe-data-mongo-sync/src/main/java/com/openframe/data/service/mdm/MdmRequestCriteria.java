package com.openframe.data.service.mdm;

import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.service.machine.MachineField;
import org.springframework.data.mongodb.core.query.Criteria;

import java.time.Duration;
import java.time.Instant;

import static com.openframe.data.service.machine.MachineFields.STATUS;

final class MdmRequestCriteria {

    static final Duration CLOCK_DRIFT = Duration.ofSeconds(5);

    private static final String TENANT_ID_FIELD = "tenantId";

    private MdmRequestCriteria() {
    }

    static <S> Criteria requestable(MachineField<S> state, S pending, MachineField<Instant> requestedAt,
                                    Instant stillInFlightSince) {
        Criteria connected = Criteria.where(STATUS.path()).in(DeviceStatus.CONNECTED);
        Criteria notPending = Criteria.where(state.path()).ne(pending);
        Criteria noLongerInFlight = Criteria.where(requestedAt.path()).lt(stillInFlightSince);
        Criteria noRequestInFlight = new Criteria().orOperator(notPending, noLongerInFlight);
        return new Criteria().andOperator(connected, noRequestInFlight);
    }

    static <S> Criteria stillThisRequest(MachineField<String> requestIdField, String requestId, MachineField<S> state,
                                         S pending) {
        return Criteria.where(requestIdField.path()).is(requestId)
                .and(state.path()).is(pending);
    }

    static Criteria ofTenant(String tenantId, Criteria request) {
        Criteria tenant = Criteria.where(TENANT_ID_FIELD).is(tenantId);
        return new Criteria().andOperator(tenant, request);
    }
}
