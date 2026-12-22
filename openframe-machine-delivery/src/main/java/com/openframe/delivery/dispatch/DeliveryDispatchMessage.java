package com.openframe.delivery.dispatch;

import tools.jackson.databind.JsonNode;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.kafka.model.KafkaMessage;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeliveryDispatchMessage implements KafkaMessage {

    private DeliveryAudience audience;
    // the one machine; absent when the audience is every machine
    private String machineId;
    // the command as the agent will receive it; its delivery block carries type, targetId and dispatchId
    private JsonNode payload;
    // when the command is due to reach the machine; absent = at once. A client-service older than this field ignores
    // it and publishes at once, so it is deployed before any service schedules over Kafka
    private Instant dueAt;
    // the request's own rule for a machine that is not online; absent = the type's. A client-service older than
    // these fields ignores them and keeps the type's rule
    private DeliveryOfflineBehavior offlineBehavior;
    private Long reconnectWindowSeconds;
    private String parentEventId;
    private String rootEventId;

    public DeliveryDispatchMessage(DeliveryAudience audience, String machineId, JsonNode payload) {
        this(audience, machineId, payload, null);
    }

    public DeliveryDispatchMessage(DeliveryAudience audience, String machineId, JsonNode payload, Instant dueAt) {
        this(audience, machineId, payload, dueAt, null, null, null, null);
    }
}
