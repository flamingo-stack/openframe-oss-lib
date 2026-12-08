package com.openframe.delivery.dispatch;

import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRequest;

import java.util.List;

// where a prepared request goes: client-service records and publishes it, every other service hands it to client-service
public interface DeliverySink {

    void accept(DeliveryRequest<? extends DeliveryPayload> request);

    // one by one unless the sink has a hand-off for many: a request that fails stops the ones after it
    default void acceptAll(List<DeliveryRequest<? extends DeliveryPayload>> requests) {
        requests.forEach(this::accept);
    }
}
