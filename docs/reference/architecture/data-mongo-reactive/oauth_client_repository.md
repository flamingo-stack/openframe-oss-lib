# Oauth Client Repository

The Oauth Client Repository module provides the reactive persistence boundary for OAuth client registrations. It is a Spring Data MongoDB repository that stores and retrieves `OAuthClient` documents from the `oauth_clients` collection through Project Reactor's `Mono` type.

The module is intentionally small: it extends the standard reactive repository contract and adds a lookup by the externally meaningful client identifier. Database setup and entity mapping are supplied by neighboring library modules rather than duplicated here.

## Module Purpose

The Oauth Client Repository module is responsible for:

- Exposing non-blocking CRUD operations for `OAuthClient` documents.
- Looking up one client registration by its `clientId`.
- Integrating the repository with Spring's component scanning through `@Repository`.
- Participating in reactive MongoDB repository activation configured by `MongoReactiveConfig`.

It does not implement token issuance, client-secret validation, authorization policy, tenant resolution, or HTTP endpoints. Those concerns belong to higher-level security and service modules.

## Architecture Overview

The repository sits between application services and the reactive MongoDB infrastructure. The document model is defined in the common Mongo data module, while repository discovery is enabled by the reactive Mongo configuration.

```mermaid
flowchart LR
    Service["OAuth-Aware Application Service"] -->|"Reactive CRUD or findByClientId"| Repository["ReactiveOAuthClientRepository"]
    Repository -->|"Spring Data Reactive Repository Proxy"| Mongo["Reactive MongoDB Driver"]
    Mongo -->|"Reads and writes"| Collection["oauth_clients Collection"]
    Model["OAuthClient Document"] -->|"Entity Mapping"| Collection
    Config["MongoReactiveConfig"] -->|"Enables Repository Scanning"| Repository
```

### Component Responsibilities

| Component | Responsibility | Module Boundary |
| --- | --- | --- |
| `ReactiveOAuthClientRepository` | Declares the reactive persistence contract and the client-ID query | Oauth Client Repository |
| `OAuthClient` | Defines the MongoDB document shape and collection mapping | `data-mongo-common` |
| `MongoReactiveConfig` | Enables reactive repository scanning for the repository package | `data-mongo-reactive` |
| Spring Data MongoDB | Generates the repository implementation and executes queries | External framework |
| MongoDB | Persists client registrations in `oauth_clients` | Runtime infrastructure |

## Repository Contract

`ReactiveOAuthClientRepository` is a public interface annotated with `@Repository` and parameterized as follows:

```java
public interface ReactiveOAuthClientRepository
        extends ReactiveMongoRepository<OAuthClient, String> {

    Mono<OAuthClient> findByClientId(String clientId);
}
```

The generic parameters establish two important constraints:

- The managed entity is `OAuthClient`.
- The Mongo document identifier is represented by `String`.

By extending `ReactiveMongoRepository`, the interface inherits reactive operations such as save, find by identifier, find all, delete, and existence checks. The module adds `findByClientId`, which Spring Data derives from the method name and translates into a query against the `clientId` property.

## Data Model

The repository manages the `OAuthClient` document from the `com.openframe.data.document.oauth` package. The entity is mapped to the `oauth_clients` collection and includes the following fields:

| Field | Type | Persistence Meaning |
| --- | --- | --- |
| `id` | `String` | MongoDB document identifier, mapped with `@Id` |
| `tenantId` | `String` | Tenant association, indexed for tenant-scoped access |
| `clientId` | `String` | External client identifier used by `findByClientId` |
| `clientSecret` | `String` | Client credential material |
| `machineId` | `String` | Optional machine association |
| `redirectUris` | `String[]` | Allowed redirect destinations |
| `grantTypes` | `String[]` | Permitted grant types, such as authorization code or refresh token |
| `scopes` | `String[]` | Scopes available to the client |
| `roles` | `String[]` | Client roles, defaulting to an empty array |
| `enabled` | `boolean` | Whether the client is active, defaulting to `true` |
| `refreshTokensNotBefore` | `Instant` | Lower time boundary for acceptable refresh tokens |

The `OAuthClient` entity implements `TenantScoped`. This indicates that tenant ownership is part of the domain model. The repository method itself accepts only `clientId`, so callers that operate in a multi-tenant context must ensure tenant isolation through the surrounding service, query conventions, data model constraints, or deployment-specific security controls.

## Query Behavior

### Client Lookup

`findByClientId(String clientId)` returns `Mono<OAuthClient>`:

- A matching client produces one `OAuthClient` value.
- No matching client completes empty rather than returning `null`.
- The operation is lazy and executes when the returned publisher is subscribed to.
- Database and mapping failures are delivered through the reactive error signal.

The method name is a Spring Data derived query. No query annotation or manually implemented adapter is present in this module. The expected property is exactly `clientId`; renaming that entity property requires updating the repository method and any consumers together.

```mermaid
sequenceDiagram
    participant Caller as Application Service
    participant Repo as ReactiveOAuthClientRepository
    participant Proxy as Spring Data Proxy
    participant Mongo as MongoDB

    Caller->>Repo: findByClientId(clientId)
    Repo->>Proxy: Return Mono<OAuthClient>
    Caller->>Proxy: Subscribe
    Proxy->>Mongo: Query oauth_clients by clientId
    alt Matching document exists
        Mongo-->>Proxy: OAuthClient document
        Proxy-->>Caller: Emit OAuthClient and complete
    else No matching document
        Mongo-->>Proxy: Empty result
        Proxy-->>Caller: Complete without a value
    end
```

## Startup And Wiring

