# Ticket Repository Operations

The Ticket Repository Operations module provides the MongoDB-specific query, pagination, aggregation, mutation, activity-stamping, and deduplication operations used by the ticket persistence layer. It is implemented in `openframe-data-mongo-sync` and is tenant-aware by design.

The module has two core types:

- `TicketRepositoryOperations` defines the repository contract consumed by ticket services.
- `TicketRepositoryOperationsImpl` implements that contract with Spring Data MongoDB queries, updates, aggregations, and optional outbox publication.

The implementation is active only when `openframe.tenant-isolation.enabled` is set to `true`.

## Module Scope

Ticket Repository Operations is a focused extension point for operations that do not fit a simple Spring Data repository method. Its responsibilities include:

- Translating `TicketQueryFilter` and related request context into MongoDB criteria.
- Applying device or client visibility rules through `ClientOwnerScope`.
- Providing stable, bidirectional keyset pagination.
- Counting tickets and calculating resolution metrics.
- Moving tickets between statuses and reassigning status groups.
- Maintaining denormalized ticket names when related entities are renamed.
- Updating requester references after profile changes or removal.
- Stamping message activity without changing the ticket's ordinary modification timestamp.
- Tracking repeated events using an active deduplication key.
- Publishing title changes through an optional outbox publisher when publishing support is available.

It does not define HTTP or GraphQL endpoints, ticket DTOs, or ticket lifecycle policies. Those concerns belong to higher-level API and service modules.

## Architecture Overview

The module sits between ticket-facing services and the tenant-aware MongoDB infrastructure. The interface isolates callers from query construction and update details, while the implementation centralizes consistency rules for ticket documents.

```mermaid
flowchart LR
    TicketServices["Ticket Services"] --> Operations["Ticket Repository Operations"]
    Operations --> Implementation["Ticket Repository Operations Implementation"]
    Implementation --> TenantSupport["Tenant Aware Repository Support"]
    Implementation --> MongoTemplate["Tenant Aware Mongo Template"]
    MongoTemplate --> TicketCollection["Tenant Scoped Ticket Collection"]
    Implementation --> CursorTypes["Cursor Position and Keyset Cursor"]
    Implementation --> TicketFilters["Ticket Query Filter and Activity Criteria"]
    Implementation --> OptionalPublisher["Optional Outbox Publisher"]
    OptionalPublisher --> TicketProjection["Ticket Aggregate Publication"]
```

The implementation uses the `openframe-data-mongo-sync` artifact, published by OpenFrame OSS Library as `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41` in the repository ecosystem metadata.

## Core Components

### Ticket Repository Operations

`TicketRepositoryOperations` is the public contract. It groups operations by behavior rather than exposing MongoDB implementation details.

#### Query and Pagination Operations

- `buildTicketQuery(filter)` creates a query from a filter with no search text, ID restriction, or owner scope.
- `buildTicketQuery(filter, search, restrictToTicketIds, ownerScope)` combines ordinary filters with text search, an explicit ID allowlist, and visibility restrictions.
- `findTicketsWithCursor(query, position, backward, limit, sortField, sortDirection)` retrieves a page using a keyset anchor.
- `keysetCursor(ticket, sortField, sortDirection)` creates the cursor for a returned ticket.
- `isSortableField(field)` validates a requested sort field.
- `getDefaultSortField()` returns `_id`.

#### Counting and Metrics

- `countTickets(query)` counts tickets matching an already-built query.
- `countTicketsByStatusKind()` groups tenant tickets by `statusKind`.
- `countTicketsByStatusId()` groups tenant tickets by `statusId`.
- `getTotalCount()` counts all tickets in the current tenant.
- `getAverageResolutionTimeMs()` calculates the average difference between `resolvedAt` and `createdAt` for resolvable tickets.

#### Status and Ticket Updates

- `reassignTicketsToStatus(...)` updates every ticket in a source status.
- `moveFromStatus(...)` conditionally moves one ticket only when it still has the expected source status.
- `findAuditFieldsByStatusId(...)` retrieves a small projection used for status-related audit work.
- `updateTitle(...)` updates a title and its ordinary update timestamp.
- `updatePendingApproval(...)` changes the pending-approval flag without advancing the optimistic-lock version.

#### Denormalized Reference Maintenance

The following methods update copied display values after a referenced entity changes:

- `updateAssignedName(...)`
- `updateResolvedByName(...)`
- `updateOrganizationName(...)`
- `updateDeviceHostname(...)`

