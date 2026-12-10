package com.openframe.data.nats.delivery;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.rmm.model.OsUpdateRestartMode;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class OsUpdateRestartDeliverySeed implements DeliverySeed {

    private static final String DEADLINE_SUFFIX = ":deadline";

    private final String machineId;
    private final String requestId;
    private final OsUpdateRestartMode mode;
    // Null = the restart starts at once.
    private final Integer countdownSeconds;
    // The restart at the deadline: a row of its own, so the next notice does not replace it.
    private final boolean deadline;

    public static String deadlineTargetId(String requestId) {
        return requestId + DEADLINE_SUFFIX;
    }

    @Override
    public DeliveryType getType() {
        return DeliveryType.OS_UPDATE_RESTART;
    }

    @Override
    public String getTargetId() {
        return deadline ? deadlineTargetId(requestId) : requestId;
    }
}
