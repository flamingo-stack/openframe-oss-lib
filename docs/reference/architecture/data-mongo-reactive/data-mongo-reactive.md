# Data Mongo Reactive

The Data Mongo Reactive module provides the non-blocking MongoDB persistence surface used by OpenFrame's WebFlux and gateway paths. It enables reactive repository scanning and exposes focused repositories for OAuth client lookup and onboarding progress retrieval.

The module is published as `com.openframe.oss:openframe-data-mongo-reactive` at version `7.3.41`. It builds on the shared document model supplied by the Data Mongo Common module and complements the blocking repositories in the Data Mongo Sync module.

## Purpose and Scope

Data Mongo Reactive has a deliberately small responsibility set:

- Enable Spring Data reactive MongoDB repositories under `com.openframe.data.reactive.repository`.
- Provide reactive CRUD access to `OAuthClient` documents.
- Provide explicit tenant-scoped reads for tenant onboarding progress.
- Provide explicit user-and-tenant reads for user onboarding progress.

The module does not define document classes, tenant-aspect behavior, MongoDB indexes, transactions, or WebFlux endpoints. Those concerns belong to the shared document model, synchronous Mongo configuration, or consuming services.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["WebFlux or Gateway Consumer"] --> RepositoryScan["Reactive Repository Scanning"]
    RepositoryScan --> OAuthRepo["Reactive OAuth Client Repository"]
    RepositoryScan --> TenantRepo["Reactive Tenant Onboarding Repository"]
    RepositoryScan --> UserRepo["Reactive User Onboarding Repository"]
    OAuthRepo --> OAuthDoc["OAuth Client Document"]
    TenantRepo --> TenantDoc["Tenant Onboarding Progress Document"]
    UserRepo --> UserDoc["User Onboarding Progress Document"]
    OAuthDoc --> Mongo[("MongoDB")]
    TenantDoc --> Mongo
    UserDoc --> Mongo
```

`MongoReactiveConfig` activates repository discovery. Each repository extends `ReactiveMongoRepository`, so inherited CRUD operations return Reactor publishers while module-specific finder methods return `Mono` values for single-document lookups.

## Module Components

| Area | Documentation | Responsibility |
| --- | --- | --- |
| Configuration | [Reactive Mongo Configuration](configuration.md) | Enables reactive repository scanning. |
| OAuth persistence | [OAuth Client Repository](oauth_client_repository.md) | Provides CRUD operations and client ID lookup for OAuth clients. |
| Onboarding persistence | [Onboarding Progress Repositories](onboarding_progress_repositories.md) | Provides explicit tenant-aware reads for tenant and user onboarding progress. |

## Data Flow

```mermaid
sequenceDiagram
    participant Consumer as "WebFlux Consumer"
    participant Spring as "Spring Data Reactive Mongo"
    participant Mongo as "MongoDB"

    Consumer->>Spring: Invoke repository finder
    Spring->>Mongo: Execute non-blocking query
    Mongo-->>Spring: Return matching document or empty result
    Spring-->>Consumer: Emit Mono value or completion
```

A repository method returning `Mono<T>` emits at most one matching document. An absent document completes empty rather than returning `null`; consumers should handle that outcome using Reactor operators.

## Repository Contracts

### OAuth Client Lookup

`ReactiveOAuthClientRepository` manages `OAuthClient` documents keyed by `String` identifiers. In addition to inherited CRUD methods, `findByClientId(String clientId)` derives a query from the method name and returns one matching client as a `Mono`.

### Tenant Onboarding Lookup

`ReactiveTenantOnboardingProgressRepository` manages `TenantOnboardingProgress` documents. Its `findByTenantId(String tenantId)` method requires the tenant identifier explicitly. This repository is intentionally not tenant-aspect aware because the shared SaaS runtime bypasses that aspect for the reactive gateway path.

### User Onboarding Lookup

`ReactiveUserOnboardingProgressRepository` manages `UserOnboardingProgress` documents. Its `findByUserIdAndTenantId(String userId, String tenantId)` method requires both dimensions, preventing a user lookup from being ambiguous across tenants.

## Tenant Isolation Considerations

The onboarding repositories do not infer tenant context. Callers must pass the tenant identifier on every query and must obtain it from the authenticated request or gateway context before invoking the repository. The repository layer therefore preserves the tenant boundary expressed by its method signatures, while authorization and context validation remain consumer responsibilities.

The OAuth client repository has no tenant parameter in its declared finder method. Consumers should apply the ownership and access rules appropriate to the OAuth client model before exposing results.

## Reactive Usage Guidance

- Keep calls within the reactive pipeline; do not block on `Mono` results.
- Treat an empty `Mono` as a normal not-found outcome.
- Pass tenant identifiers explicitly to onboarding methods.
- Use inherited `save`, `findById`, and delete operations when their standard reactive semantics are sufficient.
- Keep endpoint, authorization, and error translation logic outside this persistence module.

## Dependencies and Integration

The module consumes document types from `com.openframe.data.document`, supplied by the Data Mongo Common artifact. It uses Spring Data MongoDB's reactive repository abstraction and Project Reactor's `Mono` type. The blocking counterparts are provided by the Data Mongo Sync artifact; the reactive and synchronous views should be selected according to the execution model of the calling service.

At the repository level, the artifact is consumed by OpenFrame OSS Tenant at the ecosystem's pinned Maven version `7.0.11`. The library itself publishes version `7.3.41` in the current repository metadata; consumers should follow their build's resolved version rather than assuming these versions are interchangeable.

## Boundaries and Non-Goals

Data Mongo Reactive does not:

- Configure the Mongo client or database connection.
- Create or manage indexes.
- Define Mongo converters or transaction policy.
- Implement tenant context propagation.
- Expose HTTP, GraphQL, or WebSocket routes.
- Replace the broader repository set in Data Mongo Sync.

These boundaries keep the artifact suitable for reactive consumers while allowing infrastructure and application policy to remain in their respective modules.
