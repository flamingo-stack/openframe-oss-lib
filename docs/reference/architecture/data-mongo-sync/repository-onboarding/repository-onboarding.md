# Repository Onboarding

The Repository Onboarding module provides MongoDB persistence boundaries for onboarding progress in the OpenFrame data layer. It exposes two Spring Data repositories:

- `TenantOnboardingProgressRepository`, which stores one onboarding-progress record per tenant.
- `UserOnboardingProgressRepository`, which stores one onboarding-progress record per user and tenant combination.

The module is part of the `openframe-data-mongo-sync` library and is published through the OpenFrame OSS Library Maven artifacts at version `7.3.41`. Its implementation is intentionally small: the repositories inherit standard CRUD behavior from Spring Data MongoDB and add explicit lookup methods for the onboarding aggregate keys.

## Module Location

- **Library:** `openframe-data-mongo-sync`
- **Package:** `com.openframe.data.repository.onboarding`
- **Persistence technology:** Spring Data MongoDB
- **Repository stereotype:** `@Repository`
- **Core components:** 2
- **Source files:**
  - [TenantOnboardingProgressRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/TenantOnboardingProgressRepository.java)
  - [UserOnboardingProgressRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/UserOnboardingProgressRepository.java)

## Purpose And Scope

Repository Onboarding separates onboarding persistence into tenant-level and user-level concerns:

| Repository | Persisted document | Logical key | Lookup method |
| --- | --- | --- | --- |
| `TenantOnboardingProgressRepository` | `TenantOnboardingProgress` | `tenantId` | `findByTenantId(String tenantId)` |
| `UserOnboardingProgressRepository` | `UserOnboardingProgress` | `userId` plus `tenantId` | `findByUserIdAndTenantId(String userId, String tenantId)` |

Both repository interfaces extend `MongoRepository<..., String>`. Consequently, callers receive the standard Spring Data operations for creating, reading, updating, deleting, and checking persisted documents, in addition to the onboarding-specific finder methods shown above.

The module does not define the onboarding document classes, onboarding workflow transitions, or API endpoints. Those concerns belong to the callers and to the document model supplied by the data layer. This module defines the persistence contract that those callers use.

## Architecture Overview

The module sits between onboarding services and MongoDB. Spring Data derives the query implementations from the repository method names at application startup.

```mermaid
flowchart LR
    TenantFlow["Tenant Onboarding Flow"] --> TenantRepository["TenantOnboardingProgressRepository"]
    UserFlow["User Onboarding Flow"] --> UserRepository["UserOnboardingProgressRepository"]
    TenantRepository --> TenantDocument["TenantOnboardingProgress Document"]
    UserRepository --> UserDocument["UserOnboardingProgress Document"]
    TenantDocument --> MongoDB[("MongoDB")]
    UserDocument --> MongoDB
```

### Component Responsibilities

#### Tenant Onboarding Progress Repository

`TenantOnboardingProgressRepository` is the persistence contract for tenant-wide onboarding state. Its domain-level lookup is `findByTenantId(String tenantId)`, returning an `Optional<TenantOnboardingProgress>`.

The source documentation describes the intended cardinality as one record per tenant. The finder makes the tenant identifier explicit, which is important for the SaaS-side runtime described by the interface: tenant isolation is disabled there, so the tenant identifier must be supplied by the caller rather than inferred by a tenant-aware repository aspect.

#### User Onboarding Progress Repository

`UserOnboardingProgressRepository` is the persistence contract for user-specific onboarding state. Its lookup method accepts both `userId` and `tenantId` and returns an `Optional<UserOnboardingProgress>`.

The pair of identifiers makes the tenant boundary explicit even when a user-level onboarding record is requested. The source documentation describes the intended cardinality as one record per `userId` and `tenantId` combination.

## Request And Persistence Flow

A typical lookup follows the same sequence for both repository types: a caller supplies the required identity values, Spring Data executes the derived MongoDB query, and the repository returns either the matching document or an empty `Optional`.

```mermaid
sequenceDiagram
    participant Caller as "Onboarding Caller"
    participant Repository as "Spring Data Repository"
    participant Mongo as "MongoDB"

    Caller->>Repository: Supply tenantId or userId plus tenantId
    Repository->>Mongo: Execute derived finder query
    Mongo-->>Repository: Matching onboarding document or no result
    Repository-->>Caller: Optional onboarding progress
```

For writes and other standard operations, the inherited `MongoRepository` contract provides the persistence path:

```mermaid
flowchart TD
    Start["Onboarding Service"] --> Operation{{"Read or write?"}}
    Operation -->|"Read"| Finder["Derived Finder Method"]
    Operation -->|"Write or manage"| Crud["MongoRepository CRUD Operation"]
    Finder --> Mongo["MongoDB Collection"]
    Crud --> Mongo
    Mongo --> Result["Document Result"]
```

## API Contracts

### Tenant Repository Contract

```java
@Repository
public interface TenantOnboardingProgressRepository
        extends MongoRepository<TenantOnboardingProgress, String> {

    Optional<TenantOnboardingProgress> findByTenantId(String tenantId);
}
```

