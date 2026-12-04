# Ticket Repository

The Ticket Repository module is the tenant-aware MongoDB persistence boundary for ticket records in OpenFrame. It combines query construction, keyset pagination, ticket statistics, status transitions, denormalized-field maintenance, activity tracking, and ticket publication metadata behind a focused repository contract.

The module is implemented in `openframe-data-mongo-sync` and is enabled only when `openframe.tenant-isolation.enabled` is set to `true`. It relies on the shared tenant-aware MongoDB infrastructure and operates on the `Ticket` document model supplied by the data layer.

## Module Contents

| Component | Responsibility |
| --- | --- |
| `TicketRepositoryOperations` | Defines the ticket query, pagination, reporting, transition, synchronization, and activity-stamping contract. |
| `TicketRepositoryOperationsImpl` | Implements the contract with Spring Data MongoDB queries, aggregations, targeted updates, tenant criteria, and cursor handling. |
| `TicketAggregateSpec` | Describes the ticket aggregate for event publication and connects ticket changes to projections. |
| `TimeEntryTicketView` | Stores the ticket fields reconciled by the time-entry projection. |

Source files:

- [`TicketRepositoryOperations.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperations.java)
- [`TicketRepositoryOperationsImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperationsImpl.java)
- [`TicketAggregateSpec.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/publishing/TicketAggregateSpec.java)
- [`TimeEntryTicketView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/publishing/TimeEntryTicketView.java)

## Architecture Overview

The repository separates read composition, persistence operations, and publication metadata while sharing tenant-aware MongoDB access. Query callers provide filters and optional scope constraints; the implementation translates them into MongoDB criteria. Writes use either targeted updates or aggregate publication, depending on whether the change is a user-visible aggregate mutation or an operational field stamp.

```mermaid
flowchart LR
    Caller["Ticket Service or API Caller"] --> Contract["Ticket Repository Operations"]
    Contract --> Impl["Ticket Repository Operations Implementation"]
    Impl --> TenantSupport["Tenant-Aware Repository Support"]
    TenantSupport --> Mongo["Tenant-Aware Mongo Template"]
    Mongo --> Tickets[("Ticket Documents")]
    Impl --> Stats["Mongo Aggregations"]
    Stats --> Tickets
    Impl --> Publisher["Outbox Publisher"]
    Publisher --> Aggregate["Ticket Aggregate Specification"]
    Aggregate --> Projection["Time-Entry Projection"]
    Projection --> View[("Time-Entry Ticket View")]
```

## Runtime Conditions and Tenant Isolation

`TicketRepositoryOperationsImpl` extends `TenantAwareRepositorySupport`, so tenant criteria are applied through the shared repository infrastructure for tenant-bound operations. The implementation is conditionally registered only when tenant isolation is enabled. This prevents the repository fragment from being active in an application configuration that has not opted into the tenant-aware data path.

Owner-scoped reads add a second layer of visibility control for agent principals:

- The ticket owner machine must match the requested machine.
- If an owner organization is supplied, the ticket organization may match it or remain `null` for tickets created before the organization snapshot was backfilled.
- The effective creation-time lower bound is the later of the requested filter lower bound and the organization assignment timestamp.
- An unrestricted owner scope, represented by `null`, is intended for administrative queries.

```mermaid
flowchart TD
    Request["Ticket Query Request"] --> Tenant["Apply Tenant Criteria"]
    Tenant --> Owner{{"Owner Scope Present?"}}
    Owner -->|"No"| Filters["Apply Query Filters"]
    Owner -->|"Yes"| Machine["Match Owner Machine"]
    Machine --> Organization["Match Organization or Null Snapshot"]
    Organization --> Cutoff["Use Latest Creation-Time Cutoff"]
    Cutoff --> Filters
    Filters --> Search{{"Search Text Present?"}}
    Search -->|"No"| Results["Execute Query"]
    Search -->|"Yes"| Alternatives["Match Ticket Fields or Number"]
    Alternatives --> Results
```

