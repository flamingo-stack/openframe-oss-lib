# Auth User Repository

The Auth User Repository module provides targeted MongoDB updates for authentication-related user state. It belongs to the synchronous MongoDB data layer and exposes two operations: recording a user's latest login time and changing a user's profile image URL.

Rather than loading and saving an entire `AuthUser` document, the implementation issues field-level updates through Spring Data MongoDB's `MongoTemplate`. This keeps the operations small, avoids unnecessary document replacement, and applies different optimistic-locking behavior to each kind of change.

## Purpose and Scope

The Auth User Repository module is responsible for:

- Updating `lastLogin` for a user identified by email and tenant.
- Updating `imageUrl` for a user identified by user ID.
- Limiting writes to the `AuthUser` MongoDB collection through the mapped domain type.
- Preserving the intended versioning semantics for authentication metadata and profile updates.

The module does not authenticate credentials, issue tokens, validate tenants, or define the `AuthUser` document model. Those concerns belong to the services and domain types that call this repository.

## Module Location

The implementation is part of the `openframe-data-mongo-sync` library module:

- Interface: [`CustomAuthUserRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/auth/CustomAuthUserRepository.java)
- Implementation: [`CustomAuthUserRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/auth/CustomAuthUserRepositoryImpl.java)

## Architecture Overview

The module follows a small repository extension pattern. The interface defines the authentication-specific write contract, while the implementation translates that contract into MongoDB queries and updates.

```mermaid
flowchart LR
    Caller["Authentication or user service"] --> Contract["CustomAuthUserRepository"]
    Contract --> Implementation["CustomAuthUserRepositoryImpl"]
    Implementation --> Template["Spring Data MongoTemplate"]
    Template --> Mongo["MongoDB AuthUser document"]
```

`CustomAuthUserRepositoryImpl` is constructed with a `MongoTemplate`. Each public method creates a `Query`, creates an `Update`, and calls `updateFirst` for `AuthUser.class`.

## Components

### Custom Auth User Repository

`CustomAuthUserRepository` is the public contract for authentication-user updates. It intentionally exposes only two commands:

- `updateLastLogin(String email, String tenantId, Instant lastLogin)` records a login timestamp within a tenant context.
- `updateImageUrl(String userId, String imageUrl)` changes the image URL for a specific user.

The interface contains no read methods and does not expose MongoDB types. Callers therefore depend on a focused domain-oriented API rather than query construction details.

### Custom Auth User Repository Implementation

`CustomAuthUserRepositoryImpl` implements the contract using `MongoTemplate`. It centralizes the MongoDB field names used by the two updates:

| Constant | MongoDB field | Use |
| --- | --- | --- |
| `ID_FIELD` | `_id` | Identifies a user for an image update |
| `EMAIL_FIELD` | `email` | First part of the login-update selector |
| `TENANT_ID_FIELD` | `tenantId` | Scopes the login-update selector |
| `LAST_LOGIN_FIELD` | `lastLogin` | Stores the login timestamp |
| `IMAGE_URL_FIELD` | `imageUrl` | Stores the profile image URL |
| `VERSION_FIELD` | `version` | Controls version behavior for login updates |

The implementation performs partial updates and does not read the document before writing it.

## Update Operations

### Recording the Last Login

`updateLastLogin` matches an `AuthUser` using both `email` and `tenantId`:

```mermaid
sequenceDiagram
    participant Caller as "Authentication service"
    participant Repository as "Auth user repository"
    participant Mongo as "MongoDB"

    Caller->>Repository: updateLastLogin(email, tenantId, lastLogin)
    Repository->>Mongo: Match email and tenantId
    Repository->>Mongo: Set lastLogin and increment version by zero
    Mongo-->>Repository: Update result
    Repository-->>Caller: Return after updateFirst
```

The update sets `lastLogin` to the supplied `Instant`. It also applies `inc("version", 0)`. The explicit zero increment is intentional: it prevents Spring's update handling from adding its own version increment for this metadata-only write. As a result, recording a login does not conflict with a concurrent edit of the user document merely because the login timestamp changed.

