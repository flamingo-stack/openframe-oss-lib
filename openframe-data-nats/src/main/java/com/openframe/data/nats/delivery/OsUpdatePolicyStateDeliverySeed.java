package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class OsUpdatePolicyStateDeliverySeed implements DeliverySeed {

    private final String machineId;
    private final boolean autoUpdateByPolicy;

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_POLICY_STATE;
    }

    // WARNING: the same for every state of the device: a newer state takes the row of the one not delivered yet, and
    // the agent compares the sequences of one target only.
    @Override
    public String getTargetId() {
        return machineId;
    }
}
