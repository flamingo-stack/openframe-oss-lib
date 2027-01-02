# Repository Auth

## Overview

The Repository Auth module provides MongoDB-specific persistence operations for authentication user records. It isolates two targeted, field-level updates from the broader user repository lifecycle:

- Recording the most recent login time for a user within a tenant.
- Updating a user's profile image URL by user identifier.

The module contains a small repository contract, `CustomAuthUserRepository`, and its `MongoTemplate`-backed implementation, `CustomAuthUserRepositoryImpl`. Both operations use MongoDB update commands rather than loading an `AuthUser` document and saving it again.

Source files:

- [`CustomAuthUserRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/auth/CustomAuthUserRepository.java)
- [`CustomAuthUserRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/auth/CustomAuthUserRepositoryImpl.java)

## Module Role

Repository Auth belongs to the synchronous MongoDB data-access library. It is an extension point for authentication-related writes that do not require the full behavior of a general user repository.

The abstraction keeps callers independent of Spring Data MongoDB query construction, while the implementation defines the persistence details:

- `CustomAuthUserRepository` exposes the two supported operations.
- `CustomAuthUserRepositoryImpl` translates each operation into a `Query` and `Update` executed through `MongoTemplate`.
- `AuthUser.class` tells Spring Data which mapped document type receives each update.

```mermaid
flowchart LR
    Caller["Authentication or user workflow"] --> Contract["CustomAuthUserRepository"]
    Contract --> Implementation["CustomAuthUserRepositoryImpl"]
    Implementation --> Query["MongoDB Query and Update"]
    Query --> MongoTemplate["MongoTemplate"]
    MongoTemplate --> AuthUser["AuthUser document"]
```

## Components

### CustomAuthUserRepository

`CustomAuthUserRepository` is the public repository contract. It declares two void operations:

- `updateLastLogin(String email, String tenantId, Instant lastLogin)` identifies a user by email and tenant, then records the supplied login timestamp.
- `updateImageUrl(String userId, String imageUrl)` identifies a user by its document identifier, then sets the supplied image URL.

The interface does not expose MongoDB types, query objects, update definitions, or persistence results. This keeps authentication-facing code coupled to a domain-level repository capability instead of to Spring Data infrastructure.

### CustomAuthUserRepositoryImpl

`CustomAuthUserRepositoryImpl` implements the contract with a constructor-injected `MongoTemplate`. It centralizes the persisted field names as constants, including the document identifier, tenant identity, login timestamp, image URL, and optimistic-lock version field.

The implementation performs direct `updateFirst` operations against `AuthUser.class`. It does not read an existing document into memory, mutate it, and call a save operation.

## Data and Query Model

The module uses the following fields when constructing updates:

| Operation | Selection criteria | Updated fields | Persistence call |
|---|---|---|---|
| Last-login update | `email` and `tenantId` | `lastLogin`, plus a zero increment of `version` | `updateFirst` for `AuthUser.class` |
| Image-URL update | `_id` | `imageUrl` | `updateFirst` for `AuthUser.class` |

The implementation does not define a collection name directly. Spring Data resolves the target document mapping from `AuthUser.class` and the application's MongoDB configuration.

## Operation Flows

### Updating Last Login

The last-login operation uses both email and tenant ID as its selector. This prevents a login update from matching the same email in another tenant.

The update sets `lastLogin` to the supplied `Instant`. It also applies `inc("version", 0)`. According to the implementation comment, the zero increment prevents Spring from adding its own version increment for this targeted write, so a login update does not conflict with a concurrent user edit merely because the login timestamp changed.

```mermaid
flowchart TD
    StartLogin["Receive email, tenant ID, and login time"] --> BuildLoginQuery["Match email and tenant ID"]
    BuildLoginQuery --> BuildLoginUpdate["Set lastLogin and increment version by zero"]
    BuildLoginUpdate --> ExecuteLoginUpdate["Call updateFirst for AuthUser"]
    ExecuteLoginUpdate --> LoginComplete["Return from void operation"]
```

