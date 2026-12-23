package com.openframe.delivery.dispatch;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.audit.DeliveryAudit;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryDispatcher {

    private final DeliverySpecRegistry registry;
    // ObjectProvider: the dispatcher boots in services with neither NATS nor Kafka, where no sink bean exists
    private final ObjectProvider<DeliverySink> sink;
    private final DeliveryAudit deliveryAudit;

    public void dispatch(DeliverySeed seed) {
        DeliveryType type = seed.getType();
        DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
        DeliveryRequest<DeliveryPayload> request = requestOf(spec, seed);
        send(type, spec, request);
    }

    // every request is prepared before the one hand-off: a seed that cannot be prepared throws and nothing leaves
    public void dispatchAll(Collection<? extends DeliverySeed> seeds) {
        List<DeliveryRequest<? extends DeliveryPayload>> requests = new ArrayList<>();
        for (DeliverySeed seed : seeds) {
            DeliveryType type = seed.getType();
            DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
            DeliveryRequest<DeliveryPayload> request = requestOf(spec, seed);
            prepare(type, spec, request);
            requests.add(request);
        }
        sink.getObject().acceptAll(requests);
    }

    public void schedule(DeliverySeed seed, Instant at) {
        DeliveryType type = seed.getType();
        DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
        DeliveryRequest<DeliveryPayload> request = requestOf(spec, seed).toBuilder()
                .dueAt(at)
                .build();
        if (request.isForEveryMachine()) {
            throw new IllegalArgumentException("A rollout goes out at once, it cannot be scheduled: " + type);
        }
        send(type, spec, request);
    }

    private DeliveryRequest<DeliveryPayload> requestOf(DeliverySpec<DeliverySeed, DeliveryPayload> spec,
                                                       DeliverySeed seed) {
        return spec.request(seed).toBuilder()
                .parentEventId(deliveryAudit.parentEventId())
                .rootEventId(deliveryAudit.rootEventId())
                .build();
    }

    private void send(DeliveryType type, DeliverySpec<DeliverySeed, DeliveryPayload> spec,
                      DeliveryRequest<DeliveryPayload> request) {
        prepare(type, spec, request);
        sink.getObject().accept(request);
    }

    private static void prepare(DeliveryType type, DeliverySpec<DeliverySeed, DeliveryPayload> spec,
                                DeliveryRequest<DeliveryPayload> request) {
        if (isWildcardOnASingleMachineType(request, spec)) {
            throw new IllegalArgumentException("Delivery type delivers to one machine at a time: " + type);
        }
        DeliveryPayload payload = request.getPayload();
        String dispatchId = UUID.randomUUID().toString();
        String targetId = request.getTargetId();
        DeliveryRef delivery = new DeliveryRef(type, targetId, dispatchId);
        payload.setDelivery(delivery);
    }

    private static boolean isWildcardOnASingleMachineType(DeliveryRequest<? extends DeliveryPayload> request, DeliverySpec<?, ?> spec) {
        return request.isForEveryMachine() && !spec.canDeliverToEveryMachine();
    }
}
