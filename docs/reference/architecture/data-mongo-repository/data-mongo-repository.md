# Data Mongo Repository

## Purpose

The Data Mongo Repository module defines technology-agnostic repository contracts and MongoDB-backed search behavior used by OpenFrame's persistence layer. It sits between domain documents and service code, providing reusable access patterns for API keys, tenants, integrated tools, users, and package catalog entries.

The module is intentionally small but foundational. Its base interfaces allow blocking and reactive repository implementations to expose the same domain operations with different return wrappers, while `PackageCatalogRepositoryImpl` supplies a concrete aggregation-based implementation for ranked, cursor-paginated package search.

## Module Position

Data Mongo Repository belongs to the MongoDB common layer. It depends on document types from Data Mongo Common and is designed to be implemented or extended by the synchronous and reactive MongoDB modules.

```mermaid
flowchart LR
    Services["OpenFrame Services"] --> RepositoryContracts["Data Mongo Repository"]
    RepositoryContracts --> Documents["Mongo Documents"]
    RepositoryContracts --> Sync["Synchronous Mongo Repositories"]
    RepositoryContracts --> Reactive["Reactive Mongo Repositories"]
    Sync --> Mongo["MongoDB"]
    Reactive --> Mongo
    RepositoryContracts --> PackageSearch["Package Catalog Search"]
    PackageSearch --> Mongo
```

## Responsibilities

- Define common repository contracts without coupling callers to Spring's blocking or reactive APIs.
- Standardize lookup operations for API keys, tenants, integrated tools, and users.
- Provide a default tenant identifier for deployments that do not register another `TenantIdProvider`.
- Upsert package catalog entries efficiently with unordered MongoDB bulk operations.
- Search package catalog entries using case-insensitive exact, prefix, and contains matching.
- Return stable cursor-based pages with total counts and a `hasMore` indicator.
- Preserve deterministic ordering when multiple entries have the same relevance or secondary sort value.

## Architecture Overview

The module has three logical layers:

1. **Technology-neutral contracts** define operations and generic result shapes.
2. **Tenant context support** supplies the default tenant identifier used by tenant-aware implementations.
3. **Package catalog persistence** contains the concrete MongoTemplate aggregation pipeline and cursor mechanics.

```mermaid
flowchart TD
    Contracts["Repository Contracts"] --> ApiKey["Base API Key Repository"]
    Contracts --> Tenant["Base Tenant Repository"]
    Contracts --> Tool["Base Integrated Tool Repository"]
    Contracts --> User["Base User Repository"]
    TenantContext["Default Tenant ID Provider"] --> TenantAware["Tenant-Aware Implementations"]
    PackageApi["Package Catalog Repository Custom"] --> PackageImpl["Package Catalog Repository Implementation"]
    PackageImpl --> Scoring["Relevance Scoring"]
    PackageImpl --> Ordering["Stable Ordering"]
    PackageImpl --> Cursor["Cursor Pagination"]
    PackageImpl --> MongoTemplate["MongoTemplate"]
    MongoTemplate --> MongoDB["MongoDB"]
```

## Repository Contracts

### Base API Key Repository

`com.openframe.data.repository.apikey.BaseApiKeyRepository` defines the API-key operations shared by blocking and reactive implementations:

- `findByIdAndUserId` scopes a key lookup to both key ID and user ID.
- `findByUserId` returns all keys belonging to a user.
- `findExpiredKeys` finds keys older than a caller-supplied `Instant`.

The generic parameters separate the result wrapper, boolean wrapper, list wrapper, and ID type. A blocking implementation can use `Optional`, `boolean`, and `List`, while a reactive implementation can use `Mono`, `Mono<Boolean>`, and `Flux` without changing the contract's domain meaning.

### Base Tenant Repository

`com.openframe.data.repository.tenant.BaseTenantRepository` standardizes tenant lookup by domain:

- `findByDomain` retrieves a tenant for a domain.
- `existsByDomain` checks whether a domain is registered.

The contract keeps tenant discovery independent from the persistence style used by the consuming service.

### Base Integrated Tool Repository

`com.openframe.data.repository.tool.BaseIntegratedToolRepository` provides two lookup keys for integrated tools:

- `findByType` locates a tool by its technical type.
- `findByKey` locates a tool by its human-readable key, such as `fleetmdm-server`.

