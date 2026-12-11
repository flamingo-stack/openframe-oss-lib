package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class OsUpdateScanDeliverySeed implements DeliverySeed {

    private final String machineId;
    private final String requestId;

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_SCAN;
    }

    @Override
    public String getTargetId() {
        return requestId;
    }
}
