package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class OsUpdateRestartDeliverySeed implements DeliverySeed {

    private final String machineId;
    private final String requestId;
    private final OsUpdateRestartMode mode;
    // Null = the restart starts at once.
    private final Integer countdownSeconds;
    private final DeliveryOfflineBehavior offlineBehavior;

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_RESTART;
    }

    @Override
    public String getTargetId() {
        return requestId;
    }
}
