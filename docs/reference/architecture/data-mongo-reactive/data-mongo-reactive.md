# Data Mongo Reactive

The Data Mongo Reactive module provides the non-blocking MongoDB repository boundary used by WebFlux-based OpenFrame components. It enables reactive repository scanning and exposes focused read/write interfaces for OAuth client records and onboarding progress while reusing document models defined by the shared MongoDB data layer.

The module is published as the Maven artifact `com.openframe.oss:openframe-data-mongo-reactive:7.3.41`.

## Purpose and Scope

Data Mongo Reactive has a deliberately small surface area:

- Activates Spring Data reactive MongoDB repositories below `com.openframe.data.reactive.repository`.
- Provides a reactive OAuth client repository keyed by client identifier.
- Provides explicit-tenant onboarding progress queries for tenant and user onboarding state.
- Returns Reactor `Mono` values so callers can compose database access without blocking WebFlux event-loop threads.

The module does not define MongoDB documents, tenant-isolation aspects, synchronous repositories, indexes, or connection infrastructure. Those concerns belong to adjacent data modules. In particular, the onboarding repositories mirror blocking repositories from the synchronous MongoDB layer but are intentionally not tenant-aspect aware.

## Architecture Overview

The module consists of one configuration class and three repository interfaces. Spring discovers the configuration, enables repository implementation generation, and registers the interfaces as repository beans.

```mermaid
flowchart LR
    Application["WebFlux Gateway or Reactive Service"] --> Config["MongoReactiveConfig"]
    Config --> Scan["Reactive Repository Scanning"]
    Scan --> OAuth["ReactiveOAuthClientRepository"]
    Scan --> Tenant["ReactiveTenantOnboardingProgressRepository"]
    Scan --> User["ReactiveUserOnboardingProgressRepository"]
    OAuth --> OAuthDoc["OAuthClient Document"]
    Tenant --> TenantDoc["TenantOnboardingProgress Document"]
    User --> UserDoc["UserOnboardingProgress Document"]
    OAuthDoc --> Mongo["MongoDB"]
    TenantDoc --> Mongo
    UserDoc --> Mongo
```

### Runtime Composition

`MongoReactiveConfig` is annotated with `@Configuration` and `@EnableReactiveMongoRepositories`. Its package declaration is `com.openframe.data.config`, while repository scanning is explicitly limited to `com.openframe.data.reactive.repository`. This boundary prevents unrelated synchronous repositories from being registered by the reactive configuration.

Each repository extends Spring Data MongoDB's `ReactiveMongoRepository`, which supplies standard reactive CRUD operations. The module adds one domain-specific finder to each repository where a frequently used lookup needs a named query method.

## Repository Capabilities

### OAuth Client Repository

`ReactiveOAuthClientRepository` manages `OAuthClient` documents with a `String` identifier. In addition to inherited reactive CRUD operations, it exposes:

- `findByClientId(String clientId)`, returning `Mono<OAuthClient>`.

A populated `Mono` represents the matching client. An empty `Mono` represents a client identifier that is not stored. Because the lookup is reactive, callers should compose the result with Reactor operators rather than dereferencing it synchronously.

Source: [`ReactiveOAuthClientRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-reactive/src/main/java/com/openframe/data/reactive/repository/oauth/ReactiveOAuthClientRepository.java)

### Tenant Onboarding Progress Repository

`ReactiveTenantOnboardingProgressRepository` manages `TenantOnboardingProgress` documents and adds:

- `findByTenantId(String tenantId)`, returning `Mono<TenantOnboardingProgress>`.

The tenant identifier is an explicit method argument. The repository is documented as not tenant-aware because the shared SaaS runtime bypasses the tenant aspect. This makes the caller responsible for supplying the correct tenant identifier on every query.

Source: [`ReactiveTenantOnboardingProgressRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-reactive/src/main/java/com/openframe/data/reactive/repository/onboarding/ReactiveTenantOnboardingProgressRepository.java)

### User Onboarding Progress Repository

`ReactiveUserOnboardingProgressRepository` manages `UserOnboardingProgress` documents and adds:

- `findByUserIdAndTenantId(String userId, String tenantId)`, returning `Mono<UserOnboardingProgress>`.

