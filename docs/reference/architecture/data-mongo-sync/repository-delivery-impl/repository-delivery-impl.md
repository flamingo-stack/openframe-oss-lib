# Repository Delivery Impl

## Purpose

The Repository Delivery Impl module provides the tenant-scoped MongoDB implementations for machine-delivery persistence. It is part of the `openframe-data-mongo-sync` library and coordinates two related concerns:

- Persisting and advancing the lifecycle of `MachineDelivery` records.
- Allocating monotonic delivery sequence numbers per tenant.

The implementations are enabled only when `openframe.tenant-isolation.enabled` is set to `true`. Both repositories extend the shared tenant-aware repository support layer, so MongoDB operations are executed through the tenant-aware template and are scoped to the current tenant.

## Module Contents

- [Machine Delivery Repository](machine_delivery_repository.md) — implements delivery lookup, upsert, dispatch confirmation, retry, rerun, payload replacement, and terminal-state transitions.
- [Machine Delivery Sequence](machine_delivery_sequence.md) — atomically allocates the next delivery sequence number for the current tenant.

## Architecture Overview

The module sits between delivery orchestration code and MongoDB. The delivery contract and document types are defined by adjacent delivery repository and document modules; this module supplies the concrete persistence behavior.

```mermaid
flowchart LR
    Orchestrator["Delivery Orchestrator"] --> Contract["Custom Machine Delivery Repository"]
    Orchestrator --> SequenceContract["Machine Delivery Sequence Repository"]
    Contract --> DeliveryImpl["Custom Machine Delivery Repository Impl"]
    SequenceContract --> SequenceImpl["Machine Delivery Sequence Repository Impl"]
    DeliveryImpl --> TenantSupport["Tenant Aware Repository Support"]
    SequenceImpl --> TenantSupport
    TenantSupport --> MongoTemplate["Tenant Aware Mongo Template"]
    MongoTemplate --> DeliveryCollection["Machine Delivery Documents"]
    MongoTemplate --> SequenceCollection["Machine Delivery Sequence Documents"]
```

## Runtime Boundaries

### Tenant Isolation

Both implementations inherit `tenantId()` and the MongoDB access facilities from `TenantAwareRepositorySupport`. The delivery upsert explicitly writes `tenantId` into the document update. The sequence repository uses the current tenant identifier as the sequence document identifier. This prevents delivery state and sequence counters from crossing tenant boundaries.

The Spring condition on both classes means that these beans are not created when tenant isolation is disabled. Applications using this module must therefore provide the required tenant-isolation configuration and a tenant-aware MongoDB template.

### MongoDB Read Consistency

Delivery polling uses different read preferences according to the consistency requirement:

- Candidate machine identifiers may be read from a secondary because they are only used to select machines for later work.
- Rows used for dispatch, acknowledgement, completion, and open-delivery inspection are read from the primary.
- Due-delivery queries are read from the primary so replication lag cannot cause a row to be dispatched again after the primary has already advanced it.
- The unbounded machine-scoped due query also sorts by the oldest due time first and reads from the primary.

## Delivery State Model

`CustomMachineDeliveryRepositoryImpl` updates records with conditional MongoDB operations. Each operation includes the expected current status and either the dispatch timestamp or dispatch identifier. This makes late agent reports and competing workers harmless: a stale caller generally matches no document and receives `false` or an empty `Optional`.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PENDING: postpone or retry
    PENDING --> ACKED: mark acknowledged
    PENDING --> DONE: mark done
    PENDING --> FAILED: mark failed
    PENDING --> CANCELLED: mark cancelled
    ACKED --> PENDING: schedule rerun
    ACKED --> DONE: mark done
    ACKED --> FAILED: mark failed
    FAILED --> PENDING: schedule rerun
    CANCELLED --> PENDING: schedule rerun
    DONE --> [*]
