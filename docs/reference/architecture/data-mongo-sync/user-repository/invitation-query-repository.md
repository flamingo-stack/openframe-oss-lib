# Invitation Query Repository

The Invitation Query Repository module provides the custom MongoDB read operations used to list and count open user invitations. It is part of the synchronous MongoDB data-access layer and focuses on predictable, cursor-based pagination over pending invitations.

The module contains an interface and its Spring Data MongoDB implementation:

- [`CustomInvitationRepository`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepository.java) defines the query contract.
- [`CustomInvitationRepositoryImpl`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepositoryImpl.java) builds and executes MongoDB queries through `MongoTemplate`.

For the surrounding user repository context, see the verified [User Repository](user-repository.md) and [User Query Repository](user-query-repository.md) documentation.

## Module Role

The Invitation Query Repository is a specialized repository fragment for the invitation collection. It does not create invitations or change invitation state. Instead, it supports two read use cases:

1. Retrieve one page of pending invitations with optional expiry, role, and email-search filters.
2. Count all pending invitations matching the same filters.

The implementation uses a stable compound ordering of `createdAt` followed by MongoDB `_id`. The ordering allows a caller to move through results with an `InvitationPageCursor`, including rows whose `createdAt` value is missing.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Invitation Query Caller"] --> Contract["CustomInvitationRepository"]
    Contract --> Implementation["CustomInvitationRepositoryImpl"]
    Implementation --> Filter["InvitationListFilter"]
    Implementation --> Cursor["InvitationPageCursor"]
    Implementation --> MongoTemplate["MongoTemplate"]
    MongoTemplate --> MongoDB["MongoDB Invitation Collection"]
    MongoDB --> Invitation["Invitation Documents"]
```

The caller supplies the filter, the reference time used for expiry evaluation, an optional cursor, a direction flag, and a page size. The implementation translates those values into a MongoDB `Query`, applies the appropriate sort, and delegates execution to `MongoTemplate`.

## Components

### Custom Invitation Repository

`CustomInvitationRepository` is the public repository-fragment contract. It exposes the following operations:

- `findOpenInvitationsPage(InvitationListFilter filter, Instant now, String cursor, boolean backward, int limit)` returns a page of `Invitation` documents.
- `countOpenInvitations(InvitationListFilter filter, Instant now)` returns the number of matching documents.

The interface documents the pagination semantics: results represent pending invitations, are ordered by `(createdAt desc, _id desc)`, and use the supplied `Instant` to decide whether an invitation is expired. Backward traversal returns rows before the cursor in nearest-first order so that the caller can reverse the page for display.

### Custom Invitation Repository Implementation

`CustomInvitationRepositoryImpl` is a Lombok-required-arguments Spring component implementation with one dependency, `MongoTemplate`. It owns the query construction details:

- Field names are centralized as constants, including `_id`, `email`, `status`, `expiresAt`, `roles`, and `createdAt`.
- Common filters are assembled by `listCriteria`.
- Cursor positioning is added by `pastPosition`.
- Missing-date behavior is handled by `restOfUndatedGroup`.
- Debug logging records the generated MongoDB query before page execution.

The implementation returns domain `Invitation` objects directly from MongoDB and does not map them into a separate projection in the supplied code.

## Query Criteria

Every list and count query begins with the same base predicate:

```text
status = PENDING
```

Optional predicates are appended as follows:

| Filter | MongoDB condition | Behavior |
|---|---|---|
| `expired = true` | `expiresAt < now` | Includes invitations already expired at the supplied instant. |
| `expired = false` | `expiresAt >= now` | Includes invitations not yet expired at the supplied instant. |
| `expired = null` | No expiry predicate | Includes both expired and non-expired pending invitations. |
| Non-empty `roles` | `roles IN filter.roles` | Includes invitations having at least one requested role value. |
| Non-blank `search` | Case-insensitive regex against `email` | Searches for the trimmed search text as a literal pattern. |

The email search uses `Pattern.quote`, so regular-expression metacharacters in the input are treated literally rather than as operators. The query also uses the case-insensitive regular-expression flag.

The same filter builder is used by both page retrieval and counting. This keeps the count aligned with the result set, apart from pagination constraints, which are applied only to page retrieval.

## Sorting And Pagination

### Forward Traversal

Normal traversal uses descending order for both sort keys:

```text
createdAt DESC, _id DESC
```

When a cursor is present, the implementation adds rows after that cursor in the descending sequence:

- rows with a smaller `createdAt`, or
- rows with the same `createdAt` and a smaller `_id`, or
- undated rows when the cursor itself has a non-null `createdAt`.

The result is limited to the requested `limit`.

### Backward Traversal

When `backward` is true, the implementation switches the database fetch direction to ascending order:

```text
createdAt ASC, _id ASC
```

It then selects rows before the cursor in the logical descending ordering. For a dated cursor, this means rows with a larger `createdAt`, or rows with the same timestamp and a larger `_id`. The repository intentionally returns the nearest preceding rows first. The interface contract places responsibility on the caller to reverse that page before presenting it in normal display order.

This fetch-then-reverse approach lets MongoDB use one straightforward ascending query for the backward window while preserving the externally expected descending invitation order after the caller normalizes the page.

### Cursor Tie-Breaking

`createdAt` alone is not sufficient for stable pagination because multiple invitations may share the same timestamp. `_id` is therefore used as the unique tie-breaker. The cursor position is interpreted as a pair containing the cursor's creation timestamp and identifier.

The supplied code delegates cursor-string decoding to `InvitationPageCursor.parse`. The repository only applies the parsed position; encoding and validation rules belong to that cursor type and are not defined in this module.

### Missing Creation Dates

The implementation explicitly accounts for documents without `createdAt`:

- In descending MongoDB order, an absent `createdAt` is treated as sorting after dated values.
- In ascending MongoDB order, an absent `createdAt` is treated as sorting before dated values.
- A cursor in the undated group uses `_id` to continue through that group.
- A backward query from an undated cursor includes the remaining undated rows after the cursor and excludes dated rows from that backward window.
- A backward query from a dated cursor can include the undated group because it lies after all dated rows in descending order.

These explicit predicates prevent rows with null or missing timestamps from being skipped or duplicated at page boundaries.

## Data Flow

```mermaid
flowchart TD
    Start["List invitation request"] --> Inputs["Filter, now, cursor, direction, limit"]
    Inputs --> BaseCriteria["Add status PENDING"]
    BaseCriteria --> OptionalCriteria["Add expiry, roles, and email criteria"]
    OptionalCriteria --> CursorCheck{"Cursor supplied?"}
    CursorCheck -->|"No"| SortSelection["Select fetch sort direction"]
    CursorCheck -->|"Yes"| ParseCursor["Parse InvitationPageCursor"]
    ParseCursor --> PositionCriteria["Add position criteria"]
    PositionCriteria --> SortSelection
    SortSelection --> BuildQuery["Build MongoDB Query"]
    BuildQuery --> Execute["MongoTemplate.find"]
    Execute --> Results["Return Invitation page"]