The compound finder makes both ownership dimensions explicit. Supplying both values is important in a multi-tenant deployment because a user lookup is scoped to a tenant rather than treated as globally unique.

Source: [`ReactiveUserOnboardingProgressRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-reactive/src/main/java/com/openframe/data/reactive/repository/onboarding/ReactiveUserOnboardingProgressRepository.java)

## Request and Data Flow

A reactive service calls a repository method and composes the returned publisher into its WebFlux pipeline. Spring Data translates the derived method name into a MongoDB query, maps the result to the corresponding shared document type, and emits either one document or completion without a value.

```mermaid
sequenceDiagram
    participant Gateway as "WebFlux Gateway"
    participant Repo as "Reactive Repository"
    participant Spring as "Spring Data Reactive Mongo"
    participant Mongo as "MongoDB"

    Gateway->>Repo: findByUserIdAndTenantId(userId, tenantId)
    Repo->>Spring: Build derived query
    Spring->>Mongo: Execute non-blocking query
    Mongo-->>Spring: Matching document or no result
    Spring-->>Repo: Mono<UserOnboardingProgress>
    Repo-->>Gateway: Compose result in reactive pipeline
```

## Tenant Isolation Considerations

The onboarding repositories intentionally do not rely on automatic tenant scoping. Their contracts require explicit tenant values:

- Tenant progress is selected by `tenantId`.
- User progress is selected by `userId` and `tenantId`.

Callers should obtain the tenant context before invoking these methods, validate that the requested tenant is authorized, and pass the tenant identifier unchanged into the repository call. A caller must not assume that the reactive repository applies the same tenant-aware behavior as synchronous repositories.

The OAuth client repository has no tenant parameter in its declared finder. Any tenant semantics for OAuth clients therefore come from the `OAuthClient` document model, deployment-level data partitioning, or the caller's authorization boundary rather than from this repository interface.

## Integration With Adjacent Modules

Data Mongo Reactive depends conceptually on the shared Mongo document model supplied by `openframe-data-mongo-common`, including `OAuthClient`, `TenantOnboardingProgress`, and `UserOnboardingProgress`. It complements `openframe-data-mongo-sync`, whose blocking onboarding repository implementations are mirrored by the reactive onboarding interfaces.

The module is consumed by reactive application components such as the WebFlux gateway. It should be selected when the calling execution path is already reactive. Synchronous services should use the synchronous MongoDB repositories instead of blocking on these publishers.

## Configuration and Bean Discovery

The configuration is enabled when the module is on the application classpath and component scanning includes `com.openframe.data.config`. The repository interfaces are annotated with `@Repository`, while Spring Data creates their implementations through reactive repository infrastructure.

The module itself does not declare connection properties or a `ReactiveMongoTemplate`. MongoDB connection settings and reactive client infrastructure must be supplied by the consuming application or another configuration module.

## Operational Characteristics

- **Non-blocking access:** Repository methods return Reactor publishers and are suitable for WebFlux pipelines.
- **Single-result contract:** The custom finders return `Mono`, expressing zero or one matching document.
- **Derived queries:** Method names define the lookup predicates; no query strings are embedded in this module.
- **Explicit tenant scope:** Onboarding queries require tenant identifiers from the caller.
- **Standard CRUD:** All `ReactiveMongoRepository` operations remain available for the declared document and identifier types.

## Extension Guidelines

When adding a repository to this module:

1. Place it below `com.openframe.data.reactive.repository` so `MongoReactiveConfig` discovers it.
2. Extend `ReactiveMongoRepository` with the document type and identifier type.
3. Prefer derived query methods for simple lookups and return `Mono` for single-result operations or `Flux` for multi-result operations.
4. Make tenant scope explicit whenever the repository is used by a shared or SaaS runtime that bypasses tenant aspects.
5. Keep blocking operations out of repository methods and reactive request paths.
6. Add a focused repository test that covers both a matching document and an empty result.

## Summary

Data Mongo Reactive is the reactive persistence adapter for a small set of MongoDB-backed OpenFrame workflows. Its configuration activates repository scanning, its OAuth repository supports client lookup, and its onboarding repositories provide explicit tenant-scoped progress access. The design keeps domain documents and MongoDB infrastructure in adjacent modules while giving WebFlux callers a clear, non-blocking persistence API.
