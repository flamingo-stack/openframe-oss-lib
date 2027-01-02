# Repository Push

## Purpose

The Repository Push module defines the tenant-aware persistence contract for mobile or client push-notification device registrations. It provides the application-facing repository API for registering a device token, finding tokens owned by a user, and removing tokens either for one user or from a collection.

The module is intentionally small and contract-focused. MongoDB-specific mutation logic is separated behind `CustomPushDeviceRepository`, while `PushDeviceRepository` exposes the Spring Data repository surface and applies the tenant-aware repository convention.

## Module Scope

The Repository Push module contains two interfaces in the `com.openframe.data.repository.push` package:

| Component | Responsibility |
| --- | --- |
| `CustomPushDeviceRepository` | Declares the atomic token registration operation that Spring Data cannot derive from a method name. |
| `PushDeviceRepository` | Declares tenant-aware query and deletion operations for `PushDevice` documents and composes the custom registration contract. |

The interfaces depend on the push document model, the `PushPlatform` value, and the shared `TenantAwareRepository` annotation. The concrete implementation of the custom operation is outside the current component set and is represented by the repository implementation layer in the module tree.

## Architecture Overview

The Repository Push module sits between application services and the MongoDB persistence implementation. Consumers use the repository contract rather than issuing database operations directly. The standard repository interface handles derived queries, while the custom interface handles the token upsert that requires an atomic database operation.

```mermaid
flowchart LR
    Service["Application Service"] --> Repository["PushDeviceRepository"]
    Repository --> Custom["CustomPushDeviceRepository"]
    Repository --> SpringData["Spring Data Repository Contract"]
    Custom --> Implementation["Custom Repository Implementation"]
    SpringData --> Document["PushDevice Document"]
    Implementation --> Mongo["MongoDB Push Device Collection"]
    Document --> Mongo
    Tenant["Tenant Context"] -.-> Repository
```

`PushDeviceRepository` extends Spring Data's base `Repository` rather than `MongoRepository`. This is a deliberate safety boundary: inherited operations such as `count()` and `deleteAll()` are not tenant-scoped by default, and an unscoped `deleteAll()` could remove records belonging to every tenant.

## Component Responsibilities

### Custom Push Device Repository

`CustomPushDeviceRepository` declares the single operation that requires custom persistence behavior:

```java
boolean registerToken(String userId, String token, PushPlatform platform, String appVersion);
```

The operation is documented as an atomic insert-or-rebind on the `{tenantId, token}` unique index. Its behavior is:

1. Locate the token within the current tenant boundary.
2. Insert a new device registration when the token is not present.
3. Rebind the existing token when it is already registered, allowing ownership or device metadata to be refreshed.
4. Return `true` only when a new row is created.

The method accepts the user identifier, token value, push platform, and application version. Tenant identity is not an explicit parameter in the interface, which indicates that tenant resolution is supplied by the repository infrastructure or ambient tenant context.

### Push Device Repository

`PushDeviceRepository` is annotated with `@TenantAwareRepository` and extends three contracts:

- Spring Data's `Repository<PushDevice, String>` for the entity type and identifier type.
- `CustomPushDeviceRepository` for atomic token registration.
- Its own derived-query methods for user and token operations.

The exposed methods are:

| Method | Behavior | Result |
| --- | --- | --- |
| `findByUserId(String userId)` | Finds all push-device records associated with a user. | `List<PushDevice>` |
| `deleteByUserIdAndToken(String userId, String token)` | Deletes a token only when both the user and token match. | Number of deleted rows, normally `0` or `1` |
| `deleteByTokenIn(Collection<String> tokens)` | Deletes records whose token appears in the supplied collection. | Number of deleted rows |
| `registerToken(String userId, String token, PushPlatform platform, String appVersion)` | Atomically inserts or rebinds a token through the custom repository contract. | `true` for a new row, otherwise `false` |

The user constraint on `deleteByUserIdAndToken` is important. It prevents a user from deregistering a token after that token has been rebound to another user.

## Data And Tenant Boundaries

The repository operates on `PushDevice` documents and uses `String` as the repository identifier type. The custom registration contract explicitly refers to a tenant-and-token uniqueness boundary:

```text
{tenantId, token}
```

