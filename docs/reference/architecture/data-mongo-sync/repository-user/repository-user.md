# Repository User

## Purpose

The Repository User module provides MongoDB-backed persistence operations for users and invitations in OpenFrame. It sits in the synchronous Mongo data layer and exposes focused repository extensions for:

- Browsing and counting pending invitations.
- Searching, filtering, counting, and cursor-paginating users.
- Continuing an ordered user search after a known sort position.
- Atomically adding an organization to a restricted user's customer scope.

The module is implemented in the `com.openframe.data.repository.user` package and uses Spring Data MongoDB's `MongoTemplate` for query construction and execution. The repository interfaces define application-facing operations, while the implementation classes translate filters and cursors into MongoDB criteria, sorting, limits, and updates.

## Module Position

Repository User is part of the `data-mongo-sync` library. It complements the document model under the user domain and is intended to be consumed by higher-level services such as API services, authorization flows, and invitation management. Tenant-aware query behavior is supplied by the surrounding Mongo data infrastructure; the user repository deliberately builds keyless criteria so infrastructure can add the tenant constraint alongside the repository predicates.

```mermaid
flowchart TD
    Caller["User or invitation service"] --> Contract["Repository User interfaces"]
    Contract --> UserImpl["Custom User Repository"]
    Contract --> InvitationImpl["Custom Invitation Repository"]
    UserImpl --> Template["Spring Data Mongo Template"]
    InvitationImpl --> Template
    Template --> Tenant["Tenant-aware Mongo infrastructure"]
    Tenant --> Mongo["MongoDB user and invitation documents"]
```

## Components

### Custom Invitation Repository

`CustomInvitationRepository` defines the invitation read contract:

- `findOpenInvitationsPage(...)` returns a page of pending invitations using filter, expiration time, cursor, direction, and limit inputs.
- `countOpenInvitations(...)` returns the number of invitations matching the same open-invitation filter.

The contract treats an invitation as open by requiring a pending status. Expiration is evaluated against the caller-provided `Instant`, which makes the time boundary explicit and testable.

Source: [CustomInvitationRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepository.java)

### Custom Invitation Repository Implementation

`CustomInvitationRepositoryImpl` implements invitation filtering and keyset pagination with `MongoTemplate`.

Its query behavior is:

- Always restricts results to `InvitationStatus.PENDING`.
- Optionally selects expired invitations when `expiresAt` is earlier than `now`.
- Optionally selects non-expired invitations when `expiresAt` is greater than or equal to `now`.
- Filters by roles when the role filter is non-null and non-empty.
- Searches email case-insensitively using a quoted regular expression, preventing the search text from acting as an unintended regular-expression pattern.
- Sorts by `createdAt` and `_id` in the requested direction.
- Applies a parsed `InvitationPageCursor` to select rows after or before the cursor.
- Limits the result to the requested page size.

The implementation also handles invitations whose `createdAt` is absent. MongoDB's ordering of missing values is accounted for explicitly so forward and backward traversal do not skip or repeat undated rows at the boundary.

Source: [CustomInvitationRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepositoryImpl.java)

### Custom User Repository

`CustomUserRepository` defines user search, listing, counting, and scope mutation operations:

- `findUsersBySearch(...)` performs a bounded search using `UserQueryFilter`.
- `findUsersPage(...)` lists users with status, role, exclusion, search, cursor, direction, and limit controls.
- `countUsers(...)` counts users matching the list filter.
- `findUserPageAfter(...)` continues a search after a `UserSortKey`.
- `addCustomerToScope(...)` adds an organization to a restricted user's stored customer scope.

The interface documents the ordering guarantees that callers can use to construct stable pagination controls. List pages use `(email, id)` as their cursor order, while search continuation uses `(createdAt, id)` in descending order.

Source: [CustomUserRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepository.java)

### Custom User Repository Implementation

`CustomUserRepositoryImpl` converts user filters into MongoDB queries and performs the conditional scope update.

#### Bounded User Search

`findUsersBySearch` builds a query from `UserQueryFilter` and applies a shared descending sort by `createdAt` followed by `id`. Supported predicates are:

- Exact status matching.
- Case-insensitive, quoted email matching.
- Case-insensitive, quoted first-name or last-name matching.

`findUserPageAfter` reuses this query shape and adds an `afterCriteria` range. Dated rows continue by older creation time, with `id` breaking ties. Rows without `createdAt` are handled as a separate trailing group. Once the cursor is itself undated, only lower IDs in that undated group are selected.

#### User List Pagination

`findUsersPage` supports a separate list view ordered by `(email, id)`. The cursor predicate is lexicographic:

- Forward traversal selects emails greater than the cursor email, or IDs greater than the cursor ID when email values are equal.
- Backward traversal selects emails less than the cursor email, or IDs less than the cursor ID when email values are equal.
- Backward results are fetched nearest first; the caller is responsible for reversing them for display order when needed.

The query can filter by statuses, roles, excluded IDs, and tokenized search text. Each whitespace-separated search token must match a first name, last name, or email. Email matching excludes users with `UserStatus.SELF_DELETED`, so a self-deleted user's synthetic email is not exposed through search.

