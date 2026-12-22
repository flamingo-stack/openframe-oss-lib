package com.openframe.delivery.audit;

import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.model.audit.AuditEntry;

import java.util.Map;

import static com.openframe.data.document.audit.AuditAction.DEVICE_DELIVERY_END;
import static com.openframe.data.document.audit.AuditDetailKey.DELIVERY_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.REQUEST_ID;

public final class DeliveryAuditEntries {

    private DeliveryAuditEntries() {
    }

    public static AuditEntry endOf(DeliveryType type, String targetId, String machineId, String tenantId,
                                   AuditOutcome outcome, String reason) {
        return AuditEntry.builder()
                .action(DEVICE_DELIVERY_END)
                .outcome(outcome)
                .reason(reason)
                .tenantId(tenantId)
                .targetId(machineId)
                .details(detailsOf(type, targetId))
                .build();
    }

    static Map<String, Object> detailsOf(DeliveryType type, String targetId) {
        return Map.of(
                DELIVERY_TYPE.getKey(), type,
                REQUEST_ID.getKey(), targetId);
    }
}
