# Rmm Policy Repository

The Rmm Policy Repository module is the MongoDB persistence boundary for remote monitoring and management (RMM) policies, scripts, schedules, execution state, and software actions. It is part of the `openframe-data-mongo-sync` artifact and uses Spring Data MongoDB's `MongoTemplate` for queries that require bulk writes, keyset pagination, aggregation, tenant isolation, or conditional state transitions.

The module contains repository interfaces and MongoDB-backed implementations under `com.openframe.data.repository.rmm`. It does not define the RMM documents themselves. Instead, it persists and queries document types from the RMM document model, including `Script`, `ScriptExecution`, `ScheduleScript`, `ScheduleScriptExecution`, `PackageAutoUpdatePolicy`, and `PackageUpdateDeviceState`.

## Module Location and Artifact

- **Artifact:** `com.openframe.oss:openframe-data-mongo-sync`
- **Published version:** `7.3.41`
- **Package:** `com.openframe.data.repository.rmm`
- **Persistence technology:** MongoDB through Spring Data `MongoTemplate`
- **Primary boundary:** tenant-scoped RMM data access and read-model aggregation

The module is consumed by higher-level API and service modules in the OpenFrame OSS Library ecosystem. The repository is published from [flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib).

## Responsibilities

The module provides five related persistence capabilities:

1. **Policy lifecycle management** for package auto-update policies, including bulk enablement, settings updates, and mutually exclusive policy disabling.
2. **Script and schedule browsing** with tenant-scoped filters, search, stable sorting, cursor pagination, counts, and facets.
3. **Execution recording and inspection** for per-machine script execution leaves and per-schedule execution headers.
4. **Software action read models** that reconcile aggregate action results with per-machine execution leaves.
5. **Atomic state transitions** for package update device state, preventing duplicate completion of a device action.

## Architecture Overview

The interfaces form the application-facing contract. Their implementations translate those contracts into MongoDB queries, bulk operations, and aggregation pipelines. Most list APIs use a shared pattern: construct a tenant-scoped predicate, add optional filters and escaped substring search, apply a stable keyset cursor, and return either a page or an aggregate count.

```mermaid
flowchart LR
    callers["RMM Services and API Resolvers"] --> contracts["RMM Repository Interfaces"]
    contracts --> queries["MongoTemplate Queries"]
    contracts --> bulk["Bulk Policy Writes"]
    contracts --> aggregate["MongoDB Aggregation Pipelines"]
    queries --> mongo["MongoDB RMM Collections"]
    bulk --> mongo
    aggregate --> mongo

    subgraph lifecycle["RMM Lifecycle Data"]
        scripts["Scripts"]
        schedules["Schedules"]
        executions["Execution Leaves"]
        policies["Auto Update Policies"]
        actions["Software Actions"]
    end

    mongo --> scripts
    mongo --> schedules
    mongo --> executions
    mongo --> policies
    mongo --> actions
```

## Repository Components

### Package Auto-Update Policy Repository

`CustomPackageAutoUpdatePolicyRepository` manages enabled package policies for machines. Its implementation uses unordered bulk upserts for enablement and multi-document updates for settings and disablement.

- `enable` deduplicates machine identifiers and upserts one policy per tenant, machine, package manager, and package name.
- `updateSettings` updates settings, actor, and timestamp for matching enabled policies without changing `lastVersion`.
- `disableBySoftwareId` disables every enabled policy for a tenant and software identifier.
- `disableOthersOfSoftware` disables enabled policies for the same software when they belong to another machine, package manager, or package name. This supports the invariant that a machine keeps one active policy per software.
- `findSoftwareIds` and `findEnabledSoftwareIds` return distinct linked software identifiers.

Enablement preserves an existing software link when the incoming template does not provide one. Creation metadata is set only on insert, while update metadata is refreshed on every enablement.

### Package Update Device State Repository

`CustomPackageUpdateDeviceStateRepository` exposes a conditional completion operation. `finishInProgress` matches tenant, request, machine, and `IN_PROGRESS` status in one update. It writes the terminal status, failure message, and update time, then reports whether a document was modified.

This makes completion idempotent at the persistence boundary: a retry cannot transition a row that another worker has already completed.

### Script Repository

