package com.openframe.client.listener.delivery;

import tools.jackson.databind.JsonNode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.openframe.client.service.delivery.LocalDeliverySink;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.ProcessedCommand;
import com.openframe.data.repository.delivery.ProcessedCommandRepository;
import com.openframe.delivery.dispatch.DeliveryDispatchBatchMessage;
import com.openframe.delivery.dispatch.DeliveryDispatchMessage;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.kafka.annotation.KafkaHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@RequiredArgsConstructor
// without a topic the hand-off is off and the service behaves as before: nothing to consume, no placeholder to resolve
@ConditionalOnExpression("'${spring.oss-tenant.kafka.enabled:false}' == 'true' && '${openframe.delivery.dispatch-topic:}' != ''")
// a bad message is logged and skipped; a Mongo failure propagates and the record is retried until the row is written
@KafkaListener(
        topics = "${openframe.delivery.dispatch-topic}",
        // kafka-tenant is shared by every tenant of the environment: the group must carry the tenant id, or a pod
        // restart in any tenant rebalances every client-service
        groupId = "${openframe.delivery.dispatch-group}",
        containerFactory = DeliveryDispatchListenerConfiguration.CONTAINER_FACTORY)
public class DeliveryDispatchListener {

    static final String REJECTED_INCOMPLETE = "incomplete";
    static final String REJECTED_MALFORMED = "malformed";
    private static final String DELIVERY_FIELD = "delivery";

    private final DeliverySpecRegistry registry;
    private final LocalDeliverySink sink;
    private final ObjectMapper objectMapper;
    private final DeliveryMetrics metrics;
    private final ProcessedCommandRepository processedCommandRepository;

    @KafkaHandler
    public void onDispatch(DeliveryDispatchMessage message) {
        metrics.recordDispatchReceived();
        if (!isComplete(message)) {
            reject(REJECTED_INCOMPLETE, message, null);
            return;
        }
        try {
            dispatchLocally(message);
        } catch (IllegalArgumentException | JacksonException malformed) {
            reject(REJECTED_MALFORMED, message, malformed);
        }
    }

    // WARNING: a record retried after a Mongo failure repeats the whole batch: the commands already recorded are
    // skipped by their dispatchId, as a repeated single hand-off is.
    @KafkaHandler
    public void onDispatchBatch(DeliveryDispatchBatchMessage batchMessage) {
        List<DeliveryDispatchMessage> messages = batchMessage.getMessages();
        if (messages == null) {
            metrics.recordDispatchRejected(REJECTED_INCOMPLETE);
            log.error("Delivery hand-off batch rejected, {}: {}", REJECTED_INCOMPLETE, batchMessage);
            return;
        }
        messages.forEach(this::onDispatch);
    }

    private void dispatchLocally(DeliveryDispatchMessage message) {
        JsonNode command = message.getPayload();
        JsonNode deliveryNode = command.get(DELIVERY_FIELD);
        DeliveryRef delivery = objectMapper.convertValue(deliveryNode, DeliveryRef.class);
        if (!isComplete(delivery)) {
            reject(REJECTED_INCOMPLETE, message, null);
            return;
        }
        DeliveryType type = delivery.getType();
        String dispatchId = delivery.getDispatchId();
        if (processedCommandRepository.existsById(dispatchId)) {
            metrics.recordDispatchDuplicate(type);
            log.info("Delivery hand-off already handled, skipped: type={} dispatchId={}", type, dispatchId);
            return;
        }
        DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
        Class<DeliveryPayload> payloadClass = spec.getPayloadClass();
        DeliveryPayload payload = objectMapper.convertValue(command, payloadClass);
        DeliveryRequest<DeliveryPayload> request = DeliveryRequest.builder()
                .type(type)
                .targetId(delivery.getTargetId())
                .machineId(message.getMachineId())
                .audience(message.getAudience())
                .payload(payload)
                .dueAt(message.getDueAt())
                .offlineBehavior(message.getOfflineBehavior())
                .reconnectWindowSeconds(message.getReconnectWindowSeconds())
                .parentEventId(message.getParentEventId())
                .rootEventId(message.getRootEventId())
                .build();
        sink.accept(request);
        processedCommandRepository.save(new ProcessedCommand(dispatchId, Instant.now()));
    }

    private static boolean isComplete(DeliveryDispatchMessage message) {
        JsonNode command = message.getPayload();
        return message.getAudience() != null && hasMachine(message) && command != null && command.has(DELIVERY_FIELD);
    }

    private static boolean hasMachine(DeliveryDispatchMessage message) {
        return message.getAudience() == DeliveryAudience.EVERY_MACHINE || hasText(message.getMachineId());
    }

    private static boolean isComplete(DeliveryRef delivery) {
        return delivery.getType() != null && hasText(delivery.getTargetId()) && hasText(delivery.getDispatchId());
    }

    private void reject(String reason, DeliveryDispatchMessage message, Exception cause) {
        metrics.recordDispatchRejected(reason);
        log.error("Delivery hand-off rejected, {}: {}", reason, message, cause);
    }
}
