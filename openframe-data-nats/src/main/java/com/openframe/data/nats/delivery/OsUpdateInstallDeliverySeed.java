package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.List;

@Getter
@Builder
public class OsUpdateInstallDeliverySeed implements DeliverySeed {

    private final String machineId;
    private final String requestId;
    private final List<String> identifiers;
    // Null = the device restarts when its user does.
    private final Long restartDeadlineSeconds;
    private final Integer restartCountdownSeconds;
    // Null = install now.
    private final Instant startBefore;
    private final Instant issuedAt;

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_INSTALL;
    }

    @Override
    public String getTargetId() {
        return requestId;
    }
}
