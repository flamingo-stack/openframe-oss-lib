package com.openframe.delivery.dispatch;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.kafka.producer.MessageProducer;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Slf4j
@RequiredArgsConstructor
public class KafkaDeliverySink implements DeliverySink {

    public static final String SINK = "kafka";

    // WARNING: well below Kafka's default limit of 1 MiB per record (the producer's max.request.size, the broker's
    // message.max.bytes): a record over it is refused as a whole, with every command in it.
    static final int MAX_BATCH_BYTES = 512 * 1024;

    private final MessageProducer producer;
    private final ObjectMapper objectMapper;
    private final DeliveryMetrics metrics;
    private final String topic;

    @Override
    public boolean accept(DeliveryRequest<? extends DeliveryPayload> request) {
        DeliveryType type = request.getType();
        DeliveryDispatchMessage message = toMessage(request);
        String key = keyOf(request);
        try {
            producer.sendAndAwaitMessage(topic, message, key);
        } catch (RuntimeException kafkaDown) {
            metrics.recordDispatchFailed(type);
            throw kafkaDown;
        }
        recordHandedOff(request);
        return true;
    }

    // one record per batch, the batches cut by size. A batch that does not leave stops the ones after it:
    // DeliveryHandOffFailedException names the machines of that batch and of every batch after it.
    // WARNING: a batch has no single machine for its key: one machine's commands stay in order only because the
    // hand-off topic has one partition.
    @Override
    public void acceptAll(List<DeliveryRequest<? extends DeliveryPayload>> requests) {
        if (requests.size() <= 1) {
            requests.forEach(this::accept);
            return;
        }
        List<Batch> batches = toBatches(requests);
        for (int index = 0; index < batches.size(); index++) {
            Batch batch = batches.get(index);
            try {
                sendBatch(batch);
            } catch (RuntimeException kafkaDown) {
                List<Batch> notSentBatches = batches.subList(index, batches.size());
                throw notHandedOff(notSentBatches, kafkaDown);
            }
            batch.getRequests().forEach(this::recordHandedOff);
        }
    }

    private void sendBatch(Batch batch) {
        List<DeliveryDispatchMessage> messages = batch.getMessages();
        DeliveryDispatchBatchMessage batchMessage = new DeliveryDispatchBatchMessage(messages);
        DeliveryRequest<? extends DeliveryPayload> firstRequest = batch.getRequests().getFirst();
        String key = keyOf(firstRequest);
        producer.sendAndAwaitMessage(topic, batchMessage, key);
    }

    // WARNING: a request bigger than MAX_BATCH_BYTES alone still goes, in a batch of its own.
    private List<Batch> toBatches(List<DeliveryRequest<? extends DeliveryPayload>> requests) {
        List<Batch> batches = new ArrayList<>();
        Batch batch = new Batch();
        int batchBytes = 0;
        for (DeliveryRequest<? extends DeliveryPayload> request : requests) {
            DeliveryDispatchMessage message = toMessage(request);
            byte[] serialized = objectMapper.writeValueAsBytes(message);
            int messageBytes = serialized.length;
            boolean overLimit = batchBytes + messageBytes > MAX_BATCH_BYTES;
            boolean batchEmpty = batch.getRequests().isEmpty();
            if (overLimit && !batchEmpty) {
                batches.add(batch);
                batch = new Batch();
                batchBytes = 0;
            }
            batch.getRequests().add(request);
            batch.getMessages().add(message);
            batchBytes += messageBytes;
        }
        batches.add(batch);
        return batches;
    }

    private DeliveryHandOffFailedException notHandedOff(List<Batch> notSentBatches, RuntimeException kafkaDown) {
        List<DeliveryRequest<? extends DeliveryPayload>> notSent = notSentBatches.stream()
                .flatMap(notSentBatch -> notSentBatch.getRequests().stream())
                .toList();
        for (DeliveryRequest<? extends DeliveryPayload> request : notSent) {
            DeliveryType type = request.getType();
            metrics.recordDispatchFailed(type);
        }
        String reason = kafkaDown.getMessage();
        log.warn("Delivery batch not handed to Kafka: requests={} reason={}", notSent.size(), reason);
        List<String> machineIds = notSent.stream()
                .map(DeliveryRequest::getMachineId)
                .filter(Objects::nonNull)
                .toList();
        return new DeliveryHandOffFailedException(machineIds, kafkaDown);
    }

    private DeliveryDispatchMessage toMessage(DeliveryRequest<? extends DeliveryPayload> request) {
        JsonNode command = objectMapper.valueToTree(request.getPayload());
        return DeliveryDispatchMessage.builder()
                .audience(request.getAudience())
                .machineId(request.getMachineId())
                .payload(command)
                .dueAt(request.getDueAt())
                .offlineBehavior(request.getOfflineBehavior())
                .reconnectWindowSeconds(request.getReconnectWindowSeconds())
                .parentEventId(request.getParentEventId())
                .rootEventId(request.getRootEventId())
                .build();
    }

    private void recordHandedOff(DeliveryRequest<? extends DeliveryPayload> request) {
        DeliveryType type = request.getType();
        DeliveryAudience audience = request.getAudience();
        String machineId = request.getMachineId();
        metrics.recordDispatched(type, SINK);
        log.info("Delivery handed to Kafka: type={} targetId={} audience={} machineId={}", type, request.getTargetId(), audience, machineId);
    }

    // the key keeps one machine's hand-offs in order; a rollout has no machine, its target does the same job
    private static String keyOf(DeliveryRequest<? extends DeliveryPayload> request) {
        return request.isForEveryMachine() ? request.getTargetId() : request.getMachineId();
    }

    // the requests of one record and their messages, in the same order
    @Getter
    private static class Batch {

        private final List<DeliveryRequest<? extends DeliveryPayload>> requests = new ArrayList<>();
        private final List<DeliveryDispatchMessage> messages = new ArrayList<>();
    }
}