```

The exact transitions permitted by a caller are constrained by the `from` status set supplied to each method. A rerun resets attempt and error counters, increments the rerun count, clears terminal metadata, and returns the record to `PENDING` for a later publication.

## Delivery Lifecycle

### 1. Upsert a Pending Delivery

`upsertPending` serializes the supplied delivery using the Spring Mongo converter and applies field-level `$set` operations rather than replacing the document. The update always sets the current tenant and explicitly unsets fields that must not survive a new publication, including payload JSON, acknowledgement time, completion time, failure, and error details.

The upsert filter is keyed by delivery ID and accepts only a missing sequence or an older sequence. A newer sequence therefore wins over an older rollout or force operation. If a duplicate-key race occurs because another process inserted the row after the filter was evaluated, the implementation retries with `updateFirst` and reports whether the newer operation still matched.

### 2. Find Work

The repository supports several polling shapes:

- Find due rows by status and cutoff time.
- Find due rows by status, a set of delivery types, and cutoff time.
- Find candidate machine IDs with due rows.
- Find due rows for named machines while excluding selected types.
- Find currently open deliveries for one machine.
- Find a delivery by ID on the primary.

Due rows are ordered by `dueAt` ascending. Limited queries prevent a polling cycle from taking unbounded work, while the machine-scoped query without a limit relies on the caller’s finite machine set so an older row cannot remain hidden behind unrelated rows indefinitely.

### 3. Record Dispatch and Retry Outcomes

The implementation distinguishes the dispatch observed by the caller:

- Timestamp-based predicates protect operations that observe a dispatch timestamp.
- Dispatch-ID predicates protect operations that observe a particular published dispatch.
- Attempt counts protect republish operations from incrementing a newer attempt.
- Rerun counts protect a caller from closing or rescheduling the same rerun twice.

`markRepublished` increments attempts and moves the due time. `postpone` changes only the due time. `postponeAfterError` also increments the error count.

### 4. Close or Rerun a Delivery

Completion, cancellation, and failure set the terminal status, finish time, and expiration time. Closing a row also unsets the stored payload JSON. Failure methods preserve structured failure information, and the dispatch-ID overload can additionally store an error string.

`scheduleRerun` changes the row back to `PENDING`, resets attempts and errors, increments reruns, sets the next due time, and clears acknowledgement, finish, failure, and error fields. The dispatch identifier remains until the rerun is published, allowing a late report from the existing run to close the correct row according to the repository’s publication rules.

`markRerunPublished` then records the new dispatch identifier, publication time, first attempt, and next due time. It only matches an unpublished rerun whose attempts are still zero.

### 5. Replace a Payload

`replacePayload` changes the payload identifier, next dispatch identifier, and due time for exactly the dispatch observed by the caller. It clears materialized payload JSON so the next read can resolve the new payload. Optional offline behavior and reconnect-window values are updated only when supplied.

## Sequence Allocation

`MachineDeliverySequenceRepositoryImpl` stores one `MachineDeliverySequence` document per tenant. The tenant identifier is used as `_id`, and `findAndModify` performs an atomic `$inc` on `value` with upsert enabled and returns the new document.

```mermaid
sequenceDiagram
    participant Publisher as "Delivery Publisher"
    participant Sequence as "Sequence Repository"
    participant Mongo as "MongoDB"

    Publisher->>Sequence: next()
    Sequence->>Mongo: findAndModify tenant document with $inc
    Mongo-->>Sequence: updated sequence document
    Sequence-->>Publisher: next value
```

Because increment and read-back happen in one atomic MongoDB operation, concurrent publishers for the same tenant receive distinct values and the counter does not move backward. The sequence document is independent from individual delivery documents, while tenant identity keeps allocation isolated.

## Concurrency and Idempotency

The module is designed for multiple workers and delayed agent reports:

1. Query predicates include the expected state and dispatch identity.
2. MongoDB performs the update atomically against the matching row.
3. A stale worker receives no modification rather than overwriting a newer dispatch.
4. A duplicate-key race during pending upsert falls back to a conditional update.
5. Sequence allocation uses atomic increment rather than read-modify-write logic.

These guarantees are local persistence guarantees. Delivery orchestration remains responsible for choosing retry schedules, publishing messages, and interpreting a `false` result or empty return as a lost race or no longer applicable transition.

## Data Fields Used by the Implementations

The repositories address the following logical fields in `MachineDelivery` documents:

| Field group | Fields | Role |
|---|---|---|
| Identity and tenancy | `_id`, `tenantId`, `machineId` | Identify the delivery and scope it to a tenant and machine. |
| Dispatch ordering | `sequence`, `dispatchId`, `dispatchedAt` | Reject older decisions and match the observed publication. |
| Lifecycle | `status`, `dueAt`, `ackedAt`, `finishedAt`, `expiresAt` | Track delivery progress and scheduling. |
| Retry accounting | `attempts`, `errors`, `reruns` | Prevent duplicate updates and record retry history. |
| Payload and offline behavior | `payloadId`, `payloadJson`, `offlineBehavior`, `reconnectWindowSeconds` | Identify and refresh the command payload and delivery policy. |
| Failure and lineage | `failure`, `error`, `parentEventId`, `rootEventId` | Preserve failure details and event ancestry. |

## Operational Considerations

- Enable tenant isolation before relying on these implementations; otherwise the conditional beans are absent.
- Ensure the MongoDB indexes used by the surrounding data module support status, due time, machine ID, type, dispatch identity, and sequence predicates at the expected tenant scale.
- Preserve primary reads for state-sensitive paths. Replacing them with secondary reads can reintroduce duplicate dispatches or stale acknowledgements.
- Treat boolean `false` results as a normal concurrency outcome, not automatically as a database failure.
- Keep delivery and sequence operations within the same tenant context used by the caller.

## Published Library Context

The implementation is delivered as part of the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact at version `7.3.41` in the repository’s published artifact set. The OpenFrame OSS Tenant consumes the corresponding data MongoDB modules at its pinned dependency version. This module is an internal implementation surface of that library, so changes to repository contracts, document fields, or state predicates can affect downstream services.

## Maintenance Guidance

When changing this module, verify all of the following:

- A new lifecycle transition includes both a status guard and a dispatch or run guard where needed.
- Any field cleared during publication or rerun is explicitly unset, because null-valued fields are not automatically written.
- A new read path has an intentional read preference.
- A sequence change remains atomic and tenant-keyed.
- Duplicate-key and lost-race behavior remains deterministic.
- Tests cover stale dispatches, concurrent upserts, rerun publication, delayed agent reports, and tenant separation.
