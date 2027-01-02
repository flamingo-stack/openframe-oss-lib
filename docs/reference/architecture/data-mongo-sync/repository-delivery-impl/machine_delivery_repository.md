# Machine Delivery Repository

The Machine Delivery Repository module provides the tenant-scoped MongoDB persistence implementation for machine delivery records. It implements delivery lookup, publication, acknowledgement, completion, failure, cancellation, retry, rerun, and payload replacement operations while protecting updates from stale dispatches and concurrent writers.

The implementation is `CustomMachineDeliveryRepositoryImpl`, located in the `openframe-data-mongo-sync` library. It is enabled only when tenant isolation is active and uses `TenantAwareMongoTemplate` through `TenantAwareRepositorySupport`.

Source: [CustomMachineDeliveryRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/impl/CustomMachineDeliveryRepositoryImpl.java)

## Module Responsibilities

The Machine Delivery Repository is responsible for:

- Reading pending or open delivery records for one or more machines.
- Selecting due records in oldest-first order.
- Reading delivery state from the MongoDB primary when read-after-write consistency matters.
- Upserting a pending delivery only when it is not older than the stored sequence.
- Transitioning records through acknowledgement, completion, cancellation, and failure states.
- Rescheduling delivery after publication, errors, or a requested rerun.
- Replacing a delivery payload only when the replacement still targets the observed dispatch.
- Applying tenant identity to writes and relying on the tenant-aware persistence layer for scoped access.

It does not define the delivery domain model or the worker that invokes these operations. Those concerns are supplied by the surrounding delivery, machine, and service layers.

## Architectural Position

The module sits between delivery orchestration and MongoDB. Callers express state transitions using delivery identifiers, dispatch identifiers, timestamps, and expected prior states. The repository converts those requests into MongoDB queries and atomic updates.

```mermaid
flowchart LR
    DeliveryService["Delivery Orchestration"] --> RepositoryContract["Custom Machine Delivery Repository"]
    RepositoryContract --> RepositoryImpl["Custom Machine Delivery Repository Implementation"]
    RepositoryImpl --> TenantSupport["Tenant Aware Repository Support"]
    TenantSupport --> MongoTemplate["Tenant Aware Mongo Template"]
    MongoTemplate --> MongoDB["MongoDB Machine Delivery Collection"]
```

The implementation belongs to the `openframe-data-mongo-sync` artifact published by OpenFrame OSS Library. Its domain types, including machine delivery status, delivery type, failure information, rerun publication, and payload replacement, are consumed through the delivery repository contract and MongoDB document model.

## Activation and Tenant Isolation

The class has a `ConditionalOnProperty` annotation requiring:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

When the property is absent or disabled, this implementation is not registered by Spring. When enabled, the constructor receives a `TenantAwareMongoTemplate`, and writes explicitly set the `tenantId` field during pending upserts.

Tenant isolation is therefore part of the persistence boundary rather than a convention left to each caller. Every operation uses the tenant-aware template, while the pending upsert also writes the current tenant identifier into the document.

## Delivery Record Model

The repository addresses a `MachineDelivery` document through a stable set of MongoDB fields:

| Field | Role |
| --- | --- |
| `_id` | Delivery record identifier. |
| `tenantId` | Tenant scope applied to persisted pending records. |
| `machineId` | Target machine identifier. |
| `status` | Current delivery lifecycle state. |
| `type` | Delivery type used for inclusion or exclusion filters. |
| `attempts` | Number of attempts associated with the current publication or rerun. |
| `errors` | Count of delivery errors used by postponement logic. |
| `reruns` | Rerun generation counter. |
| `dispatchId` | Identifier of the currently published dispatch. |
| `sequence` | Ordering value used to reject an older pending decision. |
| `payloadId` | Identifier of the payload to deliver. |
| `payloadJson` | Materialized payload content, removed when a new dispatch must regenerate it. |
| `offlineBehavior` | Behavior requested when the machine is offline. |
| `reconnectWindowSeconds` | Reconnection window associated with a replacement payload. |
| `dispatchedAt` | Publication timestamp used to identify a dispatch attempt. |
| `dueAt` | Next time at which a delivery becomes eligible for processing. |
| `ackedAt` | Time at which the machine acknowledged the dispatch. |
| `finishedAt` | Time at which the delivery reached a terminal result. |
| `expiresAt` | Expiration time for a completed or cancelled record. |
| `failure` | Structured failure classification. |
| `error` | Error detail associated with an agent-reported failure. |
| `parentEventId` | Optional parent event relationship. |
| `rootEventId` | Optional root event relationship. |

