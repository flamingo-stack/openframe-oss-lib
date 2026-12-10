package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMessage;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static java.lang.String.format;

// The agent restarts Windows to finish the installed updates: Restart Now, the notice asked again and the restart at
// the deadline.
// WARNING: Restart Now is never held for an offline device: a restart that arrives hours later would surprise its
// user. The notice and the restart at the deadline wait for the device.
@Component
@ConditionalOnProperty("spring.cloud.stream.enabled")
public class OsUpdateRestartDeliverySpec implements DeliverySpec<OsUpdateRestartDeliverySeed, OsUpdateRestartMessage> {

    private static final String SUBJECT_TEMPLATE = "machine.%s.os-update-restart";

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_RESTART;
    }

    @Override
    public Class<OsUpdateRestartMessage> getPayloadClass() {
        return OsUpdateRestartMessage.class;
    }

    @Override
    public DeliveryRequest<OsUpdateRestartMessage> request(OsUpdateRestartDeliverySeed seed) {
        OsUpdateRestartMessage message = OsUpdateRestartMessage.builder()
                .requestId(seed.getRequestId())
                .mode(seed.getMode())
                .countdownSeconds(seed.getCountdownSeconds())
                .build();
        DeliveryOfflineBehavior offlineBehavior = isRestartNow(seed)
                ? DeliveryOfflineBehavior.SKIP
                : DeliveryOfflineBehavior.RETRY_ON_RECONNECT;
        return DeliveryRequest.<OsUpdateRestartMessage>builder()
                .type(DeliveryType.OS_UPDATE_RESTART)
                .targetId(seed.getTargetId())
                .machineId(seed.getMachineId())
                .payload(message)
                .offlineBehavior(offlineBehavior)
                .build();
    }

    @Override
    public String subject(String machineId) {
        return format(SUBJECT_TEMPLATE, machineId);
    }

    private static boolean isRestartNow(OsUpdateRestartDeliverySeed seed) {
        boolean force = seed.getMode() == OsUpdateRestartMode.FORCE;
        return force && !seed.isDeadline();
    }
}
