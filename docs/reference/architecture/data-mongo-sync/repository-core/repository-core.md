# Repository Core

The Repository Core module provides the shared repository primitives used by the synchronous MongoDB data layer. It establishes tenant-safe access conventions for custom repository implementations, decodes opaque pagination cursors, and supplies atomic sequence counters for both tenant-isolated and single-tenant deployments.

The module is part of the `openframe-data-mongo-sync` library published by the OpenFrame OSS Library repository. Its implementation is deliberately small, but it sits on a critical boundary: repository code writes and reads tenant-scoped data, while sequence generation and cursor handling influence identifiers, pagination, and service-level data isolation.

## Purpose and Responsibilities

Repository Core has four primary responsibilities:

- **Tenant-aware repository support:** Require custom repository implementations to use `TenantAwareMongoTemplate`, and expose the current tenant criteria and tenant identifier to subclasses.
- **Safe identifier filtering:** Apply optional identifier restrictions without confusing an empty result set with an unrestricted query.
- **Opaque cursor decoding:** Convert URL-safe Base64 cursor values into UTF-8 strings and normalize malformed input into `InvalidCursorException`.
- **Deployment-aware sequence generation:** Select either an unscoped MongoDB counter or a tenant-scoped counter according to `openframe.tenant-isolation.enabled`.

## Module Location and Public Components

The module is implemented under `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository`:

| Component | Responsibility | Source |
|---|---|---|
| `TenantAwareRepositorySupport` | Base class for custom repository implementations, tenant criteria, tenant identifiers, and optional ID restrictions | [TenantAwareRepositorySupport.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/TenantAwareRepositorySupport.java) |
| `CursorBase64` | Decode opaque URL-safe Base64 cursors | [CursorBase64.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/cursor/CursorBase64.java) |
| `DefaultSequenceRepository` | Atomically increment a sequence in deployments without tenant isolation | [DefaultSequenceRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/DefaultSequenceRepository.java) |
| `SequenceRepositoryImpl` | Atomically increment a tenant-scoped sequence in tenant-isolated deployments | [SequenceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/sequence/SequenceRepositoryImpl.java) |

## Architecture Overview

Repository Core sits between service-specific repository implementations and Spring Data MongoDB. Custom implementations inherit the support base class, while sequence repository selection is controlled by a Spring Boot property.

```mermaid
flowchart TD
    service_layer["Service or API Layer"] --> custom_repositories["Custom Repository Implementations"]
    custom_repositories --> support["TenantAwareRepositorySupport"]
    support --> tenant_template["TenantAwareMongoTemplate"]
    tenant_template --> mongo["MongoDB"]
    service_layer --> cursor["CursorBase64"]
    cursor --> invalid_cursor["InvalidCursorException"]
    service_layer --> sequence_contract["SequenceRepository"]
    sequence_contract --> isolation{{"Tenant isolation enabled?"}}
    isolation -->|"true"| tenant_sequence["SequenceRepositoryImpl"]
    isolation -->|"false or missing"| default_sequence["DefaultSequenceRepository"]
    tenant_sequence --> tenant_template
    default_sequence --> raw_template["MongoTemplate"]
    raw_template --> mongo
```

## Tenant-Aware Repository Support

`TenantAwareRepositorySupport` is an abstract base class for custom repository implementations in tenant-side services. It accepts a `TenantAwareMongoTemplate` and stores it as a protected dependency, preventing subclasses from needing to inject a separate tenant provider.

### Tenant Criteria and Tenant Identifier

The support class exposes two protected convenience methods:

- `tenantCriteria()` delegates to `TenantAwareMongoTemplate.tenantCriteria()`. Repository implementations can use the result to scope queries to the current tenant, including as the first `$match` stage in an aggregation.
- `tenantId()` delegates to `TenantAwareMongoTemplate.tenantId()`. Repository implementations can use the value in composite keys or explicit filters.

The design makes tenant context part of the repository infrastructure rather than an optional concern of each individual implementation.

### Optional ID Restrictions

