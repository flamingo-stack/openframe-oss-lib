# Api Service User

The Api Service User module provides the application service for reading and managing tenant users in the OpenFrame API service. It is implemented by `com.openframe.api.service.user.UserService` and coordinates persistence, response mapping, post-processing, audit recording, SSO cleanup, ownership changes, and account-notification email delivery.

The module is intentionally service-oriented: it does not define an HTTP route or GraphQL schema itself. API controllers, GraphQL data fetchers, and processors can call the service to apply the same user-management rules regardless of the transport used.

## Module Scope

Api Service User is a child module of Api Service Core. Its single documented core component is `UserService`, a Spring `@Service` with constructor-injected collaborators.

The service supports four broad responsibilities:

- Look up users by email, identifier, or a collection of identifiers.
- List and query users using either bounded REST-style pages or cursor-based query pages.
- Update active users and perform post-update processing.
- Delete accounts, anonymize self-deleted accounts, transfer ownership, and record the associated audit activity.

The implementation also centralizes important invariants:

- Only active users can be edited.
- Owner accounts cannot be deleted directly.
- Only the current owner can transfer ownership.
- Ownership can be transferred only to an active user.
- Self-deletion anonymizes personal and credential data.
- Cleanup and notification failures are logged without undoing a completed deletion or ownership transfer.

## Position in Api Service Core

Api Service Core contains the transport-facing and application-facing pieces around this service, including controllers, data fetchers, data loaders, DTOs, processors, and support services. Api Service User supplies the user-management behavior that those layers can reuse.

```mermaid
flowchart TD
    Consumer["API Controller or Data Fetcher"] --> UserService["UserService"]
    UserService --> Repository["UserRepository"]
    UserService --> Mapper["UserMapper"]
    UserService --> Processor["UserProcessor"]
    UserService --> Audit["Audit Recorder and Runner"]
    UserService --> Sso["SsoIdentityRepository"]
    UserService --> Email["EmailService"]
    UserService --> Models["User and AuthUser Models"]
```

The module tree identifies `UserController`, `UserDataFetcher`, `UserDataLoader`, and `DefaultUserProcessor` as neighboring Api Service Core components. Their implementations are outside the supplied component code, so this document describes their relationship at the service boundary rather than assigning specific routes or schema fields to them.

## Collaborators and Responsibilities

| Collaborator | Role in Api Service User |
| --- | --- |
| `UserRepository` | Loads, counts, pages, saves, and deletes-related user state through repository operations. |
| `SsoIdentityRepository` | Removes federated identity links after account deletion. |
| `UserMapper` | Converts persistence users into `UserResponse` values. |
| `UserProcessor` | Performs post-processing for reads, updates, and deletions. The implementation comment specifically calls out SaaS avatar enrichment. |
| `EmailService` | Sends account-deletion and ownership-transfer notifications. |
| `AuditedMethodRunner` | Executes manually constructed audit calls, including the self-deletion flow. |
| `AuditRecorder` | Provides audit context and records ownership-transfer changes. |
| `User`, `AuthUser`, `UserRole`, and `UserStatus` | Represent user identity, credentials, roles, and lifecycle status. |
| `UserListFilter` and `UserPageCursor` | Adapt API filtering and cursor pagination to repository queries. |
| `CursorPage`, `PageInfo`, and `CursorCodec` | Assemble cursor responses and encode stable user cursors. |

## Read Operations

### Email Lookups

`getUserByEmail` returns an `Optional<User>` directly from the repository. This is useful for internal callers that need the persistence model. `existsActiveUserByEmail` performs an existence check constrained to `UserStatus.ACTIVE`, allowing callers to distinguish an available active identity from a deleted or self-deleted record.

### Identifier Lookups

`findUserById` returns an optional response and is suitable when absence is an expected result. `getUserById` has stricter semantics: it throws `UserNotFoundException` when the identifier is unknown. Both response-oriented paths map through `UserMapper`; response collection paths also pass through `UserProcessor` so shared enrichment is applied consistently.

`getUsersByIds` treats a null or empty collection as an empty result and otherwise retrieves all matching users. It does not manufacture missing entries for identifiers that the repository cannot find.

### Bounded Page Listing

`listUsers` exposes a page-number-based listing for REST-style consumers. Its behavior is deliberately bounded and deterministic:

- Negative page numbers are normalized to zero.
- Page size is clamped to the inclusive range from one to `MAX_REST_PAGE_SIZE`.
- `MAX_REST_PAGE_SIZE` is currently `1000`.
- Results are sorted by ascending email and then ascending `_id`.
- The response includes items, page number, page size, total elements, total pages, and a next-page flag.
- The result is passed to `UserProcessor.postProcessUserGet` before returning.

The secondary `_id` sort makes the order stable when two users have the same email. The same conceptual ordering is also used by cursor pagination.

### Cursor-Based Queries

`queryUsers` supports filtered and searched user queries. It normalizes the supplied `CursorPaginationCriteria`, converts the API filter into a `UserListFilter`, and then performs two repository operations:

