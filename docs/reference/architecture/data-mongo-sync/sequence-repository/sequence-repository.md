# Sequence Repository

The Sequence Repository module provides atomic, MongoDB-backed integer counters for application sequence names. It exposes one logical operation, `getNextValue`, while selecting the persistence implementation from the deployment's tenant-isolation setting.

The module belongs to the `openframe-data-mongo-sync` library and is packaged with the OpenFrame OSS Library Maven release `7.3.41`. It is consumed as part of the library's synchronous MongoDB data-access capability rather than as a separately published artifact.

## Purpose and Responsibilities

The Sequence Repository module is responsible for:

- Incrementing a counter identified by a sequence name.
- Returning the newly incremented value in the same operation.
- Creating the counter document when it does not already exist.
- Supporting both single-tenant or OSS pods and tenant-isolated pods.
- Preserving a common repository contract while changing the MongoDB template used for persistence.

The counter update uses MongoDB `findAndModify` with an increment and upsert. Returning the modified document makes the operation suitable for allocating monotonic values without a separate read and write race.

## Architecture Overview

Two Spring repository beans implement the same `SequenceRepository` contract. Spring activates exactly one implementation according to `openframe.tenant-isolation.enabled`.

```mermaid
flowchart TD
    Caller["Sequence Consumer"] --> Contract["SequenceRepository contract"]
    Contract --> Selection{{"Tenant isolation enabled?"}}
    Selection -->|"false or missing"| Default["DefaultSequenceRepository"]
    Selection -->|"true"| Tenant["SequenceRepositoryImpl"]
    Default --> Mongo["MongoTemplate"]
    Tenant --> TenantMongo["TenantAwareMongoTemplate"]
    Mongo --> Counter["TenantSequence document"]
    TenantMongo --> Counter
    Counter --> Result["New integer value"]
```

### Implementation Selection

| Deployment mode | Active implementation | MongoDB access path | Scope of counter lookup |
| --- | --- | --- | --- |
| `openframe.tenant-isolation.enabled=false` | `DefaultSequenceRepository` | `MongoTemplate` | Sequence name only |
| Property missing | `DefaultSequenceRepository` | `MongoTemplate` | Sequence name only |
| `openframe.tenant-isolation.enabled=true` | `SequenceRepositoryImpl` | `TenantAwareMongoTemplate` | Sequence name plus the active tenant context |

The conditional annotations are mutually exclusive for the supported property values. The default implementation is also the fallback when the property is absent, which supports single-tenant or OSS deployments without additional configuration.

## Counter Allocation Flow

Both implementations follow the same atomic update pattern. The tenant-aware implementation adds tenant scoping through the specialized MongoDB template rather than changing the sequence-name query or requiring a composite key.

```mermaid
sequenceDiagram
    participant Caller as "Sequence Consumer"
    participant Repo as "Active Repository"
    participant Mongo as "MongoDB Template"
    participant Store as "TenantSequence collection"

    Caller->>Repo: getNextValue(sequenceName)
    Repo->>Repo: Build query for name
    Repo->>Repo: Increment value by one
    Repo->>Mongo: findAndModify with returnNew and upsert
    Mongo->>Store: Match or create counter document
    Store-->>Mongo: Updated TenantSequence
    Mongo-->>Repo: Updated document
    Repo-->>Caller: New integer value
```

## Data and Consistency Model

The repository targets `TenantSequence`, which contains the sequence identity and current integer value. The source code does not define the document class in this module, so callers should treat the document schema and collection mapping as part of the surrounding data model.

Each call:

1. Builds a query matching the supplied `sequenceName`.
2. Applies `$inc` to the `value` field.
3. Uses `returnNew(true)` so the returned document contains the incremented value.
4. Uses `upsert(true)` so the first allocation creates the counter.
5. Extracts and returns `TenantSequence.value`.

MongoDB performs the find-and-modify operation atomically. This avoids the lost-update problem that would occur if the repository separately read the current value and then wrote a replacement.

## Tenant Isolation Behavior

`DefaultSequenceRepository` is intended for deployments without tenant isolation. Its query contains only the sequence name, so a sequence name identifies one counter within that deployment.

`SequenceRepositoryImpl` is intended for tenant pods. It passes the same logical query through `TenantAwareMongoTemplate`. Because `TenantSequence` implements the tenant-scoped data contract, the template injects the active tenant identifier into the query, and the tenant-stamping callback applies tenant metadata when an upsert creates a document.

This design keeps the repository API stable while placing tenant-boundary enforcement in the shared data-access infrastructure. A caller does not need to provide a tenant identifier to `getNextValue`; the active tenant context is supplied by the tenant-aware template.

## Component Documentation

The implementation details are split into the following verified child documents:

- [Default Sequence Repository](default-sequence-repository.md) — single-tenant or OSS behavior using `MongoTemplate`.
- [Tenant-Scoped Sequence Repository](tenant-scoped-sequence-repository.md) — tenant-isolated behavior using `TenantAwareMongoTemplate`.

## Operational Considerations

### Sequence Names

Sequence names are used directly in the repository query. They should therefore be stable identifiers chosen by the consuming feature. Renaming a sequence creates or addresses a different counter and does not migrate the previous value.

### Initial Values

Because the update increments before returning the document, the first successful upsert returns the result of incrementing the newly created counter. The exact initial field behavior is governed by MongoDB's upsert semantics and the `TenantSequence` mapping; this module does not explicitly assign an initial value.

### Logging

Both implementations emit a debug-level message containing the sequence name and resulting value. The log is useful for troubleshooting allocation behavior, but debug logging should be evaluated alongside the sensitivity of sequence names in a deployment.

### Failure Handling

The repository does not catch or translate MongoDB exceptions. Persistence, connectivity, mapping, and tenant-context failures propagate to the caller and should be handled by the service boundary that requests the sequence value.

## Configuration Reference

The only configuration switch used directly by this module is:

| Property | Values | Default behavior | Effect |
| --- | --- | --- | --- |
| `openframe.tenant-isolation.enabled` | `true` or `false` | Missing means `false` | Selects the tenant-aware or default repository implementation |

Tenant-aware operation also depends on the surrounding tenant context and the behavior of `TenantAwareMongoTemplate`. Those facilities are external to the two repository classes documented here.

## Source Files

- [`DefaultSequenceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/DefaultSequenceRepository.java)
- [`SequenceRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/SequenceRepositoryImpl.java)

## Boundaries and Extension Points

The module intentionally has a narrow boundary:

- The repository contract defines the allocation operation.
- Spring conditional configuration selects the deployment-specific implementation.
- MongoDB templates provide atomic persistence and, when applicable, tenant scoping.
- The caller decides when a sequence value is needed and how the returned value is used.

A new storage strategy should preserve atomic increment-and-return semantics and must define how sequence identity and tenant scope are enforced. Any change to the public contract or document mapping should be reviewed as a library compatibility change because the enclosing library is consumed by downstream OpenFrame services.
