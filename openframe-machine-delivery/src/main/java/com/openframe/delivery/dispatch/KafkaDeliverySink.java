package com.openframe.delivery.dispatch;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.kafka.producer.MessageProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

@Slf4j
@RequiredArgsConstructor
public class KafkaDeliverySink implements DeliverySink {

    public static final String SINK = "kafka";

    private final MessageProducer producer;
    private final ObjectMapper objectMapper;
    private final DeliveryMetrics metrics;
    private final String topic;

    @Override
    public void accept(DeliveryRequest<? extends DeliveryPayload> request) {
        DeliveryType type = request.getType();
        DeliveryDispatchMessage message = toMessage(request);
        try {
            producer.sendAndAwaitMessage(topic, message, keyOf(request));
        } catch (RuntimeException kafkaDown) {
            metrics.recordDispatchFailed(type);
            throw kafkaDown;
        }
        recordHandedOff(request);
    }

    // every send is started before any is waited for, each wait bounded by the Kafka client's delivery timeout as
    // the single hand-off is. A send that fails does not stop the others: DeliveryHandOffFailedException names
    // the machines whose command did not leave (a rollout has no machine, its failure is the cause alone)
    @Override
    public void acceptAll(List<DeliveryRequest<? extends DeliveryPayload>> requests) {
        List<DeliveryDispatchMessage> messages = requests.stream()
                .map(this::toMessage)
                .toList();
        List<CompletableFuture<?>> handOffs = startAll(requests, messages);
        List<DeliveryRequest<? extends DeliveryPayload>> failedRequests = new ArrayList<>();
        List<CompletableFuture<?>> failedHandOffs = new ArrayList<>();
        for (int index = 0; index < requests.size(); index++) {
            DeliveryRequest<? extends DeliveryPayload> request = requests.get(index);
            CompletableFuture<?> handOff = handOffs.get(index);
            if (hasLeft(handOff)) {
                recordHandedOff(request);
            } else {
                recordNotHandedOff(request, handOff);
                failedRequests.add(request);
                failedHandOffs.add(handOff);
            }
        }
        if (!failedRequests.isEmpty()) {
            List<String> failedMachineIds = failedRequests.stream()
                    .map(DeliveryRequest::getMachineId)
                    .filter(Objects::nonNull)
                    .toList();
            CompletableFuture<?> firstFailedHandOff = failedHandOffs.getFirst();
            Throwable firstFailure = firstFailedHandOff.exceptionNow();
            throw new DeliveryHandOffFailedException(failedMachineIds, firstFailure);
        }
    }

    // one hand-off per request, in their order. A send that could not be started (the client found no broker) fails
    // its request and every request after it, not started either: each would block as long
    private List<CompletableFuture<?>> startAll(List<DeliveryRequest<? extends DeliveryPayload>> requests,
                                                List<DeliveryDispatchMessage> messages) {
        List<CompletableFuture<?>> handOffs = new ArrayList<>();
        try {
            for (int index = 0; index < requests.size(); index++) {
                DeliveryRequest<? extends DeliveryPayload> request = requests.get(index);
                DeliveryDispatchMessage message = messages.get(index);
                String key = keyOf(request);
                CompletableFuture<?> handOff = producer.sendAsyncMessage(topic, message, key);
                handOffs.add(handOff);
            }
        } catch (RuntimeException notStarted) {
            int notStartedCount = requests.size() - handOffs.size();
            CompletableFuture<?> failedHandOff = CompletableFuture.failedFuture(notStarted);
            List<CompletableFuture<?>> notStartedHandOffs = Collections.nCopies(notStartedCount, failedHandOff);
            handOffs.addAll(notStartedHandOffs);
        }
        return handOffs;
    }

    private static boolean hasLeft(CompletableFuture<?> handOff) {
        try {
            handOff.join();
            return true;
        } catch (CompletionException kafkaDown) {
            return false;
        }
    }

    private DeliveryDispatchMessage toMessage(DeliveryRequest<? extends DeliveryPayload> request) {
        DeliveryAudience audience = request.getAudience();
        String machineId = request.getMachineId();
        DeliveryPayload payload = request.getPayload();
        JsonNode command = objectMapper.valueToTree(payload);
        return new DeliveryDispatchMessage(audience, machineId, command, request.getDueAt());
    }

    // the exception names only the first failure: every command that did not leave is logged with its own
    private void recordNotHandedOff(DeliveryRequest<? extends DeliveryPayload> request, CompletableFuture<?> handOff) {
        DeliveryType type = request.getType();
        String targetId = request.getTargetId();
        String machineId = request.getMachineId();
        Throwable failure = handOff.exceptionNow();
        String reason = failure.getMessage();
        metrics.recordDispatchFailed(type);
        log.warn("Delivery not handed to Kafka: type={} targetId={} machineId={} reason={}",
                type, targetId, machineId, reason);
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
}
