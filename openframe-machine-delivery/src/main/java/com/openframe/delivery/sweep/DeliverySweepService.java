package com.openframe.delivery.sweep;

import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryOfflineBehavior;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.repository.delivery.MachineDeliveryRepository;
import com.openframe.data.repository.delivery.RerunPublication;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.track.DeliveryCloser;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.config.DeliveryProperties.Sweep;
import com.openframe.delivery.dispatch.DeliveryPayloadJson;
import com.openframe.delivery.dispatch.DeliveryPayloadStore;
import com.openframe.delivery.dispatch.DeliveryPublisher;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryPayload;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliverySeed;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static java.util.stream.Collectors.toSet;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "openframe.delivery.sweep.enabled", havingValue = "true")
public class DeliverySweepService {

    private final MachineDeliveryRepository repository;
    private final DeliveryPayloadStore payloads;
    private final MachineOnlineStatus machineOnlineStatus;
    private final DeliverySpecRegistry registry;
    private final DeliveryProperties properties;
    private final DeliveryCloser closer;
    private final DeliveryMetrics metrics;
    private final DeliveryPublisher publisher;
    private final DeliveryPayloadJson payloadJson;
    private final RetryBackoff retryBackoff;

    // the regular pass leaves the types with fast-sweep to the fast pass: one publisher per row at a time
    public void retryPending() {
        Instant now = Instant.now();
        int batchSize = properties.getSweep().getBatchSize();
        Set<DeliveryType> fastTypes = properties.fastTypes();
        List<MachineDelivery> due = repository.findDueExcept(DeliveryStatus.PENDING, fastTypes, now, batchSize);
        retry(due, now);
    }

