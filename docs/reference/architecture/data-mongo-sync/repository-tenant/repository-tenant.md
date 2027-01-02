# Repository Tenant

The Repository Tenant module is the MongoDB persistence boundary for tenant identity and tenant signing-key lookup in OpenFrame. It is part of the `openframe-data-mongo-sync` library and exposes Spring Data repository contracts rather than application services. The module provides two focused capabilities:

- Tenant lookup and narrowly scoped tenant profile updates through `TenantRepository`.
- Tenant signing-key selection and JSON Web Key Set publication filtering through `TenantKeyRepository`.

The implementation is intentionally small, but it sits on security-sensitive paths. Tenant-domain resolution supports tenant identification, while published-key selection determines which tenant keys may be accepted or exposed during key rotation.

## Architecture Overview

The module uses Spring Data MongoDB repository interfaces. Spring Data supplies the standard persistence operations from `MongoRepository`, while method names and explicit MongoDB query annotations define the tenant-specific behavior.

```mermaid
flowchart TD
    Caller["Tenant-aware application code"] --> TenantRepo["TenantRepository"]
    Caller --> KeyRepo["TenantKeyRepository"]
    TenantRepo --> TenantCollection["Tenant documents"]
    KeyRepo --> TenantKeyCollection["Tenant key documents"]
    TenantRepo --> DomainLookup["Domain lookup and projection"]
    TenantRepo --> ProfileUpdate["Targeted profile update"]
    TenantRepo --> OwnerUpdate["Targeted owner update"]
    KeyRepo --> ActiveKey["Active key lookup"]
    KeyRepo --> PublishedKey["Published key lookup"]
```

### Module Boundaries

| Repository | Persistence role | Main concern |
|---|---|---|
| `TenantRepository` | Stores and queries `Tenant` documents | Resolve tenants by domain and update selected tenant fields without replacing the complete document |
| `TenantKeyRepository` | Stores and queries `TenantKey` documents | Select the active key and determine whether a key remains published during rotation |

Both interfaces are annotated with `@Repository`, allowing Spring to register them as persistence components. Both extend `MongoRepository`, so callers also receive the standard CRUD and paging contract for the corresponding document type.

## Tenant Repository

`TenantRepository` extends `MongoRepository<Tenant, String>` and `BaseTenantRepository<Optional<Tenant>, Boolean, String>`. Its tenant-specific operations cover domain resolution, existence checks, partial updates, domain projections, and counting.

### Domain Resolution

`findByDomain(String domain)` returns an `Optional<Tenant>` for an exact domain lookup. `existsByDomain(String domain)` provides a boolean existence check without requiring callers to load the tenant document.

`findByDomainIn(List<String> domains)` returns a list of `DomainView` projections. The nested `DomainView` interface exposes only `getDomain()`, so callers that need to compare or enumerate domains can avoid loading the complete tenant document.

### Narrow Profile Updates

`updateProfile(String tenantId, String name, String website, LocalDateTime updatedAt)` uses an explicit MongoDB update against the tenant `_id`. It sets only `name`, `website`, and `updatedAt`, returning the number of matched and updated tenants.

This targeted update is important for shared documents: a load-and-save operation could overwrite fields that are known by another library or a newer version of the model. The repository contract therefore preserves fields outside the profile update set.

### Owner Updates

`updateOwnerId(String tenantId, String ownerId, LocalDateTime updatedAt)` similarly updates only `ownerId` and `updatedAt`. It returns the update count, allowing callers to distinguish a successful tenant update from an unknown tenant identifier.

### Count

`count()` exposes the total number of tenant documents through the inherited repository contract and is also declared explicitly on the tenant-specific interface.

## Tenant Key Repository

`TenantKeyRepository` extends `MongoRepository<TenantKey, String>`. It provides the key-selection operations required by tenant authentication and key publication.

### Active Key Selection

`findFirstByTenantIdAndActiveTrue(String tenantId)` uses Spring Data method derivation to find the first active key for a tenant. The result is optional because a tenant may have no active key.

### Published-Key Selection During Rotation

`findPublished(String tenantId, String keyId, Instant graceStart)` uses an explicit MongoDB query. A key is returned only when all of the following are true:

1. Its `tenantId` matches the requested tenant.
2. Its `keyId` matches the requested key identifier.
3. At least one publication condition is true:
   - The key is active.
   - The key is pending.
   - The key has a `retiredAt` timestamp later than `graceStart`.

The query deliberately excludes revoked keys represented as inactive keys without a qualifying retirement timestamp. This permits a controlled rotation grace period while preventing indefinitely retired or revoked keys from matching.

## Key Publication Flow

The following flow shows how the repository query classifies a requested tenant key. The repository itself does not issue tokens or validate claims; it supplies the persistence result to the calling security or key-publication layer.

```mermaid
flowchart TD
    Request["Requested tenant and key identifier"] --> Match["Match tenantId and keyId"]
    Match --> State{"Publication state?"}
    State -->|"Active"| ReturnKey["Return TenantKey"]
    State -->|"Pending"| ReturnKey
    State -->|"Retired after graceStart"| ReturnKey
    State -->|"Inactive without qualifying retirement"| Reject["Return empty Optional"]
    State -->|"Retired at or before graceStart"| Reject
```

## Partial Update Flow

Profile and owner changes use explicit update statements instead of replacing a loaded document.

```mermaid
sequenceDiagram
    participant Service as "Calling service"
    participant Repo as "TenantRepository"
    participant Mongo as "MongoDB"

    Service->>Repo: updateProfile or updateOwnerId
    Repo->>Mongo: Match tenant by _id
    Mongo->>Mongo: Set only requested fields and updatedAt
    Mongo-->>Repo: Updated document count
    Repo-->>Service: Return update count
```

## Persistence and Consistency Considerations

- **Optional results:** Tenant and key lookups return `Optional` values, so missing tenants and unavailable keys are represented explicitly.
- **Update counts:** The two targeted update methods return `long`, allowing callers to detect an unknown tenant identifier.
- **Document preservation:** Explicit `$set` updates avoid replacing fields outside the caller's responsibility.
- **Rotation grace:** `findPublished` supports active, pending, and recently retired keys, which is necessary for overlapping key rotation windows.
- **Revocation behavior:** An inactive key without a qualifying `retiredAt` value does not satisfy the publication query.
- **Projection efficiency:** `DomainView` exposes only the domain field for multi-domain queries.

## Dependencies and Consumers

The Repository Tenant module depends on the document types `Tenant` and `TenantKey`, Spring Data MongoDB repository infrastructure, and the shared `BaseTenantRepository` contract. Those types and contracts are not part of the two core components supplied for this module, so their complete field definitions and broader lifecycle behavior should be documented with their owning modules.

At runtime, tenant-aware services use this module for tenant resolution and persistence, while security-related flows use the tenant-key repository for active-key lookup and rotation-aware publication. The module is published as part of the OpenFrame OSS Library Maven artifact set at version `7.3.41`; downstream applications consume the library's repository contracts rather than coupling directly to MongoDB query details.

## Source Components

- [`TenantKeyRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tenant/TenantKeyRepository.java)
- [`TenantRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tenant/TenantRepository.java)

## Summary

Repository Tenant provides a focused persistence API for two foundational tenant concerns: resolving and safely updating tenant records, and selecting tenant signing keys according to active, pending, and rotation-grace rules. Its explicit MongoDB updates and publication query encode data-preservation and security boundaries that callers can reuse consistently across OpenFrame services.
