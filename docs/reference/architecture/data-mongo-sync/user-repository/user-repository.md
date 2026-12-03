# User Repository

The User Repository module provides the MongoDB persistence boundary for tenant-scoped users and invitations. It combines custom query repositories with publication metadata used to propagate user changes into denormalized ticket views. The module is part of the `openframe-data-mongo-sync` artifact and is consumed by services that need user search, invitation administration, cursor-based pagination, or user-derived ticket data.

## Purpose And Scope

The module has two related responsibilities:

- **User and invitation reads:** Build MongoDB queries for filtering, searching, counting, and paginating users and pending invitations.
- **User aggregate publication:** Convert a user into a publishable user event and describe the projection that copies user identity data into ticket-related documents.

The implementation uses Spring Data MongoDB's `MongoTemplate`. Repository methods intentionally leave tenant scoping to the surrounding tenant-aware persistence configuration, allowing the shared MongoDB infrastructure to add tenant criteria consistently.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Service or API caller"] --> UserRepo["CustomUserRepository"]
    Caller --> InvitationRepo["CustomInvitationRepository"]
    UserRepo --> UserImpl["CustomUserRepositoryImpl"]
    InvitationRepo --> InvitationImpl["CustomInvitationRepositoryImpl"]
    UserImpl --> Mongo["MongoTemplate"]
    InvitationImpl --> Mongo
    Mongo --> UserCollection["User documents"]
    Mongo --> InvitationCollection["Invitation documents"]
    User["User aggregate"] --> Aggregate["UserAggregateSpec"]
    Aggregate --> Event["User event"]
    Aggregate --> Projection["Ticket user projection"]
    Projection --> TicketView["TicketUserView"]
```

The query path and publication path share the same user document model but serve different runtime concerns. Query repositories return domain documents for synchronous service operations. `UserAggregateSpec` produces an event representation and registers the projection responsible for keeping ticket-oriented user fields current.

## Module Components

Detailed component documentation is available in the generated sub-module references:

- [User Query Repository](user-query-repository.md)
- [Invitation Query Repository](invitation-query-repository.md)
- [User Publication](user-publication.md)

### User Query Repository

`CustomUserRepository` defines four read operations:

- `findUsersBySearch(UserQueryFilter filter, int limit)` performs a compact search ordered by creation time and identifier.
- `findUsersPage(UserListFilter filter, String cursor, boolean backward, int limit)` provides bidirectional email-and-identifier pagination for user lists.
- `countUsers(UserListFilter filter)` counts users matching list filters.
- `findUserPageAfter(UserQueryFilter filter, UserSortKey after, int limit)` continues a creation-time ordered search after a known sort position.

The implementation is available in [CustomUserRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepository.java) and [CustomUserRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepositoryImpl.java).

### Invitation Query Repository

`CustomInvitationRepository` supports invitation administration through:

- `findOpenInvitationsPage(...)`, which returns a bounded page of pending invitations.
- `countOpenInvitations(...)`, which counts invitations using the same filter and time semantics.

The implementation is available in [CustomInvitationRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepository.java) and [CustomInvitationRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepositoryImpl.java).

### User Publication Metadata

The publication classes describe how user changes are represented outside the user collection:

- `UserAggregateSpec` identifies the aggregate type as `users`, maps a `User` to a `UserEvent`, and registers the ticket projection.
- `TicketUserView` is the persisted ticket-side view containing the user identifier, tenant identifier, assignment fields, and resolver fields.
- `UserFullNames` builds a tenant-and-user keyed map of full names for reconcile batches.

See the source files for [UserAggregateSpec](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserAggregateSpec.java), [TicketUserView](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/TicketUserView.java), and [UserFullNames](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserFullNames.java).

## User Search And Pagination

### Filtered Search

`findUsersBySearch` builds a query from `UserQueryFilter`:

- A supplied status becomes an equality condition on `status`.
- An email expression is matched case-insensitively against `email`.
- A name expression is matched case-insensitively against either `firstName` or `lastName`.
- Results are limited and ordered by descending `createdAt`, then descending `id`.

The filter values are quoted before being passed to MongoDB regular-expression criteria. This treats user input as literal search text rather than allowing it to inject regular-expression operators.

### List Search

`findUsersPage` uses `UserListFilter` and supports:

- Multiple allowed statuses.
- Multiple allowed roles.
- An exclusion list of user identifiers.
- Whitespace-separated search tokens.

Each token must match either the first name, the last name, or the email. Email matching excludes users whose status is `SELF_DELETED`, preventing a synthetic or retained email value from appearing as a normal search result.

The list endpoint is ordered by `(email, id)`. The identifier is a tie-breaker, so records with the same email have a stable position. Forward traversal fetches rows with ascending sort order; backward traversal fetches rows in descending order, nearest first, so callers can reverse the returned page for display.

### Creation-Time Continuation

`findUserPageAfter` uses the shared `(createdAt desc, id desc)` order. Its continuation criteria account for missing creation timestamps:

1. For a dated cursor, return older dates, later identifiers at the same timestamp, or rows with no date.
2. For an undated cursor, remain within the undated group and continue by identifier.
3. Keep the identifier as the tie-breaker because `createdAt` is not unique.

This makes a cursor stable even when legacy records do not contain `createdAt`.

## Invitation Search And Pagination

Invitation pages are constrained to `PENDING` invitations. Optional filters include:

- Expired invitations, using `expiresAt < now`.
- Non-expired invitations, using `expiresAt >= now`.
- One or more roles.
- Case-insensitive literal matching against the invitation email.

The page order is `(createdAt desc, _id desc)`. The query implementation explicitly handles missing `createdAt` values: when fetching in descending order, undated records follow dated records; when fetching backward, the comparison includes the undated group so the cursor can traverse it correctly.

The `now` value is supplied by the caller rather than created inside the repository. As a result, the page query and count query can use the same time boundary when a service evaluates both.

## Publication And Projection Flow

```mermaid
sequenceDiagram
    participant Store as "User persistence"
    participant Spec as "UserAggregateSpec"
    participant Bus as "Publication pipeline"
    participant Projection as "Ticket user projection"
    participant View as "TicketUserView"

    Store->>Spec: User changed
    Spec->>Spec: Map id and names to UserEvent
    Spec->>Bus: Publish users event
    Bus->>Projection: Apply UserEvent
    Projection->>View: Reconcile ticket user fields