### Updating Image URL

The image update selects the document by `_id` using the supplied user ID. It sets `imageUrl` directly through a MongoDB update.

This is intentionally a field-level write. The implementation comment states that avoiding a read-and-save cycle prevents this operation from hitting a version conflict, while Spring still bumps the version for the update.

```mermaid
flowchart TD
    StartImage["Receive user ID and image URL"] --> BuildImageQuery["Match the AuthUser document by _id"]
    BuildImageQuery --> BuildImageUpdate["Set imageUrl"]
    BuildImageUpdate --> ExecuteImageUpdate["Call updateFirst for AuthUser"]
    ExecuteImageUpdate --> ImageComplete["Return from void operation"]
```

## Concurrency and Versioning

Repository Auth uses different versioning strategies for its two operations:

- **Last login:** explicitly includes a zero version increment. The purpose is to make the login timestamp write non-conflicting with a user edit, as documented beside the update.
- **Image URL:** performs a direct field update without explicitly changing `version` in the update definition. The implementation comment documents that Spring still bumps the version for this operation while avoiding the conflict-prone read-and-save pattern.

These behaviors are implementation-specific and should be preserved when changing the repository. Replacing either update with a read, in-memory mutation, and save could change optimistic-locking behavior.

## Error and Result Semantics

Both methods return `void`. The implementation passes the result of `MongoTemplate.updateFirst` neither to the caller nor to a validation layer. Consequently, this module's contract does not expose whether a document matched, whether a field changed, or how many documents were modified.

The repository also does not declare checked exceptions or translate persistence exceptions. MongoDB and Spring Data errors therefore follow the surrounding application's data-access and exception-handling configuration.

## Typical Interaction

A higher-level authentication or profile workflow can depend on the interface and invoke the appropriate targeted update. The repository then performs the write against the mapped `AuthUser` document.

```mermaid
sequenceDiagram
    participant Workflow as "Authentication or profile workflow"
    participant Repository as "CustomAuthUserRepository"
    participant Mongo as "MongoTemplate"
    participant Database as "MongoDB"

    Workflow->>Repository: updateLastLogin(email, tenantId, lastLogin)
    Repository->>Mongo: Build query and update
    Mongo->>Database: updateFirst AuthUser
    Database-->>Mongo: Update result
    Mongo-->>Repository: Complete operation
    Repository-->>Workflow: Return
```

## Design Considerations

### Tenant Scoping

The last-login selector includes both `email` and `tenantId`. Callers should provide the tenant identifier associated with the authenticated context rather than relying on email uniqueness across the entire database.

### Targeted Writes

Both methods update only the fields needed by their use case. This reduces the risk of overwriting unrelated fields and avoids requiring a complete `AuthUser` object at the call site.

### First-Match Behavior

Both operations use `updateFirst`. The implementation therefore delegates match ordering and uniqueness assumptions to the MongoDB mapping and data model. The module itself does not perform an explicit uniqueness check or handle multiple matches.

### Null And Validation Policy

The repository does not validate email, tenant ID, user ID, timestamp, or image URL before building the query and update. Input validation belongs to the calling workflow or to the surrounding domain layer.

## Maintenance Guidance

When modifying Repository Auth:

1. Preserve the interface as the boundary used by callers.
2. Keep field names aligned with the `AuthUser` MongoDB mapping.
3. Treat the versioning comments in `CustomAuthUserRepositoryImpl` as behavioral requirements.
4. Prefer targeted MongoDB updates when the operation changes only one or two fields.
5. Add explicit result handling only if the repository contract is intentionally expanded to expose missing-document or update-failure semantics.

## Summary

Repository Auth is a focused MongoDB repository extension for authentication user updates. Its two operations use `MongoTemplate.updateFirst` to write `lastLogin` or `imageUrl` directly on `AuthUser` documents. Tenant-aware matching, field-level updates, and deliberate version handling allow login and profile-image changes to remain narrowly scoped without introducing unnecessary read-and-save conflicts.
