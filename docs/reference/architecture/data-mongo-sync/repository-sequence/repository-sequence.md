# Repository Sequence

The Repository Sequence module provides MongoDB-backed, incrementing integer sequences for OpenFrame persistence operations. It exposes one repository contract through two mutually exclusive Spring implementations:

- `DefaultSequenceRepository` for deployments without tenant isolation.
- `SequenceRepositoryImpl` for tenant-isolated deployments.

Both implementations use MongoDB's atomic `findAndModify` operation with increment and upsert semantics. A caller supplies a sequence name and receives the newly assigned integer value.

## Purpose and Scope

The module centralizes sequence allocation so application code does not need to coordinate counters manually. It is designed for identifiers or other ordered values that need to advance safely when multiple requests update the same sequence concurrently.

The module belongs to the `openframe-data-mongo-sync` library and depends on the surrounding data layer for:

- The `SequenceRepository` abstraction.
- The `TenantSequence` MongoDB document model.
- `MongoTemplate` for non-isolated deployments.
- `TenantAwareMongoTemplate` and tenant metadata callbacks for isolated deployments.

The two repository implementations are selected by the `openframe.tenant-isolation.enabled` property, so only one bean is active for a given application configuration.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Application caller"] --> Contract["SequenceRepository contract"]
    Contract --> Decision{{"Tenant isolation enabled?"}}
    Decision -->|"false or missing"| Default["DefaultSequenceRepository"]
    Decision -->|"true"| Tenant["SequenceRepositoryImpl"]
    Default --> Mongo["MongoTemplate"]
    Tenant --> TenantMongo["TenantAwareMongoTemplate"]
    Mongo --> Counter["TenantSequence counter document"]
    TenantMongo --> Scope["Tenant query and stamping"]
    Scope --> Counter
    Counter --> Result["Incremented integer value"]
```

### Component Responsibilities

| Component | Responsibility | Activation |
| --- | --- | --- |
| `SequenceRepository` | Defines the sequence allocation operation, `getNextValue(sequenceName)`. | Always available as the repository contract. |
| `DefaultSequenceRepository` | Allocates one counter per sequence name without tenant scoping. | `openframe.tenant-isolation.enabled=false`, or when the property is absent. |
| `SequenceRepositoryImpl` | Allocates a counter within the current tenant context. | `openframe.tenant-isolation.enabled=true`. |
| `MongoTemplate` | Executes the atomic MongoDB update for single-tenant or OSS deployments. | Used by `DefaultSequenceRepository`. |
| `TenantAwareMongoTemplate` | Adds tenant isolation to the query and supports tenant stamping during upsert. | Used by `SequenceRepositoryImpl`. |
| `TenantSequence` | Represents the persisted counter, including its sequence name and current value. | Returned by both implementations. |

## Runtime Flow

A sequence request follows the same logical operation in either deployment mode. The difference is how the MongoDB query is scoped.

```mermaid
sequenceDiagram
    participant Caller as "Application caller"
    participant Repository as "Active sequence repository"
    participant Mongo as "MongoDB template"
    participant Store as "TenantSequence document"

    Caller->>Repository: getNextValue(sequenceName)
    Repository->>Repository: Build query matching sequence name
    Repository->>Repository: Build increment update for value
    Repository->>Mongo: findAndModify with returnNew and upsert
    Mongo->>Store: Atomically increment or create counter
    Store-->>Mongo: Updated document
    Mongo-->>Repository: TenantSequence with new value
    Repository-->>Caller: Return updated integer
