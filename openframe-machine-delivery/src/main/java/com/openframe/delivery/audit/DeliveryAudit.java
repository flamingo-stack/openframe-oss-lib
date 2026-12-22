package com.openframe.delivery.audit;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.delivery.MachineDeliveryRollout;
import com.openframe.data.document.device.Machine;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.delivery.track.DeliveryId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static com.openframe.data.document.audit.AuditAction.DEVICE_DELIVERY_RUN;
import static com.openframe.data.document.audit.AuditSystemActor.DELIVERY_ROLLOUT;
import static com.openframe.data.document.audit.AuditSystemActor.DELIVERY_SWEEP;
import static com.openframe.data.document.delivery.DeliveryType.OS_UPDATE_INSTALL;
import static com.openframe.data.document.delivery.DeliveryType.OS_UPDATE_RESTART;
import static com.openframe.data.document.delivery.DeliveryType.PACKAGE_ADOPT;
import static com.openframe.data.document.delivery.DeliveryType.PACKAGE_UPDATE;
import static com.openframe.data.document.delivery.DeliveryType.REMOTE_ACCESS_REQUEST;
import static com.openframe.data.document.delivery.DeliveryType.SCRIPT_SCHEDULE;

@Component
@RequiredArgsConstructor
public class DeliveryAudit {

    private static final Set<DeliveryType> TYPES_WITH_OWN_RESULT_EVENT =
            Set.of(SCRIPT_SCHEDULE, PACKAGE_UPDATE, PACKAGE_ADOPT, REMOTE_ACCESS_REQUEST);

    public static final String NOT_SUPPORTED = "the device does not support this command";

    private final AuditRecorder auditRecorder;
    private final AuditedMethodRunner auditedMethodRunner;
    private final DeliveryFailureReason deliveryFailureReason;

    public String parentEventId() {
        return auditRecorder.parentEventId();
    }

    public String rootEventId() {
        return auditRecorder.rootEventId();
    }

    public void runDelivery(MachineDeliveryRollout rollout, Machine machine, BooleanSupplier work) {
        DeliveryType type = rollout.getType();
        String targetId = rollout.getTargetId();
        String machineId = machine.getMachineId();
        AuditCall auditCall = AuditCall.of(DEVICE_DELIVERY_RUN, machineId, DeliveryAuditEntries.detailsOf(type, targetId))
                .withCompare(false)
                .withStoreIf(Boolean.TRUE::equals)
                .withTenantIdOf(_ -> rollout.getTenantId());
        AuditContext rolloutContext = auditRecorder.context(AuditActor.system(DELIVERY_ROLLOUT))
                .withParent(rollout.getParentEventId(), rollout.getRootEventId());
        String deliveryId = DeliveryId.of(type, targetId, machineId);
        auditRecorder.runInContext(rolloutContext, () -> auditRecorder.runAsSystemJob(deliveryId,
                () -> auditedMethodRunner.run(auditCall, work::getAsBoolean)));
    }

    public void recordDone(MachineDelivery delivery, String error) {
        if (delivery.getType() == OS_UPDATE_INSTALL) {
            return;
        }
        if (error == null) {
            recordEnd(delivery, deviceOf(delivery), AuditOutcome.SUCCESS, null);
        } else {
            recordEnd(delivery, deviceOf(delivery), AuditOutcome.REFUSED, NOT_SUPPORTED);
        }
    }

    private static AuditActor deviceOf(MachineDelivery delivery) {
        return AuditActor.fromAgent(delivery.getMachineId(), List.of(), delivery.getTenantId());
    }

    private void recordEnd(MachineDelivery delivery, AuditActor actor, AuditOutcome outcome, String reason) {
        DeliveryType type = delivery.getType();
        if (TYPES_WITH_OWN_RESULT_EVENT.contains(type) || isRestartPrompt(delivery)) {
            return;
        }
        AuditEntry entry = DeliveryAuditEntries.endOf(type, delivery.getTargetId(), delivery.getMachineId(),
                delivery.getTenantId(), outcome, reason);
        AuditContext deliveryContext = auditRecorder.context(actor)
                .withParent(delivery.getParentEventId(), delivery.getRootEventId());
        auditRecorder.record(entry, deliveryContext);
    }

    private static boolean isRestartPrompt(MachineDelivery delivery) {
        return delivery.getType() == OS_UPDATE_RESTART && delivery.getParentEventId() == null;
    }

    public void recordReportedFailure(MachineDelivery delivery) {
        String reason = deliveryFailureReason.of(DeliveryFailure.AGENT_ERROR, delivery.getType());
        recordEnd(delivery, deviceOf(delivery), AuditOutcome.FAILURE, reason);
    }

    public void recordGivenUp(MachineDelivery delivery) {
        String reason = deliveryFailureReason.of(delivery.getFailure(), delivery.getType());
        recordEnd(delivery, AuditActor.system(DELIVERY_SWEEP), AuditOutcome.FAILURE, reason);
    }
}
