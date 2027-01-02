# Repository Rmm Policy

The Repository Rmm Policy module provides the MongoDB-backed persistence boundary for remote monitoring and management (RMM) software policies, scripts, schedules, script executions, and package-action summaries. It lives in the `openframe-data-mongo-sync` library and is implemented with Spring Data MongoDB's `MongoTemplate` for queries that require conditional writes, aggregation, faceted filtering, or keyset pagination.

The module is deliberately tenant-scoped. Repository methods include tenant predicates in their queries, preserve device or organization context when execution rows are created, and reject malformed pagination cursors rather than silently changing the result set.

## Responsibilities

- Manage per-device package auto-update policies, including enable, settings updates, selective disablement, and tenant-level software lookups.
- Transition package-update device state exactly once from `IN_PROGRESS` to a terminal status.
- Persist script execution rows for queued and running work and query execution history by script, schedule, software action, or tenant.
- Query scheduled script runs with filters, search, facets, response progress, and stable cursor pagination.
- Query scripts and schedules with tenant filters, soft-delete shielding, search, facets, and stable sorting.
- Aggregate software-action results from action documents and per-device execution leaves into a single operational summary.

## Architecture Overview

The module uses repository interfaces as the application-facing contract and `MongoTemplate` implementations for explicit MongoDB predicates and aggregation pipelines. The RMM document collections are the source of truth; action summaries are reconstructed from leaf execution state when necessary.

```mermaid
flowchart TD
    ApiLayer["API and service layer"] --> RepositoryContracts["RMM repository contracts"]
    RepositoryContracts --> PolicyStore["Package policy writes"]
    RepositoryContracts --> ExecutionStore["Script and schedule execution queries"]
    RepositoryContracts --> DefinitionStore["Script and schedule queries"]
    RepositoryContracts --> ActionStore["Software action aggregation"]
    PolicyStore --> Mongo["MongoDB collections"]
    ExecutionStore --> Mongo
    DefinitionStore --> Mongo
    ActionStore --> Mongo
    ActionStore --> ExecutionStore
```

## Component Groups

### Package Policy State

`CustomPackageAutoUpdatePolicyRepository` and its implementation maintain one enabled package policy per machine and software/package combination. Writes use unordered bulk upserts, preserve the previous package version where applicable, and update audit fields. Selective disable operations support both unrestricted tenant operations and device subsets supplied after authorization checks.

`CustomPackageUpdateDeviceStateRepository` performs a conditional `IN_PROGRESS` to terminal transition for a package update device. The boolean result distinguishes a successful first completion from a duplicate or late result.

### Script Execution History

`CustomScriptExecutionRepository` creates one execution row per target machine and supports owner-scoped history for scripts, schedules, and software actions. List queries share predicates with counts and facets so the UI can paginate without changing the meaning of totals. Search is escaped and case-insensitive across execution identifiers, machine identifiers, standard output, and standard error.

`CustomScheduleScriptExecutionRepository` provides schedule-level run headers. It counts distinct responding machines from terminal leaf executions and exposes status and initiator facets over the same filtered scope.

### Script and Schedule Definitions

`CustomScriptRepository` and `CustomScriptScheduleRepository` provide tenant-scoped list APIs. Both hide soft-deleted records by default, allow explicit status filters, and use a stable `_id` tie-breaker for non-unique sort values. Script queries additionally resolve tag assignments and expose shell, platform, and author facets. Schedule queries support platform and author facets, start-time ranges, and device-count or trigger-aware aggregation paths.

### Software Action Summaries

`SoftwareActionAggregationRepositoryImpl` starts from software-action result documents, joins matching `script_executions`, and derives response counts and live status. Waiting devices take precedence over in-progress devices, which take precedence over failed and completed outcomes. The same pipeline supports pages, totals, facets, and lookup by execution identifier.

## Data Flow

A software action is represented by an action-level result and one or more machine-level execution leaves. The repository layer reconciles these records before returning a summary.