The implementation uses field constants rather than repeating string literals in query and update construction. This keeps lifecycle operations aligned with the persisted document shape.

## Query and Read Behavior

### Finding Due Deliveries

The repository exposes several due-delivery queries:

- `findDue(status, before, limit)` selects records with the requested status and a `dueAt` earlier than the cutoff.
- `findDue(status, types, before, limit)` adds a delivery-type inclusion filter.
- `findDueMachineIds(status, before)` returns distinct machine identifiers for candidate selection.
- `findDueOfMachines(status, exceptTypes, machineIds, before, limit)` selects due deliveries for named machines while excluding selected types.
- The no-limit variant of `findDueOfMachines` returns all matching records for the supplied machines.

Limited due queries sort by `dueAt` ascending and read from the primary. The no-limit machine-scoped query also sorts oldest first and uses the primary. This prevents a lagging secondary from causing a sweep to observe a delivery that has already been resent or changed.

The distinct machine candidate query is intentionally allowed to read through the template's default read behavior because it produces candidates only. The subsequent machine-specific rows are read from the primary.

### Reading Current State

`findByIdOnPrimary` reads a delivery by `_id` using the primary. This supports callers that need to observe a write immediately, such as a receiver reporting a result shortly after publication.

`findOpenOfMachine` returns records for a machine whose status is `OPEN`, also from the primary. The method does not impose an explicit sort or limit.

```mermaid
flowchart TD
    Sweep["Delivery Sweep"] --> CandidateIds["Find Due Machine IDs"]
    CandidateIds --> MachineQuery["Find Due Deliveries for Named Machines"]
    MachineQuery --> Primary["MongoDB Primary Read"]
    Primary --> Dispatch["Dispatch Eligible Records"]
    Dispatch --> Result["Machine Result or Timeout"]
    Result --> Transition["Conditional State Transition"]
```

## Conditional State Transitions

The repository does not blindly update a document by identifier. Most mutations include the state and dispatch context observed by the caller. A mutation that no longer matches returns `false` or an empty `Optional`, allowing the caller to recognize that another operation has already advanced the record.

### Dispatch Matching

Three helper criteria express the concurrency contract:

- `stillIn` requires the delivery identifier and one of the expected source statuses.
- `sameDispatch` additionally requires the expected `dispatchedAt` value.
- `thisDispatch` additionally requires the expected `dispatchId`.

The distinction is important because some operations are tied to a timestamp observed during publication, while agent reports are tied to a dispatch identifier.

### Publication and Postponement

`markRepublished` increments `attempts` and sets a new `dueAt`. It requires the same delivery, an allowed source status, the expected dispatch timestamp, and the expected attempt count.

`postpone` changes only `dueAt` for the matching dispatch. `postponeAfterError` increments `errors` and changes `dueAt`, preserving the rest of the record.

### Acknowledgement and Terminal Results

`markAcked` changes the status to `ACKED`, records `ackedAt`, and updates `dueAt` using the dispatch identifier.

The terminal operations use the shared `closed` update:

- `markDone` sets `DONE`, `finishedAt`, and `expiresAt`, then returns the updated document.
- `markCancelled` sets `CANCELLED`, `finishedAt`, and `expiresAt`.
- `markFailed` sets `FAILED`, `finishedAt`, `expiresAt`, and structured failure data.
- The agent-reporting failure overload also stores an error string and returns the updated document.

