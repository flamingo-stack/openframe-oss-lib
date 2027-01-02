# Script Execution History

The Script Execution History module provides the MongoDB persistence and query layer for remote script execution history in the RMM domain. It stores one leaf execution row per machine and supports the two views built on that data:

- **Execution History**, scoped to a script, schedule, or software action.
- **Schedule Runs**, scoped to a script schedule and summarized by fire or run.

The module is implemented in the `openframe-data-mongo-sync` library by four Spring Data repository components. The repositories use `MongoTemplate` because the required queries combine tenant ownership, optional filters, search, cursor pagination, compound sorting, counts, and aggregations in ways that derived repository methods cannot express cleanly.

## Module Scope

The module is a child of the RMM policy repository area in the data-mongo-sync module. Its responsibilities are deliberately persistence-focused:

- Insert queued or running execution rows when a dispatch is recorded.
- Preserve the organization associated with each machine at dispatch time.
- Retrieve execution rows for a machine and execution identity.
- Page and count execution history with tenant and owner scoping.
- Produce filter facet counts without accidentally applying the facet's own filter arm.
- Count terminal leaf results for a schedule fire.
- Page schedule-run header records.
- Aggregate distinct machines that have responded to each schedule fire.

The supplied components do not contain API controllers, GraphQL data fetchers, mutation handlers, or status-transition services. Those concerns belong to consumers elsewhere in the platform.

## Architecture Overview

```mermaid
flowchart TD
    Caller["RMM service or API caller"] --> ExecutionRepository["CustomScriptExecutionRepository"]
    Caller --> ScheduleRepository["CustomScheduleScriptExecutionRepository"]
    ExecutionRepository --> ExecutionImpl["CustomScriptExecutionRepositoryImpl"]
    ScheduleRepository --> ScheduleImpl["CustomScheduleScriptExecutionRepositoryImpl"]
    ExecutionImpl --> MongoTemplate["Spring MongoTemplate"]
    ScheduleImpl --> MongoTemplate
    MongoTemplate --> LeafRows["ScriptExecution leaf rows"]
    MongoTemplate --> ScheduleRows["ScheduleScriptExecution run rows"]
    ExecutionImpl --> MachineLookup["MachineOrganizationLookup"]
    MachineLookup --> MachineData["Machine organization data"]
```

`CustomScriptExecutionRepository` and `CustomScheduleScriptExecutionRepository` define the query contracts. Their implementations own MongoDB criteria construction, sorting, cursor decoding, aggregation pipelines, and result mapping. Both implementations are Spring `Repository` beans and receive a `MongoTemplate` through constructor injection.

## Repository Responsibilities

### Custom Script Execution Repository

`CustomScriptExecutionRepository` operates on `ScriptExecution` leaf records. A leaf represents the result of one script execution on one machine. The owner scope determines which records are visible:

- **Script owner**: matches `scriptId`.
- **Schedule owner**: matches `scheduleId`.
- **Software owner**: matches `packageManager`, `packageName`, and `softwareAction`.

The repository exposes methods for insertion, direct lookup, paged history, full counts, facets, sort validation, cursor encoding, and schedule-fire status summaries.

### Custom Schedule Script Execution Repository

`CustomScheduleScriptExecutionRepository` operates on `ScheduleScriptExecution` header records. A header represents one firing of a script schedule. It exposes schedule-run pagination and counts, filter facets, cursor encoding, and a batch aggregation that derives responded-device counts from the leaf records.

The schedule repository therefore provides the run-level view, while the script execution repository provides the machine-level detail behind each run.

## Execution Data Model

The insertion path builds a `ScriptExecution` from `RunningExecutionRows` and copies execution metadata into every machine row. The copied fields include:

- Tenant, execution, script, schedule, and machine identifiers.
- Organization identifier captured at dispatch time.
- Privilege level and timeout.
- Initiator and source.
- Package and software-action metadata.
- Parent and root event identifiers.
- Test-run marker.
- Initial status and timestamps.

The implementation stamps `dispatchedAt` and `statusChangedAt` with the same current instant when the row is created. `finishedAt`, standard output, and standard error are not populated by this insertion path; they are fields used by later execution-result processing.