```

Counting follows the same path through the common criteria, but omits cursor positioning, sorting, and the page limit:

```mermaid
flowchart LR
    CountRequest["Count invitation request"] --> Criteria["Build common criteria"]
    Criteria --> CountQuery["Create count Query"]
    CountQuery --> MongoTemplate["MongoTemplate.count"]
    MongoTemplate --> Count["Return matching document count"]
```

## Component Interaction

```mermaid
sequenceDiagram
    participant Caller as Invitation Query Caller
    participant Repository as CustomInvitationRepositoryImpl
    participant Cursor as InvitationPageCursor
    participant Mongo as MongoTemplate
    participant Store as MongoDB
    Caller->>Repository: findOpenInvitationsPage(filter, now, cursor, backward, limit)
    Repository->>Cursor: parse(cursor)
    Cursor-->>Repository: Optional cursor position
    Repository->>Repository: Build criteria, position predicate, sort, and limit
    Repository->>Mongo: find(query, Invitation.class)
    Mongo->>Store: Execute invitation query
    Store-->>Mongo: Matching documents
    Mongo-->>Repository: Invitation list
    Repository-->>Caller: Page of invitations
```

## Query Construction Details

The page method determines the fetch direction with `fetchDescending = !backward`. It then:

1. Builds the common criteria list.
2. Parses the cursor when one is supplied.
3. Adds a position predicate appropriate to the fetch direction.
4. Sorts by `createdAt` and `_id` in the selected direction.
5. Applies the caller-provided limit.
6. Executes `mongoTemplate.find` for `Invitation.class`.

The count method builds the common criteria and executes `mongoTemplate.count` for `Invitation.class`. It does not apply the cursor, direction, or limit, making it suitable for a total-count value associated with the active filters.

## Operational Considerations

### Reference Time

Expiry is evaluated against the `now` argument rather than the database server clock. Callers should use a consistent instant for the page and count operations associated with one request, especially when an invitation can cross its expiry boundary during request processing.

### Stable Page Boundaries

Clients should retain the cursor returned or constructed by the surrounding pagination layer and use it consistently with the same filter set. Changing filters while reusing a cursor can produce an unintuitive page boundary because the cursor identifies a position in the previous result set.

### Page Reversal

Backward results are intentionally returned in nearest-first fetch order. A caller that renders pages in the module's canonical descending order must reverse the returned list before display or response serialization.

### Search Behavior

The email search is a literal, case-insensitive substring-style regular-expression query. The implementation trims surrounding whitespace and safely quotes the resulting value. Search performance depends on the MongoDB schema and query plan; the repository does not add an index hint or enforce a particular index.

### Logging

The implementation emits the generated query at debug level. This is useful for diagnosing filter, cursor, sort, and limit behavior without changing the repository contract. Production logging configuration should account for the possibility that query criteria contain user-provided email search text.

## Boundaries And Non-Responsibilities

The Invitation Query Repository does not define:

- The `Invitation` document schema.
- The representation or encoding of `InvitationPageCursor`.
- The fields and validation rules of `InvitationListFilter`.
- Invitation creation, update, acceptance, or cancellation workflows.
- HTTP, GraphQL, or messaging endpoints.
- Transaction orchestration or authorization policy.

Those concerns belong to the surrounding data, service, and API layers. This module's responsibility is limited to translating the repository contract into MongoDB reads.

## Source Reference

- [CustomInvitationRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepository.java)
- [CustomInvitationRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/CustomInvitationRepositoryImpl.java)
