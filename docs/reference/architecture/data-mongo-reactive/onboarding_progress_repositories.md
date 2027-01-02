# Onboarding Progress Repositories

The Onboarding Progress Repositories module provides the reactive MongoDB persistence boundary for tenant-level and user-level onboarding progress. It is part of the reactive data access layer used by the WebFlux gateway and exposes non-blocking repository methods through Spring Data MongoDB.

The module contains two repository interfaces:

- `ReactiveTenantOnboardingProgressRepository` reads one onboarding-progress document for a tenant.
- `ReactiveUserOnboardingProgressRepository` reads one onboarding-progress document for a user within an explicitly supplied tenant.

Both repositories extend Spring Data's `ReactiveMongoRepository`, so they also inherit reactive CRUD operations for their respective document types.

## Module Location and Scope

The Onboarding Progress Repositories module is a child of the reactive MongoDB data module. Its implementation consists of repository contracts rather than concrete classes. Spring Data generates the runtime implementations and registers them through component scanning.

| Repository | Document type | Identifier type | Specialized lookup |
| --- | --- | --- | --- |
| `ReactiveTenantOnboardingProgressRepository` | `TenantOnboardingProgress` | `String` | `findByTenantId(String tenantId)` |
| `ReactiveUserOnboardingProgressRepository` | `UserOnboardingProgress` | `String` | `findByUserIdAndTenantId(String userId, String tenantId)` |

The repositories are deliberately not tenant-aspect aware. In the shared or SaaS runtime, the tenant aspect is bypassed, so callers must provide `tenantId` explicitly whenever a query is tenant-scoped.

## Architecture Overview

```mermaid
flowchart LR
    Gateway["WebFlux Gateway"] --> RepositoryScan["Reactive Repository Scanning"]
    RepositoryScan --> TenantRepo["Reactive Tenant Onboarding Progress Repository"]
    RepositoryScan --> UserRepo["Reactive User Onboarding Progress Repository"]
    TenantRepo --> TenantDoc["Tenant Onboarding Progress Document"]
    UserRepo --> UserDoc["User Onboarding Progress Document"]
    TenantDoc --> Mongo["MongoDB"]
    UserDoc --> Mongo
```

`MongoReactiveConfig` enables reactive repository scanning for the `com.openframe.data.reactive.repository` package. Because both onboarding repositories are under that package, Spring Data can create their implementations and make them available for dependency injection.

## Repository Contracts

### Reactive Tenant Onboarding Progress Repository

`ReactiveTenantOnboardingProgressRepository` extends `ReactiveMongoRepository<TenantOnboardingProgress, String>` and provides the following specialized lookup:

```java
Mono<TenantOnboardingProgress> findByTenantId(String tenantId);
```

The method uses Spring Data's derived-query naming convention. It searches for the tenant onboarding document whose `tenantId` field matches the supplied value and returns a Reactor `Mono` containing either one matching document or no value.

The inherited repository contract also provides reactive persistence operations such as saving, deleting, and looking up a document by its string identifier. The interface does not add an update-specific or tenant-filtering implementation; those behaviors are supplied by Spring Data and by the document mapping configuration.

### Reactive User Onboarding Progress Repository

`ReactiveUserOnboardingProgressRepository` extends `ReactiveMongoRepository<UserOnboardingProgress, String>` and provides the following specialized lookup:

```java
Mono<UserOnboardingProgress> findByUserIdAndTenantId(String userId, String tenantId);
```

The method derives a MongoDB query from both fields. Requiring `userId` and `tenantId` together prevents a user-progress lookup from being treated as globally scoped in a shared runtime. It returns a `Mono` with the matching user-progress document or an empty `Mono` when no matching combination exists.

## Data Flow

The repository methods are lazy reactive operations. Calling a method creates a publisher; the database operation is performed when the publisher is subscribed to by the WebFlux request pipeline or another reactive composition.

```mermaid
sequenceDiagram
    participant Gateway as WebFlux Gateway
    participant Repo as Reactive Repository
    participant Spring as Spring Data MongoDB
    participant Mongo as MongoDB
    Gateway->>Repo: Invoke onboarding lookup with tenantId
    Repo->>Spring: Create derived reactive query
    Spring->>Mongo: Execute non-blocking query
    Mongo-->>Spring: Return matching document or no result
    Spring-->>Repo: Emit Mono result
    Repo-->>Gateway: Continue reactive request pipeline
```

For tenant progress, the request supplies `tenantId` to `findByTenantId`. For user progress, the request supplies both `userId` and `tenantId` to `findByUserIdAndTenantId`.

## Component Relationships