Requester maintenance is handled by:

- `moveRequester(...)`, which changes the requester profile ID for a set of tickets.
- `keepRemovedRequester(...)`, which preserves the removed requester's name and optionally phone number.
- `countByRequesters(...)`, which counts tickets associated with requester profile IDs.

#### Activity and Deduplication

- `updateLastActivityAt(...)` stamps message activity.
- `updateActivityAndAwaiting(...)` stamps activity and sets or clears `awaitingClientSince` in the same write.
- `recordRepeat(...)` increments the repeat count for the open ticket holding a deduplication key.
- `isDedupKeyHeldByAnotherOpenTicket(...)` checks whether another open ticket owns that key.
- `updateLastRepeatDigest(...)` performs a compare-and-set update for the repeat digest.

## Query Construction

### Standard Filter Criteria

When a `TicketQueryFilter` is present, the implementation adds criteria for the following ticket fields when the corresponding filter values are non-empty:

- Ticket number
- Status ID and status kind
- Organization ID
- Assignee ID and unassigned state
- Device ID
- Requester profile ID
- Creation source
- Ticket type
- User escalation state
- Pending approval state
- External system and external ID
- Deduplication key

Date filters use a half-open interval for creation time: `createdAt >= from` and `createdAt < to`. An `updatedFrom` filter matches either `updatedAt` or `lastActivityAt`, because a message changes activity without redefining the ordinary ticket update timestamp.

### Legacy Ticket Types

Tickets written before `TicketType` existed have no value in the `type` field. When a query requests `SUPPORT_REQUEST`, the implementation also matches a missing or null type so older support tickets remain visible.

### Assignee and Flag Semantics

When `unassigned` is true, the assignee criterion includes both the requested assignee IDs and null. MongoDB's inclusion behavior therefore covers stored null values and missing fields.

Boolean filters use compatibility semantics:

- A true filter requires the field to equal true.
- A false filter excludes only true values, allowing missing fields to behave as false for older documents.

This behavior is used for fields such as `escalatedByUser` and `hasPendingApproval`.

### Text Search

Search text is trimmed and matched case-insensitively against these fields:

- `title`
- `deviceHostname`
- `organizationName`
- `assignedName`

The trimmed text is escaped with `Pattern.quote`, so user input is treated as literal text rather than an arbitrary regular expression. If the input contains only digits and fits in an integer, the query also matches `ticketNumber` exactly.

### Activity Filters

Activity filtering supports stale, active, and awaiting-external states.

- Stale tickets have an activity timestamp older than the applicable cutoff.
- Active tickets have an activity timestamp at or after the applicable cutoff.
- Tickets without `lastActivityAt` fall back to `createdAt` for stale and active evaluation.
- Status-specific cutoffs take precedence over a default cutoff.
- `awaitingClientSince != null` identifies tickets waiting for the client.

Multiple activity clauses are combined with an OR, so a ticket matching any selected activity condition is returned.

## Visibility and Tenant Scoping

All implementation behavior is built on `TenantAwareRepositorySupport` and `TenantAwareMongoTemplate`. Aggregate and total-count operations explicitly include `tenantCriteria()`. Ordinary ticket queries additionally apply the supplied `ClientOwnerScope` when one is provided.

The owner scope has two branches:

1. **Owner-only scope** limits results to the owner machine and, when available, the owner organization. An organization-less ticket can still match through the null organization compatibility value.
2. **Owner and linked requester scope** combines the owner branch with an email-created ticket branch whose requester account ID is linked to the client. The owner branch can also be constrained by `organizationAssignedAt`, preventing tickets created before the organization assignment cutoff from appearing.

The visibility union is combined with activity, update, and search criteria as a single logical group. This avoids accidentally allowing a search or activity clause to bypass the owner restriction.

```mermaid
flowchart TD
    FilterInput["Ticket Filter"] --> BaseCriteria["Base Ticket Criteria"]
    OwnerInput["Client Owner Scope"] --> OwnerBranch["Owner Machine and Organization"]
    OwnerInput --> EmailBranch["Linked Requester Email"]
    OwnerBranch --> Visibility["Visibility Union"]
    EmailBranch --> Visibility
    SearchInput["Search Text"] --> SearchCriteria["Literal Text and Ticket Number Criteria"]
    ActivityInput["Activity Criteria"] --> ActivityCriteria["Active, Stale, or Awaiting Client"]
    BaseCriteria --> Combined["Combined Mongo Query"]
    Visibility --> Combined
    SearchCriteria --> Combined
    ActivityCriteria --> Combined
    Combined --> TenantTickets["Tenant Scoped Tickets"]
```

