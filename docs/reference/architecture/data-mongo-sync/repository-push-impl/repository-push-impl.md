# Repository Push Impl

## Overview

The Repository Push Impl module provides the tenant-aware MongoDB implementation for registering mobile push-notification tokens. It implements `CustomPushDeviceRepository` with one public operation, `registerToken`, and stores registration state in `PushDevice` documents.

The implementation is deliberately update-oriented. A registration is treated as either a new token record or a re-association of an existing token with the registering user. The method uses MongoDB upsert and update operations rather than `save`, so token registration can be handled safely when multiple requests arrive concurrently.

Source: [CustomPushDeviceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/impl/CustomPushDeviceRepositoryImpl.java)

## Module Position

Repository Push Impl is part of the synchronous MongoDB data module. It sits below the push repository contract and above the tenant-aware MongoDB template:

```mermaid
flowchart TD
    Caller["Push Registration Caller"] --> Contract["CustomPushDeviceRepository"]
    Contract --> Implementation["CustomPushDeviceRepositoryImpl"]
    Implementation --> Support["TenantAwareRepositorySupport"]
    Implementation --> Template["TenantAwareMongoTemplate"]
    Template --> MongoDB["MongoDB PushDevice Collection"]
    Implementation --> Document["PushDevice Document"]
```

The surrounding repository contract defines the operation exposed to callers. This implementation supplies the MongoDB behavior; it does not expose a controller, messaging endpoint, or scheduled process of its own.

## Activation and Construction

The class is active only when tenant isolation is enabled:

- It is annotated with `@ConditionalOnProperty` for `openframe.tenant-isolation.enabled`.
- The property must have the value `true`.
- The constructor receives a `TenantAwareMongoTemplate` and passes it to `TenantAwareRepositorySupport`.
- The inherited support class provides the tenant-aware repository context, including the current tenant identifier used during registration cleanup.

When the property is disabled or absent, this implementation is not created by Spring. The class itself does not define an alternative non-tenant-aware implementation.

## Responsibilities

The implementation has four focused responsibilities:

1. Remove copies of a token belonging to another tenant.
2. Insert a token record when the current tenant does not have one.
3. Re-associate an existing token with the current user and refresh its registration metadata.
4. Resolve an insert race caused by MongoDB's unique index with a follow-up update.

It maintains the following `PushDevice` fields:

| Field | Write behavior |
| --- | --- |
| `token` | Used to locate the registration and enforced by the database's token identity rules. |
| `tenantId` | Supplied through tenant-aware query scoping for the current-tenant write path. |
| `userId` | Set to the user performing the latest registration. |
| `platform` | Set to the supplied `PushPlatform`. |
| `appVersion` | Set verbatim on every registration, including `null`. |
| `createdAt` | Set only when the upsert inserts a new document. |
| `updatedAt` | Refreshed on every registration attempt that updates a document. |

## Registration Flow

The normal registration path has three phases: cross-tenant cleanup, tenant-scoped upsert, and result interpretation.

```mermaid
flowchart TD
    Start["registerToken(userId, token, platform, appVersion)"] --> Cleanup["Remove same token from other tenants"]
    Cleanup --> Build["Build token query and registration update"]
    Build --> Upsert["Tenant-aware upsert"]
    Upsert --> Inserted{{"Document inserted?"}}
    Inserted -->|"Yes"| New["Return true"]
    Inserted -->|"No"| Existing["Document updated or re-associated"]
    Existing --> ReturnExisting["Return false"]
```

### Cross-Tenant Token Cleanup

Before writing the current registration, the method removes any `PushDevice` whose:

- `token` equals the supplied token, and
- `tenantId` is not the current tenant.

This is intentional cross-tenant behavior. The explicit tenant criterion prevents the tenant-aware template from adding the current tenant's scope to this cleanup query. The purpose is to ensure that a token is not retained as an active registration for a different tenant when it is registered again.

The cleanup is performed with `mongoTemplate.remove` and does not determine the boolean return value.

### Tenant-Scoped Upsert

The method then creates a query matching the token and calls `mongoTemplate.upsert` for `PushDevice`. The update contains:

- the registering `userId`;
- the supplied `PushPlatform`;
- the supplied `appVersion`; and
- the current timestamp as `updatedAt`.

The upsert adds `createdAt` only through `setOnInsert`, so an existing record keeps its original creation time. Tenant identity is provided by the tenant-aware write path rather than by the entity-write stamping callback; the source explicitly accounts for the fact that callback-based stamping does not cover update-based writes.

The method checks `UpdateResult.getUpsertedId()` to distinguish insertion from an update. A non-null upserted identifier produces `true`, indicating that a new registration record was created. Otherwise, the method returns `false`, indicating that an existing token record was refreshed or re-associated.

## Concurrent Registration Handling

MongoDB upsert does not, by itself, make the insert path immune to a race against a unique index. Two registrations for the same token can both observe an absent record and one can lose when the unique index is applied. The implementation handles that case explicitly.

