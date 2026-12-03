# User Query Repository

The User Query Repository module is the custom MongoDB query layer for user retrieval in the [User Repository](user-repository.md) module. It defines a small read-oriented contract and implements that contract with Spring Data MongoDB's `MongoTemplate`. The implementation supports filtered searches, list filtering, counts, and cursor-style continuation while preserving deterministic ordering and tenant-aware query composition.

The module is distributed within the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact. It does not own the `User` document model or the tenant-scoping infrastructure; instead, it applies user-specific criteria and relies on the surrounding persistence configuration to add tenant restrictions.

## Purpose And Scope

The module has two components:

- `CustomUserRepository`, the interface consumed by higher-level services.
- `CustomUserRepositoryImpl`, the MongoDB implementation that translates filters and continuation positions into `Query`, `Criteria`, and `Sort` objects.

It is deliberately focused on reads. It does not create, update, or delete users, and it does not publish user projections. Those concerns belong to adjacent parts of the User Repository module.

## Architecture Overview

```mermaid
flowchart LR
    Caller["User service or API caller"] --> Contract["CustomUserRepository"]
    Contract --> Implementation["CustomUserRepositoryImpl"]
    Implementation --> Filters["User filters and cursor values"]
    Implementation --> Criteria["MongoDB Criteria"]
    Criteria --> Template["MongoTemplate"]
    Template --> Tenant["Tenant-aware persistence context"]
    Tenant --> Collection["User documents"]
```

`CustomUserRepositoryImpl` is constructed with a `MongoTemplate` through Lombok's required-constructor generation. Each public method builds a query, applies a bounded limit or count operation, logs the generated query at debug level, and delegates execution to the template.

## Repository Contract

The interface exposes four operations:

| Method | Query purpose | Ordering or result behavior |
| --- | --- | --- |
| `findUsersBySearch` | Search using a `UserQueryFilter`. | Descending `createdAt`, then descending `id`; limited result set. |
| `findUsersPage` | List users using statuses, roles, exclusions, and tokenized search. | Cursor-aware ordering by `email`, then `id`. |
| `countUsers` | Count users matching list filters. | Returns a scalar count without pagination. |
| `findUserPageAfter` | Continue a filtered search after a `UserSortKey`. | Same descending `createdAt`, then descending `id` order as the initial search. |

The source contract is available in [CustomUserRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepository.java), and the implementation is available in [CustomUserRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepositoryImpl.java).

## Filtered User Search

### `findUsersBySearch`

`findUsersBySearch` accepts a `UserQueryFilter` and a result limit. The implementation first creates a general query with `buildQuery`, then applies the shared page sort and limit through `pageQuery`.

The filter rules are:

- A non-null status becomes an equality condition on `status`.
- A non-blank email value becomes a case-insensitive match against `email`.
- A non-blank name value becomes a case-insensitive match against either `firstName` or `lastName`.
- A null filter produces an unrestricted query before sorting and limiting.

Search text is passed through `Pattern.quote` before it is used as a regular expression. This makes the supplied value literal search text rather than an expression capable of adding regular-expression operators.

The shared search order is:

```text
createdAt descending, then id descending
```

The identifier is a tie-breaker because timestamps are not guaranteed to be unique. The same order is used by `findUserPageAfter`, allowing a continuation position from one search page to be interpreted consistently on the next request.

## Filtered User Lists

### `findUsersPage`

`findUsersPage` builds list criteria with `listCriteria`. The supported filters are:

- A non-empty set of user statuses, matched with `status in (...)`.
- A non-empty set of roles, matched with `roles in (...)`.
- A non-empty set of identifiers to exclude, matched with `id not in (...)`.
- A free-text search string, split into whitespace-separated tokens.

For each search token, at least one of the following must match:

- `firstName`, case-insensitively.
- `lastName`, case-insensitively.
- `email`, case-insensitively, provided that `status` is not `SELF_DELETED`.

The email restriction prevents a self-deleted user's retained or synthetic email from being returned as an ordinary email search match. Name matching remains available through the first-name and last-name fields.

All list criteria are combined with a single logical `and`. When there are no criteria, the implementation creates an unrestricted `Query`. This shape is intentional: tenant-aware infrastructure can add its own keyed `tenantId` condition alongside the local criteria.

## Cursor Pagination

### Email-and-Identifier Pagination

The list operation orders rows by `(email, id)`. The identifier makes the order deterministic when multiple users have the same email.

The `cursor` is parsed by `UserPageCursor`. If it contains a valid position, `pastPosition` adds a range condition:

- Forward traversal selects rows with an email greater than the cursor email.
- Rows with the same email are selected when their identifier is greater than the cursor identifier.
- Backward traversal reverses both comparisons.

Forward requests fetch ascending by email and identifier. Backward requests fetch descending, nearest-first rows. The caller is expected to reverse a backward page before displaying it so the visible order remains consistent with the forward list.

```mermaid
flowchart TD
    Request["User list request"] --> Parse["Parse cursor"]
    Parse --> Direction{"Forward or backward?"}
    Direction -->|"Forward"| ForwardCriteria["email greater than cursor or same email with greater id"]
    Direction -->|"Backward"| BackwardCriteria["email less than cursor or same email with lesser id"]
    ForwardCriteria --> Ascending["Fetch ascending by email and id"]
    BackwardCriteria --> Descending["Fetch descending by email and id"]
    Ascending --> Page["Return limited page"]
    Descending --> Reverse["Caller reverses page for display"]
    Reverse --> Page
```

