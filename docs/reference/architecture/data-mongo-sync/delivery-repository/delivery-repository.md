# Delivery Repository

The Delivery Repository module provides the tenant-scoped MongoDB persistence boundary for machine delivery work. It stores and advances `MachineDelivery` records, selects work that is due, protects state transitions from stale acknowledgements, supports reruns and payload replacement, and allocates monotonically increasing delivery sequence numbers.

The module is part of the `data-mongo-sync` library. Its implementation is enabled only when `openframe.tenant-isolation.enabled` is `true` and uses `TenantAwareMongoTemplate` through `TenantAwareRepositorySupport`.

## Purpose And Responsibilities

The Delivery Repository has four closely related responsibilities:

- **Due-work selection:** Find pending or otherwise eligible deliveries before a cutoff, optionally filtered by delivery type, oldest due first.
- **Conditional lifecycle updates:** Move a delivery through dispatch, acknowledgement, completion, cancellation, failure, postponement, and rerun states only when the caller's view of the row is still current.
- **Payload and rerun coordination:** Replace a not-yet-received payload or publish the next rerun without allowing a newer dispatch to be overwritten.
- **Tenant-local sequencing:** Atomically allocate the next delivery sequence number for the current tenant.

The repository deliberately returns booleans for conditional writes. `true` means the expected version of the row was modified; `false` means the row was absent, no longer matched the expected state, or was superseded by a newer operation.

## Module Location

The implementation is located under `openframe-data-mongo-sync`:

- [CustomMachineDeliveryRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/CustomMachineDeliveryRepository.java)
- [PayloadReplacement.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/PayloadReplacement.java)
- [RerunPublication.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/RerunPublication.java)
- [CustomMachineDeliveryRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/impl/CustomMachineDeliveryRepositoryImpl.java)
- [MachineDeliverySequenceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/impl/MachineDeliverySequenceRepositoryImpl.java)

## Architecture Overview

The public repository interface separates delivery operations from MongoDB query construction. Two immutable command objects carry the data needed for compound transitions, while the implementations apply tenant-aware atomic updates.

```mermaid
flowchart LR
    Caller["Delivery Scheduler or Agent Handler"] --> DeliveryPort["Custom Machine Delivery Repository"]
    Caller --> SequencePort["Machine Delivery Sequence Repository"]
    DeliveryPort --> DeliveryImpl["Custom Machine Delivery Repository Implementation"]
    SequencePort --> SequenceImpl["Machine Delivery Sequence Repository Implementation"]
    DeliveryImpl --> Support["Tenant Aware Repository Support"]
    SequenceImpl --> Support
    Support --> Mongo["Tenant Aware Mongo Template"]
    Mongo --> DeliveryCollection["Machine Delivery Documents"]
    Mongo --> SequenceCollection["Tenant Sequence Document"]
    DeliveryImpl --> Replacement["Payload Replacement"]
    DeliveryImpl --> Publication["Rerun Publication"]
```

## Core Components

### Custom Machine Delivery Repository

`CustomMachineDeliveryRepository` defines the persistence contract for a machine delivery row. Its methods fall into five groups:

1. **Queries:** `findDue`, its type-filtered variants, and `findByIdOnPrimary`.
2. **Initial write:** `upsertPending`.
3. **Dispatch lifecycle:** `markRepublished`, `postpone`, `postponeAfterError`, `markAcked`, `markDone`, `markCancelled`, and `markFailed`.
4. **Reruns:** `scheduleRerun` and `markRerunPublished`.
5. **Body changes:** `replacePayload`.

The overloads that accept a dispatch timestamp are useful before an agent has supplied a dispatch identifier. The overloads that accept `dispatchId` are used once the agent can identify the exact published dispatch.

### Payload Replacement

`PayloadReplacement` is an immutable Lombok value object built with a builder. It describes a replacement body for a row whose current dispatch has not yet been received by the agent.

Its fields identify:

- the delivery row and expected source statuses;
- the dispatch currently observed by the caller;
- the replacement payload and next dispatch identifiers;
- the new due time;
- optional offline behavior and reconnect-window policy.

The implementation changes the payload reference and dispatch identifier, makes the row due at the supplied time, and removes materialized `payloadJson` so the body is regenerated or read consistently.

### Rerun Publication

