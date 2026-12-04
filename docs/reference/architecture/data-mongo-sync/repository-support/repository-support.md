# Repository Support

The Repository Support module provides shared building blocks for synchronous MongoDB repository implementations in the OpenFrame OSS Library. It centralizes tenant-aware query access and cursor decoding so repository implementations can apply consistent isolation, filtering, and pagination behavior.

The module belongs to the `openframe-data-mongo-sync` Maven artifact, published as `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41`. Its primary consumers are the custom repository implementations in the surrounding MongoDB synchronization module and downstream OpenFrame tenant services that consume the library.

## Purpose and Scope

Repository Support addresses two cross-cutting repository concerns:

- **Tenant-aware persistence:** `TenantAwareRepositorySupport` gives custom repositories a protected `TenantAwareMongoTemplate`, the current tenant identifier, and tenant criteria for queries and aggregations.
- **Opaque cursor decoding:** `CursorBase64` converts URL-safe or standard Base64 cursors into UTF-8 strings and translates malformed input into the library's `InvalidCursorException`.

The module does not define entity-specific repositories, MongoDB collection mappings, or pagination policies. Those concerns remain in sibling repository modules. Instead, Repository Support supplies primitives that those repositories can reuse.

## Architecture Overview

Repository Support sits between tenant-specific custom repositories and the tenant-aware MongoDB infrastructure. Repository implementations inherit the base class, use its tenant helpers, and can apply optional identifier restrictions without losing the distinction between an absent filter and an empty result set.

```mermaid
flowchart LR
    Caller["Tenant Service or API"] --> Repository["Custom Repository Implementation"]
    Repository --> Support["TenantAwareRepositorySupport"]
    Support --> Template["TenantAwareMongoTemplate"]
    Template --> MongoDB["MongoDB"]
    Caller --> Cursor["CursorBase64"]
    Cursor --> CursorValue["Decoded UTF-8 Cursor"]
    Cursor --> CursorError["InvalidCursorException"]
```

### Component Responsibilities

| Component | Responsibility | Main collaboration |
|---|---|---|
| `TenantAwareRepositorySupport` | Enforces the common base class for custom repository implementations and exposes tenant-scoped query helpers | `TenantAwareMongoTemplate`, Spring Data `Criteria`, Spring Data `Query` |
| `CursorBase64` | Decodes an opaque cursor from Base64 and normalizes URL-safe alphabet characters | `InvalidCursorException` |

## Tenant-Aware Repository Support

Source: [`TenantAwareRepositorySupport.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/TenantAwareRepositorySupport.java)

`TenantAwareRepositorySupport` is an abstract base class for custom repository implementations in tenant-side services. Its constructor requires `TenantAwareMongoTemplate`, making tenant-aware access the default dependency for subclasses.

### Tenant Scoping

The base class exposes two protected helpers:

- `tenantCriteria()` delegates to `TenantAwareMongoTemplate.tenantCriteria()`. Repository implementations can add the returned criteria to normal queries or use it as the first match condition in an aggregation pipeline.
- `tenantId()` delegates to `TenantAwareMongoTemplate.tenantId()`. Implementations can use the current tenant identifier in composite keys, explicit filters, or other operations where a scalar value is required.

This design prevents individual repositories from injecting a separate tenant provider and reduces the risk of accidentally querying with a raw, unscoped `MongoTemplate`.

### Identifier Restrictions

The static `applyIdRestriction(Query query, List<String> includedIds)` helper applies an optional `_id` restriction:

- `null` means no identifier restriction is added.
- A non-empty list produces an `_id in (...)` criterion.
- An empty list produces an `_id is null` criterion, which matches no normal MongoDB document identifier.

The empty-list behavior is intentional. It preserves the difference between “the caller did not request filtering” and “the caller requested filtering but there were no matching identifiers.” Treating both states as unrestricted would accidentally return every document.

```mermaid
flowchart TD
    Start["Repository builds query"] --> CheckIds{{"Identifier filter supplied?"}}
    CheckIds -->|"No, null"| Unrestricted["Leave query unchanged"]
    CheckIds -->|"Yes, non-empty"| Include["Add _id in included identifiers"]
    CheckIds -->|"Yes, empty"| None["Add _id is null"]
    Unrestricted --> Execute["Execute with tenant-aware template"]
    Include --> Execute
    None --> Execute
```

### Architectural Enforcement

The source documentation identifies an ArchUnit rule set, `TenantRepositoryArchitectureTest`, that enforces the repository contract:

1. Every `*RepositoryImpl` class in `com.openframe.data.repository` must extend `TenantAwareRepositorySupport`.
2. No `*RepositoryImpl` class may declare a field of raw type `MongoTemplate`.

These rules make tenant isolation a structural property of the repository layer rather than a convention that each implementation must remember independently.

## CursorBase64

Source: [`CursorBase64.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/cursor/CursorBase64.java)

`CursorBase64` is a non-instantiable utility for decoding opaque pagination cursors. It accepts both URL-safe and standard Base64 alphabets by converting `-` to `+` and `_` to `/` before decoding with Java's standard Base64 decoder.

### Decode Behavior

The `decode(String opaqueCursor)` method follows these rules:

- `null` or blank input returns `null`, allowing optional cursors to represent an initial page.
- Valid Base64 input is decoded as UTF-8 and returned as a string.
- Invalid Base64 input results in `InvalidCursorException`, with the original `IllegalArgumentException` retained as the cause.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Repository as "Repository or Data Fetcher"
    participant Decoder as "CursorBase64"
    participant Exception as "InvalidCursorException"

    Client->>Repository: Send optional opaque cursor
    Repository->>Decoder: decode(cursor)
    alt cursor is null or blank
        Decoder-->>Repository: null
    else cursor is valid Base64
        Decoder-->>Repository: UTF-8 cursor value
    else cursor is malformed
        Decoder-->>Exception: Wrap decoding failure
        Exception-->>Repository: Reject invalid cursor
    end
```

The utility returns the decoded value only; it does not interpret cursor fields, construct MongoDB queries, or decide page size. Those responsibilities belong to the caller and the relevant repository or service.

## Request and Query Flow

A typical tenant-scoped repository operation combines both support capabilities as separate stages:

1. Decode an optional cursor supplied by the caller.
2. Build a Spring Data `Query` or aggregation using the decoded paging value.
3. Add tenant criteria through the tenant-aware template or `tenantCriteria()`.
4. Apply an identifier restriction when the caller supplied one.
5. Execute through `TenantAwareMongoTemplate`.

```mermaid
flowchart TD
    Request["Incoming repository request"] --> Decode["Decode optional cursor"]
    Decode --> Query["Create Spring Data query"]
    Query --> Tenant["Add current tenant criteria"]
    Tenant --> Ids["Apply optional identifier restriction"]
    Ids --> Run["Run through TenantAwareMongoTemplate"]
    Run --> Results["Return tenant-scoped results"]
    Decode -->|"Invalid encoding"| Reject["Raise InvalidCursorException"]
```

## Usage Guidance

### Extending the Base Class

A custom repository implementation should receive `TenantAwareMongoTemplate` through its constructor and pass it to the superclass. Repository methods should use the protected helpers rather than obtaining tenant context independently.

```java
public class CustomRepositoryImpl extends TenantAwareRepositorySupport {

    public CustomRepositoryImpl(TenantAwareMongoTemplate mongoTemplate) {
        super(mongoTemplate);
    }

    // Build queries with tenantCriteria(), tenantId(), and mongoTemplate.
}
```

The example illustrates the inheritance contract; entity-specific query methods are intentionally omitted because they belong to the individual repository module.

### Applying Identifier Filters

Call `applyIdRestriction` only when the query supports an optional list of included identifiers. Preserve `null` and an empty list as distinct inputs so the helper can maintain its safety guarantee.

```java
Query query = new Query();
applyIdRestriction(query, includedIds);
```

### Decoding Cursors

Use `CursorBase64.decode` at the boundary where an opaque cursor becomes an internal paging value. Callers should allow `InvalidCursorException` to propagate to the application's standard error handling unless they need to map it to a transport-specific validation response.

```java
String decodedCursor = CursorBase64.decode(opaqueCursor);
```

## Invariants and Failure Modes

| Invariant or condition | Result |
|---|---|
| Repository implementation uses the support base class | Tenant-aware template access is available through the inherited field |
| Repository implementation attempts to use raw `MongoTemplate` | Architecture tests should reject the implementation |
| Tenant criteria is added to a normal query | The query is scoped to the current tenant |
| Tenant criteria is used as the first aggregation match | Tenant filtering occurs before later aggregation stages |
| `includedIds` is `null` | No `_id` condition is added |
| `includedIds` is empty | The query is constrained to match no normal document identifier |
| Cursor is `null` or blank | `decode` returns `null` |
| Cursor uses URL-safe Base64 characters | The alphabet is normalized and decoded |
| Cursor is malformed | `InvalidCursorException` is thrown |

## Module Boundaries and Dependencies

Repository Support is part of the synchronous MongoDB data layer. It relies directly on:

- `TenantAwareMongoTemplate` for tenant-aware database access.
- Spring Data MongoDB `Criteria` and `Query` for query construction.
- The OpenFrame core exception type `InvalidCursorException` for cursor validation failures.

Entity-specific repository behavior is intentionally outside this module. The surrounding `openframe-data-mongo-sync` artifact contains repositories for devices, tickets, users, organizations, notifications, RMM data, and other domains. Those repositories should consume the support primitives while retaining ownership of their domain queries and projections.

## Published Artifact and Consumers

The library publishes `com.openframe.oss:openframe-data-mongo-sync` at version `7.3.41`. The OpenFrame OSS Tenant repository is recorded as a downstream Maven consumer of this artifact at version `7.0.11`. Because the support classes are public library symbols, changes to their signatures, exception behavior, or tenant-scoping semantics should be treated as cross-repository API changes.

## Maintenance Checklist

When changing Repository Support:

- Preserve the requirement that custom repository implementations use `TenantAwareMongoTemplate`.
- Keep tenant criteria available for both ordinary queries and aggregation pipelines.
- Do not collapse `null` and empty identifier lists into the same behavior.
- Preserve UTF-8 decoding and URL-safe Base64 normalization unless a versioned API change is intended.
- Preserve the original decoding failure as the cause of `InvalidCursorException`.
- Update downstream repository implementations and their architecture tests when changing the inheritance contract.
- Validate compatibility with the published `openframe-data-mongo-sync` artifact before release.