The `findByKey` contract documents an important tenancy boundary: tenant-aware Mongo infrastructure can inject `tenantId` for tenant-side services, so implementations should not bypass that infrastructure when resolving tenant-scoped tools.

### Base User Repository

`com.openframe.data.repository.user.BaseUserRepository` defines user identity and status checks:

- `findByEmail` retrieves a user by email address.
- `existsByEmail` checks whether any user uses an email address.
- `existsByEmailAndStatus` checks whether an email belongs to a user with a particular `UserStatus`.

The interface explicitly allows reactive implementations to provide a default existence implementation while blocking implementations override it as needed.

## Tenant Identification

`com.openframe.data.service.DefaultTenantIdProvider` is a Spring service used only when no application-specific `TenantIdProvider` is registered. It reads the `TENANT_ID` property and falls back to `oss`:

```text
TENANT_ID -> DefaultTenantIdProvider.getTenantId() -> tenant-aware repository infrastructure
```

The bean is guarded by `@ConditionalOnMissingBean`, which lets a service replace the default with a request-derived, environment-derived, or otherwise specialized provider. This prevents the common library default from overriding application tenancy rules.

## Package Catalog Persistence

### Data Model

`PackageCatalogHit` is the result wrapper for one search hit. It contains:

- `entry`: the matched `PackageCatalogEntry`.
- `cursor`: an opaque continuation value for retrieving the next page.

`PackageCatalogRepositoryCustom` exposes two operations:

- `upsertAll` inserts or replaces a collection of catalog entries.
- `searchByName` searches entries for a package manager and returns a `PackageCatalogPage`.

### Bulk Upserts

`PackageCatalogRepositoryImpl.upsertAll` uses `MongoTemplate.bulkOps` in unordered mode. Each entry is replaced by its `_id`, with upsert enabled. This gives synchronization jobs an idempotent write path:

```mermaid
sequenceDiagram
    participant Sync as Catalog Synchronizer
    participant Repo as Package Catalog Repository
    participant Mongo as MongoDB
    Sync->>Repo: upsertAll(entries)
    Repo->>Mongo: Start unordered bulk operation
    loop for each entry
        Repo->>Mongo: Replace by _id with upsert
    end
    Mongo-->>Repo: Bulk result
    Repo-->>Sync: Completed
```

Unordered execution favors throughput and allows MongoDB to process independent replacements without requiring input order. Callers should therefore treat the operation as a batch persistence operation rather than an ordered sequence of writes.

## Package Search Pipeline

`searchByName` builds a MongoDB aggregation with these stages:

1. Match the requested `PackageManagerType`.
2. Compute a relevance score from the requested name.
3. Discard entries with no match.
4. Sort by the requested ordering.
5. Apply the continuation cursor and fetch one extra hit.
6. Return the requested number of hits, the total match count, and `hasMore`.

The aggregation uses English case-insensitive collation with strength 2. The implementation also lowercases both the query and stored name expression because MongoDB's string-position operator does not honor collation consistently.

```mermaid
flowchart TD
    Request["Search Request"] --> Manager["Filter by Package Manager"]
    Manager --> Score["Calculate Name Score"]
    Score --> Match["Keep Score Greater Than Zero"]
    Match --> CursorFilter["Apply Continuation Cursor"]
    CursorFilter --> Sort["Sort by Score and Tie Breakers"]
    Sort --> Extra["Read Limit Plus One"]
    Extra --> Shape["Shape Hits, Total, and Has More"]
    Shape --> Response["Package Catalog Page"]
```

### Relevance Scoring

The score is an integer rank:

| Match type | Score | Meaning |
|---|---:|---|
| Exact | 3 | The lowercased package name equals the lowercased query. |
| Prefix | 2 | The query occurs at the beginning of the package name. |
| Contains | 1 | The query occurs after the beginning of the package name. |
| No match | 0 | The query does not occur in the package name. |

An empty query is treated as a prefix of every name, allowing the same pipeline to list the complete catalog. User input is inserted as a MongoDB literal so a query containing a dollar sign is treated as text rather than as a field expression.

### Ordering

The implementation supports two ordering modes:

- **Most popular first**: score descending, popularity descending with null treated as zero, then package ID ascending.
- **By name**: score descending, name ascending, then package ID ascending.

The package ID is the final deterministic tie-breaker. This is important for cursor pagination because every result must have a stable position relative to the continuation key.

