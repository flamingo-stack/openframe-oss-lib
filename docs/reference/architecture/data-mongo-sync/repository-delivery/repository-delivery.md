# Repository Delivery

The Repository Delivery module is the MongoDB repository contract for machine delivery records in OpenFrame. It defines the queries and state transitions used to discover work, persist pending deliveries, acknowledge or complete dispatches, handle failures and retries, and modify delivery payloads before an agent receives them.

The module is intentionally small and command-oriented:

- `CustomMachineDeliveryRepository` exposes the persistence operations.
- `PayloadReplacement` describes an in-flight payload update that should become the machine's next dispatch.
- `RerunPublication` describes the first publication of a rerun, including the dispatch identity and timing metadata.

The implementation is supplied by the neighboring `repository-delivery-impl` area of the MongoDB sync library. This module documents the public contract and the value objects that implementation consumes.

## Position in the Data Layer

Repository Delivery sits below delivery services and event or agent integrations. Callers select due work, persist a pending row, publish or republish it, then record the agent's acknowledgement, completion, cancellation, failure, or rerun outcome. MongoDB remains the source of the delivery lifecycle state.

```mermaid
flowchart LR
    Caller["Delivery caller"] --> Contract["CustomMachineDeliveryRepository"]
    Contract --> Mongo["MongoDB delivery records"]
    Contract --> Payload["PayloadReplacement"]
    Contract --> Rerun["RerunPublication"]
    Mongo --> Agent["Machine agent"]
    Agent --> Caller
```

## Responsibilities

### Work Discovery

The contract provides several ways to select delivery records that are ready for processing:

- `findDue` selects records with a requested status before a cutoff time, with optional delivery-type filtering and a limit.
- `findDueMachineIds` identifies machines that have due work without returning the full records.
- `findDueOfMachines` restricts selection to a collection of machine IDs and can exclude selected delivery types. Both bounded and unbounded variants are available.
- `findOpenOfMachine` returns open deliveries for one machine, supporting machine-level coordination and visibility.
- `findByIdOnPrimary` explicitly reads one record from the primary, which is useful when a caller needs the most current lifecycle state after a write or concurrent transition.

The query methods use `DeliveryStatus`, `DeliveryType`, machine identifiers, and `Instant` cutoffs rather than exposing MongoDB query details. This keeps scheduling policy at the caller boundary while preserving a stable persistence API.

### Pending Delivery Upserts

`upsertPending` creates or updates a pending delivery record. Its boolean result lets callers distinguish whether the persistence operation changed the expected delivery state without requiring the contract to expose a database-specific result type.

### Dispatch Lifecycle Transitions

The transition methods accept a set of allowed source statuses through `from`. This makes each update conditional: a transition is applied only when the stored record is still in an expected state. The pattern supports optimistic concurrency and prevents stale acknowledgements or worker retries from overwriting a newer lifecycle state.

The lifecycle operations are:

| Operation | Purpose | Timing and identity data |
| --- | --- | --- |
| `markRepublished` | Records a publication of an existing delivery again. | Dispatch time, attempt count, and next due time |
| `postpone` | Moves a delivery to a later dispatch opportunity. | Dispatch time and next due time |
| `postponeAfterError` | Defers work after an error using the caller's retry policy. | Dispatch time and next due time |
| `markAcked` | Records that the machine acknowledged a dispatch. | Dispatch ID, acknowledgement time, and due time |
| `markDone` | Completes a dispatch and returns the resulting delivery when available. | Dispatch ID, finish time, and expiry time |
| `markCancelled` | Ends a delivery without successful completion. | Dispatch and finish times, plus expiry time |
| `markFailed` | Records a delivery failure. | Failure details, optional error text, dispatch identity, and terminal timestamps |
| `scheduleRerun` | Schedules a later rerun, with overloads for calls with or without a dispatch ID. | Dispatch time where applicable, rerun count, and due time |

The overloads that include `dispatchId` allow the repository to bind an update to a specific publication. The variants without it support transitions where the caller is operating on the delivery row rather than a known dispatch instance.

### Rerun Publication

`markRerunPublished` accepts a `RerunPublication` value. The value records the original delivery ID, allowed source statuses, the new dispatch ID, publication time, dispatch time, and next due time. This separates the data required to publish a rerun from the repository method signature and makes the operation auditable and testable as one command.

A rerun publication is written before the agent can answer it. Persisting the new dispatch identity first allows subsequent acknowledgements to be matched to the correct rerun.

### Payload Replacement

`replacePayload` accepts a `PayloadReplacement` value for replacing the body of a delivery that the agent has not received yet. The command carries:

- The delivery ID and allowed source statuses.
- The current dispatch ID and replacement payload ID.
- The next dispatch ID, which identifies the resulting dispatch.
- An immediate or scheduled `dueAt` value.
- Offline behavior and an optional reconnect window.

The offline policy travels with the replacement body. This is important when the caller changes a delivery while the machine is offline: the replacement must preserve the rule governing what happens when that machine reconnects.

## Component Reference

### CustomMachineDeliveryRepository

`CustomMachineDeliveryRepository` is the module's persistence port. It groups four categories of operations:

1. **Selection:** due, machine-scoped, open, and primary reads.
2. **Creation or mutation:** pending upserts and payload replacement.
3. **Lifecycle transitions:** publication, postponement, acknowledgement, completion, cancellation, and failure.
4. **Retry control:** rerun scheduling and rerun publication.

