package com.openframe.delivery.audit;

import com.openframe.audit.NoAnswerReason;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.track.DeliveryResultTimeout;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DeliveryFailureReason {

    private final DeliveryResultTimeout deliveryResultTimeout;

    public String of(DeliveryFailure failure, DeliveryType type) {
        return switch (failure) {
            case TIMEOUT -> NoAnswerReason.after(deliveryResultTimeout.secondsOf(type));
            case EXHAUSTED -> "the device did not confirm that it received the command";
            case OFFLINE -> "the device did not come online in time";
            case ERROR -> "the command could not be sent to the device";
            case AGENT_ERROR -> "the device reported an error";
            case null -> "the command was not sent to the device";
        };
    }
}