The selector is tenant-aware. The same email value can exist in different tenants without causing the login update to target the wrong user, provided the stored `tenantId` matches the supplied value.

### Updating the Image URL

`updateImageUrl` matches the document by `_id` and sets `imageUrl`:

```mermaid
flowchart TD
    Start["Receive user ID and image URL"] --> BuildQuery["Query AuthUser by _id"]
    BuildQuery --> BuildUpdate["Set imageUrl"]
    BuildUpdate --> Execute["Call updateFirst"]
    Execute --> Complete["Return to caller"]
```

This is also a field-level write. The implementation comment documents a different concurrency intention from the login update: because the method does not read and save the document, the operation cannot fail due to a stale entity version, while Spring can still apply its normal version behavior for the update.

## Data Access Behavior

Both methods use `MongoTemplate.updateFirst` with `AuthUser.class` as the target type. This has several implications:

1. Only the first matching document is updated.
2. The repository returns no entity and exposes no update-count result through its interface.
3. Query and update execution remain synchronous.
4. The domain mapping for `AuthUser` determines the target collection and conversion behavior.
5. A missing match is not surfaced as a repository exception by this contract; callers receive normally after the update operation is attempted.

The two selectors intentionally use different identity keys:

| Operation | Selector | Reason |
| --- | --- | --- |
| `updateLastLogin` | `email` plus `tenantId` | Login identity is tenant-scoped |
| `updateImageUrl` | `_id` | Profile updates target one persisted user directly |

## Concurrency and Versioning

The repository distinguishes between an authentication event and a user-profile mutation:

- **Login timestamp:** uses `inc(version, 0)` so a login event does not create a version conflict with an unrelated user edit.
- **Image URL:** uses a direct field update rather than read-modify-save, avoiding stale-entity conflicts while retaining the normal update behavior described in the implementation.

This distinction is important when multiple operations can affect the same `AuthUser` document. The repository deliberately avoids treating every small metadata write as a full aggregate replacement.

## Request Flow

The typical flow is:

```mermaid
flowchart LR
    Event["Authentication or profile event"] --> Method["Repository method"]
    Method --> Selector["Build identity-based query"]
    Selector --> Fields["Build partial field update"]
    Fields --> UpdateFirst["MongoTemplate.updateFirst"]
    UpdateFirst --> Document["AuthUser document"]
```

The repository does not perform input normalization, authorization checks, tenant lookup, URL validation, or timestamp generation. Those responsibilities must be completed before the repository method is called.

## Integration Considerations

### Tenant Isolation

The last-login operation includes `tenantId` in its query and therefore should be called with the tenant context associated with the authentication event. The image operation uses the persisted user ID and assumes that the caller has already established that the ID is valid for the active tenant and authorized operation.

### Timestamps

The caller supplies an `Instant` to `updateLastLogin`. This keeps clock selection and event semantics outside the data-access class. Callers should pass the timestamp that represents the login event according to their authentication flow.

### Partial Writes

Both methods should remain partial writes. Replacing these operations with a read-modify-save sequence would expand the write surface and change the documented version-conflict behavior.

## Extension and Maintenance Guidance

When adding an authentication-user mutation:

1. Add a narrow method to `CustomAuthUserRepository`.
2. Use a selector that reflects the operation's identity and tenant boundary.
3. Prefer a field-level `Update` when the operation changes only one or a few fields.
4. Decide explicitly whether the update should participate in normal version advancement or remain neutral like the login timestamp update.
5. Preserve the `AuthUser.class` target so Spring Data mapping remains consistent.
6. Add focused tests for selector scope, updated fields, and version behavior.

Avoid exposing `MongoTemplate`, `Query`, or `Update` through the interface. Those are implementation details and would couple callers to the persistence technology.

## Summary

Auth User Repository is a focused MongoDB write boundary for authentication-user metadata. Its interface keeps the contract small, and its implementation uses tenant-aware or ID-based selectors with partial updates. The explicit version handling for login timestamps and the direct image URL update provide predictable behavior under concurrent user activity while avoiding unnecessary document reads and replacements.