    public void retryPendingFast() {
        Set<DeliveryType> fastTypes = properties.fastTypes();
        if (fastTypes.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        int batchSize = properties.getSweep().getBatchSize();
        List<MachineDelivery> due = repository.findDue(DeliveryStatus.PENDING, fastTypes, now, batchSize);
        retry(due, now);
    }

    private void retry(List<MachineDelivery> due, Instant now) {
        if (due.isEmpty()) {
            return;
        }
        Set<String> machineIds = due.stream().map(MachineDelivery::getMachineId).collect(toSet());
        Map<String, DeviceStatus> statuses = machineOnlineStatus.statuses(machineIds);
        Set<String> online = machineOnlineStatus.online(machineIds);
        due.forEach(delivery -> retryOne(delivery, statuses, online, now));
    }

    private void retryOne(MachineDelivery delivery, Map<String, DeviceStatus> statuses, Set<String> online, Instant now) {
        try {
            retryOrClose(delivery, statuses, online, now);
        } catch (Exception e) {
            metrics.recordRowError();
            countErrorAndBackOff(delivery, now);
            log.error("Delivery sweep failed for row, postponed: id={}", delivery.getId(), e);
        }
    }

    private void retryOrClose(MachineDelivery delivery, Map<String, DeviceStatus> statuses, Set<String> online, Instant now) {
        String machineId = delivery.getMachineId();
        DeliveryType type = delivery.getType();
        DeviceStatus status = statuses.get(machineId);
        if (status != null && !registry.require(type).getDeliverableStatuses().contains(status)) {
            closer.cancel(delivery, DeliveryStatus.UNACKED, "machine in status " + status + " takes no " + type, now);
            return;
        }
        Policy policy = properties.resolve(type);
        if (!online.contains(machineId)) {
            parkSkipOrFailOffline(delivery, policy, now);
            return;
        }
        if (hasAttemptsLeft(delivery, policy)) {
            republish(delivery, policy, now);
            return;
        }
        closer.fail(delivery, DeliveryFailure.EXHAUSTED, DeliveryStatus.UNACKED, now);
    }

    private void parkSkipOrFailOffline(MachineDelivery delivery, Policy policy, Instant now) {
        if (shouldSkipOffline(delivery, policy)) {
            closer.cancel(delivery, DeliveryStatus.UNACKED, "machine not online, offline machines are skipped", now);
            return;
        }
        Instant windowEnd = reconnectWindowEnd(delivery, policy);
        if (now.isAfter(windowEnd)) {
            closer.fail(delivery, DeliveryFailure.OFFLINE, DeliveryStatus.UNACKED, now);
            return;
        }
        Instant recheckAt = offlineRecheckAt(delivery, now);
        Instant dueAt = earliest(windowEnd, recheckAt);
        String id = delivery.getId();
        Instant dispatchedAt = delivery.getDispatchedAt();
        Instant dueAtRead = delivery.getDueAt();
        repository.postpone(id, DeliveryStatus.UNACKED, dispatchedAt, dueAtRead, dueAt);
        log.debug("Delivery waits for the machine to come online: id={} dueAt={} windowEnd={}", id, dueAt, windowEnd);
    }

    // the machine coming online wakes the row (DeliveryTracker.wake); this re-check only catches a wake that was
    // missed, so it grows with the time the row has waited, up to sweep.offline-recheck-max-seconds
    private Instant offlineRecheckAt(MachineDelivery delivery, Instant now) {
        Instant dispatchedAt = delivery.getDispatchedAt();
        long waitedMillis = Duration.between(dispatchedAt, now).toMillis();
        Sweep sweep = properties.getSweep();
        long intervalMillis = sweep.getInterval();
        long atLeastInterval = Math.max(waitedMillis, intervalMillis);
        long capSeconds = sweep.getOfflineRecheckMaxSeconds();
        long capMillis = Duration.ofSeconds(capSeconds).toMillis();
        long recheckMillis = Math.min(atLeastInterval, capMillis);
        return now.plusMillis(recheckMillis);
    }

    private void republish(MachineDelivery delivery, Policy policy, Instant now) {
        if (isRerunStart(delivery)) {
            publishRerun(delivery, policy, now);
            return;
        }
        DeliveryType type = delivery.getType();
        DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
        DeliveryPayload payload = payloadOf(delivery, spec, delivery.getDispatchId());
        String machineId = delivery.getMachineId();
        boolean published = publish(spec, machineId, payload);
        if (!published) {
            metrics.recordPublishFailed(type);
            backOff(delivery, now);
            return;
        }
        int attempts = delivery.getAttempts();
        int attempt = attempts + 1;
        long delaySeconds = retryBackoff.delaySeconds(attempt, policy);
        Instant dueAt = now.plusSeconds(delaySeconds);
        String id = delivery.getId();
        Instant dispatchedAt = delivery.getDispatchedAt();
        boolean counted = repository.markRepublished(id, DeliveryStatus.UNACKED, dispatchedAt, attempts, dueAt);
        if (!counted) {
            log.debug("Delivery moved on while being re-published: id={}", id);
            return;
        }
        metrics.recordRetried(type);
        log.info("Delivery re-published: type={} targetId={} machineId={} attempt={} dueAt={}",
                type, delivery.getTargetId(), machineId, attempt, dueAt);
    }

    // a re-run goes out under a new dispatchId, stored before the publish so the agent's first answer finds its row
    private void publishRerun(MachineDelivery delivery, Policy policy, Instant now) {
        DeliveryType type = delivery.getType();
        DeliverySpec<DeliverySeed, DeliveryPayload> spec = registry.require(type);
        String dispatchId = UUID.randomUUID().toString();
        DeliveryPayload payload = payloadOf(delivery, spec, dispatchId);
        long delaySeconds = retryBackoff.delaySeconds(1, policy);
        Instant dueAt = now.plusSeconds(delaySeconds);
        String id = delivery.getId();
        RerunPublication publication = RerunPublication.builder()
                .id(id)
                .from(DeliveryStatus.UNACKED)
                .dispatchedAt(delivery.getDispatchedAt())
                .dispatchId(dispatchId)
                .publishedAt(now)
                .dueAt(dueAt)
                .build();
        boolean stored = repository.markRerunPublished(publication);
        if (!stored) {
            log.debug("Delivery moved on before its re-run could be published: id={}", id);
            return;
        }
        String machineId = delivery.getMachineId();
        boolean published = publish(spec, machineId, payload);
        if (!published) {
            // the stored dispatch keeps its dueAt: the next pass re-publishes it as its second attempt
            metrics.recordPublishFailed(type);
            return;
        }
        metrics.recordRerunPublished(type);
        int run = delivery.getReruns() + 1;
        log.info("Delivery re-run published: type={} targetId={} machineId={} run={} dispatchId={} dueAt={}",
                type, delivery.getTargetId(), machineId, run, dispatchId, dueAt);
    }

    // the body comes from the store, the delivery block from the row: what the agent copies back names this very
    // dispatch, whichever pass publishes it
    private DeliveryPayload payloadOf(MachineDelivery delivery, DeliverySpec<DeliverySeed, DeliveryPayload> spec, String dispatchId) {
        Class<DeliveryPayload> payloadClass = spec.getPayloadClass();
        String json = bodyJson(delivery);
        DeliveryPayload payload = payloadJson.read(json, payloadClass);
        DeliveryRef ref = new DeliveryRef(delivery.getType(), delivery.getTargetId(), dispatchId);
        ref.setSequence(delivery.getSequence());
        payload.setDelivery(ref);
        return payload;
    }

    // a row written before the payload store carries its body inline, until it expires
    private String bodyJson(MachineDelivery delivery) {
        String payloadId = delivery.getPayloadId();
        if (payloadId == null) {
            return delivery.getPayloadJson();
        }
        return payloads.find(payloadId)
                .orElseThrow(() -> new IllegalStateException("Delivery payload body is gone: " + payloadId));
    }

    private static boolean isRerunStart(MachineDelivery delivery) {
        return delivery.getReruns() > 0 && delivery.getAttempts() == 0;
    }

    private boolean publish(DeliverySpec<DeliverySeed, DeliveryPayload> spec, String machineId, DeliveryPayload payload) {
        try {
            String subject = spec.subject(machineId);
            DeliveryPayload wireForm = spec.wireForm(payload);
            publisher.publish(subject, wireForm);
            return true;
        } catch (RuntimeException e) {
            log.error("Delivery publish failed: machineId={}", machineId, e);
            return false;
        }
    }

    private void backOff(MachineDelivery delivery, Instant now) {
        try {
            Instant dueAt = recheckAt(delivery, now);
            String id = delivery.getId();
            Instant dispatchedAt = delivery.getDispatchedAt();
            Instant dueAtRead = delivery.getDueAt();
            repository.postpone(id, DeliveryStatus.UNACKED, dispatchedAt, dueAtRead, dueAt);
        } catch (Exception e) {
            log.error("Delivery sweep could not postpone row: id={}", delivery.getId(), e);
        }
    }

    private void countErrorAndBackOff(MachineDelivery delivery, Instant now) {
        try {
            DeliveryType type = delivery.getType();
            Policy policy = properties.resolve(type);
            int errors = delivery.getErrors() + 1;
            if (errors >= policy.getMaxAttempts()) {
                closer.fail(delivery, DeliveryFailure.ERROR, DeliveryStatus.UNACKED, now);
                return;
            }
            Instant dueAt = recheckAt(delivery, now);
            String id = delivery.getId();
            Instant dispatchedAt = delivery.getDispatchedAt();
            repository.postponeAfterError(id, DeliveryStatus.UNACKED, dispatchedAt, dueAt);
        } catch (Exception e) {
            log.error("Delivery sweep could not postpone row: id={}", delivery.getId(), e);
        }
    }

    private Instant recheckAt(MachineDelivery delivery, Instant now) {
        DeliveryType type = delivery.getType();
        Policy policy = properties.resolve(type);
        long delaySeconds = policy.getBackoff().getMaxIntervalSeconds();
        return now.plusSeconds(delaySeconds);
    }


    private static Instant earliest(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static boolean hasAttemptsLeft(MachineDelivery delivery, Policy policy) {
        return delivery.getAttempts() < policy.getMaxAttempts();
    }

    // the row's own rule wins over the type's policy: the request said what to do with a machine that is not online
    private static boolean shouldSkipOffline(MachineDelivery delivery, Policy policy) {
        DeliveryOfflineBehavior behavior = Optional.ofNullable(delivery.getOfflineBehavior())
                .orElseGet(policy::getOfflineBehavior);
        return behavior == DeliveryOfflineBehavior.SKIP;
    }

    private static Instant reconnectWindowEnd(MachineDelivery delivery, Policy policy) {
        long windowSeconds = Optional.ofNullable(delivery.getReconnectWindowSeconds())
                .orElseGet(policy::getReconnectWindowSeconds);
        return delivery.getDispatchedAt().plusSeconds(windowSeconds);
    }
}
