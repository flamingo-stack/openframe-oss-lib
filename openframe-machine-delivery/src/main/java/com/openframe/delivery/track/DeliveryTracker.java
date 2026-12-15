package com.openframe.delivery.track;

import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;
import com.openframe.data.repository.delivery.MachineDeliveryRepository;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.config.DeliveryProperties.Policy;
import com.openframe.delivery.config.DeliveryProperties.PolicyOverride;
import com.openframe.delivery.spec.DeliveryRef;
import com.openframe.delivery.spec.DeliverySpec;
import com.openframe.delivery.spec.DeliverySpecRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryTracker {

    private final MachineDeliveryRepository repository;
    private final DeliveryProperties properties;
    private final DeliveryCloser closer;
    private final DeliverySpecRegistry deliverySpecRegistry;
    private final ApplicationEventPublisher eventPublisher;

    // ref = the delivery block the agent copied back from the command; the row is looked up by that exact dispatch
    public void acknowledge(DeliveryRef ref, String machineId) {
        DeliveryType type = ref.getType();
        String targetId = ref.getTargetId();
        String dispatchId = ref.getDispatchId();
        String id = DeliveryId.of(type, targetId, machineId);
        Instant now = Instant.now();
        long resultTimeoutSeconds = resultTimeoutSeconds(type);
        Instant resultDueAt = now.plusSeconds(resultTimeoutSeconds);
        boolean acked = repository.markAcked(id, dispatchId, DeliveryStatus.UNACKED, now, resultDueAt);
        if (acked) {
            log.info("Delivery ACKED: type={} targetId={} machineId={} dispatchId={}", type, targetId, machineId, dispatchId);
        } else {
            log.debug("Delivery ack ignored, no unacked row for this dispatch: id={} dispatchId={}", id, dispatchId);
        }
    }

    // for a receiver that reports by key rather than by the delivery block: one request is one dispatch there
    public void acknowledge(DeliveryType type, String targetId, String machineId) {
        Optional<DeliveryRef> current = currentRef(type, targetId, machineId);
        current.ifPresent(ref -> acknowledge(ref, machineId));
    }

    public void done(DeliveryRef ref, String machineId) {
        DeliveryType type = ref.getType();
        String targetId = ref.getTargetId();
        String dispatchId = ref.getDispatchId();
        String id = DeliveryId.of(type, targetId, machineId);
        Instant now = Instant.now();
        Instant expiresAt = expiresAt(type, now);
        boolean done = repository.markDone(id, dispatchId, DeliveryStatus.COMPLETABLE, now, expiresAt);
        if (done) {
            log.info("Delivery DONE: type={} targetId={} machineId={} dispatchId={}", type, targetId, machineId, dispatchId);
            eventPublisher.publishEvent(new DeliveryDoneEvent(type, targetId, machineId));
        } else {
            log.debug("Delivery completion ignored, no row for this dispatch: id={} dispatchId={}", id, dispatchId);
        }
    }

    public void done(DeliveryType type, String targetId, String machineId) {
        Optional<DeliveryRef> current = currentRef(type, targetId, machineId);
        current.ifPresent(ref -> done(ref, machineId));
    }

    public void fail(DeliveryRef ref, String machineId, String error) {
        Instant now = Instant.now();
        closer.failReported(ref.getType(), ref.getTargetId(), machineId, ref.getDispatchId(), error, now);
    }

    // for a domain that closes its own records by what became of the row: the row as it is now, none when the request
    // never went through the engine
    public Optional<MachineDelivery> find(DeliveryType type, String targetId, String machineId) {
        return currentRow(type, targetId, machineId);
    }

    // a machine whose request never went through the engine has no row in the answer; no machine = no read
    public List<MachineDelivery> findAll(DeliveryType type, String targetId, Collection<String> machineIds) {
        if (machineIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = machineIds.stream()
                .map(machineId -> DeliveryId.of(type, targetId, machineId))
                .toList();
        return repository.findAllById(ids);
    }

    // the caller withdrew the request: an open row stops being re-published; the machine is told by the caller
    public void cancel(DeliveryType type, String targetId, String machineId, String reason) {
        Instant now = Instant.now();
        Optional<MachineDelivery> current = currentRow(type, targetId, machineId);
        current.ifPresent(row -> closer.cancel(row, DeliveryStatus.OPEN, reason, now));
    }

    // the machine is online again: its rows that wait for it are due now and go out on the next sweep pass
    public void wake(String machineId) {
        Instant now = Instant.now();
        List<MachineDelivery> pending = repository.findByMachineIdAndStatus(machineId, DeliveryStatus.PENDING);
        List<MachineDelivery> waiting = pending.stream()
                .filter(row -> row.getDueAt().isAfter(now))
                .toList();
        waiting.forEach(row -> makeDue(row, now));
        if (!waiting.isEmpty()) {
            log.info("Delivery rows woken, machine came online: machineId={} rows={}", machineId, waiting.size());
        }
    }

    // postpone sets dueAt under the dispatch guard, here to now; a row the sweep moved meanwhile is left as it is
    private void makeDue(MachineDelivery row, Instant now) {
        String id = row.getId();
        Instant dispatchedAt = row.getDispatchedAt();
        repository.postpone(id, DeliveryStatus.UNACKED, dispatchedAt, now);
    }

    private Optional<DeliveryRef> currentRef(DeliveryType type, String targetId, String machineId) {
        return currentRow(type, targetId, machineId)
                .map(MachineDelivery::getDispatchId)
                .map(dispatchId -> new DeliveryRef(type, targetId, dispatchId));
    }

    private Optional<MachineDelivery> currentRow(DeliveryType type, String targetId, String machineId) {
        String id = DeliveryId.of(type, targetId, machineId);
        return repository.findByIdOnPrimary(id);
    }

    private Instant expiresAt(DeliveryType type, Instant now) {
        Policy policy = properties.resolve(type);
        long ttlSeconds = policy.getTtlSeconds();
        return now.plusSeconds(ttlSeconds);
    }

    private long resultTimeoutSeconds(DeliveryType type) {
        PolicyOverride configured = properties.getTypes().get(type);
        if (configured != null && configured.getResultTimeoutSeconds() != null) {
            return configured.getResultTimeoutSeconds();
        }
        Long specTimeout = deliverySpecRegistry.find(type)
                .map(DeliverySpec::getResultTimeoutSeconds)
                .orElse(null);
        if (specTimeout != null) {
            return specTimeout;
        }
        Policy policy = properties.resolve(type);
        return policy.getResultTimeoutSeconds();
    }
}
