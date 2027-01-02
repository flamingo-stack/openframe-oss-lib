# Script And Schedule Definitions

The Script And Schedule Definitions module provides the MongoDB persistence layer for tenant-scoped RMM script definitions and the schedules that invoke them. It implements custom list queries rather than relying on Spring Data derived methods, because the list APIs require combined filtering, search, sorting, keyset pagination, count queries, and faceted filter options.

The module contains four core components in the `openframe-data-mongo-sync` artifact:

- [`CustomScriptRepository`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptRepository.java) defines the script query contract.
- [`CustomScriptRepositoryImpl`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptRepositoryImpl.java) executes script queries through `MongoTemplate`.
- [`CustomScriptScheduleRepository`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptScheduleRepository.java) defines the schedule query contract.
- [`CustomScriptScheduleRepositoryImpl`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptScheduleRepositoryImpl.java) executes schedule queries, including aggregation-backed sorts.

## Module Position And Responsibilities

The module is a child of the RMM policy repository area in `openframe-data-mongo-sync`. It sits below service or API layers that assemble filters and present connection-style pages, and above MongoDB collections containing scripts, schedules, tag assignments, and schedule-to-machine assignments.

Its responsibilities are deliberately query-focused:

1. Enforce tenant scope on every list, count, facet, and cursor-anchor lookup.
2. Apply default soft-deletion rules while allowing explicit status requests.
3. Combine structured filters with escaped, case-insensitive name search.
4. Provide stable keyset pagination for forward and backward navigation.
5. Return counts and facet values without applying page limits.
6. Derive schedule device counts while respecting customer visibility restrictions.

It does not execute scripts, assign schedules, publish execution events, or resolve user-facing author labels. Those concerns belong to surrounding application layers.

## Architecture Overview

```mermaid
flowchart LR
    ApiLayer["API or service layer"] --> ScriptContract["CustomScriptRepository"]
    ApiLayer --> ScheduleContract["CustomScriptScheduleRepository"]
    ScriptContract --> ScriptQuery["CustomScriptRepositoryImpl"]
    ScheduleContract --> ScheduleQuery["CustomScriptScheduleRepositoryImpl"]
    ScriptQuery --> ScriptCollection["scripts collection"]
    ScriptQuery --> TagCollection["tag_assignments collection"]
    ScheduleQuery --> ScheduleCollection["script_schedules collection"]
    ScheduleQuery --> AssignmentCollection["script_schedules_machines_assigned collection"]
    ScheduleQuery --> MachineCollection["machines collection"]
```

Both repository implementations are Spring `@Repository` components with constructor injection. The script implementation uses `MongoTemplate` directly. The schedule implementation also uses `MongoTemplate`, and can use `TenantAwareMongoTemplate` behavior to determine which assigned machines are visible to the caller.

## Script Definition Queries

### Query Contract

`CustomScriptRepository` exposes operations for a tenant-scoped script connection:

- `findPageForTenant` returns one page using an optional `ScriptQueryFilter`, name search, sort, cursor position, direction, and limit.
- `keysetCursor` creates the cursor associated with a returned script.
- `countForTenant` returns the full number of matching scripts without pagination.
- `shellFacet`, `platformFacet`, and `authorFacet` return filter-option counts.
- `isSortableField` validates a requested sort field.
- `getDefaultSortField` returns `_id`.

The implementation uses a fetch-one-extra convention: callers can pass `pageSize + 1` as the limit to determine whether another page exists.

### Base Predicate

Every script page and count begins with the same base predicate:

```text
 tenantId = requested tenant
 AND type NOT IN (SYSTEM, SOFTWARE)
 AND status != DELETED, unless statuses were explicitly supplied
 AND optional shell filter
 AND optional supported-platform filter
 AND optional created-by filter
 AND optional tag filter
 AND optional case-insensitive name search
```

The managed-script shield excludes system and software script types from this module's user-facing script list. A caller that supplies statuses receives those statuses verbatim, including `DELETED`, which supports administrative or audit views.

The tag filter is resolved in the repository. Matching `TagAssignment` records are read from `tag_assignments`, restricted to the `SCRIPT` entity type, converted to valid Mongo `ObjectId` values, deduplicated, and applied as an `_id IN (...)` constraint. A non-null empty tag collection therefore produces no matching scripts; a null tag collection means no tag constraint.

Search is a literal substring match against `name`. The input is trimmed, blank input is ignored, and `Pattern.quote` prevents user-provided regular-expression characters from changing the query semantics.

### Script Sorting And Keyset Pagination

Allowed script sort fields are `_id`, `name`, `createdAt`, and `updatedAt`. Unknown or missing sort fields are expected to be normalized by the caller using `getDefaultSortField`, whose value is `_id`.