```mermaid
flowchart LR
    ActionResult["Software action result"] --> Join["Tenant and execution ID lookup"]
    ExecutionLeaves["Script execution leaves"] --> Join
    Join --> Counts["Distinct responded and waiting machines"]
    Counts --> Status["Derived action status"]
    Status --> Summary["Software action summary"]
```

## Query and Pagination Model

The list repositories use keyset pagination rather than offset pagination for large RMM collections. The active sort value is paired with `_id` whenever the sort value is not unique. Backward requests reverse the scan direction and callers reverse the returned page for display.

Supported cursor behaviors include:

- Plain ObjectId cursors when sorting by `_id`.
- Compound cursors such as `sortValue|objectId` for script, schedule, and execution queries.
- Compound trigger-aware cursors for schedule `startAt` ordering.
- Device-count cursors generated after an aggregation computes the visible assignment count.
- Explicit `InvalidCursorException` failures for malformed or incompatible cursor values.

```mermaid
sequenceDiagram
    participant Client as "RMM client"
    participant Service as "RMM service"
    participant Repository as "Mongo repository"
    participant Mongo as "MongoDB"

    Client->>Service: Request first page with filters and sort
    Service->>Repository: Find page with no cursor
    Repository->>Mongo: Match, sort, and limit
    Mongo-->>Repository: Page plus boundary row
    Repository-->>Service: Rows and encoded cursor
    Service-->>Client: Connection page and counts
    Client->>Service: Request next page with cursor
    Service->>Repository: Find page with keyset cursor
    Repository->>Mongo: Apply strict boundary predicate
    Mongo-->>Repository: Next stable page
    Repository-->>Service: Rows and next cursor
    Service-->>Client: Continuation page
```

## Tenant and Authorization Boundaries

Every list, count, facet, and state transition is tenant-qualified. Device-scoped policy writes are annotated with `CustomerScopeBypass` because the caller is expected to have already reduced the machine set through authorization checks; the policy collection itself does not carry customer ownership. Schedule device-count aggregation compensates for customer-limited callers by excluding assigned machines that are not visible through the tenant-aware machine query.

Execution rows copy the machine's current organization at dispatch time. This preserves historical ownership even if a device later moves to another organization.

## Consistency and Failure Semantics

- Empty machine collections produce no policy or execution writes.
- Bulk policy enabling is unordered to avoid serializing independent machine updates.
- Policy disabling returns MongoDB's modified count, making the operation idempotent for already-disabled rows.
- Package device completion updates only rows still marked `IN_PROGRESS`, preventing duplicate result handling.
- Primary reads are used for point lookups and status counts where the caller needs current execution state.
- Facets omit null group keys because they do not represent selectable UI values.
- Search strings are quoted before being used as regular expressions, preventing user input from becoming arbitrary regex syntax.

## Operational Considerations

The aggregation-heavy methods should be evaluated with the tenant, owner, and status predicates present in production indexes. Page methods intentionally fetch one extra row when the service needs to detect a following page. Software-action summaries can scan both the action-result collection and `script_executions`; execution identifiers and tenant identifiers therefore form important query boundaries.

The module publishes as part of the Maven artifact `com.openframe.oss:openframe-data-mongo-sync`, version `7.3.41` in the indexed repository state. It is consumed by the OpenFrame OSS Tenant service as part of that service's RMM data access layer.

## Detailed Component Documentation

The implementation is divided into focused concerns. See the generated child documentation for repository-level behavior and query semantics:

- [Package Policy State](package-policy-state.md) covers package auto-update policy writes and package-update device-state completion.
- [Script Execution History](script-execution-history.md) covers machine-level execution rows, schedule-run headers, progress aggregation, and execution-history queries.
- [Script And Schedule Definitions](script-and-schedule-definitions.md) covers tenant-scoped script and schedule lists, filters, facets, and keyset pagination.
- [Software Action Aggregation](software-action-aggregation.md) covers the read model that reconciles software-action results with device execution leaves.

## Source Location

The implementation is in the `openframe-data-mongo-sync` module under `src/main/java/com/openframe/data/repository/rmm`. The current module contains repository contracts and MongoTemplate implementations for package policies, scripts, schedules, executions, and software-action summaries.
