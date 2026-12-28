package com.openframe.delivery.dispatch;

import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.repository.delivery.MachineDeliveryRepository;
import com.openframe.data.repository.delivery.MachineDeliverySequenceRepository;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliveryRequest;
import com.openframe.delivery.sweep.MachineOnlineStatus;
import com.openframe.delivery.track.DeliveryId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryRecorder {

    // Mongo reaps expired documents once a minute per collection: a body that expired with its last row could go a
    // minute before the row, in front of a sweep pass. Held longer, the body is always there while any row is
    static final long BODY_OUTLIVES_ROW_SECONDS = 600;

    private final MachineDeliveryRepository repository;
    private final DeliveryPayloadStore payloads;
    private final MachineDeliverySequenceRepository sequences;
    private final DeliveryProperties properties;
    private final DeliveryPayloadJson payloadJson;
    private final MachineOnlineStatus onlineStatus;

    public DeliveryRecordOutcome record(DeliveryRequest<? extends DeliveryPayload> request) {
        DeliveryType type = request.getType();
        if (request.isForEveryMachine()) {
            throw new IllegalArgumentException("A wildcard is not a machine, the type is not rolled out: " + type);
        }
        String targetId = request.getTargetId();
        String machineId = request.getMachineId();
        String id = DeliveryId.of(type, targetId, machineId);
        DeliveryRef delivery = request.getPayload().getDelivery();
        String dispatchId = delivery.getDispatchId();
        if (repository.existsByIdAndDispatchId(id, dispatchId)) {
            return DeliveryRecordOutcome.REPLAYED;
        }
        int sequence = sequenceOf(delivery);
        delivery.setSequence(sequence);
        Instant now = Instant.now();
        boolean scheduled = request.isDueAfter(now);
        // a row due later waits for its moment whether the machine is online now or not: held like an offline one
        boolean online = !scheduled && onlineStatus.isOnline(machineId);
        Instant runAt = scheduled ? request.getDueAt() : now;
        MachineDelivery row = pendingRow(request, id, online, runAt);
        boolean taken = repository.upsertPending(row);
        if (!taken) {
            log.info("Delivery outranked, a newer dispatch holds the row: type={} targetId={} machineId={} sequence={}",
                    type, targetId, machineId, sequence);
            return DeliveryRecordOutcome.OUTRANKED;
        }
        log.info("Delivery recorded: type={} targetId={} machineId={} sequence={} online={} runAt={}",
                type, targetId, machineId, sequence, online, runAt);
        return online ? DeliveryRecordOutcome.RECORDED : DeliveryRecordOutcome.HELD;
    }

    // a rollout gives all its rows the sequence it started with; a single dispatch takes the next one
    private int sequenceOf(DeliveryRef delivery) {
        return Optional.ofNullable(delivery.getSequence()).orElseGet(sequences::next);
    }

    // core NATS keeps nothing: a publish before the agent subscribes is lost. A machine that is not online gets its
    // row due at once, and the sweep publishes on its first tick after the machine shows up. A scheduled row runs at
    // its moment, not now: due then, with its reconnect window and ttl counted from then
    private MachineDelivery pendingRow(DeliveryRequest<? extends DeliveryPayload> request, String id, boolean online,
                                       Instant runAt) {
        DeliveryType type = request.getType();
        DeliveryPayload payload = request.getPayload();
        DeliveryRef delivery = payload.getDelivery();
        String dispatchId = delivery.getDispatchId();
        Policy policy = properties.resolve(type);
        long ackThresholdSeconds = policy.getAckThresholdSeconds();
        long ttlSeconds = policy.getTtlSeconds() + ownReconnectWindowSeconds(request);
        Instant dueAt = online ? runAt.plusSeconds(ackThresholdSeconds) : runAt;
        Instant expiresAt = runAt.plusSeconds(ttlSeconds);
        DeliveryPayloadBody body = payloadJson.body(payload);
        Instant bodyExpiresAt = expiresAt.plusSeconds(BODY_OUTLIVES_ROW_SECONDS);
        String payloadId = payloads.hold(type, body, bodyExpiresAt);
        return MachineDelivery.builder()
                .id(id)
                .type(type)
                .targetId(request.getTargetId())
                .machineId(request.getMachineId())
                .dispatchId(dispatchId)
                .sequence(delivery.getSequence())
                .status(DeliveryStatus.PENDING)
                .attempts(0)
                .errors(0)
                .payloadId(payloadId)
                .offlineBehavior(request.getOfflineBehavior())
                .reconnectWindowSeconds(request.getReconnectWindowSeconds())
                .parentEventId(request.getParentEventId())
                .rootEventId(request.getRootEventId())
                .dispatchedAt(runAt)
                .dueAt(dueAt)
                .expiresAt(expiresAt)
                .build();
    }

    // a row that waits by its own window must still be there when the window ends, whatever the type's ttl
    private static long ownReconnectWindowSeconds(DeliveryRequest<? extends DeliveryPayload> request) {
        if (request.getOfflineBehavior() != DeliveryOfflineBehavior.RETRY_ON_RECONNECT) {
            return 0;
        }
        return Optional.ofNullable(request.getReconnectWindowSeconds()).orElse(0L);
    }
}