Non-ID sorts use a compound key of `(sortField, _id)`. The ID is a deterministic tie-breaker when multiple scripts have the same name or timestamp. The default `_id` sort needs only the ID component.

Forward and backward navigation are implemented by reversing the scan direction when necessary. Backward scans return rows in the underlying reverse order; the caller is responsible for reversing the page for display. A cursor must match the active sort field and direction. Invalid cursor types, invalid object IDs, missing anchor rows, and sort mismatches raise `InvalidCursorException`.

```mermaid
flowchart TD
    PageRequest["Page request"] --> Normalize["Validate sort and cursor"]
    Normalize --> Base["Build tenant and filter predicate"]
    Base --> Anchor{{"Cursor supplied?"}}
    Anchor -->|"No"| Query["Apply sort and limit"]
    Anchor -->|"Yes"| Keyset["Apply value and ID keyset predicate"]
    Keyset --> Query
    Query --> Extra["Fetch page plus optional extra row"]
    Extra --> Cursor["Create cursor from boundary row"]
```

For a non-ID sort, a cursor stores the active sort value and the boundary script ID. Null sort values are handled explicitly so that ascending and descending traversal does not skip the null group. For an ID sort, the cursor stores an empty sort-value marker and the boundary object ID.

### Script Facets

Script facet methods return a map of `value` to matching-script count. They share tenant, status, managed-script, and applicable filter constraints, but omit the facet's own filter field. This keeps all switchable options visible in a filter dropdown.

- The shell facet groups by `shell`.
- The platform facet unwinds `supportedPlatforms` before grouping, so each platform is counted independently.
- The author facet groups by `createdBy`; author labels are resolved outside this repository.

Null facet values are omitted from the returned maps. Tag filtering remains active for facet queries, so facet counts describe the same tagged result set as the list.

## Scheduled Script Queries

### Query Contract

`CustomScriptScheduleRepository` provides the corresponding schedule operations:

- `findPageForTenant` returns a tenant-scoped page of `ScheduleScript` rows.
- `countForTenant` returns the unpaged matching count.
- `platformFacet` and `authorFacet` provide schedule filter counts.
- `isSortableField` validates schedule sorts.
- `getDefaultSortField` returns `_id`.
- `encodeCursor` produces the raw cursor value for a returned schedule.

Unlike script definitions, schedules do not expose shell or tag facets. Their filters include status, supported platform, creator, and an optional `startAt` range.

### Base Predicate And Search

The schedule base predicate always includes the requested `tenantId`. By default it excludes `DELETED` schedules; explicit statuses override that default. Optional filters are applied as follows:

- `supportedPlatforms` matches any requested platform in the schedule's platform array.
- `createdByIds` matches any requested creator ID.
- `startAtFrom` and `startAtTo` form an inclusive range.
- A start-time range naturally excludes `DEVICE_ONLINE` schedules because their `startAt` is null.
- Name search uses the same trimmed, case-insensitive, literal substring behavior as script search.

### Schedule Sorts

Allowed schedule sort fields are `_id`, `name`, `startAt`, `repeat`, and `deviceCount`. Plain queries sort by the requested field and then `_id` to make ties stable. Two sorts require aggregation because their values are computed or need special ordering:

- `deviceCount` counts rows in `script_schedules_machines_assigned`.
- `startAt` applies special trigger ordering in addition to the start time.

```mermaid
flowchart TD
    ScheduleRequest["Schedule page request"] --> SortChoice{{"Computed sort?"}}
    SortChoice -->|"No"| Plain["Mongo query with compound keyset"]
    SortChoice -->|"deviceCount"| DevicePipeline["Lookup assignments and count devices"]
    SortChoice -->|"startAt"| StartPipeline["Add trigger bucket and sort"]
    DevicePipeline --> ScheduleRows["Schedule rows"]
    StartPipeline --> ScheduleRows
    Plain --> ScheduleRows
    ScheduleRows --> ScheduleCursor["Encode boundary cursor"]
```

#### Device Count Sorting

The device-count aggregation matches the normal schedule predicate, looks up assignments for the current tenant and schedule, adds `deviceCount` using the lookup array size, applies the `(deviceCount, _id)` keyset predicate, sorts, and limits the result.

When the Mongo template limits customer visibility, the implementation first finds assigned machine IDs that are not visible through the scoped machine query. Those IDs are excluded from the assignment lookup. This prevents hidden customer devices from affecting either the displayed count or the cursor position. When no customer restriction applies, the lookup includes all assignments, including assignments to removed devices.

#### Start-Time And Trigger Sorting

Schedules triggered when a device comes online have no `startAt`. To make their position deterministic, the aggregation adds a trigger bucket:

- Bucket `0`: ordinary scheduled triggers.
- Bucket `1`: `DEVICE_ONLINE` triggers.

