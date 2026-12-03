# Delivery Persistence

The Delivery Persistence module implements the MongoDB persistence boundary for machine-delivery records. It provides the tenant-scoped, compare-and-update operations used to discover due deliveries, publish or postpone dispatches, record agent outcomes, schedule reruns, and replace delivery payloads safely when multiple workers or delivery generations overlap.

The implementation is `CustomMachineDeliveryRepositoryImpl`, which is enabled only when tenant isolation is active. It implements the `CustomMachineDeliveryRepository` contract and uses `TenantAwareMongoTemplate` through `TenantAwareRepositorySupport`.

Source: [CustomMachineDeliveryRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/impl/CustomMachineDeliveryRepositoryImpl.java)

## Module Scope

Delivery Persistence is the persistence child of the delivery-repository area in the MongoDB synchronization module. Its neighboring delivery concerns are represented by the repository contract, rerun-publication input, payload-replacement input, and delivery-sequencing persistence. This module focuses specifically on the MongoDB reads and conditional updates for `MachineDelivery` records.

It does not define the delivery domain model, delivery status values, delivery failure model, or dispatch sequencing policy. Those are supplied through the delivery repository contract and the delivery document types used by the implementation.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Delivery worker or service"] --> Contract["CustomMachineDeliveryRepository"]
    Contract --> Impl["CustomMachineDeliveryRepositoryImpl"]
    Impl --> Support["TenantAwareRepositorySupport"]
    Support --> Template["TenantAwareMongoTemplate"]
    Template --> Mongo["MongoDB MachineDelivery records"]
    Impl --> Domain["MachineDelivery and delivery value objects"]
```

The implementation has four important architectural properties:

- **Tenant scoping:** The repository inherits tenant context and writes the active tenant identifier during pending upserts.
- **Primary-consistent reads:** Due-item scans and point lookups explicitly use the MongoDB primary to avoid acting on stale secondary data.
- **Conditional state transitions:** Mutations include the status, dispatch timestamp, dispatch identifier, attempt count, or rerun count observed by the caller.
- **Field-level updates:** Updates use `$set`, `$unset`, and `$inc` rather than replacing the complete MongoDB document. This preserves tenant-scoped fields and makes clearing stale state explicit.

## Persistence Responsibilities

### Due Delivery Discovery

The module exposes three due-item queries:

- `findDue(status, before, limit)` selects records with the requested status and a `dueAt` earlier than the cutoff.
- `findDue(status, types, before, limit)` applies the same cutoff while restricting records to a set of delivery types.
- `findDueExcept(status, types, before, limit)` excludes the supplied delivery types.

All three paths sort by `dueAt` in ascending order, apply the caller-provided limit, and read from the primary. This gives workers an oldest-due-first batch and avoids a secondary-readable row appearing due after another worker has already acted on the primary.

### Primary Point Lookup

`findByIdOnPrimary` retrieves one delivery by identifier with `ReadPreference.primary()`. The explicit primary read is important for immediate status reporting: a receiver may report by key milliseconds after a row is written, before a secondary has caught up.

### Pending Upsert

`upsertPending` inserts or updates a pending delivery only when the stored row is not newer than the incoming sequence:

1. The incoming domain object is converted into a BSON document.
2. The update sets the active tenant identifier.
3. Payload JSON and outcome fields from an earlier dispatch are unset.
4. Converted fields are applied individually, except `_id`.
5. The update is attempted with a filter matching the identifier and either no sequence or an older sequence.
6. A duplicate-key race is handled by retrying a conditional `updateFirst`.

The method returns `true` when the operation inserted or updated the row and `false` when a newer decision already owns it, or when the retry could not match the row. The sequence filter prevents an older rollout or force operation from overwriting a newer delivery decision.

## Delivery State Transitions

The repository does not perform unconstrained state changes. Each transition specifies the statuses from which it is valid and usually identifies the dispatch generation that the caller observed.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PUBLISHED: dispatch is published
    PUBLISHED --> ACKED: agent acknowledges
    PUBLISHED --> DONE: dispatch completes
    PUBLISHED --> CANCELLED: dispatch is cancelled
    PUBLISHED --> FAILED: dispatch fails
    PUBLISHED --> PENDING: rerun is scheduled
    ACKED --> DONE: dispatch completes
    ACKED --> FAILED: completion fails
    DONE --> PENDING: rerun is scheduled
    FAILED --> PENDING: rerun is scheduled
    CANCELLED --> PENDING: rerun is scheduled
    PENDING --> PUBLISHED: rerun is published
```

The concrete status names available to callers come from `DeliveryStatus`; the implementation directly assigns `ACKED`, `DONE`, `CANCELLED`, `FAILED`, and `PENDING` where appropriate. The published state is represented by the existing state held by the delivery record rather than assigned by this class.