## Query Construction

`buildTicketQuery` creates a Spring Data MongoDB `Query` from four inputs: a `TicketQueryFilter`, free-text search, an optional allow-list of ticket IDs, and an optional `ClientOwnerScope`.

### Structured Filters

When present, filter lists are translated into `in` criteria for ticket number, status ID, status kind, organization ID, assignee ID, device ID, and creation source. Boolean flags are handled explicitly:

- `escalatedByUser = true` requires the field to be `true`.
- `escalatedByUser = false` matches false values and documents where the field is absent.
- `hasPendingApproval` follows the same compatibility behavior for older documents.

Creation-time ranges use an inclusive lower bound and an exclusive upper bound. This makes adjacent time windows composable without overlapping boundary records.

### Activity Filters

Activity criteria support stale tickets, active tickets, and tickets awaiting an external response. Status-specific stale cutoffs are grouped by timestamp so the generated query can combine statuses sharing the same cutoff. Tickets without `lastActivityAt` fall back to `createdAt` when comparing activity thresholds.

- Stale: `lastActivityAt` is before the cutoff, or activity is missing and `createdAt` is before it.
- Active: `lastActivityAt` is at or after the cutoff, or activity is missing and `createdAt` is at or after it.
- Awaiting external: `awaitingClientSince` is present.

### Text Search

Free-text search is trimmed and escaped with `Pattern.quote`, then compared case-insensitively against:

- Ticket title
- Device hostname
- Organization name
- Assigned user name

A search consisting only of digits is also parsed as an integer ticket number when possible. Invalid or overflowing numeric input remains a text search and does not fail query construction.

## Cursor Pagination and Sorting

The repository uses keyset pagination rather than offset pagination. `findTicketsWithCursor` accepts a base query, a cursor position, direction, page size, sort field, and sort direction. Every sort is stabilized with `_id` as a tie-breaker, which keeps pages deterministic when multiple tickets share the same primary sort value.

Supported sortable fields are:

- `_id`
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

The default sort field is `_id`. Sort direction defaults to ascending unless the caller requests `DESC`.

The cursor implementation handles several edge cases:

- A keyset cursor must use the same sort field and direction as the request.
- A row-ID cursor is converted into a keyset anchor by loading the row when the sort field is not `_id`.
- A missing anchor row can fall back to an ID anchor for `createdAt`; other unsupported cases raise `InvalidCursorException`.
- Null sort values are treated as a distinct group, with `_id` resolving ties inside that group.
- Invalid MongoDB object IDs and unrecognized cursor types raise `InvalidCursorException`.
- Cursor criteria are merged under `$and` instead of adding duplicate top-level criteria keys. This is important when the base query already contains `_id` or `$or` conditions.

## Statistics and Reporting

The implementation exposes both direct counts and aggregation-based metrics:

- `countTickets` counts records matching a caller-provided query.
- `countTicketsByStatusKind` groups tenant-visible records by `statusKind` and ignores unknown enum values with a warning.
- `countTicketsByStatusId` groups tenant-visible records by status ID.
- `getTotalCount` counts all tenant-visible tickets.
- `getAverageResolutionTimeMs` averages the difference between `resolvedAt` and `createdAt` for records where both timestamps exist. It returns an empty optional when no qualifying ticket exists.
- `findAuditFieldsByStatusId` reads a minimal field projection using the primary read preference, which favors current data for audit-related operations.

## Status Transitions

Two operations support status movement:

- `reassignTicketsToStatus` updates every ticket with a source status ID.
- `moveFromStatus` updates one ticket only when both its ID and current status match the expected source status.

Both operations set the destination status ID, destination status kind, and a new `updatedAt` timestamp. The single-ticket operation returns a projected ticket when the compare-and-move succeeds and an empty optional when the expected source state no longer matches.

