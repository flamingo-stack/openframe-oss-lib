# Timetracking Repository

The Timetracking Repository module provides the MongoDB persistence boundary for tenant-scoped `TimeEntry` records. It combines ordinary query construction, cursor-based pagination, sortable result ordering, and aggregate reporting operations used by time-tracking features.

The module contains two Java components in `openframe-data-mongo-sync`:

- `CustomTimeEntryRepository` defines the persistence contract.
- `CustomTimeEntryRepositoryImpl` implements the contract with Spring Data MongoDB, `TenantAwareMongoTemplate`, and shared repository support.

The implementation is enabled only when `openframe.tenant-isolation.enabled=true`. This keeps time-entry access behind the tenant-isolation model used by the MongoDB synchronization module.

## Module Role

The Timetracking Repository sits between application services and the MongoDB time-entry collection. Callers provide filters, cursor positions, sort preferences, or reporting scopes; the repository translates those inputs into tenant-aware MongoDB queries and aggregation pipelines.

```mermaid
flowchart LR
    Caller["Time Tracking Service"] --> Contract["Custom Time Entry Repository"]
    Contract --> Implementation["Custom Time Entry Repository Implementation"]
    Implementation --> Support["Tenant Aware Repository Support"]
    Support --> Template["Tenant Aware Mongo Template"]
    Template --> Mongo["MongoDB Time Entry Collection"]
    Implementation --> Aggregation["MongoDB Aggregation Pipelines"]
    Aggregation --> Mongo
```

## Responsibilities

The repository has five main responsibilities:

1. Build reusable `TimeEntry` filters from user, ticket, organization, source, date, search, and state criteria.
2. Return pages with stable keyset cursors rather than relying on offset pagination.
3. Validate sortable fields and provide a default sort field.
4. Calculate completed-entry metrics for users, organizations, and time ranges.
5. Calculate completed duration totals grouped by ticket identifier.

## Component Overview

| Component | Responsibility |
| --- | --- |
| `CustomTimeEntryRepository` | Public interface for filtering, pagination, sorting, counting, and aggregate reporting. |
| `CustomTimeEntryRepositoryImpl` | Tenant-aware MongoDB implementation, including query criteria, aggregation stages, cursor encoding, and cursor validation. |
| `TenantAwareRepositorySupport` | Shared support inherited by the implementation for tenant criteria and MongoDB repository behavior. |
| `TenantAwareMongoTemplate` | MongoDB access abstraction that preserves tenant isolation for repository operations. |

## Query Construction

`buildTimeEntryQuery` converts a `TimeEntryQueryFilter` into a Spring Data `Query`. A null filter returns an empty query, allowing the caller to apply a repository-wide query without optional filters.

Supported filter dimensions are:

- **Users:** Matches `userId` against a non-empty list.
- **Tickets:** Matches `ticketId` against a non-empty list.
- **Organizations:** Matches `organizationId` against a non-empty list.
- **Sources:** Matches `source` against a non-empty list.
- **Start range:** Uses an inclusive lower bound and an exclusive upper bound on `startedAt`.
- **State:** `ACTIVE` means `endedAt` is null; `COMPLETED` means `endedAt` is not null.
- **Search:** Performs case-insensitive quoted regular-expression matching against `notes` and `ticketTitle`. If the trimmed search value is an integer, it also matches `ticketNumber` exactly.

Empty lists do not add criteria. This is important because an absent or empty user or organization selection means “do not constrain this dimension,” rather than “match no records.”

```mermaid
flowchart TD
    Start["Time Entry Query Filter"] --> FilterPresent{"Filter Present?"}
    FilterPresent -->|"No"| Empty["Empty Query"]
    FilterPresent -->|"Yes"| Dimensions["Apply User, Ticket, Organization, and Source Criteria"]
    Dimensions --> Dates["Apply Started At Range"]
    Dates --> Search["Apply Notes, Ticket Title, and Ticket Number Search"]
    Search --> State["Apply Active or Completed State"]
    State --> Query["MongoDB Query"]
```

## Cursor Pagination

`findTimeEntriesWithCursor` implements keyset pagination. It accepts a base query, a `CursorPosition`, direction, page size, sort field, and sort direction. The method derives a cursor anchor, adds a comparison predicate, applies a deterministic sort, and limits the result set.

### Sortable Fields

The implementation accepts these sortable fields:

- `_id`
- `date`
- `startedAt`
- `endedAt`
- `durationSeconds`
- `createdAt`
- `updatedAt`

The default sort field is `date`. Direction parsing is case-insensitive: only `DESC` selects descending order; all other values resolve to ascending order.

For every non-date sort, `_id` is appended as a tie-breaker. This ensures that records with equal primary sort values still have a stable traversal order.

### Date Ordering

Date sorting uses a dedicated aggregation pipeline rather than a simple field sort. It derives `_workDay` from `startedAt` in the UTC calendar-day format `%Y-%m-%d`, then sorts by:

1. `_workDay`
2. `createdAt`
3. `_id`

The same ordering is used to construct and interpret date cursors. This groups entries by the UTC day on which they started, while allowing creation time and identifier to distinguish entries within a day.

Entries with a missing `startedAt` use the sentinel day key `0000-00-00` when a cursor is created.

### Cursor Types And Validation

