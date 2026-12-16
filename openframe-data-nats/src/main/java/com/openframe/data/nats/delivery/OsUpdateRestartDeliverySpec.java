package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMessage;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static java.lang.String.format;

// The agent restarts Windows to finish the installed updates: Restart Now, the prompt asked again and the restart at
// the deadline. Whether a command waits for an offline device is the sender's.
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
                .validUntil(seed.getValidUntil())
                .build();
        return DeliveryRequest.<OsUpdateRestartMessage>builder()
                .type(DeliveryType.OS_UPDATE_RESTART)
                .targetId(seed.getTargetId())
                .machineId(seed.getMachineId())
                .payload(message)
                .offlineBehavior(seed.getOfflineBehavior())
                .reconnectWindowSeconds(seed.getReconnectWindowSeconds())
                .build();
    }

    @Override
    public String subject(String machineId) {
        return format(SUBJECT_TEMPLATE, machineId);
    }
}