The generic identifier type is `String`. The custom finder returns an `Optional`, so a missing tenant onboarding record is represented as an empty result rather than a `null` value.

### User Repository Contract

```java
@Repository
public interface UserOnboardingProgressRepository
        extends MongoRepository<UserOnboardingProgress, String> {

    Optional<UserOnboardingProgress> findByUserIdAndTenantId(
            String userId,
            String tenantId);
}
```

The user finder requires both identity dimensions. Callers should not reduce this lookup to `userId` alone because the repository contract explicitly models the tenant as part of the logical key.

## Tenant Isolation Behavior

Both repositories are deliberately plain Spring `@Repository` interfaces rather than tenant-aware repositories. The source comments explain that the SaaS-side runtime runs with tenant isolation disabled and bypasses the tenant aspect. Therefore:

1. The caller must provide `tenantId` explicitly for tenant-level lookups.
2. The caller must provide `tenantId` explicitly for user-level lookups.
3. The repository finder must not be treated as an implicit authorization or tenant-isolation boundary.
4. Services using these repositories remain responsible for obtaining the correct tenant context and preventing cross-tenant access.

This design is particularly relevant to the user repository: even though its lookup includes a user identifier, the tenant identifier remains mandatory.

## Data Access Semantics

### Read Semantics

- `findByTenantId` derives a query using the `tenantId` property of `TenantOnboardingProgress`.
- `findByUserIdAndTenantId` derives a compound query using both `userId` and `tenantId` on `UserOnboardingProgress`.
- Both methods return `Optional`, allowing callers to distinguish an absent onboarding record from a returned document.

### Write Semantics

Because both interfaces extend `MongoRepository`, they inherit Spring Data persistence operations, including the standard `save` contract. The repository interfaces themselves do not add custom update pipelines, transactions, projections, pagination methods, or aggregation methods.

### Cardinality Expectations

The interface documentation establishes the intended logical cardinality:

- One tenant onboarding progress record per tenant.
- One user onboarding progress record per user and tenant pair.

These expectations are part of the application contract. Enforcing physical uniqueness, if required, depends on the document mappings and MongoDB index configuration outside the two repository interfaces.

## Integration With The Data Layer

Repository Onboarding is a focused child area of `openframe-data-mongo-sync`. It follows the same repository-layer pattern used by the wider data module: domain-specific interfaces extend Spring Data repository abstractions, while application services decide when to read or persist domain documents.

```mermaid
flowchart TD
    Application["Application Service"] --> Onboarding["Repository Onboarding"]
    Onboarding --> SpringData["Spring Data MongoDB"]
    SpringData --> Mongo["MongoDB"]
    Onboarding --> TenantScope["Explicit Tenant Identifier"]
    TenantScope --> Application
```

The explicit tenant identifier is an input to the repository contract, not an ambient value supplied by the repository infrastructure.

## Operational Considerations

### Missing Records

A missing record is normal for a new tenant or user beginning onboarding. Callers should handle `Optional.empty()` by applying their onboarding initialization policy rather than assuming that a document always exists.

### Identity Validation

The repository interfaces do not document validation or normalization for `tenantId` and `userId`. Validation, canonicalization, and authorization should therefore occur in the calling service or application boundary before invoking the finder methods.

### Tenant Safety

Because tenant isolation is intentionally bypassed for this runtime, every call path should preserve the tenant identifier from the authenticated or trusted application context. A user lookup without the correct tenant identifier is not supported by the API and must not be replaced with a user-only query.

### Indexing

The finder methods imply queryable fields named `tenantId` and, for user progress, `userId`. Runtime performance and uniqueness guarantees depend on the MongoDB indexes defined by the corresponding document configuration. No index declaration is present in the repository interfaces themselves.

## Testing Guidance

Tests for this module should verify the repository contract through the surrounding data configuration and document mappings:

- A tenant finder returns the tenant's progress document when `tenantId` matches.
- A tenant finder returns an empty `Optional` when no document matches.
- A user finder matches both `userId` and `tenantId`.
- A user record from one tenant is not returned when the same `userId` is queried with another tenant identifier.
- Standard inherited save and retrieval behavior remains compatible with the document identifier type `String`.

The last two checks are especially important because tenant isolation is not supplied automatically by a tenant-aware repository aspect.

## Change Impact

Changes to either repository interface can affect services that compile against the `openframe-data-mongo-sync` artifact and any downstream application using the OpenFrame OSS Library. Before changing a finder name, parameter list, return type, document type, or repository base interface, inspect callers and the corresponding document mappings. A finder rename can change the generated MongoDB query even when the Java method remains source-compatible in other areas.

## Summary

Repository Onboarding is the persistence boundary for two onboarding-progress scopes:

- Tenant scope, addressed by `tenantId`.
- User-within-tenant scope, addressed by `userId` and `tenantId`.

Its small API is deliberate. Spring Data MongoDB supplies the CRUD implementation and derived query execution, while callers retain responsibility for onboarding workflow decisions, tenant context, validation, authorization, and handling missing records.