## Denormalized Field Maintenance

Ticket documents retain display-name snapshots for related entities so ticket lists can be rendered without repeatedly joining related collections. The repository provides bulk synchronization methods for:

- Assigned user names
- Resolver names
- Organization names
- Device hostnames

Each method updates only records whose source ID matches and whose copied value differs. The update is issued against `Ticket.class`, allowing Spring Data's version-aware behavior to detect conflicts with stale ticket copies. The method returns the number of modified records.

Title updates use a targeted `$set` and refresh `updatedAt`. When both an `OutboxPublisher` and `TicketAggregateSpec` are available, the write is published as an aggregate change. If optimistic locking reports a concurrent save, the title write is retried because the operation is a plain idempotent `$set`.

## Activity and Approval Stamps

Operational activity updates intentionally avoid full document saves:

- `updatePendingApproval` changes only the pending-approval flag and increments the version by zero.
- `updateLastActivityAt` stamps the last activity timestamp.
- `updateActivityAndAwaiting` stamps activity and either sets or removes `awaitingClientSince`.

The activity methods return the newly written ticket when available. Their version increment of zero prevents a chat or activity message from conflicting with a concurrent user edit. They also leave `updatedAt` untouched because consumers interpret `updatedAt` as a meaningful ticket-state change, not merely as message activity.

## Event Publication and Projection Support

`TicketAggregateSpec` identifies the aggregate type as `tickets`. It converts a `Ticket` into a compact `TicketEvent` containing the ticket ID and title, then exposes the `TicketOnTimeEntriesProjection` as its projection.

This means a ticket change can update the ticket-related fields used by time-entry processing without requiring the projection to consume the entire ticket document. `TicketRepositoryOperationsImpl.updateTitle` explicitly uses the same specification for title writes that occur outside the normal repository save path, preserving publication behavior for that special mutation.

`TimeEntryTicketView` is the projection's persisted read model. It contains:

- The view ID
- Tenant ID
- Ticket ID
- Ticket title

The view is deliberately small: the projection job reads only the ticket identity and title fields needed to reconcile time entries.

```mermaid
sequenceDiagram
    participant Caller as "Ticket Write Caller"
    participant Repo as "Ticket Repository"
    participant Mongo as "MongoDB"
    participant Outbox as "Outbox Publisher"
    participant Projection as "Time-Entry Projection"
    participant View as "Time-Entry Ticket View"

    Caller->>Repo: Update ticket title
    Repo->>Mongo: Find and modify title and updatedAt
    Mongo-->>Repo: Return changed ticket
    Repo->>Outbox: Publish tickets aggregate event
    Outbox->>Projection: Deliver ticket ID and title event
    Projection->>View: Reconcile ticket fields
```

## Consistency and Concurrency Rules

The module uses targeted writes where a full aggregate save would create unnecessary conflicts or alter semantic timestamps:

- Status changes update the state fields and `updatedAt` together.
- Approval and activity stamps use `$inc` by zero to avoid version conflicts.
- Copied-name synchronization targets only stale snapshots.
- Title publication retries a safe plain `$set` after an optimistic-locking conflict.
- Cursor queries always include a deterministic ID tie-breaker.
- Audit reads use the primary MongoDB read preference.

These rules allow high-frequency activity and denormalization maintenance to coexist with user edits while retaining tenant visibility and stable pagination behavior.

## Operational Guidance

When adding a query filter, update the filter-to-criteria mapping and consider whether the field needs an index or a sortable-field entry. When adding a sortable field, update all three related behaviors together: the allow-list, sort construction, and cursor value extraction. When adding a published ticket field, update the aggregate event and the projection view only if the downstream projection requires that field.

Callers should treat cursor values as opaque, preserve the requested sort field and direction between pages, and use the repository's default sort when no explicit ordering is required. Administrative callers should omit owner scope only when their authorization layer has already established unrestricted tenant access.