`CustomScriptRepository` supports tenant-scoped script listing and management views.

- Lists scripts with status, shell, supported-platform, author, and tag filters.
- Escapes user search text and applies case-insensitive substring matching to `name`.
- Hides soft-deleted scripts by default while allowing explicit status filters to request them.
- Excludes system and software-managed script types from the managed-script view.
- Resolves script tag filters through the `tag_assignments` collection.
- Provides shell, platform, and author facet counts.
- Uses keyset pagination over `_id`, `name`, `createdAt`, or `updatedAt`, with `_id` as the tie-breaker.

The cursor carries the active sort position and row identifier. Invalid or mismatched cursors fail with `InvalidCursorException` rather than silently changing the result set.

### Script Schedule Repository

`CustomScriptScheduleRepository` provides the corresponding tenant-scoped schedule view.

- Filters by status, supported platform, author, and start-time range.
- Hides deleted schedules by default.
- Searches schedule names with escaped, case-insensitive substring matching.
- Supplies platform and author facets.
- Supports keyset pagination over `_id`, name, start time, repeat interval, and computed device count.

Two sort modes require aggregation rather than a simple `find` query:

- **Device count:** looks up assignments from `script_schedules_machines_assigned`, computes the count, and pages over `(deviceCount, _id)`.
- **Start time:** adds a trigger bucket so `DEVICE_ONLINE` schedules, which have no start time, have deterministic placement, then pages over `(triggerBucket, startAt, _id)`.

Null sort values are handled explicitly so ascending and descending pagination do not skip the null group.

### Script Execution Repository

`CustomScriptExecutionRepository` persists and reads per-machine execution leaves.

- `saveRunning` and `saveQueued` create one leaf per requested machine with shared execution metadata.
- Lookup methods read a machine's execution for one script or a set of scripts using the primary read preference.
- `findPage` supports script, schedule, or software ownership scopes.
- Filters include status, initiator, machine, excluded source, test-run exclusion, and dispatch-time range.
- Search spans execution identifier, machine identifier, standard output, and standard error.
- Facets expose status, initiator, and machine counts while excluding the facet's own active filter.
- `countLeavesByStatus` summarizes queued, running, failed, and script-error leaves.

Non-identifier sorting uses a compound cursor containing the sort timestamp and `_id`. The implementation explicitly handles null timestamps and reverses the effective scan direction for backward pagination.

### Schedule Script Execution Repository

`CustomScheduleScriptExecutionRepository` provides the schedule-level execution header view.

- Pages fires for one tenant and schedule.
- Filters by status, dispatch-time range, and execution identifier search.
- Supports `_id` and `dispatchedAt` sorting.
- Counts the full matching result set independently of pagination.
- Returns facets for status and initiator.
- Aggregates terminal leaves in `script_executions` to count distinct machines that have responded for each execution.

The responded-device aggregation groups first by `(executionId, machineId)` and then by execution identifier. This avoids counting multiple script leaves from the same machine more than once.

### Software Action Aggregation Repository

`SoftwareActionAggregationRepositoryImpl` creates a read model for software actions from `SoftwareActionResult` documents and related `script_executions` leaves.

The pipeline:

1. Matches tenant, action, kind, package manager, and package-name search filters.
2. Looks up execution leaves for the action's execution identifier and tenant.
3. Collects distinct responded and waiting machines.
4. Reconciles live status using waiting, in-progress, unsuccessful, and completed precedence.
5. Derives dispatch and finish timestamps from execution leaves where necessary.
6. Projects a `SoftwareActionSummary`.
7. Excludes scheduled rows from the normal action list and applies requested status filters.

Supported sort keys include dispatch time, status rank, package name, total machine count, and responded machine count. The implementation adds deterministic secondary keys so equal values remain stable across pages.

## Data Flow

The principal RMM execution flow starts with a script or software action, creates per-machine leaves, and later updates or aggregates those leaves as agents respond.