This boundary supports token re-registration without allowing the same token to be treated as globally unique across all tenants. The `@TenantAwareRepository` annotation marks the repository for the shared tenant isolation mechanism, while the deliberately minimal Spring Data parent avoids unsafe inherited methods that lack tenant predicates.

The module therefore has two complementary protections:

- **Tenant isolation:** repository operations participate in the tenant-aware persistence convention.
- **User ownership validation:** token deletion for a single token requires the requesting user identifier as part of the query.

## Registration Flow

```mermaid
flowchart TD
    Start["Registration Request"] --> Input["Receive User, Token, Platform, And App Version"]
    Input --> TenantScope["Apply Current Tenant Scope"]
    TenantScope --> Upsert["Execute Atomic Token Insert Or Rebind"]
    Upsert --> Existing{{"Token Exists In Tenant?"}}
    Existing -->|"No"| Insert["Insert New Push Device"]
    Existing -->|"Yes"| Rebind["Refresh Token Ownership Or Metadata"]
    Insert --> Created["Return True"]
    Rebind --> Updated["Return False"]
```

The boolean result distinguishes creation from re-registration. A caller can use this distinction to determine whether the token was newly enrolled without needing a separate read-before-write operation.

## Deregistration And Lookup Flow

```mermaid
sequenceDiagram
    participant Service as "Application Service"
    participant Repo as "PushDeviceRepository"
    participant Store as "Tenant Scoped Store"

    Service->>Repo: findByUserId(userId)
    Repo->>Store: Query devices for current tenant and user
    Store-->>Repo: PushDevice records
    Repo-->>Service: List of devices
    Service->>Repo: deleteByUserIdAndToken(userId, token)
    Repo->>Store: Delete matching tenant, user, and token
    Store-->>Repo: Deleted row count
    Repo-->>Service: 0 or 1
```

`deleteByTokenIn` supports bulk cleanup, such as removing a set of invalid or expired tokens. Because the method accepts a collection, callers should treat the returned count as the authoritative number of records removed rather than assuming every supplied token matched a document.

## Design Considerations

### Atomic Registration

Registration is modeled as one custom operation rather than a read followed by an insert or update. This reduces race conditions when multiple requests attempt to register or refresh the same tenant-scoped token concurrently.

### Deliberate Repository Base Type

Using `Repository` instead of `MongoRepository` limits the inherited API. The interface exposes only the operations that are explicitly considered safe and relevant to push-device persistence, avoiding accidental use of unscoped bulk methods.

### Rebinding Safety

The single-token deletion method includes both `userId` and `token`. This protects against deleting a token that has since been associated with another user. Rebinding behavior is centralized in `registerToken`, so callers do not need to coordinate ownership updates themselves.

### Infrastructure-Provided Tenant Identity

Neither interface accepts a tenant identifier. The contract relies on the repository's tenant-aware infrastructure to resolve and apply tenant scope. Implementations and calling services must preserve that context for every operation.

## Integration Points

The Repository Push module integrates with the following known concepts:

- `PushDevice`, the persisted push-device document.
- `PushPlatform`, the platform value supplied during registration.
- `TenantAwareRepository`, the shared annotation that marks the repository for tenant-aware behavior.
- A custom repository implementation that performs the atomic insert-or-rebind operation.
- Application services that manage notification registration, token refresh, lookup, and cleanup.

The module does not define HTTP endpoints, notification delivery, token validation, or push-provider communication. Those concerns belong to higher-level services and use this module as their persistence boundary.

## Operational Behavior

For reliable use of the Repository Push module:

1. Establish the correct tenant context before invoking any repository method.
2. Use `registerToken` for registration and refresh rather than implementing a separate lookup-and-write sequence.
3. Use `deleteByUserIdAndToken` for user-initiated deregistration so ownership is part of the delete predicate.
4. Use `deleteByTokenIn` for controlled bulk cleanup and inspect its returned count.
5. Avoid assuming that a token is globally unique; uniqueness is defined within the tenant boundary described by the custom contract.

## Related Module Boundary

The module tree also contains a repository implementation layer named `repository-push-impl`. The current Repository Push documentation covers only the public repository contracts supplied in the component set. The implementation layer is responsible for providing the custom operation declared by `CustomPushDeviceRepository`.