1. Count users matching the filter and search text.
2. Fetch one more item than the requested limit so `CursorPage` can determine whether another page exists.

The returned `CountedGenericQueryResult<UserResponse>` contains mapped items, a `PageInfo` object, and the filtered count. Start and end cursors are encoded from the response email and identifier using `UserPageCursor` and `CursorCodec`.

```mermaid
flowchart LR
    Query["Filter, Search, and Cursor"] --> Normalize["Normalize Pagination"]
    Normalize --> Convert["Build UserListFilter"]
    Convert --> Count["Count Matching Users"]
    Convert --> Fetch["Fetch Limit Plus One"]
    Fetch --> Assemble["Assemble CursorPage"]
    Assemble --> Map["Map to UserResponse"]
    Map --> Result["Items, PageInfo, and Filtered Count"]
    Count --> Result
```

### Filter Facets

`userFilters` calculates status and role facet counts under the current search, exclusions, and the other facet's selections. Each facet intentionally excludes its own current selection when calculating its counts. This keeps all values in a facet available while the user is refining that facet. The method includes zero-count values by iterating over every `UserStatus` and `UserRole` enum value.

The conversion from `UserFilterInput` to `UserListFilter` also expands requested roles through `grantedFor`, preserving the application's role-granting semantics rather than treating role values as unrelated labels.

## Update Behavior

`updateUser` loads the target user and fails with `UserNotFoundException` when it does not exist. A user whose status is not `ACTIVE` cannot be edited; the service throws `OperationNotAllowedException` rather than restoring or re-identifying a deleted account.

The method applies only non-null first-name and last-name fields, saves the user, invokes `postProcessUserUpdated`, and returns the processed response. The operation is marked with the `USER_UPDATE` audit action, with changed name details derived from the request when the audit expression indicates an update was performed.

```mermaid
sequenceDiagram
    participant Caller
    participant Service as UserService
    participant Repo as UserRepository
    participant Processor as UserProcessor
    participant Mapper as UserMapper
    participant Audit as Audit Layer
    Caller->>Service: updateUser(id, request)
    Service->>Repo: findById(id)
    Repo-->>Service: User or not found
    Service->>Service: Require ACTIVE status
    Service->>Repo: save(updated user)
    Repo-->>Service: Saved user
    Service->>Processor: postProcessUserUpdated(user)
    Service->>Mapper: Map user response
    Mapper-->>Service: UserResponse
    Service-->>Caller: UserResponse
    Audit-->>Service: Record USER_UPDATE
```

## Deletion and Account Erasure

Api Service User has two distinct deletion modes.

### Administrative Deletion

`deleteUser` is audited as `USER_DELETE`. It first calls `requireDeletable`, which loads the user and rejects owner accounts with `OwnerDeleteNotAllowedException`. For a non-owner active user, it changes the status to `DELETED` and calls `completeDeletion`.

If the user is already non-active, the method returns without making another change. This makes repeated administrative deletion idempotent after the target has left the active state.

### Self-Deletion

`deleteOwnAccount` creates an explicit audit call using `USER_OWN_ACCOUNT_DELETE`. It suppresses actor name and email in the audit context, avoids comparison-based audit details, and records the `SELF_DELETED` status only when the operation actually deletes an active account. The actual work runs through `anonymizeAndDelete`.

Self-deletion differs from administrative deletion because it anonymizes the user before saving:

- Email becomes a user-specific `deleted-<id>@deleted.invalid` tombstone.
- First name becomes `Deleted`.
- Last name becomes `Account`.
- For an `AuthUser`, password hash, external user identifier, and image URL are cleared.
- The original email is retained only long enough to send the deletion notification.

The user-specific tombstone preserves uniqueness for the tenant-and-email index while freeing the original email for a future registration. Owner accounts remain protected in this path because both deletion modes use `requireDeletable`.

### Completion and Failure Isolation

`completeDeletion` saves the status and then performs cleanup in separate best-effort steps:

1. Save the changed user.
2. Delete SSO identity links by user identifier.
3. Notify `UserProcessor` that the user was deleted.
4. Send an account-deleted email to the captured address.

SSO cleanup failures are logged as warnings, and email failures are logged as errors. Neither failure is allowed to make an already committed deletion appear unsuccessful.

```mermaid
flowchart TD
    Start["Delete Request"] --> Load["Load User"]
    Load --> OwnerCheck{{"Owner Account?"}}
    OwnerCheck -->|"Yes"| Reject["Reject Deletion"]
    OwnerCheck -->|"No"| Mode{{"Self Deletion?"}}
    Mode -->|"Yes"| Anonymize["Anonymize Identity and Credentials"]
    Mode -->|"No"| MarkDeleted["Set Status to DELETED"]
    Anonymize --> MarkSelf["Set Status to SELF_DELETED"]
    MarkSelf --> Save["Save User"]
    MarkDeleted --> Save
    Save --> SsoCleanup["Best-Effort SSO Cleanup"]
    SsoCleanup --> PostProcess["Post-Process Deleted User"]
    PostProcess --> Notify["Best-Effort Email Notification"]
    Notify --> Complete["Deletion Complete"]
```