```mermaid
sequenceDiagram
    participant Service as "RMM Service"
    participant Repo as "RMM Repository"
    participant Mongo as "MongoDB"
    participant Agent as "RMM Agent"

    Service->>Repo: Create queued or running execution leaves
    Repo->>Mongo: Insert one leaf per machine
    Service->>Agent: Dispatch script or package action
    Agent-->>Service: Return execution result
    Service->>Repo: Complete package state conditionally
    Repo->>Mongo: Update only IN_PROGRESS state
    Service->>Repo: Read execution or action summary
    Repo->>Mongo: Aggregate per-machine leaves
    Mongo-->>Repo: Return counts and reconciled status
    Repo-->>Service: Return page or summary
```

## Query and Pagination Model

### Tenant Isolation

Every list, count, facet, lookup, and aggregation is constrained by `tenantId` where the data model supports tenant ownership. Aggregations that join related collections carry the tenant constraint into the lookup expression. This prevents records with the same execution or schedule identifier in another tenant from affecting counts.

### Keyset Pagination

The list repositories use keyset pagination instead of offset pagination for stable traversal over changing collections. The general cursor shape is:

- `_id` sort: the raw MongoDB `ObjectId` value encoded as hexadecimal.
- Other scalar or instant sorts: `<sortValue>|<objectId>`.
- Schedule start-time sort: `<triggerBucket>|<epochMillis>|<objectId>`.

The active sort value and `_id` tie-breaker are always evaluated together. Backward requests invert the scan direction and allow callers to reverse the returned page for display order.

Invalid cursor syntax, invalid object identifiers, invalid timestamps, and incompatible cursor shapes raise `InvalidCursorException`.

### Search Safety

Free-text search is treated as a literal substring. Implementations use `Pattern.quote` before constructing case-insensitive regular expressions, preventing user-entered regular-expression metacharacters from changing query behavior.

### Facets and Counts

Counts use the same tenant, search, and filter predicates as the corresponding list. A facet removes only its own filter arm so the UI can continue to display all selectable values. Array facets, such as supported platforms, are unwound before grouping.

## State and Consistency Guarantees

- Policy enablement is bulk and unordered, allowing independent machine upserts to proceed efficiently.
- Policy updates preserve `lastVersion` when only settings change.
- Policy disablement records the actor and update time.
- Package device completion is a compare-and-set transition from `IN_PROGRESS`.
- Execution summaries distinguish queued or running leaves from terminal leaves.
- Responded-machine counts are distinct by machine, not by leaf row.
- Primary reads are used for execution lookups and status counts where an immediately consistent result is required.
- All cursor queries use deterministic tie-breakers to prevent duplicates and gaps at equal sort values.

## Integration Boundaries

The module depends on the surrounding data and foundation layers for document classes, filters, cursor exceptions, and MongoDB configuration. It is intended to be called by service or API layers rather than directly by UI clients.

Within the published library, the module belongs to `com.openframe.oss:openframe-data-mongo-sync:7.3.41`. The library also publishes related RMM-facing artifacts such as API service core, machine delivery, event processing, and stream service components. Those components may consume these repository contracts to expose API views, dispatch work, or process agent events.

## Operational Considerations

- MongoDB indexes should cover tenant identifiers and the leading fields used by frequent list and execution predicates.
- Aggregation-heavy views, especially device-count schedules and software-action summaries, should be monitored for lookup and grouping cost.
- Callers should request one more row than the visible page size when they need to determine whether another page exists.
- Cursor values must be treated as opaque by callers and preserved with the active sort field and direction.
- Empty machine or identifier collections are handled as no-op or empty-result cases in the relevant repository methods.
- Changes to public repository interfaces can affect downstream services that consume the `openframe-data-mongo-sync` artifact.

## Source Files

The module implementation is located in the `openframe-data-mongo-sync` source tree:

- [CustomPackageAutoUpdatePolicyRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageAutoUpdatePolicyRepository.java)
- [CustomPackageUpdateDeviceStateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageUpdateDeviceStateRepository.java)
- [CustomScheduleScriptExecutionRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScheduleScriptExecutionRepository.java)
- [CustomScriptExecutionRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptExecutionRepository.java)
- [CustomScriptRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptRepository.java)
- [CustomScriptScheduleRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomScriptScheduleRepository.java)
- [SoftwareActionAggregationRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/SoftwareActionAggregationRepositoryImpl.java)

The implementation classes with the corresponding `Impl` suffix are in the same directory and provide the MongoDB behavior described above.