```

`UserAggregateSpec.toEvent` publishes the user identifier, first name, and last name. The specification also exposes `UserOnTicketsProjection`, which is responsible for applying those changes to ticket-related data. Because authentication users extend the user model, the same aggregate specification can represent those user records as well.

`TicketUserView` contains the ticket-facing fields reconciled by the projection:

| Field | Role |
| --- | --- |
| `id` | Ticket-side user identifier and document identifier. |
| `tenantId` | Tenant boundary for the copied user data. |
| `assignedTo` | Identifier of the user assigned to a ticket. |
| `assignedName` | Display name associated with the assignee. |
| `resolvedById` | Identifier of the user who resolved a ticket. |
| `resolvedByName` | Display name associated with the resolver. |

## Reconcile-Batch Name Handling

`UserFullNames.buildByTenantAndId` creates a `Map<TenantScopedId, String>` for a batch of users. Each key combines `tenantId` and user `id`, avoiding collisions when different tenants use the same identifier. The value is produced by `UserEvent.fullName(firstName, lastName)`, keeping full-name formatting consistent with the event model and projections.

The helper does not perform persistence or filtering. It is a deterministic transformation used by reconciliation logic that needs to update copied display names in bulk.

## Data And Consistency Invariants

- **Tenant isolation:** Repository queries are intentionally keyless at the local query-construction layer where tenant-aware infrastructure adds its own tenant criterion.
- **Stable pagination:** Every page order has a unique tie-breaker: `id` for users and `_id` for invitations.
- **Literal search:** User-provided search text is quoted before case-insensitive regex criteria are built.
- **Invitation time boundary:** Expiry comparisons use the caller-provided `Instant now`.
- **Self-deleted email behavior:** List search does not match the email field for `SELF_DELETED` users.
- **Projection identity:** Reconciliation keys combine tenant and user identifiers.

## Operational Considerations

Callers should pass a positive, bounded page limit and preserve the cursor together with the filter and sort direction that produced it. Changing filters while reusing a cursor can skip or repeat rows because cursor positions are meaningful only within the same ordered result set.

For invitation pages, callers should use a consistent `now` value when displaying a page and its count. Near an expiration boundary, separately generated timestamps can otherwise produce visibly different results.

Because the repository logs constructed queries at debug level, production deployments should enable that level only when query diagnostics are needed. Query logging can expose filter values and should be handled according to the deployment's logging and privacy policy.

## Artifact And Consumers

The User Repository module is distributed as part of the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact, version `7.3.41` in the indexed repository state. The artifact is consumed by OpenFrame services, including the OpenFrame OSS Tenant repository, which uses the library's MongoDB repository and tenant-isolation capabilities.

## Related Source Locations

The module source is located under `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user`. The repository implementation depends on the surrounding MongoDB synchronization infrastructure for tenant scoping, document mappings, cursor types, publication contracts, and projection implementations. Those dependencies are intentionally not duplicated here because their source definitions are outside the User Repository component set.
