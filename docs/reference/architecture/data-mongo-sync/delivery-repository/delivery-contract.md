# Delivery Contract

The Delivery Contract module defines the persistence boundary for machine-delivery workflows in the synchronous Mongo data layer. It does not publish messages itself. Instead, it gives delivery services an atomic, status-aware API for selecting due work, recording publication and acknowledgement milestones, scheduling retries or reruns, and replacing payloads before a machine receives them.

The module is located under the Delivery Repository area of the Mongo synchronous data module. Its parent documentation is [Delivery Repository](delivery-repository.md).

## Purpose and Scope

Delivery Contract is a small contract module with three public components:

- `CustomMachineDeliveryRepository` — the repository interface used to query and transition `MachineDelivery` records.
- `PayloadReplacement` — an immutable command describing a replacement body for a delivery that has not yet been received.
- `RerunPublication` — an immutable command describing the first publication of a rerun.

The contract centralizes the state-transition vocabulary used by delivery persistence. Callers provide the allowed source statuses through `Set<DeliveryStatus>` arguments, so a transition can be conditional and avoid overwriting a row that changed concurrently.

## Position in the System

The module belongs to `openframe-data-mongo-sync`, alongside the concrete delivery persistence and sequencing implementations. The interface is the dependency-inversion point: application or delivery services depend on the contract, while Mongo-specific code implements it.

```mermaid
flowchart LR
    DeliveryService["Delivery Service"] -->|"queries and transition commands"| Contract["Delivery Contract"]
    Contract -->|"repository interface"| Persistence["Delivery Persistence"]
    Persistence -->|"MongoDB reads and writes"| Mongo["Mongo Delivery Collection"]
    Sequencing["Delivery Sequencing"] -->|"ordering support"| Persistence
    Contract -->|"uses domain delivery types"| Domain["Delivery Domain Documents"]
```

The contract is consumed by two kinds of behavior:

1. **Dispatch coordination** selects eligible rows and records publication, acknowledgement, completion, cancellation, or failure.
2. **Recovery coordination** postpones work, schedules reruns, and changes an undispatched payload without losing the delivery policy associated with it.

## Component Inventory

| Component | Kind | Responsibility |
| --- | --- | --- |
| `CustomMachineDeliveryRepository` | Java interface | Defines due-work queries and guarded delivery state mutations. |
| `PayloadReplacement` | Immutable value object | Carries a new payload and next dispatch identity for an undispatched delivery. |
| `RerunPublication` | Immutable value object | Carries publication timestamps and dispatch identity for the first rerun publish. |

Source files:

