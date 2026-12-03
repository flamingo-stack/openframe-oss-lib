# Onboarding Repository

The Onboarding Repository module provides MongoDB persistence for onboarding progress at two scopes: tenant-wide progress and user-specific progress within a tenant. It is part of the `openframe-data-mongo-sync` library and uses Spring Data MongoDB repository interfaces.

The module intentionally exposes two plain Spring `@Repository` interfaces rather than tenant-aspected repositories. This is important for the SaaS-side runtime, where tenant isolation is disabled and the tenant aspect is bypassed. Callers must therefore provide the tenant identifier explicitly in the derived query methods.

## Purpose and Scope

The Onboarding Repository module is responsible for:

- Persisting and retrieving one onboarding-progress document per tenant.
- Persisting and retrieving one onboarding-progress document per user-and-tenant combination.
- Delegating CRUD behavior to Spring Data MongoDB through `MongoRepository`.
- Returning absent progress records as `Optional` values rather than returning `null`.
- Keeping tenant selection explicit at the repository boundary.

The module does not define onboarding state transitions, validation, HTTP endpoints, DTOs, or user-interface behavior. Those concerns belong to callers and higher-level services.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Onboarding Service or Application"] --> TenantRepo["TenantOnboardingProgressRepository"]
    Caller --> UserRepo["UserOnboardingProgressRepository"]
    TenantRepo --> TenantDocument["TenantOnboardingProgress document"]
    UserRepo --> UserDocument["UserOnboardingProgress document"]
    TenantRepo --> Mongo["MongoDB via Spring Data"]
    UserRepo --> Mongo
```

Both repositories extend the same Spring Data abstraction, but their lookup keys represent different scopes:

| Repository | Progress scope | Lookup method | Required identifiers |
| --- | --- | --- | --- |
| `TenantOnboardingProgressRepository` | One record per tenant | `findByTenantId` | `tenantId` |
| `UserOnboardingProgressRepository` | One record per user within a tenant | `findByUserIdAndTenantId` | `userId`, `tenantId` |

## Repository Components

### Tenant Progress Repository

`TenantOnboardingProgressRepository` extends `MongoRepository<TenantOnboardingProgress, String>`. It inherits standard persistence operations such as save, find by identifier, delete, and existence checks, and adds the derived query `findByTenantId(String tenantId)`.

The query expresses the module's tenant-level uniqueness expectation: callers look up the onboarding record by the tenant identifier stored in the document. The method returns `Optional<TenantOnboardingProgress>`, allowing the caller to distinguish an existing progress record from a tenant that has not started or has not yet had progress persisted.

See the generated [Tenant Progress](tenant-progress.md) documentation for the component-level view.

Source: [TenantOnboardingProgressRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/TenantOnboardingProgressRepository.java)

### User Progress Repository

`UserOnboardingProgressRepository` extends `MongoRepository<UserOnboardingProgress, String>`. Its derived query, `findByUserIdAndTenantId(String userId, String tenantId)`, scopes the lookup to both dimensions.

Including `tenantId` in the method contract prevents a user identifier from being interpreted globally when the same user identifier can exist in more than one tenant context. The method returns `Optional<UserOnboardingProgress>` when no matching progress record exists.

See the generated [User Progress](user-progress.md) documentation for the component-level view.

Source: [UserOnboardingProgressRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/onboarding/UserOnboardingProgressRepository.java)

## Data Access Flow

```mermaid
sequenceDiagram
    participant Service as "Onboarding Service"
    participant Repository as "Spring Data Repository"
    participant Mongo as "MongoDB"

    Service->>Repository: Look up progress with explicit scope identifiers
    Repository->>Mongo: Execute derived Mongo query
    Mongo-->>Repository: Matching document or no result
    Repository-->>Service: Optional progress value
    Service->>Repository: Save updated progress
    Repository->>Mongo: Persist document
    Mongo-->>Repository: Saved document
    Repository-->>Service: Persisted progress
```

## Tenant Isolation Contract

The repositories are deliberately plain `@Repository` interfaces and are not tenant-aware repositories. The runtime contract is:

1. The caller resolves the tenant context.
2. The caller passes `tenantId` to the repository method.
3. Spring Data derives and executes the query from the method name.
4. The caller handles the empty `Optional` case.

This design makes the scope visible in the API, but it also makes correct identifier propagation a caller responsibility. A caller must not omit the tenant identifier, substitute a default tenant, or assume that the tenant aspect will add a filter automatically.

## Persistence Model Expectations

The repository declarations establish the following persistence expectations without defining the document classes themselves:

- Both document types use `String` as their Mongo repository identifier type.
- Tenant progress is queried by `tenantId`.
- User progress is queried by the compound logical key `userId` plus `tenantId`.
- A missing document is represented by an empty `Optional`.
- Standard `MongoRepository` operations remain available for lifecycle management.

Whether MongoDB enforces uniqueness through indexes, how progress fields are shaped, and which onboarding steps are valid are responsibilities of the corresponding document and service layers. They are not specified by these repository interfaces.

## Usage Guidance

When reading progress, prefer the scope-specific derived query rather than retrieving a document by an unrelated Mongo identifier. For user progress, always pass both the user and tenant identifiers.

```java
Optional<TenantOnboardingProgress> tenantProgress =
        tenantOnboardingProgressRepository.findByTenantId(tenantId);

Optional<UserOnboardingProgress> userProgress =
        userOnboardingProgressRepository.findByUserIdAndTenantId(userId, tenantId);
```

When writing progress, use the inherited `save` operation and preserve the document's identity and scope fields. The repositories do not provide domain-level transitions, so callers should validate state changes before saving.

## Error and Absence Handling

An empty `Optional` is a normal result for a tenant or user that has no persisted onboarding progress. Callers should decide whether that means:

- initialize a new progress document,
- show the first onboarding step,
- return a not-found result to an API client, or
- continue with a default onboarding state.

MongoDB and Spring Data exceptions are not translated by these interfaces. Higher-level services should apply the application's error handling, retry, and transaction policies.

## Module Relationships

The module is located under `openframe-data-mongo-sync`, which publishes the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact at version `7.3.41` according to the repository ecosystem metadata. The artifact is consumed by OpenFrame OSS Tenant alongside other OpenFrame data and service libraries.

The Onboarding Repository module depends directly on the Spring Data MongoDB repository abstraction and on the two onboarding document types. It does not directly depend on the API, frontend, event, or authorization modules shown elsewhere in the repository tree.

## Design Considerations

- **Explicit tenancy:** Every lookup method carries the tenant scope required by the runtime model.
- **Small interfaces:** The module exposes only standard CRUD plus the two required lookup patterns.
- **Spring Data conventions:** Query implementation is derived from method names; no handwritten query is present in the repository interfaces.
- **Optional results:** Missing records are explicit and force callers to choose initialization or not-found behavior.
- **Separation of concerns:** Repository interfaces persist data but do not own onboarding workflows.

## Related Documentation

- [Tenant Progress](tenant-progress.md)
- [User Progress](user-progress.md)

For broader MongoDB configuration, tenant isolation configuration, indexes, and retry behavior, refer to the data access documentation for the containing `openframe-data-mongo-sync` library.
