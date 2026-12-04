# Push Device Repository

The Push Device Repository module provides the tenant-aware persistence boundary for mobile push-notification registrations. It stores the relationship between a user, a push token, the token's platform, and the registering application version in MongoDB.

The module deliberately separates derived Spring Data operations from the custom registration operation. Reads and deletes remain repository methods, while registration is implemented as an update-oriented operation because a token must be inserted or rebound safely when a user changes.

## Module Scope

The Push Device Repository module contains three components:

- `PushDeviceRepository`, the tenant-aware Spring Data repository contract.
- `CustomPushDeviceRepository`, the custom registration contract.
- `CustomPushDeviceRepositoryImpl`, the MongoDB implementation of token registration.

The repository operates on the `PushDevice` document and accepts a `PushPlatform` value. Those types are dependencies of the data model and are not redefined by this module.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Application service"] --> Repository["PushDeviceRepository"]
    Repository --> Custom["CustomPushDeviceRepository"]
    Custom --> Impl["CustomPushDeviceRepositoryImpl"]
    Impl --> Template["TenantAwareMongoTemplate"]
    Template --> Mongo["MongoDB PushDevice documents"]
```

`PushDeviceRepository` extends the bare Spring Data `Repository` interface rather than `MongoRepository`. This prevents inherited bulk operations such as unscoped `count()` and `deleteAll()` from being exposed for a multi-tenant collection. The `@TenantAwareRepository` annotation marks the repository for the tenant-isolation infrastructure.

`CustomPushDeviceRepositoryImpl` extends `TenantAwareRepositorySupport` and receives a `TenantAwareMongoTemplate`. The implementation is enabled only when `openframe.tenant-isolation.enabled` is `true`.

## Repository Operations

| Operation | Purpose | Scope |
| --- | --- | --- |
| `findByUserId(String userId)` | Lists push-device registrations for a user. | Tenant-aware repository context. |
| `deleteByUserIdAndToken(String userId, String token)` | Deregisters one token for the requesting user. | User and token constrained; returns deleted-row count. |
| `deleteByTokenIn(Collection<String> tokens)` | Removes registrations for a collection of tokens. | Repository and tenant infrastructure apply the persistence scope. |
| `registerToken(String userId, String token, PushPlatform platform, String appVersion)` | Inserts a registration or rebinds an existing token. | Custom implementation with explicit tenant handling. |

The user constraint on `deleteByUserIdAndToken` is intentional: if a token has been rebound to another user, the previous user must not be able to remove the new owner's registration by token alone.

## Registration Flow

Registration is implemented with MongoDB `upsert`, not `save`. A `save`-based read-modify-write sequence could race with another registration. The implementation instead updates the token's user, platform, application version, and update timestamp in one update-oriented operation.

```mermaid
flowchart TD
    Start["Register token"] --> Remove["Remove same token from other tenants"]
    Remove --> Upsert["Upsert token registration"]
    Upsert --> Decision{{"Unique-index race?"}}
    Decision -->|"No"| Result["Return whether a row was inserted"]
    Decision -->|"Yes"| Update["Update the existing token row"]
    Update --> Matched{{"Existing row matched?"}}
    Matched -->|"Yes"| Rebound["Return false after re-association"]
    Matched -->|"No"| Retry["Perform a final upsert"]
    Retry --> Result
```

The first removal is intentionally cross-tenant: it deletes matching tokens whose `tenantId` differs from the current tenant. The subsequent token query can then use the tenant-aware template's normal scoped behavior for the current tenant. This supports the invariant that a push token is not left registered to another tenant when it is registered again.

The method handles `DuplicateKeyException` because an upsert can still lose a concurrent insert race against the `{tenantId, token}` unique index. In that case, the implementation first attempts a plain update of the row that now exists. If no row is matched, it performs one final upsert. A successful insert is reported as `true`; an update or re-association is reported as `false`.

## Stored Registration State

Each registration update sets the following values:

- `userId`: the user currently associated with the token.
- `platform`: the push platform supplied by the caller.
- `appVersion`: the application version supplied by the caller, including `null` when that is the current value.
- `updatedAt`: the current instant for every registration.
- `createdAt`: the current instant only when the row is first inserted.

The application version is deliberately overwritten on every registration. This prevents an older reinstalled build from retaining a capability associated with a previous version.

## Tenant Isolation and Safety

Tenant handling is central to this module:

1. The repository is annotated with `@TenantAwareRepository`.
2. The implementation inherits tenant context and scoped persistence support from `TenantAwareRepositorySupport`.
3. The cross-tenant cleanup explicitly includes a `tenantId` inequality so it is not accidentally narrowed to the current tenant.
4. The repository does not expose inherited unscoped bulk methods from `MongoRepository`.
5. User-and-token deletion prevents a former owner from deregistering a token after it has been rebound.

The implementation is conditional on the tenant-isolation property. Deployments using this custom implementation therefore need tenant isolation enabled for registration behavior to be available.

## Component Responsibilities

For the expanded component-level documentation, see [Push Device Repository Components](push-device-repository/push-device-repository.md).

### Custom Push Device Repository

`CustomPushDeviceRepository` defines the registration operation that Spring Data cannot derive safely:

```java
boolean registerToken(String userId, String token, PushPlatform platform, String appVersion);
```

Its contract defines the operation as an insert-or-rebind on the `{tenantId, token}` unique index and specifies that the return value is `true` only when a new row is created.

### Custom Push Device Repository Implementation

`CustomPushDeviceRepositoryImpl` contains the MongoDB-specific registration algorithm. It uses field constants for token, tenant, user, platform, version, creation time, and update time. Its update builder sets the mutable registration state on every call and applies `createdAt` only through `setOnInsert`.

The implementation is enabled with `@ConditionalOnProperty` when `openframe.tenant-isolation.enabled` is `true`. It extends `TenantAwareRepositorySupport`, so it can use the current tenant and the tenant-aware template supplied through its constructor.

## Component Interaction

```mermaid
sequenceDiagram
    participant Caller as Application service
    participant Repo as PushDeviceRepository
    participant Impl as CustomPushDeviceRepositoryImpl
    participant Template as TenantAwareMongoTemplate
    participant Mongo as MongoDB
    Caller->>Repo: registerToken(userId, token, platform, appVersion)
    Repo->>Impl: Invoke custom method
    Impl->>Template: Remove token from other tenants
    Template->>Mongo: Delete conflicting row
    Impl->>Template: Upsert current registration
    Template->>Mongo: Insert or update PushDevice
    Mongo-->>Template: UpdateResult
    Template-->>Impl: Insert or update outcome
    Impl-->>Repo: Boolean creation status
    Repo-->>Caller: Registration result
```

## Source Files

- [`PushDeviceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/PushDeviceRepository.java)
- [`CustomPushDeviceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/CustomPushDeviceRepository.java)
- [`CustomPushDeviceRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/impl/CustomPushDeviceRepositoryImpl.java)