`applyIdRestriction(Query query, List<String> includedIds)` distinguishes three states:

| `includedIds` value | Query behavior |
|---|---|
| `null` | No ID criterion is added. The query remains unrestricted by this helper. |
| Empty list | Adds a criterion matching `_id` to `null`, which intentionally matches nothing. |
| Non-empty list | Adds an `_id in (...)` criterion for the supplied identifiers. |

This distinction is important for filtered repository operations. A caller that applied an ID filter and found no matching IDs must not accidentally turn an empty list into an unrestricted query.

### Architectural Constraint

The class documentation identifies two repository architecture rules enforced by `TenantRepositoryArchitectureTest`:

1. Every `*RepositoryImpl` class in `com.openframe.data.repository` must extend `TenantAwareRepositorySupport`.
2. No `*RepositoryImpl` class may declare a field of raw type `MongoTemplate`.

These rules protect the tenant boundary by ensuring custom repository implementations use the tenant-aware template rather than bypassing it.

## Cursor Decoding

`CursorBase64.decode(String opaqueCursor)` provides a small normalization boundary for cursor-based pagination:

1. A `null` or blank cursor returns `null`.
2. URL-safe alphabet characters are normalized: `-` becomes `+` and `_` becomes `/`.
3. The normalized value is decoded with the standard Java Base64 decoder.
4. The decoded bytes are converted to a UTF-8 string.
5. An `IllegalArgumentException` from Base64 decoding is wrapped in `InvalidCursorException`.

The method does not interpret the decoded cursor payload. Its responsibility is limited to converting the transport representation into a string and providing a domain-specific error for malformed input.

```mermaid
flowchart TD
    input["Opaque cursor"] --> present{{"Null or blank?"}}
    present -->|"yes"| no_cursor["Return null"]
    present -->|"no"| normalize["Normalize URL-safe Base64 alphabet"]
    normalize --> decode["Decode bytes"]
    decode --> valid{{"Decode succeeds?"}}
    valid -->|"yes"| utf8["Create UTF-8 string"]
    valid -->|"no"| cursor_error["Throw InvalidCursorException"]
    utf8 --> result["Decoded cursor payload"]
```

## Sequence Repository Selection

Both sequence implementations implement the `SequenceRepository` contract and use MongoDB `findAndModify` with `upsert` semantics. For a supplied sequence name, each implementation:

- Builds a query matching the `name` field.
- Increments `value` by one.
- Requests the updated document with `returnNew(true)`.
- Creates the document when it does not already exist with `upsert(true)`.
- Returns the resulting integer value.
- Emits a debug log containing the sequence name and new value.

The implementations differ in how tenant scope is applied.

### Tenant-Isolated Deployments

`SequenceRepositoryImpl` is active only when:

```text
openframe.tenant-isolation.enabled=true
```

It uses `TenantAwareMongoTemplate`. The implementation relies on that template to inject the current tenant identifier into the `findAndModify` query because `TenantSequence` implements `TenantScoped`. The tenant stamping callback also stamps the tenant identifier onto an upserted sequence document.

Consequently, the sequence name can remain the logical key while the MongoDB infrastructure supplies tenant isolation.

### Single-Tenant and OSS Deployments

`DefaultSequenceRepository` is active when:

```text
openframe.tenant-isolation.enabled=false
```

It also matches when the property is absent because `matchIfMissing = true`. This implementation uses the ordinary `MongoTemplate` and stores one counter document per sequence name without tenant scoping. It is intended for single-tenant or OSS pods where tenant isolation is not enabled.

### Selection Flow

```mermaid
flowchart LR
    property["openframe.tenant-isolation.enabled"] --> tenant_mode{{"Value"}}
    tenant_mode -->|"true"| tenant_impl["SequenceRepositoryImpl"]
    tenant_mode -->|"false"| default_impl["DefaultSequenceRepository"]
    tenant_mode -->|"missing"| default_impl
    tenant_impl --> tenant_query["Tenant-aware findAndModify"]
    default_impl --> default_query["Unscoped findAndModify"]
    tenant_query --> counter["TenantSequence counter"]
    default_query --> counter
```