## Ownership Transfer

`transferOwnership` transfers the `OWNER` role from the requesting user to another active user.

The service enforces the following sequence and rules:

1. The requester must exist.
2. The requester must have the `OWNER` role.
3. Requesting transfer to the same user is a no-op.
4. The target must exist and have `ACTIVE` status.
5. The target is granted the `OWNER` role and saved first.
6. The requester is then assigned the `ADMIN` role and saved.
7. The role change is recorded as a successful `USER_OWNERSHIP_TRANSFER` audit entry.
8. The new owner receives an ownership-transfer email.

Granting the new owner first is deliberate. If the second save fails, the system retains two owners rather than leaving the tenant without an owner. The documented recovery path is a subsequent transfer that demotes the former owner.

The notification is outside the success-critical state transition. An email failure is logged but does not fail the completed transfer.

```mermaid
sequenceDiagram
    participant Owner as Current Owner
    participant Service as UserService
    participant Repo as UserRepository
    participant Audit as Audit Recorder
    participant Email as EmailService
    Owner->>Service: transferOwnership(newOwnerId, requesterId)
    Service->>Repo: Load requester and target
    Repo-->>Service: Active owner and active target
    Service->>Repo: Save target with OWNER role
    Repo-->>Service: Saved new owner
    Service->>Repo: Save requester with ADMIN role
    Repo-->>Service: Saved requester
    Service->>Audit: Record successful role change
    Service->>Email: Send ownership transfer email
    Email-->>Service: Delivery result or logged failure
    Service-->>Owner: Transfer complete
```

## Audit Model

The service uses two complementary audit styles:

- Declarative `@Audited` annotations identify ordinary update, delete, and ownership-transfer operations and their target identifiers.
- Explicit `AuditCall`, `AuditContext`, `AuditedMethodRunner`, and `AuditRecorder` usage handles self-deletion, where the actor's identifying fields must be removed and the result determines whether an audit record should be stored.

Ownership transfer additionally creates an `AuditEntry` with a successful outcome and a `roles` change containing the requester's previous role names and resulting role names. This makes the demotion visible even though the annotated target is the new owner.

## State and Permission Rules

```mermaid
stateDiagram-v2
    [*] --> ACTIVE
    ACTIVE --> DELETED: Administrative deletion
    ACTIVE --> SELF_DELETED: Self deletion
    ACTIVE --> ACTIVE: Profile update
    ACTIVE --> OWNER: Ownership granted
    OWNER --> ADMIN: Ownership transferred
    DELETED --> [*]
    SELF_DELETED --> [*]
```

The state diagram summarizes the transitions implemented by this service, not every possible transition in the wider identity system. In particular, the service does not reactivate deleted records, and it refuses to edit non-active users.

| Rule | Enforcement |
| --- | --- |
| Active-only editing | `updateUser` checks `UserStatus.ACTIVE`. |
| Owner deletion protection | `requireDeletable` rejects users with the `OWNER` role. |
| Owner-only transfer | `transferOwnership` checks the requester roles. |
| Active target for transfer | The new owner must have `ACTIVE` status. |
| Self-deletion privacy | `anonymize` clears identifying and credential fields. |
| Stable paging | REST sorting uses email plus `_id`; cursor values use email plus user ID. |
| Notification isolation | Email exceptions are caught and logged after state persistence. |

## Error Behavior

The principal domain exceptions are:

- `UserNotFoundException`: the requested user identifier does not resolve.
- `OperationNotAllowedException`: the requested mutation violates an active-user, owner, or transfer rule.
- `OwnerDeleteNotAllowedException`: an owner account is explicitly targeted for deletion.

Read methods intentionally differ in absence semantics. Optional lookup methods return an empty `Optional`, collection lookup returns an empty list for null or empty input, and strict single-user access throws a domain exception.

## Operational Considerations

- Repository writes occur before SSO cleanup and email delivery, so downstream failures do not roll back the primary user mutation.
- Logs identify failed SSO cleanup and notification attempts, which should be monitored separately from transaction failures.
- Self-deletion preserves a unique tombstone email per user and clears authentication-related fields on polymorphic `AuthUser` instances.
- Cursor clients should treat returned cursors as opaque values. The service owns their encoding through `CursorCodec`.
- REST consumers should not request more than the service's maximum page size; oversized values are clamped rather than rejected.
- Ownership transfer can transiently result in two owners only if the second persistence operation fails. This is a deliberate safer failure mode and is recoverable through another ownership transfer.

## Extension Guidance

Changes to Api Service User should preserve the separation between primary state changes and best-effort side effects. New user mutations should also decide explicitly:

1. Whether the operation requires an active user.
2. Whether owner accounts need protection.
3. Which audit action and target should be recorded.
4. Whether response post-processing is required.
5. Whether external cleanup or email delivery must be allowed to fail independently.
6. Whether the operation needs optional or exception-based not-found behavior.

The service's single implementation, `UserService`, is the authoritative coordination point for these rules within Api Service Core.