## Conditional Update Model

The implementation builds reusable predicates to ensure that a late or duplicate event cannot close a newer dispatch:

- `stillIn(id, from)` requires the identifier and one of the caller-supplied source statuses.
- `sameDispatch(id, from, dispatchedAt)` additionally requires the dispatch timestamp observed by the caller.
- `thisDispatch(id, from, dispatchId)` additionally requires the exact dispatch identifier.
- `publishedDispatch(id, from, dispatchId)` requires the dispatch identifier and rejects a rerun that has been scheduled but not published.
- `runNumber(reruns)` prevents a second closer from applying to a different rerun generation.

The update helper returns `true` only when MongoDB reports a modified document. Consequently, a `false` result means the caller's view was stale, the record was no longer in an allowed status, or the requested update produced no modification. Callers should treat this result as a lost compare-and-update race rather than assume that the record was changed.

```mermaid
flowchart TD
    Event["Worker event"] --> Predicate["Build identifier and generation predicate"]
    Predicate --> Status["Require an allowed source status"]
    Status --> Generation["Require dispatch timestamp or dispatch ID"]
    Generation --> Update["MongoDB updateFirst"]
    Update -->|"modified"| Applied["Return true"]
    Update -->|"not modified"| Rejected["Return false for stale event"]
```

## Operation Reference

### Publication And Retry Operations

| Operation | Matching guard | Main update |
| --- | --- | --- |
| `markRepublished` | Same identifier, source statuses, dispatch timestamp, and attempt count | Increment attempts and set the next due time |
| `postpone` | Same identifier, source statuses, and dispatch timestamp | Set the next due time |
| `postponeAfterError` | Same identifier, source statuses, and dispatch timestamp | Increment errors and set the next due time |
| `markRerunPublished` | Same dispatch and zero attempts | Set the new dispatch ID, publication time, first attempt, and due time |

`markRepublished` includes the expected attempt count in its filter. This makes an attempt increment conditional on the worker still observing the same attempt value.

### Outcome Operations

| Operation | Matching guard | Main update |
| --- | --- | --- |
| `markAcked` | Current dispatch ID and source statuses | Set `ACKED`, acknowledgment time, and due time |
| `markDone` | Current dispatch ID and source statuses | Set `DONE`, finish time, and expiration time |
| `markCancelled` | Dispatch timestamp and source statuses | Set `CANCELLED`, finish time, and expiration time |
| `markFailed` with dispatch time | Dispatch timestamp and source statuses | Set `FAILED`, failure, finish time, and expiration time |
| `markFailed` with dispatch ID and error | Published dispatch, source statuses, and dispatch ID | Set `FAILED`, failure, error, finish time, and expiration time |

Closing an item also unsets `payloadJson`. The persisted payload body is therefore not retained by the closing update path.

### Rerun Operations

`scheduleRerun` has overloads for timestamp-based and dispatch-ID-based callers. Both paths require the expected rerun generation and then:

- return the record to `PENDING`;
- reset attempts and errors to zero;
- increment the rerun count;
- set the next due time; and
- clear acknowledgment, finish, failure, and error fields.

The dispatch ID intentionally remains until `markRerunPublished` records the first publication of the new run. This allows a late completion event from the prior run to close the row while the rerun is still waiting to publish.

`markRerunPublished` then assigns the new dispatch ID, publication timestamp, first attempt, and due time only when attempts are still zero. This prevents a duplicate publication callback from replacing the active run.

### Payload Replacement

`replacePayload` changes the payload identifier and advances the dispatch identifier only when the caller's dispatch ID and source status still match. It also updates the due time, clears cached payload JSON, and optionally moves the offline behavior and reconnect window with the new payload.

The conditional dispatch-ID check ensures that when two replacements occur concurrently, a later caller does not have its body overwritten by an older caller that is still holding an earlier dispatch generation.

## Data And Field Semantics

The implementation centralizes persisted field names to avoid spelling differences between query and update paths. The principal fields are:

| Field | Purpose in persistence logic |
| --- | --- |
| `_id` | Stable delivery identifier; never overwritten during a pending upsert |
| `tenantId` | Tenant scope written from the repository's active tenant context |
| `status` | Current delivery lifecycle state |
| `type` | Delivery type used by inclusive and exclusive due scans |
| `sequence` | Ordering value used to reject older pending decisions |
| `dispatchId` | Exact dispatch generation used for outcome correlation |
| `dispatchedAt` | Dispatch-generation timestamp used by timestamp-based correlation |
| `attempts` | Number of publication attempts for the current run |
| `errors` | Count of postpone-after-error events |
| `reruns` | Rerun generation counter |
| `dueAt` | Next time at which the row is eligible for processing |
| `payloadId` and `payloadJson` | Payload identity and materialized payload body; JSON is cleared on replacement and closure |
| `ackedAt`, `finishedAt`, `expiresAt` | Lifecycle timestamps |
| `failure` and `error` | Structured and textual failure details |
| `offlineBehavior` and `reconnectWindowSeconds` | Offline delivery policy, including payload replacement updates |