Closing a delivery unsets `payloadJson`. The record retains its lifecycle metadata without keeping the materialized payload content.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> ACKED: machine acknowledges
    PENDING --> DONE: delivery completes
    PENDING --> FAILED: delivery fails
    PENDING --> CANCELLED: delivery is cancelled
    ACKED --> DONE: delivery completes
    ACKED --> FAILED: delivery fails
    ACKED --> PENDING: rerun is scheduled
    PENDING --> PENDING: republish or postpone
    DONE --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

The diagram represents the repository's supported transition intent. Exact eligibility is constrained by source-status sets, dispatch matching, and rerun generation checks supplied to each method.

## Sequence Protection During Upsert

`upsertPending` persists a pending delivery using an update made of individual `$set` operations rather than replacing the entire document. The method:

1. Converts the delivery object into a BSON document.
2. Sets the current tenant identifier.
3. Unsets fields that belong to a previous dispatch, including payload JSON, acknowledgement, completion, failure, and error fields.
4. Clears parent and root event identifiers when the incoming delivery has no parent event.
5. Copies converted fields into the update, except `_id`.
6. Filters by the delivery identifier and accepts only a missing sequence or a sequence lower than the incoming sequence.
7. Performs an upsert.

This prevents an older delivery decision from overwriting a newer one. It also avoids replacement-document behavior that could omit the tenant field from a scoped write.

If the upsert encounters a duplicate-key race, the implementation retries with `updateFirst` using the same not-outranked filter. The return value is `true` only when the competing row still matches and was updated.

```mermaid
flowchart TD
    Incoming["Incoming Pending Delivery"] --> Convert["Convert to BSON Fields"]
    Convert --> BuildUpdate["Build Field Level Update"]
    BuildUpdate --> Compare["Compare Stored Sequence"]
    Compare -->|"Missing or older"| Upsert["MongoDB Upsert"]
    Compare -->|"Newer stored decision"| Ignored["No Mutation"]
    Upsert -->|"Duplicate Key Race"| Retry["Conditional Update First"]
    Retry --> Outcome["Return Whether Row Matched"]
    Upsert --> Success["Return True"]
```

## Rerun Semantics

A rerun returns a delivery to `PENDING` through the private `rerun` update. It resets `attempts` and `errors`, increments `reruns`, sets a new due time, and clears acknowledgement, completion, failure, and error data.

`scheduleRerun` has two forms:

- A timestamp-based form for a dispatch identified by `dispatchedAt`.
- A dispatch-ID-based form for a dispatch that the caller has explicitly identified.

Both forms include the expected rerun number. This prevents a second closer or scheduler from applying the same decision after another operation has advanced the rerun counter.

`markRerunPublished` records the new dispatch identifier and publication timestamp, sets the first attempt, and assigns the next due time. It only matches a rerun whose attempt count is still zero.

The repository deliberately retains the previous `dispatchId` while a rerun is scheduled. That allows a late result from the already published run to close the row until the new run is actually published.

## Payload Replacement

`replacePayload` updates a delivery only when the caller's source statuses and dispatch identifier still match. It changes the payload identifier, next dispatch identifier, and due time, and removes `payloadJson` so that the next dispatch can materialize the replacement body.

Optional offline behavior and reconnect-window values are written only when present. This preserves existing values when the replacement request does not provide a new value.

The dispatch guard ensures that concurrent replacements do not allow an older caller to overwrite the decision made by a newer caller.

## MongoDB Consistency and Concurrency Rules

The implementation encodes several operational rules directly in its queries:

| Rule | Implementation behavior |
| --- | --- |
| Prefer current data for dispatch decisions | Due, open, and key-based reads use the primary. |
| Process older due work first | Due queries sort by ascending `dueAt`. |
| Do not overwrite a newer delivery decision | Pending upsert requires a missing or lower stored sequence. |
| Reject stale result reports | State transitions require expected status and dispatch context. |
| Prevent duplicate rerun publication | Rerun publication requires `attempts == 0`. |
| Prevent duplicate closure of a rerun | Rerun transitions require the expected rerun number. |
| Avoid stale payload content | Payload replacement and closure unset `payloadJson`. |
| Preserve tenant scope | Pending upserts set `tenantId` and all operations use the tenant-aware template. |
| Handle concurrent insertion | Duplicate-key upsert races fall back to a conditional update. |

