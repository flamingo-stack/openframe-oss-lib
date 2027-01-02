# Software Action Aggregation

The Software Action Aggregation module provides the MongoDB read model for software-action history in the Remote Monitoring and Management (RMM) domain. It combines one software-action result with the device-level records stored in `script_executions`, reconciles the aggregate status and machine counters, and returns compact `SoftwareActionSummary` values for lists, detail views, counts, and facets.

The module contains one implementation:

- `SoftwareActionAggregationRepositoryImpl`, a Spring Data repository backed by `MongoTemplate`.

It belongs to the repository layer of the RMM policy area. Related persistence behavior is documented in [Repository RMM Policy](repository-rmm-policy.md), while script definitions and execution history are documented in [Script and Schedule Definitions](script-and-schedule-definitions.md) and [Script Execution History](script-execution-history.md).

## Purpose And Responsibilities

Software actions can be dispatched to multiple machines. Their durable parent record contains the requested package operation, while individual device outcomes are recorded separately. The Software Action Aggregation module presents those two levels as one consistent summary.

Its responsibilities are to:

- scope every query to a tenant;
- filter actions by action type, kind, package manager, status, and package-name search;
- join parent software-action results to matching device executions by tenant and execution ID;
- calculate distinct responded and waiting machine counts;
- derive a live aggregate status from device execution states;
- recover dispatch and finish timestamps from device records when the parent record is incomplete;
- exclude scheduled rows from normal result sets;
- provide deterministic sorting, pagination, counting, faceting, and execution-ID lookup; and
- map MongoDB documents into `SoftwareActionSummary` objects and enum values.

## Position In The RMM Persistence Layer

The implementation reads from the software-action result collection through the `SoftwareActionResult` mapping and joins the `script_executions` collection. It is a read-oriented aggregation repository: it does not create, update, or delete software-action records.

```mermaid
flowchart LR
    Consumer["RMM Query Consumer"] --> Repository["SoftwareActionAggregationRepositoryImpl"]
    Repository --> Parent["SoftwareActionResult Collection"]
    Repository --> Executions["script_executions Collection"]
    Parent --> Summary["SoftwareActionSummary"]
    Executions --> Summary
```

The repository is part of the broader [Repository RMM Policy](repository-rmm-policy.md) area. Script definitions and execution history supply the operational records that this aggregation summarizes; this module owns the cross-record reconciliation needed by software-action views.

## Public Query Operations

### Find A Page

`findPage` builds the common aggregation pipeline, adds a validated sort, applies `skip` and `limit`, and maps each result to a `SoftwareActionSummary`.

Supported sort fields are:

| Requested field | Primary aggregation key | Additional ordering |
| --- | --- | --- |
| `dispatchedAt` | `dispatchedAt` | `executionId` ascending tie-breaker |
| `status` | `statusRank` | `dispatchedAt`, then `executionId` |
| `packageName` | `packageName` | `dispatchedAt`, then `executionId` |
| `totalMachineCount` | `totalMachineCount` | `dispatchedAt`, then `executionId` |
| `respondedMachineCount` | `respondedMachineCount` | `totalMachineCount`, `dispatchedAt`, then `executionId` |

An unknown sort field raises `IllegalArgumentException`. The requested direction is applied to the configured sort keys, while `executionId` remains an ascending final tie-breaker. Negative offsets are normalized to zero before the `$skip` stage.

### Count

`count` runs the same filtering and reconciliation pipeline as a page query, then adds `$count`. An empty result returns `0`.

### Facet

`facet` runs the common pipeline and groups by the requested field. Null group keys are omitted from the returned `Map<String, Integer>`. This supports filter summaries such as status or package-manager distributions, provided the requested field is available in the reconciled document.

### Find By Execution ID

`findByExecutionId` performs a tenant-scoped lookup by `executionId`, reconciles the device executions, projects the summary fields, and returns the first mapped result in an `Optional`. It does not apply the normal scheduled-row exclusion or status filter used by the list pipeline, so it can retrieve a specific record even when it would not appear in the standard page query.

## Query Pipeline

List, count, and facet operations share `pipeline`. The shared sequence is deliberately ordered so filtering on derived status happens only after device-level reconciliation.