```

For a tenant-isolated deployment, `TenantAwareMongoTemplate` enriches the operation with the active tenant context before it reaches the stored counter. The sequence name remains the logical key supplied by the caller; tenant identity is applied by the tenant-aware data layer rather than concatenated into the name.

## Sequence Allocation Semantics

Both implementations execute the following operation:

1. Create a query whose `name` field equals the supplied sequence name.
2. Create an update that increments `value` by one.
3. Configure `FindAndModifyOptions` to return the updated document and to upsert when no matching document exists.
4. Execute `findAndModify` against `TenantSequence`.
5. Read the updated `value` and return it as an integer.
6. Emit a debug log containing the sequence name and resulting value.

The use of `returnNew(true)` means the caller receives the value after incrementing, not the value that existed before the operation. The use of `upsert(true)` means the first request for a sequence can create its counter document as part of the same database operation.

### First Request and Subsequent Requests

For a sequence that has no matching document, the upsert path creates a counter and applies the increment update. The resulting value is returned to the caller. For an existing sequence, the same operation increments the current value and returns the new value.

The exact initial-value behavior is delegated to MongoDB update semantics and the `TenantSequence` document mapping. Consumers should treat the returned value as the authoritative allocated value rather than depending on an assumed starting value unless that behavior is defined by the document configuration elsewhere in the data layer.

## Deployment Modes

### Non-Tenant-Isolated Deployments

`DefaultSequenceRepository` is active when `openframe.tenant-isolation.enabled` is explicitly `false` or omitted. It injects the standard Spring Data `MongoTemplate` and stores one counter per sequence name.

This mode is intended for single-tenant or OSS pods where tenant partitioning is not required. A query for a sequence named `example` matches the counter by its `name` field only.

### Tenant-Isolated Deployments

`SequenceRepositoryImpl` is active only when `openframe.tenant-isolation.enabled` is `true`. It injects `TenantAwareMongoTemplate`, which applies the current tenant to the operation. The implementation comments identify two important behaviors:

- The query is automatically scoped by tenant because `TenantSequence` implements the tenant-scoped document contract.
- A tenant-stamping callback assigns the tenant identifier when an upsert creates a new document.

This keeps tenant identity out of the caller-provided sequence name and prevents a sequence value from being shared across tenants when the tenant-aware infrastructure is correctly configured.

## Data and Consistency Model

The repository treats a sequence as a mutable counter document with at least these logical fields:

| Field | Role |
| --- | --- |
| `name` | Logical sequence name used by the repository query. |
| `value` | Current integer counter, incremented for each allocation. |
| Tenant metadata | Applied by the tenant-aware infrastructure in isolated deployments. |

The counter update is performed through MongoDB's `findAndModify` operation rather than by reading a document and writing it back in separate steps. This is important for concurrent callers because allocation is represented as one database update operation. The repository does not implement an application-level lock, retry loop, or transaction around the increment.

The repository returns the value from the document returned by MongoDB. If MongoDB cannot complete the operation or the result is unexpectedly absent, the underlying data-access exception or runtime failure propagates to the caller; these classes do not define fallback values.

## Source Components

### Default Sequence Repository

`DefaultSequenceRepository` is a Spring `@Repository` with constructor injection generated by Lombok's `@RequiredArgsConstructor`. Its conditional bean definition is:

- Property: `openframe.tenant-isolation.enabled`
- Required value: `false`
- Missing-property behavior: active through `matchIfMissing=true`

Its source file is [`DefaultSequenceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/DefaultSequenceRepository.java).

### Sequence Repository Implementation

`SequenceRepositoryImpl` is the tenant-aware alternative. Its conditional bean definition requires:

- Property: `openframe.tenant-isolation.enabled`
- Required value: `true`

Its source file is [`SequenceRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/SequenceRepositoryImpl.java).

## Configuration Guidance

Applications should configure the tenant-isolation property consistently with the MongoDB infrastructure enabled for the deployment:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

Use `true` only when the application has an active tenant context and the tenant-aware MongoDB infrastructure is configured. Use `false` for a single-tenant or OSS deployment that should use an unscoped counter. Omitting the property selects the non-isolated implementation because the default repository explicitly uses `matchIfMissing=true`.

Only one implementation should be active for a given property value. If configuration changes at runtime, the application should be restarted or its Spring context refreshed according to the deployment's configuration-management conventions; these repository classes do not dynamically switch implementations inside a running bean.

## Operational Considerations

- **Sequence names:** Callers should use stable, intentionally scoped names. The repository does not validate, normalize, or namespace the supplied string.
- **Concurrency:** Allocation relies on MongoDB's atomic find-and-modify behavior. Avoid replacing it with a read-then-write sequence in callers.
- **Tenant context:** In isolated mode, a valid tenant context must be available to `TenantAwareMongoTemplate` for the operation to be correctly scoped.
- **Logging:** Successful allocations write the sequence name and resulting value at debug level. Applications should account for the sensitivity of sequence names in their logging configuration.
- **Overflow:** The method returns `int`, so callers should plan for the limits of the Java integer type if a sequence can grow for a long period.
- **Persistence availability:** MongoDB connectivity and write permissions are required even when a sequence is being initialized for the first time because initialization uses an upsert.

## Failure Boundaries

The module deliberately keeps policy outside the repository. It does not:

- Retry failed MongoDB operations.
- Create separate counters for different callers in non-isolated mode.
- Validate that a sequence name is non-empty.
- Allocate blocks of values.
- Translate data-access failures into a module-specific exception.
- Select tenant context itself.

Those concerns belong to the surrounding application, MongoDB configuration, tenant infrastructure, or a higher-level service. The module's responsibility ends after performing the atomic counter operation and returning the updated value.

## Extension and Maintenance Notes

Changes to the sequence document shape, tenant-scoping callbacks, or MongoDB mapping can affect both implementations. Any change to the `SequenceRepository` contract should be evaluated against every consumer that requests sequence values, including downstream services that consume the published `openframe-data-mongo-sync` artifact.

When modifying bean conditions, preserve the mutually exclusive configuration behavior. A missing or invalid property must not accidentally activate both repositories, because that would create ambiguous Spring beans or inconsistent counter storage. When modifying the update operation, preserve the combination of increment, return-new, and upsert semantics unless a deliberate migration changes the allocation contract.