`MongoReactiveConfig` enables reactive repository scanning for the `com.openframe.data.reactive.repository` package. Because `ReactiveOAuthClientRepository` is located beneath that package and carries `@Repository`, Spring can register a generated implementation during application startup.

```mermaid
flowchart TD
    Start["Application Startup"] --> Config["Load MongoReactiveConfig"]
    Config --> Scan["Scan Reactive Repository Package"]
    Scan --> Detect["Detect ReactiveOAuthClientRepository"]
    Detect --> Generate["Create Spring Data Repository Proxy"]
    Generate --> Bean["Register Repository Bean"]
    Bean --> Ready["Repository Available To Services"]
```

The interface contains no constructor, connection management, or lifecycle logic. MongoDB connection settings and reactive client configuration are expected to be supplied by the application's Spring configuration and the broader data modules.

## End-To-End Data Flow

```mermaid
flowchart TD
    Request["Client-Aware Request"] --> Service["Application Service"]
    Service --> Validate["Validate Lookup Input And Context"]
    Validate --> Lookup["Call findByClientId"]
    Lookup --> Publisher["Create Lazy Mono"]
    Publisher --> Subscribe["Subscribe In Reactive Pipeline"]
    Subscribe --> Query["Execute Derived Mongo Query"]
    Query --> Result{{"Client Found?"}}
    Result -->|"Yes"| Entity["Map Document To OAuthClient"]
    Result -->|"No"| Empty["Complete Empty"]
    Entity --> Continue["Apply Authorization Or Token Logic"]
    Empty --> NotFound["Handle Missing Client"]
```

The repository should remain a persistence abstraction. Service-layer code should decide how an empty result is translated into an authentication failure, not-found response, or other domain outcome.

## Inherited Operations

In addition to `findByClientId`, callers receive the standard operations from `ReactiveMongoRepository<OAuthClient, String>`, including reactive variants of:

- Saving or updating an `OAuthClient`.
- Finding by MongoDB identifier.
- Finding all clients.
- Checking existence.
- Deleting by entity or identifier.
- Counting stored clients.

These inherited operations should be composed with Reactor operators rather than blocking. Blocking calls can consume reactive worker capacity and undermine the non-blocking data access model.

## Error And Empty-Result Semantics

The repository exposes normal reactive persistence semantics:

- Empty lookup results are represented by completion without a value.
- MongoDB connectivity, timeout, serialization, and mapping failures are propagated as errors.
- Invalid or missing input is not explicitly validated by the repository interface.
- Duplicate handling is not defined by `findByClientId`; uniqueness must be enforced by data modeling, indexes, or service policy if required.

A service consuming this repository should explicitly distinguish an empty `Mono` from an error signal and should apply the appropriate domain-level response.

## Tenant And Security Considerations

`OAuthClient` contains sensitive and security-relevant information, including `clientSecret`, redirect URIs, grant types, scopes, roles, and refresh-token timing. Implementations using this repository should:

- Avoid logging complete `OAuthClient` instances or client secrets.
- Apply tenant isolation before exposing client data to callers.
- Treat `clientId` as an identifier, not as proof of authentication.
- Validate redirect URIs and allowed grant types in the service or authorization layer.
- Protect write operations and restrict repository access to trusted application services.
- Consider database indexing and uniqueness requirements for the deployment's client-registration model.

The repository itself does not hash secrets, enforce enabled status, validate scopes, or check `refreshTokensNotBefore`. Those checks must occur in the consuming authentication and authorization flow.

## Performance And Operational Notes

The method returns a lazy `Mono`, so query work begins only on subscription. This supports composition with other reactive operations and avoids blocking the calling thread. Operational behavior also depends on the reactive MongoDB client, connection pool, read preference, timeout configuration, and indexes provided by the host application.

For production workloads, operators should verify that the client lookup path is indexed appropriately and that the observed query shape matches the application's tenant and client-identifier access pattern. The entity declares an index on `tenantId`, but the repository method does not itself constrain by tenant.

## Testing Guidance

Tests for this module should focus on the repository contract and its integration with MongoDB infrastructure:

1. Verify that a stored client can be retrieved by its `clientId`.
2. Verify that a missing `clientId` produces an empty `Mono`.
3. Verify persistence and retrieval of arrays, the enabled flag, and `refreshTokensNotBefore`.
4. Verify tenant-scoped behavior at the service or query layer where that behavior is implemented.
5. Verify reactive error propagation for unavailable or misconfigured MongoDB infrastructure.
6. Verify that secret-bearing fields are not written to application logs during failures.

The available code-graph snapshot does not report test references or callers for this interface. That absence is not proof that no external consumer exists because the repository graph has partial coverage.

## Extension And Change Guidelines

When modifying this module:

- Keep repository methods aligned with exact `OAuthClient` property names.
- Preserve reactive return types for non-blocking callers.
- Add explicit queries only when a derived query cannot express the required semantics.
- Reassess tenant isolation whenever adding a lookup that accepts only a global identifier.
- Coordinate entity field changes with the `data-mongo-common` document model and all consuming services.
- Add integration coverage for query behavior rather than relying only on interface compilation.

## Module Boundaries

The Oauth Client Repository module is a persistence adapter within the reactive MongoDB layer:

- `data-mongo-common` supplies the `OAuthClient` document model.
- `data-mongo-reactive` supplies repository configuration and the reactive repository interface.
- Spring Data MongoDB supplies the generated implementation.
- Higher-level authentication and authorization services consume the repository contract.
- MongoDB supplies durable storage for the `oauth_clients` collection.

This separation keeps persistence concerns independent from token workflows, API transport, and authorization decisions while preserving a direct reactive path to client registration data.