```mermaid
flowchart LR
    Request["RunningExecutionRows"] --> Organization["Lookup current organization per machine"]
    Organization --> Build["Build one ScriptExecution per machine"]
    Build --> InitialStatus{{"Queued or running?"}}
    InitialStatus --> Queued["QUEUED status"]
    InitialStatus --> Running["RUNNING status"]
    Queued --> Insert["MongoTemplate.insertAll"]
    Running --> Insert
    Insert --> Leaf["Persisted execution history rows"]
```

### Insert Operations

`saveQueued` and `saveRunning` are thin entry points over a shared save routine. The shared routine:

1. Obtains the current organization for all requested machines through `MachineOrganizationLookup.currentOrganizations`.
2. Creates one row for each machine using the request metadata.
3. Returns an empty list without writing when the machine collection is empty.
4. Inserts all rows in one `MongoTemplate.insertAll` operation.

The organization lookup is intentionally performed at dispatch time. The implementation comment documents the invariant: if a machine later moves to another customer organization, the historical row retains the organization associated with the original dispatch.

## Execution History Queries

### Direct Lookups

The repository provides two primary-key-like lookup shapes:

- Find one row by `machineId`, `executionId`, and `scriptId`.
- Find rows by `machineId`, `executionId`, and a collection of script identifiers.

Both queries use the MongoDB primary read preference. An empty script-ID collection returns an empty result without querying MongoDB.

### Tenant and Owner Scoping

Every paged, counted, or faceted execution-history query starts with `tenantId`. The owner predicate is then added according to `ExecutionOwnerScope`. This makes tenant isolation part of the repository query rather than a caller convention.

Additional execution-history filters are applied by `ScriptExecutionQueryFilter`:

- Included statuses.
- Included initiator identifiers.
- Included machine identifiers.
- Included execution identifiers.
- Excluded sources.
- Optional exclusion of test runs.
- Inclusive `dispatchedAt` lower and upper bounds.

A blank search value contributes no predicate. Otherwise, the search string is trimmed, quoted as a regular expression, and matched case-insensitively against `executionId`, `machineId`, `stdout`, or `stderr`.

### Cursor Pagination

Execution history uses keyset pagination rather than offset pagination. The caller passes a page limit, commonly one greater than the requested page size, so it can detect whether another page exists.

Supported sort fields are:

- `_id`.
- `dispatchedAt`.
- `finishedAt`.
- `statusChangedAt`.

The default sort field is `_id`. Non-`_id` sorts add `_id` as a deterministic tie breaker. A forward request uses the requested direction; a backward request flips the database scan direction so that the rows before the cursor can be fetched efficiently.

Cursor formats are:

- `_id` sort: the raw MongoDB `ObjectId` hexadecimal value.
- Any other supported sort: `<epochMillis>|<hexObjectId>`.
- A null timestamp is represented by an empty timestamp portion before the separator.

The implementation handles null timestamp ordering explicitly. Invalid object IDs, missing compound separators, and invalid timestamp values raise `InvalidCursorException` instead of silently falling back to a different page.

```mermaid
sequenceDiagram
    participant UI as History client
    participant Repo as Execution repository
    participant Mongo as MongoDB
    UI->>Repo: Request page with owner, filters, sort, cursor
    Repo->>Repo: Build tenant, owner, filter, and search criteria
    Repo->>Repo: Add keyset boundary and tie-breaker
    Repo->>Mongo: Find limit plus one rows
    Mongo-->>Repo: Ordered rows
    Repo->>Repo: Encode boundary cursor
    Repo-->>UI: Items, cursor, and has-next information
```

### Count and Facet Semantics

`count` evaluates the complete tenant, owner, filter, and search scope without pagination. This supports a UI `filteredCount` that can be displayed while pages are loaded incrementally.

`facet` groups matching records by one of the configured fields:

- Status, backed by `status`.
- Initiator, backed by `initiatedBy`.
- Machine, backed by `machineId`.

The facet's own filter arm is removed before grouping. For example, a status facet does not restrict the input to the currently selected statuses, so the UI can show all switchable status values. Other constraints, including tenant, owner, source exclusions, test-run exclusion, execution IDs, machine or initiator filters, search, and dispatch-time bounds, remain active. Documents with a null grouping value are omitted from the returned options.

## Schedule Run Queries

### Schedule-Scoped Paging

`findPageForSchedule` restricts records to a tenant and one `scriptScheduleId`. The schedule-run filter supports:

- A status subset.
- An inclusive `dispatchedAt` range.
- Case-insensitive substring search on `executionId`.

Supported sort fields are `_id` and `dispatchedAt`. The default is `_id`, normally used in descending order so the newest schedule fires appear first. Non-`_id` sorting uses `_id` as a tie breaker.

The schedule-run cursor has the same conceptual structure as execution history:

- Raw object ID for `_id` sorting.
- `<epochMillis>|<hexObjectId>` for `dispatchedAt` sorting.

`dispatchedAt` is expected to be present on schedule-run headers. The implementation still encodes a missing value as epoch zero and rejects malformed cursor values with `InvalidCursorException`.

### Schedule Counts and Facets

`countForSchedule` returns the complete matching header count without pagination. Schedule facets group headers by a requested raw field, such as `status` or `initiatedBy`. As with execution-history facets, the selected facet field's filter arm is excluded while tenant, schedule, date range, and other applicable constraints remain in scope. Null grouping keys are not returned as selectable options.

## Schedule-to-Leaf Aggregations

Schedule runs summarize multiple leaf rows. Two aggregations connect the header view to the detailed execution history.

### Responded Device Counts

`countRespondedDevicesByExecutionIds` calculates progress for an entire page of schedule runs in one aggregation:

1. Match the tenant, requested execution IDs, and all terminal `ExecutionStatus` values.
2. Group by `(executionId, machineId)` to collapse multiple script leaves from the same device into one response.
3. Group by `executionId` and count the distinct machine groups.
4. Return an execution ID to responded-device count map.

An execution ID with no terminal leaves is absent from the map, and callers treat that absence as zero. This design avoids an N+1 query pattern when rendering many schedule-run rows.

```mermaid
flowchart TD
    Headers["Schedule run headers"] --> IDs["Execution IDs on current page"]
    IDs --> Match["Match tenant, IDs, and terminal leaf statuses"]
    Match --> DeviceGroup["Group by execution ID and machine ID"]
    DeviceGroup --> RunGroup["Group by execution ID"]
    RunGroup --> Progress["Responded-device progress map"]
    Progress --> UI["Schedule Runs progress display"]
```

### Leaf Status Counts

`countLeavesByStatus` summarizes one schedule fire by querying the leaf collection for its tenant and `executionId`. It returns `LeafStatusCounts` with:

- `inProgress`: the sum of `QUEUED` and `RUNNING` leaves.
- `failed`: the number of `FAILED` leaves.
- `scriptErrors`: the number of `SCRIPT_ERROR` leaves.

The record's `settledStatus` derives the header outcome after processing is complete:

1. Any failed leaf produces `FAILED`.
2. Otherwise, any script error produces `SCRIPT_ERROR`.
3. Otherwise, the settled result is `SUCCESS`.

The header remains in progress while `inProgress` is greater than zero. If either tenant ID or execution ID is null, the method returns zero counts rather than querying.

```mermaid
flowchart TD
    Fire["Schedule fire"] --> LeafCount["Count queued, running, failed, and script-error leaves"]
    LeafCount --> InProgress{{"In-progress count greater than zero?"}}
    InProgress -->|"Yes"| Open["Keep header open"]
    InProgress -->|"No"| Failed{{"Any failed leaves?"}}
    Failed -->|"Yes"| FailedResult["Settled status: FAILED"]
    Failed -->|"No"| Errors{{"Any script errors?"}}
    Errors -->|"Yes"| ErrorResult["Settled status: SCRIPT_ERROR"]
    Errors -->|"No"| Success["Settled status: SUCCESS"]
```

## Filtering and Search Behavior

The implementation consistently separates shared predicates from facet-specific predicates.

| Query area | Tenant | Owner or schedule | Status | Initiator | Machine | Source and test-run rules | Date range | Search |
|---|---|---|---|---|---|---|---|---|
| Execution page | Required | Required | Applied | Applied | Applied | Applied | Applied | Four execution fields |
| Execution count | Required | Required | Applied | Applied | Applied | Applied | Applied | Four execution fields |
| Execution facet | Required | Required | Excluded only for selected facet | Excluded only for selected facet | Excluded only for selected facet | Applied | Applied | Four execution fields |
| Schedule page | Required | Schedule ID | Applied | Not part of the page filter shown | Not part of the page filter shown | Not part of the page filter shown | Applied | Execution ID |
| Schedule count | Required | Schedule ID | Applied | Not part of the page filter shown | Not part of the page filter shown | Not part of the page filter shown | Applied | Execution ID |
| Schedule facet | Required | Schedule ID | Excluded only for status facet | Excluded only for initiator facet | Not part of the facet contract | Not part of the facet contract | Applied | Execution ID |

