# Delivery Sequencing

## Overview

The Delivery Sequencing module provides the tenant-scoped sequence allocator used by machine-delivery persistence. It assigns the next monotonically increasing integer to a delivery by atomically incrementing a counter document in MongoDB.

The implementation is intentionally small, but it protects an important delivery invariant: concurrent dispatches belonging to the same tenant must not receive the same sequence number, and the sequence must not move backwards. Tenant resolution, MongoDB access, and repository abstraction are supplied by the shared data and repository layers.

## Module Responsibility

The module is implemented by `MachineDeliverySequenceRepositoryImpl`, a Spring Data MongoDB repository adapter. Its responsibilities are to:

- Activate only when tenant isolation is enabled.
- Resolve the current tenant through `TenantAwareRepositorySupport`.
- Locate the current tenant's sequence document by its MongoDB `_id`.
- Atomically increment the document's `value` field.
- Create the document when it does not exist.
- Return the newly stored value to the caller.

The module does not persist delivery payloads, publish messages, or choose delivery targets. Those concerns belong to the surrounding delivery repository and machine-delivery layers. This module supplies the sequence value that those layers can use when ordering or identifying deliveries.

## Architecture Overview

```mermaid
flowchart LR
    DeliveryPersistence["Delivery Persistence"] --> SequenceContract["Machine Delivery Sequence Repository"]
    SequenceContract --> SequenceAdapter["Machine Delivery Sequence Repository Implementation"]
    SequenceAdapter --> TenantSupport["Tenant Aware Repository Support"]
    TenantSupport --> TenantTemplate["Tenant Aware Mongo Template"]
    TenantTemplate --> MongoDB["MongoDB Sequence Collection"]
```

`MachineDeliverySequenceRepositoryImpl` is the concrete adapter at the center of this flow. It inherits tenant-awareness and MongoDB access rather than implementing those concerns itself.

## Core Component

### Machine Delivery Sequence Repository Implementation

`MachineDeliverySequenceRepositoryImpl` is a Spring-managed repository with two activation constraints:

- `@Repository` registers it for dependency injection.
- `@ConditionalOnProperty(name = "openframe.tenant-isolation.enabled", havingValue = "true")` prevents registration unless tenant isolation is explicitly enabled.

The class extends `TenantAwareRepositorySupport` and implements `MachineDeliverySequenceRepository`. Its constructor receives a `TenantAwareMongoTemplate` and passes it to the parent class. The parent support class provides the `tenantId()` lookup used to scope each counter operation.

The implementation defines the following MongoDB field mappings:

| Constant | MongoDB Field | Purpose |
| --- | --- | --- |
| `FIELD_ID` | `_id` | Stores the tenant identifier used as the counter document key. |
| `FIELD_VALUE` | `value` | Stores the tenant's current sequence value. |

The shared `INCREMENTED` options use `upsert(true)` and `returnNew(true)`. Together, these options create a missing counter document and return the post-increment document rather than the pre-increment state.

## Data Model

Each tenant sequence is represented by a MongoDB document with this logical shape:

```json
{
  "_id": "<tenant identifier>",
  "value": 42
}
```

The implementation does not store a separate tenant field. The tenant identifier is the document `_id`, which makes the counter lookup direct and ensures that each tenant has an independent sequence namespace.

When a tenant has no existing sequence document, MongoDB's increment operation creates the document and initializes the incremented field. Consequently, the first successful call returns `1`, assuming the counter has not already been initialized by another operation.

## Sequence Allocation Flow

```mermaid
sequenceDiagram
    participant Caller as Delivery Persistence
    participant Repository as Sequence Repository
    participant Support as Tenant Aware Support
    participant Mongo as MongoDB
    Caller->>Repository: Request next sequence value
    Repository->>Support: Resolve current tenant
    Support-->>Repository: Tenant identifier
    Repository->>Mongo: Find and modify document by _id
    Mongo->>Mongo: Increment value atomically
    Mongo-->>Repository: Return updated document
    Repository-->>Caller: Return sequence value
```

The implementation performs one `findAndModify` operation. The query matches `_id` to the current tenant, and the update increments `value` by one. Because the increment and document update occur within MongoDB's atomic operation, separate callers do not need a read-then-write coordination protocol in application code.

## Atomicity And Ordering

The key operation is equivalent to the following logical request:

```text
Query:  { "_id": <current tenant> }
Update: { "$inc": { "value": 1 } }
Options: upsert = true, returnNew = true
```

This design provides the following behavior for a single tenant:

1. A caller identifies the tenant from the tenant-aware execution context.
2. MongoDB finds the tenant's counter document by `_id`.
3. MongoDB increments `value` as one atomic operation.
4. If the document is absent, MongoDB creates it as part of the upsert.
5. The updated document is returned.
6. The repository returns the updated `value` as an `int`.

Concurrent calls may complete in either caller order, but each successful operation receives a distinct incremented value. The stored counter cannot be overwritten by a stale application-side read because the implementation never reads and then writes the counter as separate operations.

```mermaid
flowchart TD
    Request["Sequence Request"] --> Tenant["Resolve Tenant"]
    Tenant --> Query["Match _id To Tenant"]
    Query --> Atomic["Atomic Increment Of value"]
    Atomic --> Exists{{"Counter Exists?"}}
    Exists -->|"Yes"| Update["Update Existing Counter"]
    Exists -->|"No"| Create["Upsert Counter With Initial Value"]
    Update --> Return["Return Updated value"]
    Create --> Return
```

## Tenant Isolation

Tenant isolation is enforced at two levels:

- **Bean activation:** the repository is only available when `openframe.tenant-isolation.enabled` is `true`.
- **Counter keying:** every operation uses `tenantId()` as the `_id` criterion.

