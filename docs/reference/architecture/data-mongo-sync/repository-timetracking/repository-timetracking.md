# Repository Timetracking

## Overview

The Repository Timetracking module provides the tenant-aware MongoDB persistence boundary for time-entry records. It defines the query, pagination, validation, counting, and aggregation operations used to retrieve and summarize `TimeEntry` documents.

The module has two cooperating components:

- `CustomTimeEntryRepository` defines the persistence contract consumed by higher layers.
- `CustomTimeEntryRepositoryImpl` implements that contract with `TenantAwareMongoTemplate`, Spring Data MongoDB queries, aggregation pipelines, and keyset pagination.

The implementation is enabled only when `openframe.tenant-isolation.enabled` is set to `true`, ensuring that all supported operations run within the tenant-isolation model.

## Position in the Data Layer

Repository Timetracking belongs to the `data-mongo-sync` library and sits below API and service code that needs time-entry searches or reporting metrics. It depends on shared time-entry documents and filters, cursor abstractions, tenant-aware repository support, and MongoDB infrastructure supplied by neighboring data modules.

```mermaid
flowchart LR
    Consumer["API or service consumer"] --> Contract["CustomTimeEntryRepository"]
    Contract --> Implementation["CustomTimeEntryRepositoryImpl"]
    Implementation --> TenantSupport["TenantAwareRepositorySupport"]
    Implementation --> MongoTemplate["TenantAwareMongoTemplate"]
    MongoTemplate --> MongoDB["Tenant-scoped TimeEntry documents"]
    Implementation --> Cursor["CursorPosition and KeysetCursor"]
```

## Responsibilities

### Query Construction

The repository translates `TimeEntryQueryFilter` into a MongoDB `Query`. It supports:

- User, ticket, organization, and source membership filters.
- Inclusive lower and exclusive upper bounds for `startedAt`.
- Active entries, identified by a null `endedAt`.
- Completed entries, identified by a non-null `endedAt`.
- Case-insensitive literal search across notes and ticket titles.
- Numeric ticket-number search when the search text can be parsed as an integer.

Empty lists are ignored rather than converted into empty `$in` clauses. A null filter produces an unrestricted query, subject to the tenant criteria applied by the tenant-aware MongoDB infrastructure.

### Cursor-Based Retrieval

`findTimeEntriesWithCursor` provides bounded pages without offset pagination. The caller supplies a query, cursor position, direction, page size, sort field, and sort direction.

Supported sortable fields are:

- `_id`
- `date`
- `startedAt`
- `endedAt`
- `durationSeconds`
- `createdAt`
- `updatedAt`

The default sort field is `date`. Non-date sorts use the requested field followed by `_id` as a deterministic tie-breaker. This prevents duplicate or skipped records when multiple entries share a sort value.

The implementation accepts three cursor forms:

1. `CursorPosition.None` for the first page.
2. `KeysetCursor` for a previously returned position, after verifying the sort field and direction.
3. A row identifier or legacy encoded cursor, which is converted into a keyset anchor.

Malformed object identifiers, invalid cursor values, unsupported legacy cursor formats, and sort mismatches raise `InvalidCursorException` rather than silently returning an incorrect page.

### Date Sorting

The `date` sort is implemented as a special aggregation path. Each record is assigned a UTC calendar-day key derived from `startedAt`, then sorted by:

1. Work day.
2. `createdAt`.
3. `_id`.

This keeps backdated entries with the calendar day represented by their start time while retaining stable insertion ordering within a day. A date cursor stores the day and creation timestamp in the form `dayKey_createdAtMillis`, together with the row identifier.

### Time-Tracking Metrics

The repository exposes tenant-scoped reporting operations for completed entries:

- `sumDurationSeconds` totals `durationSeconds`, optionally filtered by users, organizations, and a half-open start-time range.
- `countCompletedEntries` counts completed entries using the same optional scopes.
- `countDistinctActiveDays` projects UTC day keys from `startedAt`, groups by day, and counts the resulting groups.
- `sumDurationSecondsByTicketIds` returns a ticket-to-duration map for completed entries. Requested ticket IDs are initialized to zero so tickets with no matching entries remain represented in the result.

The statistics methods treat null or empty user filters as all users in the current tenant and null or empty organization filters as no organization restriction. They require completed entries and apply the tenant criterion before aggregation.

## Architecture and Data Flow

```mermaid
flowchart TD
    Request["Time-entry request"] --> Filter["TimeEntryQueryFilter"]
    Filter --> Build["buildTimeEntryQuery"]
    Build --> TenantQuery["Tenant-scoped Mongo query"]
    TenantQuery --> Page["Cursor page retrieval"]
    Page --> SortChoice{{"Date sort?"}}
    SortChoice -->|"Yes"| DatePipeline["UTC day aggregation and compound keyset sort"]
    SortChoice -->|"No"| FieldSort["Field sort with _id tie-breaker"]
    DatePipeline --> Entries["TimeEntry page"]
    FieldSort --> Entries
    Entries --> CursorOut["Keyset cursor for next page"]
    TenantQuery --> Metrics["Completed-entry aggregations"]
    Metrics --> Duration["Duration total"]
    Metrics --> Count["Completed count"]
    Metrics --> Days["Distinct active days"]
    Metrics --> TicketTotals["Per-ticket duration totals"]
```