`RerunPublication` represents the first publication of a rerun. It records the row, expected source statuses, the original dispatch timestamp, the new dispatch identifier, publication time, and next due time.

The object exists because scheduling a rerun and publishing that rerun are separate operations. The repository first resets the row to `PENDING`; `markRerunPublished` then records the new dispatch and counts its first attempt.

### Custom Machine Delivery Repository Implementation

`CustomMachineDeliveryRepositoryImpl` extends `TenantAwareRepositorySupport` and performs all delivery reads and writes with `TenantAwareMongoTemplate`. It is conditional on tenant isolation being enabled.

Important implementation policies include:

- MongoDB updates use field-level `$set`, `$unset`, `$inc`, and status predicates rather than replacing an entire document.
- Delivery due scans and identifier reads use the primary to avoid replica lag causing duplicate sends or stale agent responses.
- Every conditional update includes both the row identifier and an expected status set.
- Dispatch-sensitive transitions additionally match the dispatch timestamp or dispatch identifier.
- Closed states clear `payloadJson`, while terminal metadata such as finish and expiry timestamps is retained.

### Machine Delivery Sequence Repository Implementation

`MachineDeliverySequenceRepositoryImpl` extends the same tenant-aware support base and implements `MachineDeliverySequenceRepository`. Its `next()` method performs one atomic `findAndModify` with an upsert and returns the incremented value.

The sequence document is keyed by the current tenant identifier. Consequently, sequence values are unique and monotonic within a tenant without requiring application-level locking.

## Delivery Lifecycle

The repository models delivery processing as conditional transitions. The caller supplies the statuses from which a transition is valid, allowing the same method to support more than one legal preceding state without weakening stale-write protection.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PENDING: postpone or republish
    PENDING --> ACKED: agent acknowledgement
    PENDING --> DONE: completion for published dispatch
    PENDING --> CANCELLED: cancellation
    PENDING --> FAILED: terminal failure
    ACKED --> DONE: completion
    ACKED --> FAILED: terminal failure
    PENDING --> PENDING: schedule rerun
    PENDING --> PENDING: publish rerun
    PENDING --> PENDING: replace payload
    DONE --> [*]
    CANCELLED --> [*]
    FAILED --> [*]