### Creation-Time Pagination

`findUserPageAfter` continues the search ordered by `(createdAt desc, id desc)`. The continuation predicate is dependent on whether the cursor has a creation timestamp:

1. **Dated cursor:** select users with an older `createdAt`, users with the same timestamp and a lower `id`, or users whose `createdAt` is missing.
2. **Undated cursor:** select only users with a missing `createdAt` and a lower `id`.
3. **Tie handling:** always use `id` when timestamps are equal.

MongoDB range comparisons do not treat a missing field as an ordinary timestamp value. The explicit `createdAt is null` branch therefore makes legacy undated records reachable after dated records and keeps continuation behavior deterministic within the undated group.

```mermaid
flowchart TD
    Cursor["UserSortKey cursor"] --> HasDate{"Has createdAt?"}
    HasDate -->|"Yes"| Dated["Older createdAt, same date with lower id, or missing createdAt"]
    HasDate -->|"No"| Undated["Missing createdAt with lower id"]
    Dated --> Sort["Sort by createdAt descending and id descending"]
    Undated --> Sort
    Sort --> Limit["Apply page limit"]
```

## Counting Behavior

`countUsers` reuses `listCriteria`, converts the criteria with `toQuery`, and calls `mongoTemplate.count` for `User.class`. It does not apply the email-and-identifier sort or a page limit because the result is a total count.

Reusing the same criteria builder is important for callers that display a list together with its total. Status, role, exclusion, and tokenized-search semantics remain aligned between the page query and the count query.

## Query Construction Details

The implementation centralizes MongoDB field names as constants:

| Constant | MongoDB field | Usage |
| --- | --- | --- |
| `FIELD_EMAIL` | `email` | Search and list cursor ordering. |
| `FIELD_FIRST_NAME` | `firstName` | Name search. |
| `FIELD_LAST_NAME` | `lastName` | Name search. |
| `FIELD_STATUS` | `status` | Status filtering and self-deleted exclusion. |
| `FIELD_ROLES` | `roles` | Role filtering. |
| `FIELD_CREATED_AT` | `createdAt` | Search continuation ordering. |
| `FIELD_ID` | `id` | Tie-breaking, cursor comparisons, and exclusions. |

The implementation uses the case-insensitive regular-expression flag for text matching. It quotes all filter text before constructing regex criteria, which protects the query semantics from regex metacharacters in user input. The repository does not itself add a tenant criterion; the surrounding tenant-aware template or persistence layer is responsible for that boundary.

## Component Interaction

```mermaid
sequenceDiagram
    participant Service as "User service"
    participant Repo as "CustomUserRepository"
    participant Impl as "CustomUserRepositoryImpl"
    participant Mongo as "MongoTemplate"
    participant Store as "Tenant-scoped user collection"

    Service->>Repo: Request users with filter and limit
    Repo->>Impl: Dispatch repository operation
    Impl->>Impl: Build criteria, cursor predicate, and sort
    Impl->>Mongo: Execute query or count
    Mongo->>Store: Apply local criteria and tenant scope
    Store-->>Mongo: Users or count
    Mongo-->>Impl: Query result
    Impl-->>Service: Bounded page or count
```

## Data And Consistency Invariants

- **Deterministic order:** Search pages use `createdAt` and `id`; list pages use `email` and `id`.
- **Cursor compatibility:** A continuation cursor is meaningful only with the filter, ordering, and direction that produced it.
- **Legacy timestamp support:** Missing `createdAt` values are handled explicitly rather than being left to MongoDB's implicit comparison behavior.
- **Literal search:** Search values are quoted before case-insensitive regex criteria are created.
- **Self-deleted privacy behavior:** List email search excludes users with `SELF_DELETED` status.
- **Tenant boundary:** Local criteria remain compatible with a separate tenant criterion supplied by the persistence context.
- **Bounded reads:** Search methods apply the caller-provided limit through the query.

## Operational Guidance

Callers should use a positive, bounded limit and preserve the cursor with the exact filter and sort direction used to create it. Reusing a cursor after changing filters can skip records or return overlapping records because the cursor identifies a position in a particular ordered result set.

The implementation logs generated MongoDB queries at debug level. Query logging is useful for diagnosing filter and pagination behavior, but it can expose search values. Production logging policies should account for that possibility.

The repository assumes that the relevant user fields are mapped by the `User` document model and that the surrounding persistence configuration supplies tenant isolation. Changes to field names, cursor serialization, status semantics, or tenant query composition should therefore be reviewed together with the adjacent User Repository and MongoDB modules.

## Module Relationships

The User Query Repository is a child of the [User Repository](user-repository.md). Its responsibilities stop at user reads; invitation-specific queries and user publication metadata remain sibling responsibilities in that parent module.

At runtime, the module is part of `com.openframe.oss:openframe-data-mongo-sync`, published at version `7.3.41` in the indexed repository state. The artifact is consumed by OpenFrame services, including the OpenFrame OSS Tenant repository, which uses the library's MongoDB persistence capabilities.

## Source Reference

- [CustomUserRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepository.java)
- [CustomUserRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomUserRepositoryImpl.java)
