package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdatePolicyStateMessage;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import static java.lang.String.format;

// A state, not a command: the agent keeps the one with the highest sequence.
@Component
@ConditionalOnProperty("spring.cloud.stream.enabled")
public class OsUpdatePolicyStateDeliverySpec
        implements DeliverySpec<OsUpdatePolicyStateDeliverySeed, OsUpdatePolicyStateMessage> {

    private static final String SUBJECT_TEMPLATE = "machine.%s.os-update-policy-state";

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_POLICY_STATE;
    }

    @Override
    public Class<OsUpdatePolicyStateMessage> getPayloadClass() {
        return OsUpdatePolicyStateMessage.class;
    }

    @Override
    public DeliveryRequest<OsUpdatePolicyStateMessage> request(OsUpdatePolicyStateDeliverySeed seed) {
        OsUpdatePolicyStateMessage message = OsUpdatePolicyStateMessage.builder()
                .autoUpdateByPolicy(seed.isAutoUpdateByPolicy())
                .build();
        return DeliveryRequest.<OsUpdatePolicyStateMessage>builder()
                .type(DeliveryType.OS_UPDATE_POLICY_STATE)
                .targetId(seed.getTargetId())
                .machineId(seed.getMachineId())
                .payload(message)
                .build();
    }

    @Override
    public String subject(String machineId) {
        return format(SUBJECT_TEMPLATE, machineId);
    }
}
