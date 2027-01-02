# Machine Delivery Sequence

The Machine Delivery Sequence module provides the tenant-scoped counter used to allocate monotonically increasing delivery sequence numbers. It is implemented by `MachineDeliverySequenceRepositoryImpl` in the `openframe-data-mongo-sync` artifact and stores the counter in MongoDB through the tenant-aware persistence layer.

The implementation performs one atomic MongoDB increment per request. A missing tenant counter document is created automatically, and the updated value is returned to the caller. This makes the repository suitable for concurrent dispatches that need distinct sequence numbers within a tenant.

## Purpose and Scope

The Machine Delivery Sequence module has one focused responsibility:

- Identify the current tenant through the inherited tenant-aware repository support.
- Locate that tenant's sequence document by its MongoDB `_id` value.
- Increment the document's `value` field atomically.
- Create the document when it does not already exist.
- Return the newly persisted counter value.

The module does not define delivery payloads, dispatch transport, retry behavior, or delivery business rules. Those concerns belong to the surrounding delivery and service layers. This module only provides the persistence operation that allocates the next sequence number.

## Module Location

The implementation is located at:

[`MachineDeliverySequenceRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/delivery/impl/MachineDeliverySequenceRepositoryImpl.java)

It is part of the `openframe-data-mongo-sync` Maven artifact, published by OpenFrame OSS Library at version `7.3.41` in the indexed ecosystem metadata.

## Architecture Overview

The module sits between the delivery repository contract and the tenant-aware MongoDB template. Spring creates the implementation only when tenant isolation is enabled.

```mermaid
flowchart TD
    Caller["Delivery caller"] --> Contract["MachineDeliverySequenceRepository"]
    Contract --> Implementation["MachineDeliverySequenceRepositoryImpl"]
    Implementation --> Support["TenantAwareRepositorySupport"]
    Support --> TenantTemplate["TenantAwareMongoTemplate"]
    TenantTemplate --> MongoDB["MongoDB tenant sequence document"]
    Implementation --> Counter["Atomic increment and returned value"]
```

### Main Components

| Component | Responsibility |
| --- | --- |
| `MachineDeliverySequenceRepository` | Repository contract implemented by the module. |
| `MachineDeliverySequenceRepositoryImpl` | Implements `next()` and coordinates the atomic MongoDB update. |
| `TenantAwareRepositorySupport` | Supplies shared tenant-aware repository behavior, including the tenant identifier used by the implementation. |
| `TenantAwareMongoTemplate` | Executes the tenant-aware MongoDB `findAndModify` operation. |
| `MachineDeliverySequence` | MongoDB document model receiving the incremented `value`. |
| MongoDB | Persists the counter document and applies the atomic increment. |

## Spring Activation and Construction

`MachineDeliverySequenceRepositoryImpl` is registered as a Spring repository with `@Repository`. It is conditional on the property below:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

When `openframe.tenant-isolation.enabled` is not set to `true`, this implementation is not activated by Spring. The constructor receives a `TenantAwareMongoTemplate` and passes it to `TenantAwareRepositorySupport`, allowing the implementation to reuse the common tenant context rather than accepting a tenant identifier as an argument to `next()`.

```mermaid
flowchart TD
    Configuration["Application configuration"] --> Enabled{{"Tenant isolation enabled?"}}
    Enabled -->|"true"| Register["Register repository bean"]
    Enabled -->|"false"| Skip["Do not register this implementation"]
    Register --> Inject["Inject TenantAwareMongoTemplate"]
    Inject --> Ready["MachineDeliverySequenceRepositoryImpl ready"]
```

## Data Model and Query Shape

The implementation uses two fields on the sequence document:

| Field | Meaning |
| --- | --- |
| `_id` | Tenant-specific document key. The implementation compares this field with the current `tenantId()`. |
| `value` | Integer counter incremented for every successful `next()` operation. |

The implementation does not expose a collection name or additional document fields in the provided source. Collection mapping and any other persistence metadata are therefore owned by the `MachineDeliverySequence` document model and the configured MongoDB mapping layer.

The effective operation is equivalent to the following logical update:

```text
Find the sequence document whose _id equals the current tenant identifier.
Increment value by 1.
Create the document if it does not exist.
Return the updated document.
```

The source configures `FindAndModifyOptions` with both `upsert(true)` and `returnNew(true)`. Consequently, the operation returns the post-increment document rather than the value that existed before the update.

## Sequence Allocation Flow

The `next()` method performs the following steps:

1. Obtain the current tenant identifier from `TenantAwareRepositorySupport.tenantId()`.
2. Build a query matching `_id` to that tenant identifier.
3. Build a MongoDB update that increments `value` by one.
4. Execute `findAndModify` with upsert enabled and return-new enabled.
5. Read the updated document's `value` and return it as an `int`.

```mermaid
sequenceDiagram
    participant Caller as Delivery caller
    participant Repo as MachineDeliverySequenceRepositoryImpl
    participant Context as TenantAwareRepositorySupport
    participant Mongo as TenantAwareMongoTemplate
    participant Store as MongoDB
    Caller->>Repo: next()
    Repo->>Context: tenantId()
    Context-->>Repo: tenant identifier
    Repo->>Mongo: findAndModify(_id = tenant, $inc value by 1)
    Mongo->>Store: Atomic update with upsert
    Store-->>Mongo: Updated or newly created document
    Mongo-->>Repo: MachineDeliverySequence
    Repo-->>Caller: Updated value
```

## Concurrency and Ordering

The counter update is issued as a single MongoDB `findAndModify` operation with an increment update. The operation is therefore designed so concurrent callers do not need to perform a separate read and write cycle.

For a single tenant, each successful operation advances the stored counter by one and returns the resulting value. Because the tenant identifier is used as the document key, counters are isolated by tenant: operations for different tenants target different sequence documents.

The repository implementation does not maintain an in-memory counter. Counter state is stored in MongoDB, so it can be shared by multiple application instances that use the same tenant-aware data store. The implementation also does not include a reset or decrement operation; its exposed operation only increments the value.

```mermaid
flowchart LR
    RequestA["Concurrent request A"] --> Atomic["MongoDB atomic findAndModify"]
    RequestB["Concurrent request B"] --> Atomic
    RequestC["Concurrent request C"] --> Atomic
    Atomic --> ValueA["Distinct returned counter values"]
    Atomic --> Stored["Persisted tenant counter"]
```

## Initial Creation Behavior

If no sequence document exists for the current tenant, `upsert(true)` causes MongoDB to create one as part of the increment operation. Since the update increments `value` by one and `returnNew(true)` returns the updated document, the first successful allocation returns the post-increment value produced by that operation.

The source does not specify an explicit initial value separate from the increment. Initialization is therefore an effect of the upserted increment rather than a separate initialization method.

## Tenant Isolation Boundary

Tenant isolation is enforced through the repository's inherited tenant context:

```mermaid
flowchart TD
    TenantContext["Current tenant context"] --> TenantId["tenantId()"]
    TenantId --> Query["Query _id equals tenant identifier"]
    Query --> CounterDoc["One counter document per tenant"]
    CounterDoc --> Increment["Increment only that tenant counter"]
```

The `next()` method has no tenant parameter. This keeps tenant selection centralized in the tenant-aware repository support and prevents callers from choosing an arbitrary tenant key through this API. Correct operation consequently depends on a valid tenant context being available when the method is called.

## Failure and Operational Considerations

The implementation delegates persistence failures to the configured MongoDB template and does not catch or translate exceptions in `next()`. Callers should therefore handle failures according to the repository and service-layer error policy.

Important operational properties include:

- **Configuration dependency:** The implementation is available only when tenant isolation is enabled.
- **MongoDB dependency:** Sequence allocation requires a functioning `TenantAwareMongoTemplate` and MongoDB connection.
- **Tenant-context dependency:** The current tenant must be resolvable by the inherited support class.
- **Durability:** The counter is persisted in MongoDB rather than kept in process memory.
- **No local synchronization:** The Java class does not synchronize callers; atomicity is delegated to MongoDB.
- **No transport side effects:** Calling `next()` allocates a number only; it does not publish or deliver a machine message itself.

## Integration Boundary

The Machine Delivery Sequence module is a low-level persistence primitive in the delivery repository area. A higher-level delivery workflow can call the repository to obtain a sequence number and then associate that number with a delivery operation. The provided implementation does not show which service invokes it, how the value is serialized, or whether a later delivery failure consumes the number.

This distinction is important: allocation and delivery are separate operations. A number may be allocated before a transport operation completes, and this repository contains no rollback, reuse, or compensation mechanism.

## Design Summary

The module's design can be summarized as follows:

```mermaid
flowchart TD
    Start["Request next delivery sequence"] --> Resolve["Resolve current tenant"]
    Resolve --> Match["Match tenant counter by _id"]
    Match --> Update["Increment value by 1"]
    Update --> Exists{{"Counter document exists?"}}
    Exists -->|"yes"| Return["Return updated value"]
    Exists -->|"no"| Upsert["Create counter document and return updated value"]
    Upsert --> Return
    Return --> End["Sequence allocation complete"]
```

The implementation is intentionally small: tenant selection comes from shared repository infrastructure, document mapping comes from the sequence model, and atomic persistence comes from MongoDB's `findAndModify` operation. This separation keeps the Machine Delivery Sequence module focused on reliable tenant-scoped number allocation.