## Sequence Update Flow

The sequence operation is atomic from the repository's perspective because it uses MongoDB's `findAndModify` operation rather than a separate read and write. The returned document is requested after the increment, so callers receive the new value.

```mermaid
sequenceDiagram
    participant caller as "Repository Consumer"
    participant contract as "SequenceRepository"
    participant impl as "Active Sequence Implementation"
    participant mongo as "MongoDB"

    caller->>contract: getNextValue(sequenceName)
    contract->>impl: Select active bean
    impl->>mongo: findAndModify name, increment value, upsert
    mongo-->>impl: Updated TenantSequence
    impl-->>caller: New integer value
```

## Configuration and Runtime Behavior

Repository Core has one explicit feature switch:

| Property | `true` | `false` or missing |
|---|---|---|
| `openframe.tenant-isolation.enabled` | Activates `SequenceRepositoryImpl` and tenant-aware sequence operations | Activates `DefaultSequenceRepository` and unscoped sequence operations |

The repository support base class itself always requires `TenantAwareMongoTemplate`. The property controls sequence bean selection; it does not make custom repository implementations safe to use with a raw `MongoTemplate`.

## Data Isolation Invariants

The module preserves the following invariants:

- Tenant-side custom repositories receive tenant context through `TenantAwareMongoTemplate`.
- Repository implementations can obtain tenant criteria without duplicating tenant-provider wiring.
- An empty ID restriction means no matching IDs, not all IDs.
- Tenant-isolated sequence documents are scoped by tenant through the aware template and tenant stamping behavior.
- Non-isolated deployments use one counter per sequence name, which is appropriate only when tenant separation is not required at this layer.
- Invalid cursor syntax is surfaced as `InvalidCursorException` instead of leaking the Base64 decoder's low-level exception type.

## Extension Guidance

When adding a custom repository implementation in the same repository package:

1. Extend `TenantAwareRepositorySupport`.
2. Inject `TenantAwareMongoTemplate` through the constructor.
3. Use `tenantCriteria()` for tenant-scoped query and aggregation operations.
4. Use `tenantId()` when a direct tenant identifier is required.
5. Do not declare or inject a raw `MongoTemplate` field in a `*RepositoryImpl` class.
6. Preserve the distinction between `null` and an empty ID list when applying filters.
7. Use `SequenceRepository` rather than coupling callers to a concrete sequence implementation.

When changing sequence behavior, verify both property modes. A change that works in a tenant-isolated pod may not be appropriate for a single-tenant or OSS pod, and vice versa.

## Failure and Edge Cases

- **Blank cursor:** Treated as no cursor and returns `null`.
- **Malformed cursor:** Base64 decoding fails and is translated into `InvalidCursorException`.
- **Empty ID list:** Produces a deliberately non-matching `_id` criterion.
- **Missing sequence document:** `upsert(true)` creates the initial counter document while applying the increment.
- **Concurrent sequence requests:** The use of `findAndModify` is intended to perform the increment and retrieval as one MongoDB operation.
- **Incorrect repository template:** Architecture tests are intended to identify custom implementations that bypass tenant-aware access.

## Relationship to the Data Layer

Repository Core is an infrastructure module rather than a domain-specific repository. The repository-specific modules in `openframe-data-mongo-sync` build on these conventions to implement access for devices, users, tickets, notifications, organizations, RMM data, and other OpenFrame entities. Those modules are outside the generated documentation scope here, so this document describes their shared repository foundation without linking to unverified documentation files.

## Summary

Repository Core centralizes three cross-cutting concerns for synchronous MongoDB access: tenant-safe custom repository support, cursor transport decoding, and deployment-aware sequence allocation. Its most important boundary is tenant isolation: custom repositories are expected to use `TenantAwareMongoTemplate`, while sequence bean selection ensures that tenant pods and single-tenant pods receive the appropriate counter semantics.