```

The state diagram is conceptual. The repository does not enforce a single hard-coded transition graph; callers provide the allowed `from` statuses, and the conditional MongoDB filter decides whether the transition is still valid.

## Query Behavior

### Due Delivery Queries

The three due-query variants build a status and due-time predicate, then optionally constrain `type`:

- `findDue(status, before, limit)` matches one status.
- `findDue(status, types, before, limit)` matches types in the supplied set.
- `findDueExcept(status, types, before, limit)` excludes the supplied types.

Results are sorted by `dueAt` ascending and limited before being returned. The ordering makes the oldest eligible work visible first and bounds each sweep.

### Primary Reads

`findByIdOnPrimary` reads by `_id` with `ReadPreference.primary()`. Due scans use the primary for the same reason: a secondary that has not observed a recent update could incorrectly make a just-republished row appear due again.

## Conditional Write Semantics

### Initial Upsert

`upsertPending` writes a pending delivery only when the incoming sequence is not older than the stored sequence. The filter allows a row with no sequence or a lower sequence and excludes a newer decision.

The update always sets the tenant identifier and explicitly unsets fields that belong to a previous dispatch, including payload JSON, acknowledgement and completion timestamps, failure, and error details. Converted delivery fields are then applied individually. If an upsert races with another insert and MongoDB raises `DuplicateKeyException`, the implementation retries with `updateFirst` and reports whether the expected row was matched.

### Dispatch And Retry Updates

- `markRepublished` requires the same dispatch timestamp and expected attempt count, increments attempts, and moves `dueAt`.
- `postpone` changes only `dueAt` for the matching dispatch.
- `postponeAfterError` increments the error count and changes `dueAt`.
- `markAcked` records `ACKED`, acknowledgement time, and the next due time.

The attempt-count predicate in `markRepublished` prevents two workers from counting the same retry concurrently.

### Terminal Updates

`markDone`, `markCancelled`, and `markFailed` use a shared closed update that sets the terminal status, finish time, and expiry time, and removes `payloadJson`.

Failure variants additionally preserve structured `DeliveryFailure` data. The variant with an error string records the textual error and requires a published dispatch, preventing a scheduled-but-not-yet-published rerun from being closed by a late response.

### Rerun Updates

Scheduling a rerun resets status to `PENDING`, attempts and errors to zero, increments the rerun counter, sets the next due time, and clears acknowledgement, finish, failure, and error fields. The existing dispatch identifier intentionally remains until the rerun is published, so a late response for the prior published dispatch can still be correlated.

`markRerunPublished` requires attempts to be zero, writes the new dispatch identifier and publication timestamp, sets attempts to one, and applies the next due time. This makes the first rerun publication an explicit compare-and-set operation.

### Payload Replacement

`replacePayload` matches the dispatch observed by the caller. It writes the replacement payload identifier, next dispatch identifier, and due time, removes serialized payload JSON, and conditionally updates offline behavior and reconnect-window settings when those values are non-null.

If two replacement requests race, only a request matching the currently observed dispatch can modify the row. A later dispatch therefore protects itself from an older caller.

## Concurrency And Consistency

The repository uses optimistic concurrency at the document level:

1. A caller reads or receives a delivery snapshot.
2. The caller invokes a transition with the snapshot's status and dispatch identity.
3. MongoDB applies the update only if the row still matches those predicates.
4. The boolean result tells the caller whether it won the race.

This approach handles duplicate agent messages, multiple scheduler pods, late acknowledgements, and rollout decisions that arrive after a newer delivery has been created. It also avoids trusting a lagging replica for operations where a stale read could cause a duplicate dispatch.

## Tenant Isolation

Both implementations inherit tenant scoping from `TenantAwareRepositorySupport`. The delivery upsert explicitly writes `tenantId`, and the sequence repository keys its counter by the current tenant. The Spring conditional property ensures these implementations are active only in deployments configured for tenant isolation.

Consumers should therefore obtain these repositories through the configured Spring context rather than constructing them directly. The Mongo template and tenant context are part of the correctness boundary.

## Data And Field Semantics

The implementation accesses the following delivery fields:

| Field | Role |
| --- | --- |
| `_id` | Stable delivery row identity. |
| `tenantId` | Tenant ownership of the row. |
| `status` | Current lifecycle state. |
| `type` | Delivery classification used by filtered sweeps. |
| `sequence` | Ordering guard for competing pending decisions. |
| `attempts` | Number of attempts for the current publication. |
| `errors` | Count of postponements caused by errors. |
| `reruns` | Number of scheduled reruns. |
| `dispatchId` | Agent-visible dispatch identity. |
| `payloadId` | Current payload reference. |
| `payloadJson` | Materialized body, cleared when the row is rewritten or closed. |
| `offlineBehavior` and `reconnectWindowSeconds` | Policy for offline machines. |
| `dispatchedAt`, `dueAt`, `ackedAt`, `finishedAt`, `expiresAt` | Scheduling and lifecycle timestamps. |
| `failure` and `error` | Structured and textual failure details. |

## Operational Guidance

- Treat a `false` result from a conditional method as a concurrency signal, not automatically as a storage failure.
- Use the primary-backed due-query methods for dispatch sweeps; substituting a secondary can reprocess recently changed rows.
- Preserve the supplied expected statuses and dispatch identity when retrying a transition. Re-reading and applying a mutation without those guards weakens idempotency.
- Allocate sequence values through `MachineDeliverySequenceRepository`; do not synthesize tenant sequence numbers in application code.
- Keep tenant isolation enabled wherever these implementations are used, because tenant scoping is part of their query and write behavior.

## Component Documentation

The implementation is divided into three focused documentation pages:

- [Delivery Contract](delivery-contract.md) covers the repository interface and immutable command objects.
- [Delivery Persistence](delivery-persistence.md) covers MongoDB queries, guarded updates, tenant scoping, and lifecycle transitions.
- [Delivery Sequencing](delivery-sequencing.md) covers atomic tenant-local sequence allocation.

## Related Module Context

The Delivery Repository is a persistence-layer component within `openframe-data-mongo-sync`. It relies on the delivery document types, status values, failure model, and sequence document supplied by the surrounding data model, while callers such as schedulers and agent-facing handlers decide when each repository operation should run. The focused pages above provide implementation detail without duplicating the module overview.