#### Customer Scope Mutation

`addCustomerToScope` uses one MongoDB `addToSet` update. The update is eligible only when all of the following are true:

- The user ID matches.
- The access scope type is `ORGANIZATIONS`.
- The access role is neither `OWNER` nor `ADMIN`.
- The organization is not already present in the stored organization IDs.

The method returns whether a document matched the constrained update query, rather than whether MongoDB reported a field modification. This distinction is intentional because versioned entity updates may change the stored version even when the target organization is already represented by another application-level condition.

Source: [CustomUserRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepositoryImpl.java)

## Query and Pagination Model

The module uses keyset pagination rather than offset pagination. A cursor identifies the last visible sort position, and the next query adds a lexicographic range predicate. This avoids the increasing cost and instability that can occur when large collections are paged by numeric offsets.

```mermaid
flowchart LR
    Filter["List or search filter"] --> Criteria["Mongo criteria"]
    Cursor["Page cursor or sort key"] --> Range["Lexicographic range"]
    Criteria --> Query["Query with sort and limit"]
    Range --> Query
    Query --> Results["Page of users or invitations"]
    Results --> Next["Next cursor generated by caller"]
    Next --> Cursor
```

### Invitation Ordering

Invitation pages use:

```text
(createdAt, _id)
```

The default traversal is descending. The ID is a tie-breaker for invitations sharing the same creation timestamp. Backward traversal changes both the range predicate and fetch direction, returning the nearest preceding rows first.

### User List Ordering

User list pages use:

```text
(email, id)
```

Email is the primary key and ID is the deterministic tie-breaker. This order is independent from the search continuation order because list browsing and bounded search have different caller-facing requirements.

### User Search Continuation Ordering

Search continuation uses:

```text
(createdAt desc, id desc)
```

Missing creation dates are treated as a distinct trailing group. The implementation explicitly names this group in the range criteria to preserve traversal across legacy or incomplete documents.

## Filtering Semantics

| Operation | Supported filters | Search behavior |
|---|---|---|
| Invitation page | Pending status, expiration state, roles | Case-insensitive email substring-style regular expression with quoted input |
| User list page | Statuses, roles, excluded IDs | Every token matches first name, last name, or non-self-deleted email |
| User bounded search | Status, email text, name text | Email or name predicates depending on the populated `UserQueryFilter` fields |
| User count | Same filters as the user list page | Count uses the same list criteria without pagination |

The implementations use quoted regular-expression patterns. This preserves text-search intent and prevents caller-provided characters from changing the structure of a MongoDB regular expression.

## Data and Tenant Boundaries

Repository methods query `User` and `Invitation` document types through `MongoTemplate`. The user list helper intentionally returns a plain query when no local criteria exist and otherwise creates one keyless `andOperator`. This allows the surrounding tenant-aware Mongo configuration to add its own tenant criterion without the repository introducing a competing keyed wrapper.

The repository does not expose cross-tenant query controls. Tenant isolation is therefore expected to remain an infrastructure concern applied consistently to the template used by these implementations.

## Operational Considerations

- **Stable cursors:** Cursor values must be created from the exact ordering used by the corresponding method. A cursor from the email-ordered user list must not be reused with the creation-date-ordered search continuation.
- **Boundary timestamps:** Invitation expiration uses `lt(now)` for expired and `gte(now)` for active invitations, making the exact boundary active.
- **Legacy documents:** Missing `createdAt` values are explicitly handled for both invitation and user pagination.
- **Search safety:** Search strings are quoted before becoming regular expressions, reducing unexpected pattern behavior.
- **Page limits:** All page methods apply the caller-provided limit directly to the Mongo query. Callers should validate reasonable limits before invoking the repository.
- **Atomic scope changes:** Customer assignment is performed with a single conditional update and `$addToSet`, avoiding duplicate organization IDs when concurrent requests target the same user.
- **Diagnostic logging:** Implementations log the generated Mongo query at debug level, which is useful for troubleshooting without making query details part of the public repository contract.

## Typical Request Flow

```mermaid
sequenceDiagram
    participant Service as "Application service"
    participant Repository as "Repository User"
    participant Mongo as "MongoTemplate"
    participant Store as "MongoDB"

    Service->>Repository: Request filtered page
    Repository->>Repository: Build criteria and cursor range
    Repository->>Mongo: Execute sorted limited query
    Mongo->>Store: Read tenant-scoped documents
    Store-->>Mongo: Matching documents
    Mongo-->>Repository: Ordered page
    Repository-->>Service: Users or invitations
    Service->>Service: Create next cursor from last row
```

## Design Summary

Repository User keeps domain-specific persistence behavior close to the user and invitation document types while preserving a small interface for callers. Its key design choices are stable keyset pagination, explicit handling of incomplete timestamps, quoted case-insensitive search predicates, tenant-compatible query construction, and a conditional atomic update for customer scope. These choices make the repository suitable for administrative lists and invitation workflows where deterministic traversal and access-scope correctness are more important than offset-based convenience.