Null values from the converted pending document are not used to clear fields automatically. The implementation explicitly unsets fields whose previous dispatch state must not survive a new pending decision. This is why pending upsert, rerun, replacement, and closure each have deliberate `$unset` operations.

## Concurrency And Consistency

### Tenant Isolation

The class is annotated with `@ConditionalOnProperty` for `openframe.tenant-isolation.enabled=true`. When the property is not enabled, this implementation is not registered through the conditional configuration path. When it is active, the class inherits tenant-aware repository support and writes the current tenant ID as part of an upsert.

The implementation's tenant-aware template and support base are therefore part of the safety boundary. The repository should be used through the configured tenant context rather than with an unscoped MongoDB template.

### Primary Reads

Both due scans and point lookups use the primary. This is an intentional consistency choice rather than a performance default. Delivery processing depends on seeing the newest dispatch and due-time values so that a worker does not resend or re-close a record based on replica lag.

### Duplicate-Key Handling

Two workers may both observe that an upsert is needed. If one inserts first, the other can receive `DuplicateKeyException` because its conditional upsert filter no longer matches the insertion state. The implementation catches that exception and performs a conditional update. The retry preserves the same ordering rule and reports whether the incoming decision still won.

### Late Events

Late events are safe when callers provide the dispatch generation they observed. The update predicate rejects events for a different dispatch, a disallowed status, or a different rerun count. This is the central protection against a previous run closing a newer run.

## End-To-End Processing Flow

```mermaid
sequenceDiagram
    participant Worker as Delivery worker
    participant Repo as Delivery Persistence
    participant Mongo as MongoDB primary
    Worker->>Repo: findDue(status, types, before, limit)
    Repo->>Mongo: Primary read sorted by dueAt
    Mongo-->>Repo: MachineDelivery batch
    Repo-->>Worker: Due deliveries
    Worker->>Repo: markRepublished or postpone
    Repo->>Mongo: Conditional update by status and dispatch timestamp
    Mongo-->>Repo: Modified count
    Repo-->>Worker: Boolean result
    Worker->>Repo: markAcked, markDone, or markFailed
    Repo->>Mongo: Conditional update by status and dispatch ID
    Mongo-->>Repo: Modified count
    Repo-->>Worker: Boolean result
```

A typical worker should preserve the dispatch timestamp or dispatch ID returned or observed during its processing and pass it back to every mutation. A `false` result indicates that another state transition won the race or that the row is no longer eligible for the requested transition.

## Failure And Retry Behavior

Delivery Persistence records failures but does not itself decide retry policy. The caller chooses whether to postpone, schedule a rerun, or close the record as failed. The repository provides separate persistence operations so that those policies have distinct effects:

- **Transient scheduling delay:** `postpone` changes only `dueAt`.
- **Error-backed delay:** `postponeAfterError` increments `errors` and changes `dueAt`.
- **Publication retry:** `markRepublished` increments `attempts` and changes `dueAt` when the expected attempt count still matches.
- **New run:** `scheduleRerun` resets current-run counters and increments `reruns`.
- **Terminal failure:** `markFailed` stores failure details and closes the current run.

This separation keeps the repository deterministic and leaves backoff, retry limits, and business decisions to higher-level delivery orchestration.

## Integration Guidance

When adding a new delivery mutation, preserve the existing design principles:

1. Match the identifier and allowed source statuses.
2. Include the exact dispatch generation when the operation is tied to one publication.
3. Include the rerun count when the operation is tied to one rerun.
4. Use field-level updates rather than replacing the document.
5. Explicitly unset stale lifecycle or payload fields.
6. Return the result of a conditional update so callers can detect races.
7. Use the tenant-aware template and preserve primary-read behavior for processing-critical reads.

When changing a persisted field, update both the field constant and every query or update path that depends on its semantics. In particular, changes to dispatch IDs, timestamps, attempts, and rerun counts can alter the stale-event protections used by all delivery workers.

## Summary

Delivery Persistence is a concurrency-aware MongoDB adapter for tenant-scoped machine delivery records. Its core guarantees are oldest-due-first primary reads, sequence-aware pending upserts, generation-aware outcome updates, explicit cleanup of stale fields, and boolean results that expose compare-and-update races. These guarantees allow delivery workers to retry, rerun, replace, and complete machine deliveries without allowing stale events or replica lag to corrupt a newer dispatch.