The pipeline then sorts by the trigger bucket, the requested start-time direction, and `_id`. Cursor values contain the bucket, start time in epoch milliseconds when present, and schedule ID. Cursor predicates explicitly account for null start times, same-value ID ties, and transitions between trigger buckets.

### Schedule Cursor Encoding

The raw cursor format depends on the active sort:

| Sort field | Cursor contents |
| --- | --- |
| `_id` | Schedule object ID |
| `name` or `repeat` | Sort value, a separator, and schedule ID |
| `deviceCount` | Computed count, a separator, and schedule ID |
| `startAt` | Trigger bucket, separator, start-time milliseconds or empty value, separator, and schedule ID |

The implementation splits compound cursors from the right so a schedule name containing the separator remains usable. Invalid separators, malformed numeric values, and invalid object IDs raise `InvalidCursorException`. Empty sort values represent nulls for ordinary compound sorts; the start-time format has its own explicit bucket and empty-millisecond representation.

## Facets And Counts

Schedule facets use the same “omit the active facet field” rule as script facets:

- The platform facet unwinds `supportedPlatforms` and groups by each platform.
- The author facet groups by `createdBy`.
- Status and start-time filters remain active.
- Null facet values are omitted.

Counts deliberately use the base predicate without cursors, sorting, or limits. This allows an API layer to show the full filtered total while loading page items incrementally.

## Data Flow Summary

```mermaid
sequenceDiagram
    participant Client as "List client"
    participant Service as "RMM service or API"
    participant Repo as "Repository implementation"
    participant Mongo as "MongoDB"

    Client->>Service: "Request filters, search, sort, and cursor"
    Service->>Repo: "Tenant-scoped page query"
    Repo->>Mongo: "Apply predicate, keyset, sort, and limit"
    Mongo-->>Repo: "Page rows"
    Repo-->>Service: "Rows and boundary data"
    Service->>Repo: "Optional count and facet queries"
    Repo->>Mongo: "Aggregate or count without pagination"
    Mongo-->>Repo: "Counts and facet maps"
    Repo-->>Service: "Connection metadata"
    Service-->>Client: "Items, cursors, totals, and filters"
```

## Correctness And Security Properties

### Tenant Isolation

Tenant criteria are applied at the repository boundary rather than inferred from returned rows. Script row anchors are looked up using both object ID and tenant ID. Schedule assignment lookups include tenant and schedule identifiers. This prevents a cursor or assignment from crossing tenant boundaries.

### Stable Pagination

Every supported sort has a deterministic tie-breaker. This is essential for repeated names, timestamps, repeat intervals, and computed device counts. Backward navigation changes the scan direction and uses the corresponding comparison operator, preventing duplicate or skipped rows at page boundaries.

### Soft-Delete Defaults

Scripts and schedules exclude `DELETED` rows by default, including legacy documents with no status because the predicate uses a not-equal condition. Explicit status filters are honored without silently reapplying the default exclusion.

### Invalid Input Handling

The implementations reject malformed cursor formats and invalid object IDs with `InvalidCursorException`. Script cursor objects also verify the active sort and direction. Sort fields are constrained by explicit allowlists, and search input is escaped before being converted into a Mongo regular-expression criterion.

## Operational Considerations

- List queries should pass a limit large enough to detect a following page, commonly page size plus one.
- Consumers should preserve the sort field and direction associated with a cursor.
- Cursor values are opaque to clients even though the repository uses structured raw values internally.
- Facet counts are calculated against the active filter set and may require aggregation work, especially for array-valued platform fields.
- Device-count and start-time pages use aggregation rather than a simple `find`, so their performance depends on assignment lookup and sort support in MongoDB.
- Author facet values are IDs, not display names; label resolution belongs to the service or API layer.

## Component Responsibilities

| Component | Responsibility | Persistence interaction |
| --- | --- | --- |
| `CustomScriptRepository` | Script query API and cursor contract | None directly |
| `CustomScriptRepositoryImpl` | Script filters, search, keyset pages, counts, and facets | `scripts`, `tag_assignments` |
| `CustomScriptScheduleRepository` | Schedule query API and cursor contract | None directly |
| `CustomScriptScheduleRepositoryImpl` | Schedule filters, computed sorting, counts, facets, and visibility-aware assignment counts | `script_schedules`, `script_schedules_machines_assigned`, `machines` |

## Extension Guidance

When adding a filter or sort field, update the relevant interface contract, allowlist, base predicate, cursor encoding and decoding, and facet predicate behavior where applicable. For fields with repeated values, retain `_id` as a tie-breaker. For nullable values, explicitly model the null group in both the sort and cursor predicate. Any new cross-collection lookup should preserve tenant scope and, where applicable, customer visibility scope.