## Keyset Pagination

The implementation uses keyset pagination instead of skip-based pagination. This keeps page traversal stable and avoids the cost of scanning skipped records as the result set grows.

The default sort is `_id`. Other supported sort fields are:

- `ticketNumber`
- `statusKind`
- `organizationName`
- `assignedName`
- `deviceHostname`
- `createdAt`
- `updatedAt`
- `resolvedAt`
- `lastActivityAt`
- `order`

Every sort uses `_id` as a tie-breaker. A cursor therefore contains the selected sort value, the direction, and the ticket ID. For a row that has disappeared, a row-ID cursor can still be reconstructed for `_id`; a missing row sorted by `createdAt` falls back to an ID anchor, while unsupported missing-row cases raise `InvalidCursorException`.

Forward and backward traversal are implemented by reversing the fetch direction as needed. The returned query always receives a limit and an explicit sort.

### Cursor Validation

The implementation rejects:

- Unrecognized cursor positions.
- Cursors whose sort field or direction does not match the requested page.
- Invalid MongoDB object IDs.
- Invalid numeric cursor values for `ticketNumber`.
- Unsupported missing-row anchors.

When a base query already contains an `$and`, `$or`, or other potentially conflicting query keys, the cursor bound is merged by constructing a `BasicQuery` and appending the cursor condition to `$and`. This avoids overwriting existing query criteria.

```mermaid
sequenceDiagram
    participant Service as Ticket Service
    participant Repo as Repository Operations
    participant Mongo as MongoDB
    Service->>Repo: Request page with cursor, sort, direction, and limit
    Repo->>Repo: Validate cursor and derive keyset anchor
    Repo->>Repo: Add anchor and ID tie-breaker to query
    Repo->>Mongo: Execute bounded sorted query
    Mongo-->>Repo: Return ticket page
    Repo->>Repo: Build cursor from final ticket
    Repo-->>Service: Return tickets and next cursor
```

## Aggregations and Read Projections

### Status Counts

`countTicketsByStatusKind()` groups tenant-scoped tickets by `statusKind`. Unknown persisted enum values are logged and skipped rather than preventing the complete count map from being returned.

`countTicketsByStatusId()` groups by `statusId` and returns a string-to-count map. Documents with a null status ID are not added to the result.

### Resolution Time

`getAverageResolutionTimeMs()` considers only documents with both `createdAt` and `resolvedAt`. It projects the date difference, averages the resulting values, and returns the numeric result as milliseconds. If no qualifying tickets exist, it returns `Optional.empty()`.

### Audit Projection

`findAuditFieldsByStatusId()` uses the primary read preference and includes only the fields needed for status audit handling:

- Title
- Ticket number
- Organization ID
- Device ID
- Status ID
- Status kind

## Status Transitions

`reassignTicketsToStatus()` performs a multi-document update for every ticket with the source status. `moveFromStatus()` performs a find-and-modify for one ticket and includes the source status in the predicate, making the operation conditional and safe against a concurrent transition.

Both operations update:

- `statusId`
- `statusKind`
- `updatedAt`

The single-ticket operation returns the projected ticket when a matching source state exists and returns empty when the ticket is absent or has already moved.

## Denormalized Field Synchronization

Tickets cache names and hostnames to make list and search queries efficient. The synchronization methods update only documents whose copied value differs from the new value. The source identity is part of each predicate, preventing unrelated tickets from being modified.

The update is passed to MongoDB with `Ticket.class`. This preserves Spring Data's version handling for these reference-maintenance writes, so a stale full-ticket save can still detect a conflicting change.

Requester operations are multi-document updates scoped by `requesterPerson.profileId`:

- `moveRequester` changes the profile ID.
- `keepRemovedRequester` stores the final name and either stores or unsets the phone number.
- `countByRequesters` reports the affected population before a migration or removal operation.

## Targeted Activity Updates

Message activity is intentionally separate from ordinary ticket edits. `updateLastActivityAt` and `updateActivityAndAwaiting` use targeted `findAndModify` updates and return the newly stamped ticket.

The updates explicitly increment `version` by zero. This prevents Spring Data from treating a chat message or activity stamp as a versioned ticket edit. Consequently, a message does not cause an unrelated technician edit to fail optimistic locking, and `updatedAt` remains a signal for ticket changes rather than message traffic.