The interface returns `List`, `Set`, `Optional`, and boolean results. These return types communicate cardinality and conditional-update behavior without coupling callers to MongoDB driver classes.

[View `CustomMachineDeliveryRepository.java` in the repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/CustomMachineDeliveryRepository.java)

### PayloadReplacement

`PayloadReplacement` is an immutable Lombok value object with a builder. It represents a replacement request for a delivery body that has not reached the machine. `from` supplies the optimistic-concurrency source statuses; the dispatch and payload identifiers preserve publication lineage; and the timing and offline fields define the next delivery behavior.

[View `PayloadReplacement.java` in the repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/PayloadReplacement.java)

### RerunPublication

`RerunPublication` is an immutable Lombok value object with a builder. It captures the state needed to atomically register the first publication of a rerun. Its `from` statuses guard against competing lifecycle updates, while `dispatchId`, `dispatchedAt`, `publishedAt`, and `dueAt` preserve the rerun's publication timeline.

[View `RerunPublication.java` in the repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/RerunPublication.java)

## Delivery Lifecycle

The repository does not prescribe one fixed state enum sequence in this module; callers provide the valid source statuses for each transition. The resulting model is a guarded state machine in which selection finds eligible records and each write advances, defers, or terminates the record only if its current status is still allowed.

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Published: publish or republish
    Pending --> Pending: replace payload
    Published --> Acked: acknowledge
    Published --> Done: complete
    Published --> Postponed: postpone
    Published --> Failed: error
    Published --> Cancelled: cancel
    Failed --> RerunScheduled: schedule rerun
    RerunScheduled --> Published: publish rerun
    Postponed --> Published: due again
    Acked --> Done: finish
    Done --> [*]
    Cancelled --> [*]
```

The diagram is conceptual rather than an enumeration of every `DeliveryStatus` value. In particular, the `from` argument lets a caller define which source states are valid for a given operation, and the implementation may represent intermediate or terminal statuses with names not shown here.

## Typical Processing Flow

A worker can use the contract in the following sequence:

1. Select due records using a status, cutoff, optional type filters, and a batch limit.
2. Publish a delivery to the machine and assign a dispatch ID.
3. Record publication with `markRepublished` or `markRerunPublished`.
4. Accept an acknowledgement with `markAcked`, or postpone or fail the delivery if the publication cannot proceed.
5. Complete the delivery with `markDone`, or cancel it with `markCancelled`.
6. On an error, record failure and optionally schedule a rerun.
7. Before the agent receives a delivery, use `replacePayload` to change its payload and next dispatch metadata.

```mermaid
sequenceDiagram
    participant Worker as "Delivery worker"
    participant Repository as "Repository Delivery"
    participant Store as "MongoDB"
    participant Agent as "Machine agent"

    Worker->>Repository: findDue(status, before, limit)
    Repository->>Store: Select eligible delivery rows
    Store-->>Repository: Due deliveries
    Repository-->>Worker: Delivery batch
    Worker->>Agent: Publish delivery with dispatch ID
    Worker->>Repository: markRepublished or markRerunPublished
    Repository->>Store: Guarded lifecycle update
    Agent-->>Worker: Acknowledge or result
    Worker->>Repository: markAcked, markDone, or markFailed
    Repository->>Store: Guarded lifecycle update
```

## Concurrency and Consistency

The `from` status set is the principal concurrency guard exposed by the module. Callers should pass the statuses that are valid at the moment of their operation and treat a false result or empty `Optional` as evidence that the record was not changed in the expected way.

Several details reinforce consistency:

- Primary reads are available through `findByIdOnPrimary` when replica lag would make a secondary read unsafe.
- Dispatch IDs distinguish separate publications of the same delivery.
- Attempt and rerun counters are supplied explicitly, so retry policy remains visible to the caller.
- `dispatchedAt`, `publishedAt`, `ackedAt`, `finishedAt`, `expiresAt`, and `dueAt` preserve the timing boundaries needed by scheduling and retention logic.
- Failure transitions carry structured `DeliveryFailure` data, with an additional error string available for the dispatch-aware overload.

## Integration Guidance

When integrating with this module:

- Use bounded due queries for worker batches and use machine-scoped queries when coordinating work for selected machines.
- Treat status-guarded updates as conditional operations; do not assume a call succeeded solely because no exception was raised.
- Keep dispatch IDs stable for the lifetime of one publication and generate a new identity for a rerun or replacement dispatch as required by the caller's protocol.
- Use `findByIdOnPrimary` after a contested update when the next decision depends on the newest stored state.
- Pass the complete offline behavior and reconnect window with a payload replacement rather than applying those settings separately.
- Keep retry and expiration policy in the caller while using the repository to persist the resulting timestamps and counters.

## Boundaries and Related Code

This module contains the delivery repository contract and its two command values. It does not define the delivery document, the `DeliveryStatus`, `DeliveryType`, `DeliveryFailure`, or `DeliveryOfflineBehavior` models, and it does not implement scheduling, message transport, or agent behavior. Those concerns are supplied by the surrounding OpenFrame data and service layers.

The implementation-specific classes are in the neighboring `repository-delivery-impl` module. This document describes their contract without duplicating implementation details.

## Published Artifact Context

Repository Delivery is part of the `openframe-data-mongo-sync` Maven artifact, published by OpenFrame OSS Library as version `7.3.41` in the indexed repository metadata. The library is consumed by OpenFrame OSS Tenant through its Maven dependencies. The repository graph is partial, so this statement does not imply that the listed consumer is the only possible consumer.
