package com.openframe.data.repository.delivery;

import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryStatus;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.delivery.MachineDelivery;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface CustomMachineDeliveryRepository {

    List<MachineDelivery> findDue(DeliveryStatus status, Instant before, int limit);

    List<MachineDelivery> findDue(DeliveryStatus status, Set<DeliveryType> types, Instant before, int limit);

    Set<String> findDueMachineIds(DeliveryStatus status, Instant before);

    List<MachineDelivery> findDueOfMachines(DeliveryStatus status, Set<DeliveryType> exceptTypes, Collection<String> machineIds,
                                            Instant before, int limit);

    List<MachineDelivery> findDueOfMachines(DeliveryStatus status, Set<DeliveryType> exceptTypes, Collection<String> machineIds,
                                            Instant before);

    Optional<MachineDelivery> findByIdOnPrimary(String id);

    List<MachineDelivery> findOpenOfMachine(String machineId);

    boolean upsertPending(MachineDelivery delivery);

    boolean markRepublished(String id, Set<DeliveryStatus> from, Instant dispatchedAt, int attempts, Instant dueAt);

    boolean postpone(String id, Set<DeliveryStatus> from, Instant dispatchedAt, Instant dueAt);

    boolean postponeAfterError(String id, Set<DeliveryStatus> from, Instant dispatchedAt, Instant dueAt);


    boolean markAcked(String id, String dispatchId, Set<DeliveryStatus> from, Instant ackedAt, Instant dueAt);

    Optional<MachineDelivery> markDone(String id, String dispatchId, Set<DeliveryStatus> from, Instant finishedAt, Instant expiresAt);

    boolean markCancelled(String id, Set<DeliveryStatus> from, Instant dispatchedAt, Instant finishedAt, Instant expiresAt);

    boolean markFailed(String id, Set<DeliveryStatus> from, Instant dispatchedAt, DeliveryFailure failure, Instant finishedAt, Instant expiresAt);
    Optional<MachineDelivery> markFailed(String id, String dispatchId, Set<DeliveryStatus> from, DeliveryFailure failure, String error, Instant finishedAt, Instant expiresAt);

    boolean scheduleRerun(String id, Set<DeliveryStatus> from, Instant dispatchedAt, int reruns, Instant dueAt);

    boolean scheduleRerun(String id, String dispatchId, Set<DeliveryStatus> from, int reruns, Instant dueAt);

    boolean markRerunPublished(RerunPublication publication);

    boolean replacePayload(PayloadReplacement replacement);

}