```mermaid
sequenceDiagram
    participant Caller as Registration Caller
    participant Repo as Repository Push Impl
    participant Mongo as MongoDB
    Caller->>Repo: registerToken
    Repo->>Mongo: Remove token records from other tenants
    Repo->>Mongo: Upsert token in current tenant
    alt Insert succeeds
        Mongo-->>Repo: Upserted identifier
        Repo-->>Caller: true, new registration
    else Existing row is updated
        Mongo-->>Repo: No upserted identifier
        Repo-->>Caller: false, re-associated registration
    else Unique-index insert race
        Mongo-->>Repo: DuplicateKeyException
        Repo->>Mongo: updateFirst matching token
        alt Existing row is found
            Mongo-->>Repo: Matched row
            Repo-->>Caller: false, race resolved by update
        else Row is still absent
            Repo->>Mongo: Retry upsert
            Mongo-->>Repo: Insert or update result
            Repo-->>Caller: Whether retry inserted a row
        end
    end
```

The duplicate-key branch does not immediately repeat the same upsert because repeating it would race against the same unique-index condition. Instead, it first uses `updateFirst` to settle the now-existing row. If no row is matched, it performs one final upsert and derives the return value from that operation.

## Update Semantics

`getUpdateQuery` centralizes the mutable registration fields. It creates a MongoDB `Update` with unconditional `set` operations for `userId`, `platform`, `appVersion`, and `updatedAt`.

The unconditional `appVersion` write is significant. A device can reinstall an older application build, or a registration may not provide a version. Preserving an earlier value could falsely imply that the device still supports capabilities associated with that earlier registration. Writing the latest value verbatim ensures the document describes the application that registered most recently.

`createdAt` is intentionally not part of `getUpdateQuery`; callers add it with `setOnInsert` only on upsert operations. The duplicate-key recovery update therefore changes registration state without resetting creation time.

## Data and Tenant Boundaries

The write path has two distinct tenant scopes:

```mermaid
flowchart LR
    Token["Incoming token"] --> OtherTenant["Remove matching records where tenant differs"]
    Token --> CurrentTenant["Upsert within current tenant scope"]
    OtherTenant --> Collection["PushDevice records"]
    CurrentTenant --> Collection
```

This split is the core isolation rule for the implementation:

- Cleanup is intentionally broader than the current tenant so a token can be rebound from another tenant.
- The registration upsert is tenant-aware and is intended to affect the current tenant's record.
- The update-based path does not rely on entity callbacks to stamp tenant identity.
- The database uniqueness model is part of the concurrency behavior, so the relevant unique-index configuration must remain consistent with registration assumptions.

## Return Value Contract

`registerToken` returns a boolean rather than the updated document:

| Result | Meaning |
| --- | --- |
| `true` | The operation inserted a new `PushDevice` document. |
| `false` | The token already had a record and was updated or re-associated, including the normal duplicate-key recovery path. |

The boolean does not indicate whether the token was valid with an external push provider, whether a notification was delivered, or whether the user exists. Those concerns are outside this repository implementation.

## Error and Logging Behavior

The implementation catches `DuplicateKeyException` specifically because it represents the expected unique-index race during concurrent registration. Other database or runtime exceptions are not caught here and propagate to the caller.

Debug logging records the high-level registration outcome:

- `registered` for a newly inserted token;
- `re-associated` for an ordinary update; and
- a dedicated message when a concurrent insert was lost and resolved by `updateFirst`.

The log messages include the user identifier. The token itself is used in the cleanup query but is not interpolated into these debug messages.

## Dependencies

The implementation directly depends on the following types visible in its source:

| Dependency | Role |
| --- | --- |
| `CustomPushDeviceRepository` | Repository contract implemented by the class. |
| `TenantAwareRepositorySupport` | Base support for tenant context and tenant-aware persistence. |
| `TenantAwareMongoTemplate` | MongoDB operations with tenant-aware scoping. |
| `PushDevice` | MongoDB document type targeted by remove, upsert, and update operations. |
| `PushPlatform` | Platform value stored with the registration. |
| Spring Data MongoDB `Query`, `Criteria`, and `Update` | Query and update construction. |
| MongoDB `UpdateResult` | Detection of inserted and matched records. |
| `DuplicateKeyException` | Detection of the expected unique-index race. |

The implementation is published as part of the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact. The repository ecosystem records version `7.3.41` for the artifact published by this repository.

## Operational Considerations

When changing this module, preserve the following invariants:

1. Keep token registration on an update or upsert path rather than replacing it with a read-modify-write `save` sequence.
2. Preserve the explicit cross-tenant cleanup behavior unless token ownership semantics change deliberately.
3. Keep tenant-aware scoping on the current-tenant write path.
4. Keep `createdAt` insert-only and `updatedAt` registration-driven.
5. Continue writing `appVersion`, including a `null` value, on every registration.
6. Retain a recovery path for a duplicate-key insert race.
7. Treat changes to the unique-index assumptions as changes to the concurrency contract, not merely as storage tuning.

## Summary

Repository Push Impl is a small persistence adapter with carefully defined tenant and concurrency behavior. It removes stale cross-tenant token ownership, performs a tenant-aware upsert for the current registration, preserves creation metadata, refreshes the latest device metadata, and resolves the expected unique-index race without falling back to a racy read-modify-write operation.