## Component Details

### CustomTimeEntryRepository

`CustomTimeEntryRepository` is the stable abstraction for time-entry persistence. It keeps query assembly and reporting concerns available to consumers without exposing the MongoDB implementation. Its cursor methods separate page retrieval from cursor creation, allowing callers to return a cursor derived from the final row of a page.

The interface also exposes sort validation through `isSortableField` and the fallback policy through `getDefaultSortField`, allowing request-facing code to validate or normalize sorting before querying.

### CustomTimeEntryRepositoryImpl

`CustomTimeEntryRepositoryImpl` extends `TenantAwareRepositorySupport`. It uses the inherited tenant criterion for aggregation and date-sorted queries, while ordinary `Query` operations rely on the tenant-aware template and repository infrastructure.

Important implementation behaviors include:

- Literal search terms are quoted before being used as regular expressions.
- Date ranges use `gte(from)` and `lt(to)` semantics.
- Descending and ascending traversal reverse the comparison operator used by the cursor bound.
- Null sort values receive explicit handling so they do not destabilize traversal.
- Date cursors validate the day-key format and numeric creation timestamp.
- Duration cursor values are parsed as numbers before comparison.
- Empty ticket-ID input returns an empty map without querying MongoDB.
- Empty aggregation results return zero-valued metrics rather than null.

## Pagination Lifecycle

```mermaid
sequenceDiagram
    participant Caller as "Repository caller"
    participant Repo as "CustomTimeEntryRepositoryImpl"
    participant Mongo as "TenantAwareMongoTemplate"

    Caller->>Repo: Build filter query
    Repo-->>Caller: Mongo Query
    Caller->>Repo: Request page with cursor and sort
    Repo->>Repo: Validate cursor and derive keyset bound
    alt Date sort
        Repo->>Mongo: Run day, creation, and id aggregation sort
    else Other sortable field
        Repo->>Mongo: Run field and id query sort
    end
    Mongo-->>Repo: TimeEntry page
    Repo-->>Caller: Page rows
    Caller->>Repo: Create cursor from final row
    Repo-->>Caller: KeysetCursor
```

## Tenant Isolation and Configuration

The implementation is conditional on the `openframe.tenant-isolation.enabled` property being enabled. This condition is a safety boundary: without tenant isolation enabled, the custom implementation is not registered.

Every aggregation explicitly begins with `tenantCriteria()`. Query-based operations use the tenant-aware MongoDB template and support class, so consumers should not bypass this repository with an unscoped MongoDB template when handling tenant data.

## Query and Metric Semantics

### Time Range

Time ranges are half-open: entries with `startedAt` equal to `from` are included, while entries with `startedAt` equal to `to` are excluded. This convention supports adjacent reporting windows without double-counting a boundary entry.

### Completion State

An active entry has no `endedAt`. A completed entry has a non-null `endedAt`. Reporting methods intentionally operate on completed entries because only completed records contribute stable duration totals.

### Distinct Active Days

Despite the method name, `countDistinctActiveDays` counts distinct UTC calendar days represented by completed entries in the selected scope. It derives each day from `startedAt`, groups by the formatted day key, and returns the number of groups.

### Per-Ticket Totals

`sumDurationSecondsByTicketIds` scopes results to the current tenant and completed entries. The result contains every requested ticket ID, initialized to `0`, and replaces those values with aggregation results when matching entries exist.

## Failure and Edge Cases

- A null filter returns an empty base query, not an error.
- Blank search text is ignored.
- Invalid numeric ticket-number text simply does not add the numeric branch; notes and title search still apply.
- An invalid row ID or malformed cursor raises `InvalidCursorException`.
- A cursor created for a different sort field or direction is rejected.
- Null date, timestamp, or duration values are handled through explicit keyset branches.
- No matching metric documents produce zero rather than a missing value.
- No ticket IDs produce an empty result map.

## Maintenance Guidance

Changes to sortable fields must update the field whitelist, cursor encoding, cursor predicate construction, and tie-breaker behavior together. Changes to date sorting must preserve the relationship between the aggregation sort fields and `dateKeyset`; otherwise, forward and backward pagination can diverge.

Changes to metric filters should preserve tenant criteria and the completed-entry predicate. Any new time range must retain the half-open boundary convention unless all callers and reporting expectations are updated together.

The implementation is part of the published `com.openframe.oss:openframe-data-mongo-sync` library at version `7.3.41`. Because the library is consumed by OpenFrame services, repository method signatures and cursor semantics should be treated as public integration contracts.

## Source Components

- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/timetracking/CustomTimeEntryRepository.java`
- `openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/timetracking/CustomTimeEntryRepositoryImpl.java`