This means the counter is not global across all tenants. Two tenants can each receive sequence value `1`, while repeated allocations within either tenant advance independently.

```mermaid
flowchart LR
    TenantA["Tenant A"] --> CounterA["_id = Tenant A"]
    TenantB["Tenant B"] --> CounterB["_id = Tenant B"]
    CounterA --> ValueA["Independent value"]
    CounterB --> ValueB["Independent value"]
```

The implementation assumes that the surrounding tenant-aware infrastructure supplies a valid tenant context. The provided component does not define fallback behavior for a missing or invalid tenant identifier.

## Dependencies And Collaborating Modules

The Delivery Sequencing module sits inside the delivery repository area of `openframe-data-mongo-sync`. Its direct collaborators are:

- **Machine Delivery Sequence Repository:** the contract implemented by the adapter.
- **Machine Delivery Sequence:** the MongoDB document type returned by the operation.
- **Tenant Aware Repository Support:** the base class that exposes tenant resolution and shared repository behavior.
- **Tenant Aware Mongo Template:** the tenant-aware MongoDB access abstraction used for `findAndModify`.
- **Spring Data MongoDB:** provides `Query`, `Criteria`, `Update`, and `FindAndModifyOptions`.
- **Spring Boot:** provides conditional bean activation through `@ConditionalOnProperty`.

The broader delivery repository area also contains delivery contracts and delivery persistence components. The sequencing implementation should remain focused on counter allocation instead of duplicating payload persistence or delivery lifecycle behavior.

## Component Interaction

```mermaid
flowchart TD
    DeliveryRequest["Delivery Request"] --> DeliveryRepository["Delivery Repository"]
    DeliveryRepository --> SequenceContract["Sequence Contract"]
    SequenceContract --> SequenceImplementation["Sequence Implementation"]
    SequenceImplementation --> TenantContext["Tenant Context"]
    SequenceImplementation --> MongoOperations["Mongo Operations"]
    TenantContext --> TenantKey["Tenant Identifier"]
    TenantKey --> MongoOperations
    MongoOperations --> SequenceDocument["Machine Delivery Sequence Document"]
    SequenceDocument --> SequenceImplementation
    SequenceImplementation --> DeliveryRepository
```

The caller depends on the repository contract, while the implementation owns the persistence details. This separation allows callers to request a sequence without knowing the MongoDB query shape or tenant key strategy.

## Configuration And Lifecycle

The repository is conditionally created during Spring application startup. The expected lifecycle is:

1. Spring evaluates `openframe.tenant-isolation.enabled`.
2. If the property is `true`, Spring registers `MachineDeliverySequenceRepositoryImpl` as a repository bean.
3. Spring injects a `TenantAwareMongoTemplate` into the constructor.
4. A delivery operation obtains the repository through its contract.
5. Each `next()` invocation resolves the active tenant and performs the atomic update.
6. The caller receives the newly allocated integer.

If tenant isolation is disabled, this implementation is not registered. The application must then provide another compatible repository strategy if delivery sequencing remains required; this class itself does not provide a non-tenant fallback.

## Error And Consistency Considerations

The component does not catch or translate exceptions. MongoDB, tenant resolution, and mapping failures therefore propagate through the repository boundary according to the surrounding application's exception handling.

Important operational considerations include:

- A MongoDB write failure means the caller does not receive a valid sequence value from this operation.
- A successful increment advances the counter even if a later delivery-persistence step fails. Retrying such a delivery may therefore consume another sequence value.
- Counter documents are keyed by tenant identifier, so changing tenant identity representation can create a new sequence namespace.
- The returned value is an `int`; deployments should consider integer range limits if a tenant can accumulate a very large number of deliveries.
- Atomicity is provided by MongoDB's `findAndModify` operation, but overall delivery ordering also depends on how callers use and persist the returned value.

## Testing Considerations

Tests for this module should verify behavior at the repository boundary rather than only checking constant values. Relevant scenarios include:

- The first call for a tenant creates a counter and returns `1`.
- Consecutive calls for one tenant return increasing values.
- Calls for different tenants use independent counters.
- Concurrent calls for one tenant return distinct values without decreasing the stored counter.
- The update targets `_id` with the active tenant identifier.
- The update increments `value` by one.
- The operation requests the updated document rather than the previous document.
- The repository bean is available when tenant isolation is enabled and excluded when it is disabled.
- MongoDB or tenant-context failures propagate according to the application's repository error policy.

A concurrency test should exercise multiple `next()` calls against the same tenant and assert uniqueness and monotonicity of the collected results. If a unit test mocks `TenantAwareMongoTemplate`, it should also verify the query, update, and `FindAndModifyOptions` passed to `findAndModify`.

## Process Summary

```mermaid
flowchart TD
    Start["Delivery Needs Sequence"] --> Enabled{{"Tenant Isolation Enabled?"}}
    Enabled -->|"No"| NotRegistered["Repository Not Registered"]
    Enabled -->|"Yes"| Resolve["Resolve Active Tenant"]
    Resolve --> FindModify["Execute Atomic Find And Modify"]
    FindModify --> Upsert{{"Document Present?"}}
    Upsert -->|"No"| Initialize["Create Counter Through Upsert"]
    Upsert -->|"Yes"| Increment["Increment Existing Counter"]
    Initialize --> Updated["Read Updated Document"]
    Increment --> Updated
    Updated --> Result["Return Integer Sequence"]
```

## Summary

Delivery Sequencing is a narrowly scoped, tenant-aware MongoDB counter adapter. Its central guarantee comes from combining a tenant-derived document key with one atomic increment-and-return operation. The result is a simple sequence service that supports concurrent delivery operations without duplicate numbers or backwards movement within a tenant, while leaving payload persistence and delivery orchestration to neighboring components.