All text searches quote the user-provided value before building the regular expression. This treats search input as a literal substring rather than allowing callers to inject regular-expression operators.

## Consistency and Read Preferences

The direct machine/execution lookups and leaf-status counts explicitly use the MongoDB primary read preference. This favors current execution state for operations that determine whether an agent responded or whether a schedule header is settled.

Paged reads, counts, facets, and schedule aggregations use the `MongoTemplate` defaults. The supplied code does not define indexes, write transactions, retry behavior, or status-update methods. Those operational concerns must be evaluated with the surrounding Mongo configuration and event-processing components.

## Failure and Edge-Case Behavior

The module has explicit behavior for several boundary cases:

- Empty machine input produces no inserted rows.
- Empty script-ID input produces no direct lookup results.
- Blank search values do not add search criteria.
- Null tenant or execution IDs produce zero leaf counts or an empty responded-device map where documented.
- Null facet group values are omitted from facet maps.
- Malformed cursors fail fast with `InvalidCursorException`.
- Backward pagination reverses the database direction; the caller is responsible for presenting the returned rows in display order when needed.
- Non-`_id` cursors include the object ID tie breaker, preventing duplicate or skipped rows when timestamps are equal.

## Performance Characteristics

The repository design is intended for large execution histories:

- Keyset pagination avoids the increasing skip cost of offset pagination.
- The extra-row convention detects additional pages without a separate existence query.
- Compound sorting by the requested field and `_id` is deterministic.
- Facets use MongoDB grouping rather than loading all rows into application memory.
- Schedule progress is aggregated for all execution IDs on a page in one pipeline.
- Organization IDs are resolved for all machines before one bulk insert.
- Leaf status summaries use counts instead of loading individual result rows.

The source comments identify tenant-scoped compound indexes as important for leaf aggregation. Exact index declarations are outside the supplied module components and should be documented from the Mongo configuration or mapping definitions when available.

## Integration Boundaries

The module is consumed by higher-level RMM and API functionality that supplies:

- `RunningExecutionRows` for dispatch persistence.
- `ExecutionOwnerScope` and `ScriptExecutionQueryFilter` for history queries.
- `ScheduleRunQueryFilter` for schedule-run queries.
- Sort, cursor, and page-size arguments for UI pagination.
- `ExecutionStatus` values produced by execution-result processing.

It depends on the data document model for `ScriptExecution` and `ScheduleScriptExecution`, the device organization lookup, MongoDB, Spring Data MongoDB, and the shared `InvalidCursorException` type. The repository belongs to the Maven artifact `com.openframe.oss:openframe-data-mongo-sync`, published at version `7.3.41` in the repository ecosystem facts.

## Operational Invariants

Maintainers changing this module should preserve these invariants:

1. Every history query remains tenant-scoped.
2. Owner predicates must match the selected owner type and must not leak across scripts, schedules, or software actions.
3. Cursor comparisons must use the same sort direction and tie-breaker as the query.
4. Cursor parsing must remain fail-fast; silently ignoring a bad cursor can return a misleading page.
5. Facets must omit only their own filter arm, not shared constraints such as tenant or date range.
6. Schedule responded counts must count distinct machines, not leaf rows.
7. Dispatch-time organization must remain attached to the historical leaf row.
8. A schedule header must not be considered settled while queued or running leaves remain.
9. Failed leaves take precedence over script errors when deriving a settled status.
10. Search input must remain a literal, case-insensitive substring match.

## Summary

Script Execution History is the persistence boundary between RMM execution events and the history views that expose them. The leaf repository handles durable per-machine execution state, tenant-safe owner queries, filtering, search, facets, and keyset pagination. The schedule repository handles run-level pagination and derives progress from the same leaf state through batch aggregation. Together, the components provide scalable history reads without moving filtering, cursor correctness, or distinct-device accounting into application-level loops.