```mermaid
flowchart TD
    Start["Query Request"] --> Match["Match Tenant And Input Filters"]
    Match --> Lookup["Lookup Matching Device Executions"]
    Lookup --> Reconcile["Reconcile Counts, Status, And Times"]
    Reconcile --> Project["Project Summary Fields"]
    Project --> Exclude["Exclude Scheduled Rows"]
    Exclude --> StatusFilter["Apply Requested Status Filter"]
    StatusFilter --> Operation{{"Operation?"}}
    Operation -->|"Page"| Sort["Add Sort, Skip, And Limit"]
    Operation -->|"Count"| Count["Count Documents"]
    Operation -->|"Facet"| Group["Group And Count Facet Values"]
    Sort --> Map["Map To SoftwareActionSummary"]
    Count --> Result["Return Numeric Result"]
    Group --> FacetResult["Return Facet Map"]
```

The detail operation follows the same lookup, reconciliation, and projection stages but starts with a direct tenant and execution-ID match.

## Input Filtering

`matchDoc` always begins with `tenantId`. Optional filter clauses are added as follows:

- **Actions:** `action` must be in the enum names supplied by `filter.getActions()`.
- **Kinds:** `kind` must match a requested kind, or a legacy row with a null `kind` may match through its `action` value. This preserves compatibility with records written before kind was stored separately.
- **Engines:** `packageManager` must match the requested `PackageManagerType` names.
- **Search:** a non-blank search value is trimmed, quoted with `Pattern.quote`, and applied as a case-insensitive regular expression against `packageName`.
- **Statuses:** requested statuses are applied after reconciliation. `SCHEDULED` is removed from the status list, because scheduled actions are excluded from normal list results.

The tenant predicate is present on both the parent match and the execution lookup. This prevents an execution with a matching ID in another tenant from contributing to the aggregate.

## Device Execution Reconciliation

The `$lookup` stage joins `script_executions` using the parent `executionId` and `tenantId`. It accepts only execution records whose `softwareAction` is not null. The lookup groups matching leaves into a single intermediate document containing:

| Intermediate value | Calculation |
| --- | --- |
| `responded` | Distinct machine IDs whose execution status is terminal: `SUCCESS`, `SCRIPT_ERROR`, or `FAILED` |
| `waiting` | Distinct machine IDs with `RUNNING` status and `waiting` set to true |
| `hasInProgress` | Set when any execution is `QUEUED` or `RUNNING` |
| `failed` | Set when any execution is `SCRIPT_ERROR` or `FAILED` |
| `firstDispatchedAt` | Minimum device dispatch timestamp |
| `lastFinishedAt` | Maximum device finish timestamp |
| `execCount` | Number of matching device execution records |

Machine IDs are collected with `$addToSet`. The aggregation uses conditional null entries for non-matching records, then removes null before calculating the set size. This makes the counts distinct per machine rather than counts of execution documents.

```mermaid
flowchart TD
    ParentRecord["Software Action Result"] --> Join["Match Execution ID And Tenant ID"]
    Join --> Valid["Keep Records With Software Action"]
    Valid --> Group["Group Device Executions"]
    Group --> Responded["Distinct Terminal Machine IDs"]
    Group --> Waiting["Distinct Waiting Machine IDs"]
    Group --> Progress["Any Queued Or Running Record"]
    Group --> Failure["Any Script Error Or Failed Record"]
    Group --> Times["First Dispatch And Last Finish"]
    Responded --> Counts["Reconciled Machine Counts"]
    Waiting --> Counts
    Progress --> Status["Aggregate Status"]
    Failure --> Status
    Counts --> Summary["Software Action Summary"]
    Status --> Summary
    Times --> Summary
```

## Aggregate Status Rules

When at least one device execution exists, the repository derives a live status with the following precedence:

1. **Waiting:** if one or more machines are waiting, the action is `WAITING`.
2. **In progress:** otherwise, if any machine is `QUEUED` or `RUNNING`, the action is `IN_PROGRESS`.
3. **Failed:** otherwise, if any machine has `SCRIPT_ERROR` or `FAILED`, the action is `FAILED`.
4. **Completed:** otherwise, the action is `COMPLETED`.

If no matching device execution exists, the original parent `status` is retained. This is important for actions whose parent row exists before device leaves are written.

The aggregate status precedence can be represented as follows:

```mermaid
flowchart TD
    HasLeaves{{"Any Device Executions?"}}
    HasLeaves -->|"No"| ParentStatus["Keep Parent Status"]
    HasLeaves -->|"Yes"| HasWaiting{{"Any Waiting Machine?"}}
    HasWaiting -->|"Yes"| Waiting["WAITING"]
    HasWaiting -->|"No"| HasProgress{{"Any Queued Or Running Machine?"}}
    HasProgress -->|"Yes"| InProgress["IN_PROGRESS"]
    HasProgress -->|"No"| HasFailure{{"Any Failed Machine?"}}
    HasFailure -->|"Yes"| Failed["FAILED"]
    HasFailure -->|"No"| Completed["COMPLETED"]
```