`updateActivityAndAwaiting` uses the same write to either set `awaitingClientSince` or remove it when the client has answered.

## Title Updates and Outbox Publication

`updateTitle` changes `title` and sets `updatedAt`. When either the optional `OutboxPublisher` or `TicketAggregateSpec` is unavailable, the implementation performs the write directly.

When both are available, the write is supplied to `publishChanged`, allowing the title change to reach downstream projections through the outbox path. If a concurrent ticket save causes `OptimisticLockingFailureException`, the implementation retries the plain title write because applying the same `$set` again is safe.

This conditional integration lets the repository operate in deployments without publishing infrastructure while preserving projection consistency when publishing is enabled.

## Repeat and Deduplication Handling

The deduplication operations target only a ticket that satisfies all of these conditions:

- `dedupKey` equals the requested key.
- `dedupKeyActive` is true.
- `statusKind` belongs to `TicketStatusKind.OPEN_KINDS`.

`recordRepeat` atomically increments `repeatCount` and stamps both `lastRepeatAt` and `lastActivityAt`. It returns the updated ticket so callers can broadcast the resulting status and timing state.

`isDedupKeyHeldByAnotherOpenTicket` excludes the supplied ticket ID and checks whether another active open ticket owns the key. `updateLastRepeatDigest` uses an expected digest in its query, providing compare-and-set behavior: only the first writer that still sees the expected digest succeeds.

Repeat updates also preserve the ticket version by using the same zero-increment strategy as activity updates. An alert storm therefore does not cause unrelated ticket edits to fail optimistic locking.

```mermaid
flowchart TD
    Event["Incoming Event"] --> CheckOwner["Check Active Open Dedup Key"]
    CheckOwner -->|"Held by Another Ticket"| Existing["Use Existing Ticket"]
    CheckOwner -->|"Held by This Ticket"| Repeat["Increment Repeat and Stamp Activity"]
    CheckOwner -->|"Not Held"| CreatePath["Allow Ticket Creation Path"]
    Repeat --> Digest["Compare and Set Repeat Digest"]
    Digest --> Broadcast["Broadcast Updated Ticket State"]
```

## Consistency and Failure Behavior

The implementation uses different write strategies according to the meaning of the change:

- Ordinary ticket edits such as title and status changes update `updatedAt` and participate in normal ticket versioning where applicable.
- Derived flags, activity timestamps, and repeat counters use targeted updates that preserve the version.
- Conditional status movement includes the expected source status in the query.
- Digest replacement includes the expected previous digest.
- Cursor parsing fails fast with `InvalidCursorException` for malformed or incompatible input.
- Unknown persisted status-kind values are logged and omitted from the status-kind count map.
- Optional outbox dependencies are resolved through `ObjectProvider`, so the repository can function without those beans.

## Testing and Integration Touchpoints

The code graph identifies the following tests as importing or integrating with the repository contract or implementation:

- `openframe-api-lib/src/test/java/com/openframe/api/service/ticket/TicketServicePaginationTest.java`
- `openframe-api-lib/src/test/java/com/openframe/api/service/TicketQueryServiceTest.java`
- `openframe-api-service-core/src/test/java/com/openframe/api/integration/service/TicketDedupAuditIT.java`
- `openframe-api-service-core/src/test/java/com/openframe/api/integration/support/CustomerScopeIntegrationTestApplication.java`

These touchpoints indicate that pagination, ticket querying, customer visibility, and deduplication audit behavior are important integration surfaces for this module.

## Operational Considerations

When changing this module, preserve the following invariants:

1. Keep tenant criteria on every unrestricted count, aggregation, and lookup path.
2. Do not allow search or activity criteria to bypass `ClientOwnerScope`.
3. Keep `_id` as the final pagination tie-breaker for every sortable field.
4. Preserve the distinction between `updatedAt` and `lastActivityAt`.
5. Use targeted, version-neutral updates for message activity and repeat handling.
6. Retain legacy handling for missing ticket types and missing boolean fields.
7. Keep deduplication queries aligned with active open-ticket ownership.
8. Treat cursor parsing and sort compatibility as input validation, not best-effort behavior.
9. Preserve the outbox path for title changes when publishing beans are available.
10. Verify affected pagination, customer-scope, and deduplication tests after changing query or update semantics.

## Source Files

The module is implemented by these files in the OpenFrame OSS Library repository:

- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperations.java`
- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperationsImpl.java`
