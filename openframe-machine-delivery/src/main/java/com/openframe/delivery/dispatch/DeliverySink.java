package com.openframe.delivery.dispatch;

import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRequest;

import java.util.List;

// where a prepared request goes: client-service records and publishes it, every other service hands it to client-service
public interface DeliverySink {

    boolean accept(DeliveryRequest<? extends DeliveryPayload> request);

    void acceptAll(List<DeliveryRequest<? extends DeliveryPayload>> requests);
}