The boolean return values are part of the concurrency protocol. `true` generally means the update matched and modified the intended row; `false` means the row was absent, already advanced, or no longer satisfied the caller's preconditions. The `Optional` return values provide the same signal while also returning the resulting document for completion and agent-reported failure operations.

## Error and Failure Handling

The repository distinguishes between:

- Delivery errors encountered while postponing a dispatch, counted in `errors`.
- Structured delivery failures stored in `failure` when a delivery reaches `FAILED`.
- An additional textual `error` supplied by the agent-reporting failure overload.
- Duplicate-key races during pending upsert, handled internally with a conditional retry.

It does not catch or translate general MongoDB failures. Infrastructure errors outside the duplicate-key case propagate to the caller.

## Operational Considerations

### Read Preference

Primary reads are intentional for records that can be acted upon immediately. A secondary may lag behind a dispatch or state transition and expose a record as still due, which could cause duplicate work. The candidate machine-ID lookup is the exception because it is only a preliminary selection step.

### Limits

Limited due queries apply the caller-provided limit after sorting by `dueAt`. The no-limit machine query does not add a repository limit because the caller has already bounded the query by a named machine collection.

### Partial Updates

All mutations use field-level updates. This preserves fields not involved in the transition and makes explicit unsets visible in the lifecycle logic. The approach is especially important for tenant identity and for clearing data from a prior dispatch.

### Indexing Implications

The implementation filters and sorts on combinations of `_id`, `status`, `type`, `machineId`, `dueAt`, `dispatchId`, `dispatchedAt`, `sequence`, `attempts`, and `reruns`. Production deployments should ensure that MongoDB indexes are designed for the actual sweep and result-reporting workloads. Index definitions are not part of the provided implementation and should not be inferred from this module alone.

## Typical Delivery Flow

```mermaid
sequenceDiagram
    participant Scheduler as Delivery Scheduler
    participant Repository as Machine Delivery Repository
    participant Mongo as MongoDB Primary
    participant Machine as Managed Machine

    Scheduler->>Repository: Find due deliveries
    Repository->>Mongo: Query by status and dueAt
    Mongo-->>Repository: Oldest eligible records
    Repository-->>Scheduler: Delivery records
    Scheduler->>Repository: Mark republished
    Repository->>Mongo: Conditional attempt update
    Scheduler->>Machine: Send dispatch
    Machine-->>Scheduler: Acknowledge or result
    Scheduler->>Repository: Mark acknowledged or terminal result
    Repository->>Mongo: Conditional state update
    Mongo-->>Repository: Match or no match
    Repository-->>Scheduler: Boolean or updated record
```

A no-match response is not necessarily an infrastructure failure. It commonly means that another worker, a newer dispatch, or a rerun has already changed the delivery and the reported result is stale.

## Boundary and Non-Responsibilities

The Machine Delivery Repository does not:

- Schedule workers or determine when a sweep runs.
- Publish messages to a machine transport.
- Generate payload bodies.
- Decide which delivery statuses are valid for a particular business operation; callers provide the allowed source-status sets.
- Define MongoDB collection indexes.
- Provide a public HTTP or GraphQL endpoint.

Its boundary is the atomic, tenant-aware persistence of machine delivery state and the consistency checks needed when multiple dispatch workers and machine result reporters operate concurrently.

## Maintenance Guidance

When changing this implementation:

1. Preserve tenant scoping for every new query and write path.
2. Add an expected-state or expected-dispatch predicate to new mutations whenever the operation is based on a caller's earlier read.
3. Decide explicitly whether a read requires the primary for read-after-write correctness.
4. Use field-level updates for lifecycle changes and explicitly unset fields that must not survive a new dispatch.
5. Keep sequence and rerun guards aligned with the caller's concurrency model.
6. Verify whether a changed public repository contract affects the `openframe-data-mongo-sync` consumers published by OpenFrame OSS Library.

The implementation is a persistence and concurrency boundary: seemingly small changes to predicates, read preference, or unset behavior can alter duplicate-delivery, stale-result, and cross-tenant isolation guarantees.