The implementation supports these incoming positions:

- `CursorPosition.None`: Starts at the beginning of the result set.
- `KeysetCursor`: Reuses a previously generated cursor after requiring the same sort field and direction.
- `CursorPosition.RowId`: Resolves a MongoDB row by identifier and derives the appropriate sort values.
- `CursorPosition.Unrecognised`: Supports the legacy date cursor format when it contains a valid date, creation-time, and identifier combination.

Invalid MongoDB identifiers, malformed date cursor values, invalid numeric duration values, missing cursor rows, and sort mismatches result in `InvalidCursorException`. This prevents silently returning an inconsistent page.

```mermaid
sequenceDiagram
    participant Client as "Time Tracking Caller"
    participant Repo as "Time Entry Repository"
    participant Mongo as "MongoDB"

    Client->>Repo: Request page with filter and cursor
    Repo->>Repo: Validate sort field and cursor
    Repo->>Repo: Build keyset comparison predicate
    Repo->>Mongo: Execute tenant-aware query or aggregation
    Mongo-->>Repo: Ordered page of time entries
    Repo->>Repo: Build next keyset cursor
    Repo-->>Client: Entries and cursor position
```

## Aggregate Reporting

The reporting methods operate only on completed entries. Their shared criteria always include `endedAt != null`, then optionally add user, organization, and start-time constraints.

### Duration And Entry Counts

`sumDurationSeconds` groups the matching records into one aggregation result and sums `durationSeconds`. It returns `0` when no aggregate result or total is present.

`countCompletedEntries` uses the same completed-entry criteria and returns a MongoDB count. The time range is inclusive at `from` and exclusive at `to`, matching the query-builder range semantics.

### Distinct Active Days

`countDistinctActiveDays` projects each completed entry's `startedAt` into a UTC `%Y-%m-%d` day key, groups by that key, and counts the resulting groups. The method name refers to active days represented by time entries; the implementation counts distinct days among completed entries because the shared reporting criteria exclude entries without `endedAt`.

### Duration By Ticket

`sumDurationSecondsByTicketIds` returns a map initialized with every requested ticket identifier at `0`. It then aggregates completed entries by `ticketId` and replaces the matching values with summed durations. A null or empty ticket list returns an empty map without querying MongoDB.

This initialization preserves zero-valued entries for requested tickets that have no completed time entries.

## Tenant Isolation

Tenant isolation is enforced through the inherited repository support and tenant-aware MongoDB template. The implementation is conditionally registered only when the tenant-isolation property is enabled. Aggregate methods explicitly start from `tenantCriteria()`, and date-sorted queries add the tenant criterion as an aggregation match stage.

This design makes tenant scoping part of the repository operation rather than an optional responsibility of each caller. Callers should still provide business filters, but they should not attempt to reproduce tenant predicates themselves.

## Data And Query Semantics

The implementation uses the following persisted fields:

| Field | Used For |
| --- | --- |
| `userId` | User filtering and reporting scope. |
| `ticketId` | Ticket filtering and duration grouping. |
| `organizationId` | Organization filtering and reporting scope. |
| `source` | Source filtering. |
| `startedAt` | Date-range filtering, date grouping, and day counting. |
| `endedAt` | Active versus completed state and completed-entry reporting. |
| `durationSeconds` | Duration sorting and duration aggregation. |
| `notes` | Case-insensitive text search. |
| `ticketNumber` | Exact numeric search when the query text parses as an integer. |
| `ticketTitle` | Case-insensitive text search. |
| `createdAt` | Date-sort tie-breaker and cursor value. |
| `updatedAt` | Sort and cursor value. |
| `_id` | Stable final tie-breaker and cursor identifier. |

## Error And Edge-Case Behavior

- Null query filters produce an unrestricted base `Query`, subject to tenant scoping when executed through tenant-aware operations.
- Empty filter lists are ignored rather than converted into empty `$in` clauses.
- Blank search text is ignored.
- Search text is quoted before it is used as a regular expression, so user input is treated as literal text.
- Non-numeric search text does not add a ticket-number branch.
- Missing aggregate results return zero totals.
- Null or empty ticket lists return an empty duration map.
- Null values in sortable fields are handled by dedicated cursor predicates so pagination remains traversable.
- A cursor must use the same sort field and direction as the request that created it.

## Extension And Maintenance Guidance

When adding a sortable field, update all related locations together:

1. Add the persisted field to `SORTABLE_FIELDS`.
2. Add cursor extraction in `keysetOf`.
3. Add cursor value decoding in `keysetCriteria`.
4. Confirm null-group behavior in `nullGroupKeyset`.
5. Add or update the deterministic sort and tie-breaker behavior.

When adding a query filter, keep the filter construction separate from cursor logic. When adding a reporting metric, reuse `buildStatsMatchCriteria` if the metric should have the same completed-entry, tenant, user, organization, and time-range semantics.

Any change to the public repository interface can affect downstream services that consume the published OpenFrame libraries. Preserve cursor compatibility and exception behavior unless the callers are updated in the same change.

## Source Components

The implementation is located in the `openframe-data-mongo-sync` module:

- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/timetracking/CustomTimeEntryRepository.java`
- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/timetracking/CustomTimeEntryRepositoryImpl.java`