### Cursor Pagination

A cursor encodes three values separated by `|`:

```text
score|packageId|secondary
```

The secondary value is popularity for most-popular ordering and name for name ordering. The parser treats the remainder after the second separator as the secondary value, so names containing `|` remain representable.

The cursor predicate advances through the compound ordering in three cases:

1. A lower relevance score.
2. The same score and a later secondary value according to the selected direction.
3. The same score and secondary value with a greater package ID.

The repository requests `limit + 1` hits. It returns only the requested limit and sets `hasMore` when the extra hit exists. The total count is calculated in a separate facet branch before the cursor filter, so it represents all matches rather than only the remaining matches after the cursor.

Invalid or blank cursors are handled defensively. A blank cursor starts at the first page. An invalid cursor is logged as a warning and also causes the repository to serve the first page instead of failing the search.

## End-to-End Data Flow

```mermaid
sequenceDiagram
    participant Caller as Repository Caller
    participant Contract as Custom Repository Contract
    participant Impl as Package Catalog Repository
    participant Mongo as MongoDB
    Caller->>Contract: searchByName(manager, query, order, cursor, limit)
    Contract->>Impl: Execute custom search
    Impl->>Mongo: Aggregate manager filter and relevance score
    Mongo->>Mongo: Count all matches
    Mongo->>Mongo: Apply cursor to hit branch
    Mongo->>Mongo: Read one extra sorted hit
    Mongo-->>Impl: Hits, total, and extra-hit flag
    Impl-->>Contract: Package catalog page
    Contract-->>Caller: Page with continuation cursors
```

## Integration With Related Mongo Modules

The module's contracts are intended to be implemented by the synchronous and reactive Mongo repository modules. Those modules provide persistence configuration, tenant isolation, converters, indexes, retry behavior, and concrete repositories for individual document types.

Data Mongo Common supplies the document model referenced by this module, including package catalog entries, users, tenants, integrated tools, and API keys. Higher-level API and management services consume repository implementations indirectly through their service layers.

The repository is published as the Maven artifact `com.openframe.oss:openframe-data-mongo-common` at version `7.3.41`. The library is also consumed by the OpenFrame OSS Tenant service, where the corresponding dependency is pinned to version `7.0.11` in the recorded ecosystem graph.

## Operational Considerations

- **Tenant isolation:** Use the configured tenant-aware repository infrastructure for tenant-scoped lookups. Do not assume the default `oss` tenant is appropriate for production multi-tenant traffic.
- **Cursor stability:** Keep the ordering fields and tie-breaker semantics stable when clients persist cursors between requests.
- **Cursor opacity:** Treat cursors as continuation tokens, not as a public data format. Clients should return them unchanged.
- **Bulk synchronization:** `upsertAll` is idempotent by entry ID, but callers should account for the batch nature of unordered writes.
- **Search limits:** The extra-hit strategy assumes a sensible positive page limit. API layers should validate user-provided limits before invoking the repository.
- **Null popularity:** Most-popular ordering explicitly treats missing popularity as zero, avoiding inconsistent null ordering.
- **Reactive parity:** Implementations should preserve the semantics of the base contracts while adapting only the return wrappers.

## Core Components

| Component | Responsibility |
|---|---|
| `BaseApiKeyRepository` | Common API-key lookup and expiration operations. |
| `BaseTenantRepository` | Common tenant domain lookup operations. |
| `BaseIntegratedToolRepository` | Common integrated-tool lookup operations. |
| `BaseUserRepository` | Common user identity and status checks. |
| `DefaultTenantIdProvider` | Supplies the configured tenant ID or the `oss` fallback. |
| `PackageCatalogHit` | Carries one catalog entry and its continuation cursor. |
| `PackageCatalogRepositoryCustom` | Declares package catalog upsert and search operations. |
| `PackageCatalogRepositoryImpl` | Implements bulk upsert, relevance scoring, sorting, and cursor pagination with `MongoTemplate`. |

## Summary

Data Mongo Repository provides the persistence contracts and specialized package-search behavior shared across OpenFrame's MongoDB-backed services. Its generic interfaces keep blocking and reactive implementations aligned, its tenant provider supplies a safe replaceable default, and its package catalog implementation combines MongoDB aggregation, deterministic ordering, and cursor pagination into a predictable search API.
