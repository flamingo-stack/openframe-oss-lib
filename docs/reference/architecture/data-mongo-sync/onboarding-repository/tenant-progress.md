# Tenant Progress

The Tenant Progress module provides the MongoDB repository used to persist and retrieve onboarding progress for a tenant. It is a focused persistence component in the `data-mongo-sync` area of OpenFrame OSS. The repository exposes standard Spring Data MongoDB operations plus an explicit tenant lookup.

The implementation intentionally does not apply tenant-aware repository interception. In the SaaS-side runtime, tenant isolation is disabled, so callers are responsible for supplying the tenant identifier when reading onboarding progress.

## Module Scope

The module contains one core component:

- `TenantOnboardingProgressRepository`: a Spring Data repository for `TenantOnboardingProgress` documents, keyed by a `String` identifier.

The document type is imported from `com.openframe.data.document.onboarding`. Its field layout is outside the provided component, so this document describes repository behavior without assuming document properties beyond `tenantId` and the MongoDB identifier.

## Source Location

The implementation is available in [TenantOnboardingProgressRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/TenantOnboardingProgressRepository.java).

## Architecture Overview

Tenant Progress sits at the persistence boundary. Application services obtain the repository through Spring dependency injection, issue an explicit tenant lookup or inherited CRUD operation, and receive a domain document or an empty result.

```mermaid
flowchart LR
    Caller["SaaS-side caller"] --> Repository["TenantOnboardingProgressRepository"]
    Repository --> SpringData["Spring Data MongoDB"]
    SpringData --> MongoDB["MongoDB collection"]
    Repository --> Document["TenantOnboardingProgress document"]
```

The repository does not implement onboarding workflow rules, authorization, progress calculation, or tenant resolution. Those responsibilities remain with its callers and the surrounding application layers.

## Repository Definition

The repository is declared as follows:

```java
@Repository
public interface TenantOnboardingProgressRepository
        extends MongoRepository<TenantOnboardingProgress, String> {

    Optional<TenantOnboardingProgress> findByTenantId(String tenantId);
}
```

This declaration gives Spring Data enough metadata to create the repository implementation at runtime. No concrete implementation class is required in this module.

### Repository Contract

| Element | Behavior |
| --- | --- |
| Spring stereotype | `@Repository` makes the interface a persistence component eligible for component scanning and dependency injection. |
| Domain type | `TenantOnboardingProgress` is the MongoDB document managed by the repository. |
| Identifier type | `String` is used for the document identifier. |
| Inherited operations | `MongoRepository` supplies standard synchronous CRUD, pagination, sorting, and existence operations. |
| Tenant lookup | `findByTenantId(String tenantId)` derives a MongoDB query from the `tenantId` property. |
| Result semantics | The tenant lookup returns `Optional<TenantOnboardingProgress>`, distinguishing a missing document from a returned document. |

## Tenant Lookup Behavior

`findByTenantId` is the module's tenant-specific operation. Spring Data derives the query from the method name and searches for a document whose `tenantId` property matches the supplied value.

```mermaid
sequenceDiagram
    participant Caller as SaaS-side caller
    participant Repo as TenantOnboardingProgressRepository
    participant Mongo as MongoDB
    Caller->>Repo: findByTenantId(tenantId)
    Repo->>Mongo: Query tenantId
    Mongo-->>Repo: Matching document or no result
    Repo-->>Caller: Optional progress
```

The method does not infer the tenant from request context, security context, thread-local state, or a tenant-aware repository aspect. The caller must pass the intended `tenantId` explicitly.

### Lookup Outcomes

- A matching document produces `Optional` containing the `TenantOnboardingProgress` document.
- No matching document produces `Optional.empty()`.
- The repository contract does not specify creation, initialization, or default-progress behavior. Callers must decide how to handle an absent document.

## CRUD Capabilities

Because the interface extends `MongoRepository<TenantOnboardingProgress, String>`, callers also receive the standard synchronous repository operations, including:

- Find by identifier and determine whether an identifier exists.
- Save a new document or update an existing document.
- Delete by document, identifier, or repository-wide operation.
- Retrieve all documents and use standard paging or sorting variants where applicable.
- Count stored documents.

These inherited operations are not automatically constrained by `tenantId`. The explicit tenant lookup should be preferred when the operation is intended to address one tenant, and callers should ensure that any write or delete operation targets the correct document.

## Persistence Flow

The normal read path is deliberately small:

```mermaid
flowchart TD
    Start["Onboarding service needs tenant progress"] --> Input["Receive explicit tenantId"]
    Input --> Lookup["Call findByTenantId"]
    Lookup --> Query["Spring Data derives tenantId query"]
    Query --> Store["MongoDB reads progress document"]
    Store --> Result{{"Document found?"}}
    Result -->|"Yes"| Present["Use Optional containing progress"]
    Result -->|"No"| Missing["Handle Optional.empty"]
```

For writes, a caller can use the inherited `save` operation. The repository itself does not validate tenant ownership, merge progress stages, or enforce a uniqueness policy for `tenantId`; those guarantees must come from the document model, MongoDB configuration, and application logic.

## Tenant Isolation Considerations

The repository Javadoc explicitly documents an important deployment distinction:

- The repository is a plain `@Repository`.
- It is not annotated or configured as a tenant-aware repository.
- SaaS-side runtime tenant isolation is disabled for this access path.
- Callers must pass `tenantId` explicitly through `findByTenantId`.

This means tenant scoping is a caller responsibility. A service using this repository should obtain the tenant identifier from a trusted, already-authorized source and should avoid accepting an unvalidated tenant identifier from user-controlled input.

```mermaid
flowchart LR
    Context["Trusted application context"] --> TenantId["Validated tenantId"]
    TenantId --> Repository["TenantOnboardingProgressRepository"]
    Repository --> Query["Explicit tenantId query"]
    Query --> Data["Tenant progress document"]
    Untrusted["Unvalidated input"] -.->|"Do not use directly"| Repository
```

The repository does not replace authorization. Authentication, authorization, tenant selection, and request validation must be completed before repository access.

## Dependency Relationships

The direct relationships visible from the component are:

1. `TenantOnboardingProgressRepository` depends on the `TenantOnboardingProgress` document type.
2. It depends on Spring Data MongoDB's `MongoRepository` abstraction.
3. Spring manages the repository through the `@Repository` stereotype and provides the runtime implementation.
4. A MongoDB datastore provides the persistent backing store.

```mermaid
flowchart TD
    Domain["TenantOnboardingProgress"] --> Repository["TenantOnboardingProgressRepository"]
    MongoRepository["MongoRepository abstraction"] --> Repository
    Repository --> Spring["Spring repository proxy"]
    Spring --> MongoDB["MongoDB"]
```

No dependency on a service, controller, event publisher, or tenant-resolution component is present in the provided source. Such dependencies may exist in callers, but they are outside this module's core component.

## Operational Guidance

### Reading Progress

Use `findByTenantId` for tenant-scoped reads and handle the `Optional` explicitly. An absent progress document is a normal result according to the method contract, not a repository error.

### Writing Progress

Use the inherited `save` operation only after the caller has established which tenant document is being written. If the application requires exactly one progress document per tenant, that invariant must be enforced outside the interface or through the document and datastore design.

### Deleting Progress

Treat inherited delete operations as potentially broader than a tenant-scoped action. Prefer resolving the intended document first, or otherwise ensure that the identifier belongs to the authorized tenant before deleting it.

### Failure Handling

The repository exposes Spring Data's normal persistence behavior. Datastore connectivity failures, mapping failures, and transaction behavior are governed by the surrounding Spring and MongoDB configuration rather than by custom logic in this interface.

## Testing Considerations

Tests for consumers of Tenant Progress should cover at least:

- A tenant with an existing progress document returns a populated `Optional`.
- A tenant without a progress document returns `Optional.empty()`.
- The exact tenant identifier is passed to the repository.
- A caller does not rely on implicit tenant context or tenant-aware interception.
- Save and delete paths cannot cross tenant boundaries through an incorrect identifier or document selection.

Repository integration tests should verify the derived `tenantId` query against the configured MongoDB mapping. Unit tests should focus on how application services interpret present and absent repository results, because query generation itself is provided by Spring Data.

## Design Boundaries

Tenant Progress is intentionally a persistence adapter rather than a complete onboarding subsystem. It does not define:

- The onboarding state machine or progress stages.
- The structure or validation rules of the `TenantOnboardingProgress` document beyond the referenced tenant lookup property.
- Tenant authentication or authorization.
- Tenant context propagation.
- Retry, caching, event publication, or audit behavior.
- MongoDB collection naming or index configuration.

Keeping these concerns outside the repository interface allows the persistence contract to remain small while making the tenant-scoping requirement explicit to every caller.

## Summary

Tenant Progress exposes a single Spring Data MongoDB repository for tenant onboarding progress. Its key behavior is the explicit `findByTenantId` lookup returning an `Optional`. Standard CRUD operations are inherited from `MongoRepository`, while tenant isolation is deliberately left to callers because the SaaS-side runtime bypasses tenant-aware repository isolation. Any service using this module must therefore validate tenant identity and scope reads and writes deliberately.