This ordering intentionally gives `WAITING` higher precedence than `IN_PROGRESS`, matching the package-update roll-up behavior documented in the implementation.

## Timestamp And Counter Semantics

After status reconciliation, the repository adds the summary values:

- `respondedMachineCount` is the number of distinct terminal machine IDs when executions exist, otherwise zero.
- `waitingMachineCount` is the number of distinct waiting machine IDs when executions exist, otherwise zero.
- `dispatchedAt` uses the parent value when present, and falls back to `firstDispatchedAt` from device executions.
- `finishedAt` is populated from `lastFinishedAt` only when the reconciled status is `COMPLETED` or `FAILED`; otherwise it is null.

`totalMachineCount` is projected from the parent software-action result and is not recomputed from the lookup. Consequently, the summary can distinguish the intended target population from the number of devices that have responded.

## Projection And Mapping

`projectDoc` removes MongoDB `_id` and retains the fields needed by `SoftwareActionSummary`:

- execution identity: `executionId`, `bundleId`, and `scheduleId`;
- software operation: `packageManager`, `packageName`, `version`, `action`, and `kind`;
- ownership and provenance: `initiatedBy`;
- progress: `totalMachineCount`, `respondedMachineCount`, and `waitingMachineCount`; and
- lifecycle: `status`, `dispatchedAt`, and `finishedAt`.

If `kind` is absent, the projection falls back to `action`, preserving a meaningful kind for legacy records. The mapper converts string values to `PackageManagerType`, `SoftwareAction`, `SoftwareActionKind`, and `SoftwareActionStatus` using `Enum.valueOf`. A missing value maps to null; an unrecognized non-null value will fail enum conversion and should therefore be prevented by data compatibility controls.

Dates represented as BSON `Date` values are converted to `Instant`. Numeric values are converted to primitive integers, with missing or non-numeric values defaulting to zero.

## Status Ordering And Pagination

Status sorting uses `SoftwareActionStatus.SORT_ORDER`, transformed into a MongoDB `$indexOfArray` expression called `statusRank`. This keeps the user-visible status order in the enum rather than relying on lexical ordering of status names.

Every page sort also appends `dispatchedAt` and ascending `executionId`. The deterministic execution-ID tie-breaker prevents records with equal primary sort values from moving unpredictably between pages.

The effective page flow is:

```mermaid
sequenceDiagram
    participant Client as Query Consumer
    participant Repo as Aggregation Repository
    participant Mongo as MongoDB
    Client->>Repo: Request page with filters, sort, offset, and limit
    Repo->>Repo: Build match, lookup, reconcile, and project stages
    Repo->>Mongo: Aggregate parent and device records
    Mongo-->>Repo: Reconciled documents
    Repo->>Repo: Add status rank when requested
    Repo->>Repo: Sort, skip, and limit
    Repo-->>Client: Software action summaries
```

## Data Isolation And Failure Boundaries

The implementation applies tenant isolation in both places where records are selected:

- the parent software-action match requires the requested `tenantId`; and
- the lookup compares each device execution's tenant ID with the parent tenant ID.

The repository also validates sort fields before executing MongoDB work. It returns empty optionals and zero counts for missing data rather than manufacturing summary values. It does not catch aggregation or enum-conversion exceptions, so infrastructure failures and schema incompatibilities remain visible to the service layer.

## Relationship To Neighboring Modules

- [Repository RMM Policy](repository-rmm-policy.md) provides the surrounding persistence boundary for RMM policy and software operations.
- [Script and Schedule Definitions](script-and-schedule-definitions.md) covers the definitions that can produce scheduled or dispatched executions.
- [Script Execution History](script-execution-history.md) covers execution-history persistence that supplies the device-level records consumed by the lookup.

These references are intentionally limited to documentation files verified in the current documentation directory. The source component supplied for this module does not include a source-link header, so this document does not invent a code URL.

## Operational Summary

At runtime, Software Action Aggregation turns denormalized software-action and device-execution records into a tenant-safe, pageable read model:

1. select parent actions by tenant and optional filters;
2. join matching device executions;
3. calculate distinct machine participation and execution flags;
4. derive the aggregate status using waiting, progress, and failure precedence;
5. repair timestamps from device records when necessary;
6. exclude scheduled rows from normal list-oriented operations;
7. sort, count, facet, or locate the requested records; and
8. map the resulting documents to `SoftwareActionSummary`.

This design keeps write models and device execution history separate while giving RMM consumers one consistent representation of software-action progress.