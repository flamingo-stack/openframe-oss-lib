# Api Service User

The Api Service User module provides the application-service boundary for user lookup, listing, filtering, profile updates, account deletion, and tenant ownership transfer. It is implemented by `UserService` in the `api-service-core` artifact and coordinates persistence, response mapping, post-processing, access changes, audit events, API-key revocation, SSO cleanup, and email notifications.

The module is deliberately small at the service boundary, but it is a critical coordination point: user mutations affect authentication, tenant administration, access assignments, API credentials, federated identity links, and audit history.

## Source And Scope

- **Implementation:** [`UserService.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/service/user/UserService.java)
- **Artifact:** `com.openframe.oss:openframe-api-service-core:7.3.41`
- **Package:** `com.openframe.api.service.user`
- **Primary component:** `UserService`
- **Runtime role:** Spring service used by the API layer and related processors

The module tree identifies `UserService` as the only core component in this module. Its collaborators are supplied by neighboring API, data, security, audit, and notification modules.

## Responsibilities

`UserService` exposes the following functional areas:

1. **User lookup** by email, identifier, or a collection of identifiers.
2. **REST-style pagination** with a bounded page size and deterministic ordering.
3. **Cursor-based querying** with search, status, role, and exclusion filters.
4. **Filter facet counts** for every user status and role.
5. **User updates** for active users, including audit details and post-processing.
6. **Administrative deletion** using a deleted status, with owner protection.
7. **Self-deletion** using anonymization and a separate self-deleted status.
8. **Ownership transfer** between active users in the same tenant.
9. **Side-effect coordination** for access assignments, API keys, SSO identities, tenant ownership, audit records, and email notifications.

## Architecture Overview

The service sits between API-facing components and several persistence and cross-cutting services. It does not directly expose an HTTP or GraphQL route in the supplied source; controllers and data fetchers in `api-service-core` can use this service as their application-level user operation boundary.

```mermaid
flowchart LR
    ApiEntry["API Controllers And Data Fetchers"] --> UserService["UserService"]
    UserService --> UserRepository["User Repository"]
    UserService --> SsoRepository["SSO Identity Repository"]
    UserService --> ApiKeyRepository["API Key Repository"]
    UserService --> TenantRepository["Tenant Repository"]
    UserService --> UserMapper["User Mapper"]
    UserService --> UserProcessor["User Processor"]
    UserService --> AccessEffects["Access Change Effects"]
    UserService --> Audit["API Service Audit And Audited Events"]
    UserService --> Email["Email Service"]
    UserRepository --> UserDocument["User And AuthUser Documents"]
```

### Collaborator Roles

| Collaborator | Role in Api Service User |
| --- | --- |
| `UserRepository` | Reads, counts, pages, and saves user documents. |
| `UserMapper` | Converts persisted `User` objects into `UserResponse` values. |
| `UserProcessor` | Performs post-processing after reads and mutations, including SaaS avatar enrichment described in the source. |
| `SsoIdentityRepository` | Removes federated identity links when an account is deleted. |
| `ApiKeyRepository` | Disables all API keys owned by a deleted user within the tenant. |
| `TenantRepository` | Moves the tenant `ownerId` during ownership transfer. |
| `AccessChangeEffects` | Applies and publishes access-assignment changes for the new and former owner. |
| `ApiServiceAudit` | Records self-deletion and owner-demotion audit information. |
| `EmailService` | Sends deletion and ownership-transfer notifications. |

## Read Operations

### Direct Lookup

- `getUserByEmail(String email)` returns an `Optional<User>` from the repository.
- `existsActiveUserByEmail(String email)` checks whether an email belongs to an active user.
- `findUserById(String id)` returns an optional mapped response.
- `getUserById(String id)` requires the user to exist and throws `UserNotFoundException` otherwise. It also runs read post-processing.
- `getUsersByIds(Collection<String> ids)` returns an empty list for a null or empty input and otherwise maps all matching users.

The response-oriented operations use `UserMapper` and route collections through `UserProcessor` so that response enrichment is consistent across single-user and multi-user reads.

### REST-Style Pagination

`listUsers(int page, int size)` creates a `PageRequest` with these rules:

- Negative page numbers are normalized to zero.
- Page size is clamped to the inclusive range from 1 through `MAX_REST_PAGE_SIZE`.
- `MAX_REST_PAGE_SIZE` is currently 1,000.
- Results are ordered by ascending email and then ascending `_id`.

The method converts the Spring Data `Page<User>` into `UserPageResponse`, preserving the current page, effective size, total elements, total pages, and next-page flag. The resulting page is passed to `UserProcessor.postProcessUserGet` before it is returned.

The stable email-plus-identifier order is important because the same order is used by the cursor representation for GraphQL-style connections.

### Cursor-Based Queries

`queryUsers(UserFilterInput filter, String search, CursorPaginationCriteria pagination)` performs a connection-style query:

1. Normalize the supplied pagination criteria.
2. Convert the API filter and search text into a repository `UserListFilter`.
3. Count matching users.
4. Fetch one more item than the requested limit so the cursor page can determine whether another page exists.
5. Assemble the forward or backward `CursorPage`.
6. Map the page items to `UserResponse` values.
7. Return items, page information, cursors, and the filtered count.

The start and end cursors are encoded from the response email and identifier through `CursorCodec` and `UserPageCursor`. Empty result sets return null start and end cursors.

Supported filter inputs are:

- User statuses.
- User roles, converted through `UserRole.grantedFor` so role filters reflect granted roles.
- Excluded user identifiers.
- Search text.

### Filter Facets

`userFilters` returns counts for every `UserStatus` and every `UserRole`. Counts are calculated with the current search, exclusions, and the other filter funnel's selections, while omitting the facet's own selected values. This keeps all values in a facet available for multi-select interfaces and includes zero-count options.

## Mutation Operations

### Updating A User

`updateUser(String id, UpdateUserRequest request)` updates only active users. The operation:

1. Loads the user or throws `UserNotFoundException`.
2. Rejects non-active users with `OperationNotAllowedException`.
3. Applies non-null first-name and last-name fields.
4. Saves the user.
5. Calls `UserProcessor.postProcessUserUpdated`.
6. Maps and post-processes the saved response.

The method is annotated with `@Audited` for `USER_UPDATE`. First and last names are captured as audit details only when the operation does not produce a result according to the annotation configuration.

### Administrative Deletion

`deleteUser(String id)` uses a soft-delete workflow:

1. Load the user and validate that it is deletable.
2. Reject owner accounts with `OwnerDeleteNotAllowedException`.
3. Return without further work if the user is already non-active.
4. Set the status to `DELETED`.
5. Complete deletion side effects.

`completeDeletion` saves the user, disables all API keys for the tenant and user, attempts to remove SSO identity links, invokes deletion post-processing, and sends an account-deleted email. API-key disabling, SSO cleanup, and notification are intentionally handled so that their failures do not turn an already committed user deletion into a failed operation. SSO cleanup and email failures are logged.

The operation is audited with `USER_DELETE`.

### Self-Deletion And Anonymization

`deleteOwnAccount(String id)` delegates through `ApiServiceAudit.deleteOwnAccount`, which supplies the audited execution boundary. The deletion callback:

1. Loads and validates the user.
2. Returns false when the account is already non-active.
3. Captures the original email for notification.
4. Sets status to `SELF_DELETED`.
5. Anonymizes personal and credential data.
6. Runs the common deletion completion workflow.

Anonymization changes the email to a unique `deleted-{userId}@deleted.invalid` tombstone, replaces the name with `Deleted Account`, and clears password, external identity, and image fields when the runtime object is an `AuthUser`. The unique tombstone preserves the tenant-email uniqueness constraint while freeing the original email for a future registration.

Self-deletion is distinct from administrative deletion: it records `SELF_DELETED` and removes personal data, while administrative deletion records `DELETED` without the anonymization step.

### Ownership Transfer

`transferOwnership(String newOwnerId, String requesterUserId)` transfers tenant ownership only when the requester is the current owner:

1. Load the requester or fail with `UserNotFoundException`.
2. Reject requesters without the `OWNER` role.
3. Treat a request to transfer to the same user as a no-op.
4. Load the target and ensure it belongs to the requester's tenant.
5. Require the target to be active.
6. Assign the target the built-in `OWNER` role for all customers and save it.
7. Point the tenant's `ownerId` to the saved target.
8. Assign the requester the built-in `ADMIN` role for all customers and save it.
9. Record the demotion and send the new owner's notification email.

The order is intentional. Granting the new owner before demoting the requester means an intermediate failure can leave two owners rather than leave the tenant with no owner. A later transfer can recover the two-owner state.

The transfer is audited with `USER_OWNERSHIP_TRANSFER`. Email failure is logged and does not fail the completed ownership transfer.

```mermaid
sequenceDiagram
    participant Caller as API Caller
    participant Service as UserService
    participant Repo as User Repository
    participant Access as Access Change Effects
    participant Tenant as Tenant Repository
    participant Audit as Audit Service
    participant Mail as Email Service
    Caller->>Service: Request ownership transfer
    Service->>Repo: Load requester and target
    Service->>Access: Assign OWNER to target
    Service->>Repo: Save target
    Service->>Tenant: Update tenant ownerId
    Service->>Access: Assign ADMIN to requester
    Service->>Repo: Save requester
    Service->>Audit: Record owner demotion
    Service->>Mail: Notify new owner
    Service-->>Caller: Complete transfer
```

## Deletion Flow

```mermaid
flowchart TD
    Start["Deletion Requested"] --> Load["Load User"]
    Load --> OwnerCheck{"Owner Account?"}
    OwnerCheck -->|"Yes"| Reject["Reject Deletion"]
    OwnerCheck -->|"No"| SelfCheck{"Self-Deletion?"}
    SelfCheck -->|"Yes"| Anonymize["Anonymize Personal And Credential Data"]
    SelfCheck -->|"No"| MarkDeleted["Set Status To DELETED"]
    Anonymize --> Save["Save User"]
    MarkDeleted --> Save
    Save --> Keys["Disable User API Keys"]
    Keys --> Sso["Remove SSO Identity Links"]
    Sso --> Process["Run User Deletion Post-Processing"]
    Process --> Notify["Send Deletion Email"]
    Notify --> Complete["Deletion Complete"]
```

## Error And Idempotency Behavior

| Condition | Behavior |
| --- | --- |
| User identifier does not exist | `UserNotFoundException` for required operations. |
| Update targets a non-active user | `OperationNotAllowedException`. |
| Delete targets an owner | `OwnerDeleteNotAllowedException`; ownership must be transferred first. |
| Delete targets an already non-active user | No-op for administrative deletion; false callback result for self-deletion. |
| Transfer requester is not an owner | `OperationNotAllowedException`. |
| Transfer target is outside the requester's tenant | `UserNotFoundException`, intentionally avoiding a cross-tenant target distinction. |
| Transfer target is not active | `OperationNotAllowedException`. |
| Transfer target equals requester | No-op. |
| API-key, SSO, or email side effect fails after save | The primary mutation remains complete; the failure is logged. |

## Security And Tenant Boundaries

The service enforces several domain boundaries directly:

- Owner accounts cannot be deleted through either deletion path.
- Only an owner can transfer ownership.
- Ownership can move only to an active user in the same tenant.
- API keys are disabled using both tenant and user identifiers.
- SSO links are removed by user identifier after deletion.
- Ownership access assignments are scoped to all customers through `ScopeAssignment.allCustomers()`.
- User role transitions are applied through `AccessChangeEffects`, allowing downstream access projections or caches to observe the change.

The supplied class does not itself show authentication token parsing or controller authorization annotations. Those concerns belong to the surrounding API security and API entry-point components; this service still applies the user-domain invariants needed even when invoked from different API surfaces.

## Data And Response Model

The service works across three representations:

1. **Persistence documents:** `User` and, at runtime for authentication-backed users, `AuthUser`.
2. **Repository query structures:** `UserListFilter`, `UserPageCursor`, and pagination criteria.
3. **API responses:** `UserResponse`, `UserPageResponse`, `UserFilters`, and `CountedGenericQueryResult<UserResponse>`.

`UserMapper` is the boundary between persistence objects and API response objects. `UserProcessor` is applied after mapping or saving so response enrichment and mutation hooks remain centralized rather than duplicated in each operation.

## Operational Considerations

- Keep the email-plus-identifier ordering stable when changing pagination code; cursor encoding depends on those fields.
- Preserve the extra-item fetch in cursor queries because it is how next and previous page availability is determined.
- Do not remove API-key disabling from deletion. Deleted credentials must remain unusable even if an account is later restored by another workflow.
- Treat SSO cleanup and deletion email as best-effort follow-up work, not as prerequisites for the saved deletion state.
- Preserve the ownership-transfer ordering. Demoting the requester before granting the replacement can create a tenant with no owner.
- Keep self-deletion anonymization compatible with the unique tenant-and-email constraint and with polymorphic `AuthUser` persistence.
- When adding mutable user fields, decide explicitly whether they belong in update auditing, anonymization, response mapping, or post-processing.

## Related Runtime Areas

The module is part of `openframe-api-service-core`. The surrounding module tree contains API controllers, user data fetchers, user DTOs, API security helpers, access services, processors, and Mongo user repositories. They provide the transport, input types, authorization context, and persistence implementation around this service. This document focuses on the service-level behavior represented by `UserService` and avoids duplicating those neighboring module responsibilities.