```mermaid
classDiagram
    class ReactiveMongoRepository~T_ID~ {
        <<Spring Data Contract>>
        Reactive CRUD operations
    }
    class ReactiveTenantOnboardingProgressRepository {
        <<Repository>>
        +findByTenantId(String tenantId) Mono
    }
    class ReactiveUserOnboardingProgressRepository {
        <<Repository>>
        +findByUserIdAndTenantId(String userId, String tenantId) Mono
    }
    class TenantOnboardingProgress {
        <<Mongo Document>>
    }
    class UserOnboardingProgress {
        <<Mongo Document>>
    }
    ReactiveMongoRepository <|.. ReactiveTenantOnboardingProgressRepository
    ReactiveMongoRepository <|.. ReactiveUserOnboardingProgressRepository
    ReactiveTenantOnboardingProgressRepository ..> TenantOnboardingProgress : persists
    ReactiveUserOnboardingProgressRepository ..> UserOnboardingProgress : persists
```

The repository interfaces depend on document classes from the onboarding document model and on Spring Data's reactive repository abstraction. They do not directly depend on MongoDB driver APIs, query builders, or blocking repository implementations.

## Tenant Isolation Behavior

Tenant context is explicit at the repository boundary:

```mermaid
flowchart TD
    Request["Incoming Shared Runtime Request"] --> TenantInput["Read Explicit Tenant Identifier"]
    TenantInput --> TenantQuery["findByTenantId"]
    TenantInput --> UserQuery["findByUserIdAndTenantId"]
    TenantQuery --> TenantMatch["Tenant-Scoped Mongo Query"]
    UserQuery --> UserMatch["User and Tenant-Scoped Mongo Query"]
    TenantMatch --> Result["Reactive Onboarding Progress Result"]
    UserMatch --> Result
```

The interfaces do not obtain tenant identity from a thread-local tenant aspect or an implicit repository filter. Callers are responsible for supplying the correct tenant identifier and for preserving that identifier through the request or service flow. This design is important for shared or SaaS deployments where the tenant aspect is intentionally bypassed.

## Result Semantics

Both specialized methods return `Mono` values:

- A matching document is emitted as one value.
- No matching document is represented by an empty `Mono`.
- The operation remains non-blocking and can be composed with other Reactor operators.
- Database or mapping failures are propagated as reactive errors rather than thrown synchronously from the lookup contract.

A caller should therefore handle the empty-result case explicitly instead of assuming onboarding progress always exists. The repository contract does not define whether an absent record should be created, treated as a first-time onboarding state, or converted into an API error; that policy belongs to the consuming service or gateway layer.

## Runtime Registration

`MongoReactiveConfig` enables repository discovery with the following configuration:

```java
@Configuration
@EnableReactiveMongoRepositories(basePackages = "com.openframe.data.reactive.repository")
public class MongoReactiveConfig {
}
```

At application startup, Spring uses this configuration to:

1. Scan the reactive repository package.
2. Detect the two onboarding repository interfaces.
3. Generate proxy implementations backed by the reactive MongoDB infrastructure.
4. Register those implementations for injection into WebFlux-facing services.

The configuration does not declare onboarding-specific beans. Repository behavior is therefore driven by the interface signatures, document mappings, MongoDB connection settings, and the active Spring application context.

## Interaction with the Blocking Persistence Layer

Each reactive repository is documented in the source as a reactive view that mirrors a blocking repository in the synchronous MongoDB module:

- `ReactiveTenantOnboardingProgressRepository` mirrors the blocking tenant onboarding repository.
- `ReactiveUserOnboardingProgressRepository` mirrors the blocking user onboarding repository.

The reactive interfaces are intended for WebFlux and should not be replaced with blocking repository calls inside a reactive request path. Keeping the reactive and blocking contracts separate allows synchronous services and reactive gateways to use persistence APIs appropriate to their execution model.

## Operational Considerations

### Query Scope

Always pass the tenant identifier received from the trusted request or service context. The repository does not add an implicit tenant predicate beyond the fields named in each method.

### Missing Progress Records

Treat an empty `Mono` as a normal domain outcome unless the consuming flow defines it as an error. The repository does not create default progress records automatically.

### Reactive Execution

Do not call blocking operations on the returned publisher or convert the repository result to a blocking call in a WebFlux handler. Compose the `Mono` through the surrounding reactive pipeline.

### Document and Indexing Requirements

The methods assume that the onboarding document mappings expose the `tenantId` and, for user progress, `userId` fields. MongoDB indexes for these lookup fields should be evaluated with the document definitions and deployment workload. Index policy is outside the repository interfaces themselves.

## Source References

- [`ReactiveTenantOnboardingProgressRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-reactive/src/main/java/com/openframe/data/reactive/repository/onboarding/ReactiveTenantOnboardingProgressRepository.java)
- [`ReactiveUserOnboardingProgressRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-reactive/src/main/java/com/openframe/data/reactive/repository/onboarding/ReactiveUserOnboardingProgressRepository.java)

## Summary

The Onboarding Progress Repositories module is a small but important persistence boundary for onboarding state in reactive applications. It combines Spring Data reactive repository generation with explicit tenant-aware method signatures:

- Tenant onboarding progress is located by `tenantId`.
- User onboarding progress is located by the pair of `userId` and `tenantId`.
- Results are emitted as non-blocking Reactor `Mono` publishers.
- Repository implementations are generated by Spring through reactive repository scanning.
- Tenant isolation is an explicit caller responsibility because the shared runtime bypasses the tenant aspect.