- [`CustomMachineDeliveryRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/CustomMachineDeliveryRepository.java)
- [`PayloadReplacement.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/PayloadReplacement.java)
- [`RerunPublication.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/RerunPublication.java)

## Repository Contract

### Due-Work Queries

The query methods identify delivery rows that are eligible for processing at a point in time. Each query accepts a maximum result count to bound a dispatch batch.

| Method | Semantics |
| --- | --- |
| `findDue(status, before, limit)` | Finds rows with one delivery status whose due time is before the supplied instant. |
| `findDue(status, types, before, limit)` | Finds due rows with one status and a type included in the supplied type set. |
| `findDueExcept(status, types, before, limit)` | Finds due rows with one status and a type outside the supplied type set. |
| `findByIdOnPrimary(id)` | Reads a delivery by identifier from the primary Mongo read path, returning an `Optional`. |

The overloads allow callers to partition work by `DeliveryType` without duplicating repository logic. `findByIdOnPrimary` is appropriate when a caller needs read-after-write consistency for a delivery transition.

### Pending Upsert

`upsertPending(MachineDelivery delivery)` inserts or updates a pending delivery and returns whether the operation changed the expected persistence state. The method is the entry point for creating dispatchable work while preserving the complete `MachineDelivery` document supplied by the caller.

### Publication and Scheduling Transitions

These methods update timing, attempt, and dispatch metadata while accepting a set of permitted source statuses:

| Method | State transition intent | Additional data |
| --- | --- | --- |
| `markRepublished` | Records a publication after an existing delivery is republished. | Dispatch time, attempt count, next due time. |
| `postpone` | Moves dispatch eligibility to a later time. | Dispatch time and next due time. |
| `postponeAfterError` | Defers work after an error-specific path. | Dispatch time and next due time. |
| `scheduleRerun` | Schedules a later rerun, either before or after a dispatch identifier exists. | Optional dispatch identifier, rerun count, due time. |
| `markRerunPublished` | Records the first publication of a rerun. | `RerunPublication` command. |

The `from` status set is significant: it expresses an optimistic concurrency precondition. A successful boolean result indicates that the guarded update matched and was applied; a false result should be treated by the caller as a stale or ineligible transition rather than assumed success.

### Terminal and Acknowledgement Transitions

| Method | State transition intent | Additional data |
| --- | --- | --- |
| `markAcked` | Records that the machine acknowledged a dispatch. | Dispatch identifier, acknowledgement time, next due time. |
| `markDone` | Records successful completion. | Dispatch identifier, finish time, expiration time. |
| `markCancelled` | Records cancellation without a delivery failure payload. | Dispatch and finish times, expiration time. |
| `markFailed` without dispatch ID | Records failure for a delivery where no dispatch identifier is supplied. | `DeliveryFailure`, finish time, expiration time. |
| `markFailed` with dispatch ID | Records failure tied to a specific dispatch. | `DeliveryFailure`, error text, finish time, expiration time. |

The expiration timestamp allows persistence implementations to retain terminal records according to the broader delivery lifecycle. The contract deliberately leaves status values and retention policy to the imported delivery document model and its implementation.

## Immutable Command Objects

### Payload Replacement

`PayloadReplacement` is a Lombok `@Value` and `@Builder` object. It represents a new body for a row that the agent has not received yet; its documented behavior is that the row's next dispatch becomes due immediately.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `String` | Delivery row identifier. |
| `from` | `Set<DeliveryStatus>` | Statuses from which replacement is allowed. |
| `dispatchId` | `String` | Current dispatch identity, when one exists. |
| `payloadId` | `String` | Identifier of the replacement payload. |
| `nextDispatchId` | `String` | Dispatch identity to use for the next publication. |
| `dueAt` | `Instant` | Due time for the next dispatch. |
| `offlineBehavior` | `DeliveryOfflineBehavior` | Machine-offline policy that travels with the replacement body. |
| `reconnectWindowSeconds` | `Long` | Reconnect window associated with the offline policy. |

The object keeps payload replacement atomic from the caller's perspective: payload identity, next dispatch identity, due time, and offline behavior are submitted together. The repository implementation can then apply them under the supplied source-status guard.

### Rerun Publication

`RerunPublication` is also an immutable, builder-created value object. It represents the first publication of a rerun, where the next dispatch is written before the agent can answer it.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `String` | Delivery row identifier. |
| `from` | `Set<DeliveryStatus>` | Statuses from which the rerun publication is allowed. |
| `dispatchedAt` | `Instant` | Time the rerun was dispatched. |
| `dispatchId` | `String` | Identifier assigned to the rerun dispatch. |
| `publishedAt` | `Instant` | Time the rerun was published. |
| `dueAt` | `Instant` | Next due time recorded for the delivery. |

Separating `RerunPublication` from the ordinary scalar method parameters makes the first rerun publication an explicit operation and preserves the relationship between the new dispatch identity and its timestamps.

## Delivery Lifecycle

The contract supports a lifecycle rather than a single linear path. The exact enum members are defined by the imported delivery document model, so the diagram uses semantic labels instead of inventing concrete status names.

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Due: due time reached
    Due --> Published: dispatch recorded
    Published --> Acked: acknowledgement recorded
    Acked --> Done: completion recorded
    Published --> Failed: failure recorded
    Acked --> Failed: failure recorded
    Published --> Postponed: postpone or error delay
    Postponed --> Due: next due time reached
    Published --> RerunScheduled: rerun scheduled
    Failed --> RerunScheduled: rerun requested
    RerunScheduled --> Published: rerun publication recorded
    Pending --> Replaced: payload replaced
    Replaced --> Due: replacement due time reached
    Published --> Cancelled: cancellation recorded
    Acked --> Cancelled: cancellation recorded
    Done --> [*]
    Cancelled --> [*]
```

The transitions are guarded by source-status sets where the repository method exposes a `from` parameter. This prevents a delayed worker from applying an older result after another worker has already advanced the row.

## Dispatch Flow

A typical dispatch cycle uses a due query, an external publication step, and a guarded persistence transition. The contract does not define the transport; it records the transport outcome and scheduling metadata.

```mermaid
sequenceDiagram
    participant Worker as Delivery Worker
    participant Repo as Delivery Contract
    participant Store as Mongo Persistence
    participant Agent as Machine Agent
    Worker->>Repo: findDue(status, before, limit)
    Repo->>Store: Read eligible delivery rows
    Store-->>Repo: Due MachineDelivery rows
    Repo-->>Worker: Batch of deliveries
    Worker->>Agent: Publish payload with dispatch identity
    Agent-->>Worker: Acknowledge or return outcome
    alt acknowledgement received
        Worker->>Repo: markAcked(id, dispatchId, from, ackedAt, dueAt)
        Repo->>Store: Guarded acknowledgement update
    else completion received
        Worker->>Repo: markDone(id, dispatchId, from, finishedAt, expiresAt)
        Repo->>Store: Guarded completion update
    else failure received
        Worker->>Repo: markFailed(id, dispatchId, from, failure, error, finishedAt, expiresAt)
        Repo->>Store: Guarded failure update
    end
    Store-->>Repo: Boolean update result
    Repo-->>Worker: Applied or rejected transition
```

A worker should only treat a `true` result as confirmation that its transition won the guarded update. A `false` result can indicate that the row no longer has an allowed source status or that another worker advanced it first.

## Payload Replacement Flow

Payload replacement is intended for work that is still waiting to reach the agent. The caller supplies both the replacement payload identity and the machine-offline behavior, allowing the next delivery attempt to use a coherent set of instructions.

```mermaid
flowchart TD
    Caller["Delivery Caller"] --> Build["Build PayloadReplacement"]
    Build --> Guard["Include allowed source statuses"]
    Guard --> Replace["replacePayload(replacement)"]
    Replace --> Match{{"Source status matches?"}}
    Match -->|"Yes"| Write["Write payload and dispatch metadata"]
    Match -->|"No"| Reject["Return false and preserve newer state"]
    Write --> Due["Make next dispatch eligible"]
    Due --> Publish["Worker publishes replacement"]
```

The contract comments specify that the offline rule moves with the body when the caller sends one. This prevents a replacement payload from being persisted with stale machine-reconnect behavior.

## Rerun Flow

Reruns use a two-step conceptual process: schedule the rerun, then record its first publication. `scheduleRerun` handles the scheduling metadata, while `markRerunPublished` accepts the complete `RerunPublication` command once a new dispatch has been published.

```mermaid
flowchart LR
    Existing["Existing Delivery"] --> Schedule["scheduleRerun"]
    Schedule --> Waiting["Rerun waiting for due time"]
    Waiting --> Publish["Publish rerun"]
    Publish --> Command["Build RerunPublication"]
    Command --> Record["markRerunPublished"]
    Record --> Answer["Agent may acknowledge rerun"]
```

The publication command is written before the agent can answer, which gives subsequent acknowledgement or completion handling a durable dispatch identity to reference.

## Concurrency and Consistency

The method signatures reveal several consistency rules:

- **Status guards:** mutation methods receive `Set<DeliveryStatus> from`; implementations should update only when the current row status is in that set.
- **Dispatch identity:** acknowledgement, completion, failure, and rerun operations can carry a `dispatchId`, binding an outcome to a particular publication.
- **Primary reads:** `findByIdOnPrimary` explicitly avoids an eventually consistent read path when the caller needs the latest row.
- **Bounded polling:** all due queries accept `limit`, preventing an unbounded dispatch batch.
- **Instant-based timestamps:** `Instant` is used for due, dispatch, acknowledgement, publication, completion, and expiry times, keeping the contract timezone-neutral.
- **Boolean mutation results:** write methods report whether the intended transition was applied, leaving retry or reconciliation decisions to the caller.

## Integration Guidance

When implementing or consuming this contract:

1. Query with the narrowest status and type filters available.
2. Pass a bounded `limit` for every polling operation.
3. Capture the delivery's current status before performing external work and pass it as the guarded `from` set.
4. Persist publication metadata before relying on a later agent response.
5. Preserve the dispatch identifier when processing acknowledgements, failures, and reruns.
6. Check every boolean mutation result and reconcile rejected transitions instead of treating them as successful.
7. Use `PayloadReplacement` only for a delivery whose payload has not been received, as required by its contract comment.
8. Use `RerunPublication` for the first publication of a rerun, not as a substitute for ordinary completion or acknowledgement updates.

## Relationship to Neighboring Modules

The Delivery Contract is the public boundary of the delivery repository area. The module tree identifies two neighboring implementation concerns:

- **Delivery Persistence** supplies the concrete Mongo implementation of `CustomMachineDeliveryRepository`.
- **Delivery Sequencing** supplies sequence-related persistence for machine delivery ordering.

Those implementation modules are part of the same `data-mongo-sync` delivery repository area. This document intentionally describes only the contract types supplied here and does not duplicate implementation-specific query or index details.

## Error and Retry Semantics

The contract distinguishes several recovery paths without prescribing a retry policy:

- `postponeAfterError` records a delayed retry after an error path.
- `scheduleRerun` records a deliberate rerun and its rerun count.
- `markFailed` records a terminal or failure observation, including a structured `DeliveryFailure` and, in one overload, an error string.
- `markRepublished` records another publication attempt and its attempt count.

Whether a failure is retried, rerun, retained, or expired is determined by the caller and the delivery domain policy. Implementations should preserve the supplied timestamps and counters rather than deriving policy that is not expressed by the contract.

## Summary

Delivery Contract provides the durable, concurrency-aware vocabulary for machine delivery records:

- due work can be selected by status and type;
- delivery outcomes can be recorded with guarded transitions;
- payloads can be replaced before receipt without losing offline behavior;
- reruns can be scheduled and durably published with a new dispatch identity; and
- primary reads and boolean mutation results let callers coordinate safely across workers.

Its value is the boundary it establishes between delivery orchestration and Mongo persistence: orchestration decides what should happen, while the repository implementation applies that decision only when the delivery row is still in an expected state.
