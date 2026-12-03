# Repository Implementations

The Repository Implementations module contains the MongoDB-backed custom repository implementations for OS update management. It belongs to the `data-mongo-sync` area and supplies the query logic that is not expressed by standard Spring Data repository methods.

The module implements four repository contracts:

- `CustomDeviceOsPendingUpdateRepositoryImpl` retrieves pending updates for a page of devices.
- `CustomDeviceOsStateRepositoryImpl` aggregates device state into OS-version summaries.
- `CustomDeviceOsUpdateHistoryRepositoryImpl` reads update history and derives the latest successful installation for each device.
- `CustomOsUpdateRepositoryImpl` filters, sorts, counts, pages, and selects stale OS update records for enrichment.

All four classes are Spring `@Repository` components. Lombok `@RequiredArgsConstructor` supplies constructor injection for `MongoTemplate`, so database access remains centralized through Spring Data MongoDB's template API.

## Module Scope

Repository Implementations is the implementation layer beneath the OS update repository interfaces. It translates domain-level filters, cursors, and pagination requests into MongoDB queries or aggregation pipelines, then maps database results to OS update documents and projection models.

The surrounding OS update repository area also contains the repository interfaces and projection models. The interfaces define the operations described here, while the projection models represent grouped or reduced results such as device counts and installed-device pages.

```mermaid
flowchart TD
    Contracts["OS Update Repository Interfaces"] --> Implementations["Repository Implementations"]
    Implementations --> Template["Spring Data MongoTemplate"]
    Template --> Queries["MongoDB Queries"]
    Template --> Aggregations["MongoDB Aggregation Pipelines"]
    Queries --> Documents["OS Update Documents"]
    Aggregations --> Projections["OS Update Projection Models"]
```

## Architecture Overview

The implementation classes share several design characteristics:

- Tenant criteria are applied to tenant-scoped operations.
- Optional device, platform, classification, severity, identifier, and search filters are translated into `Criteria` objects.
- Cursor-based pagination uses a stable primary sort key plus a tie-breaker such as machine ID or MongoDB object ID.
- Read operations return bounded pages using MongoDB `limit` stages or query limits.
- Aggregation-based methods reduce database records before mapping them to projection types.
- Invalid cursor components are converted into `BadRequestException` where the cursor format requires explicit validation.

```mermaid
flowchart LR
    Request["Repository Method Request"] --> Filters["Tenant and Domain Filters"]
    Filters --> QueryBuilder["Criteria or Aggregation Builder"]
    Cursor["Optional Keyset Cursor"] --> QueryBuilder
    Sort["Sort and Page Limit"] --> QueryBuilder
    QueryBuilder --> Mongo["MongoTemplate"]
    Mongo --> Result["Documents or Projection Results"]
```

## Pending Update Repository

`CustomDeviceOsPendingUpdateRepositoryImpl` implements pending-update paging for a tenant, platform, and OS update identifier.

### Device Page Query

`findDevicePage` builds a query over `DeviceOsPendingUpdate` with these required constraints:

1. `tenantId` equals the requested tenant.
2. `platform` equals the requested `OsPlatform`.
3. `identifier` equals the requested update identifier.
4. `machineId` is not in the excluded machine collection.
5. When supplied, `machineId` is in the requested machine collection.
6. When supplied, the cursor selects records after the cursor position.

Results are sorted by `discoveredAt` descending and then `machineId` descending. The second sort key makes the page boundary deterministic when multiple devices share the same discovery timestamp.

The query is limited to the requested page size and maps directly to `DeviceOsPendingUpdate` documents.

### Pending Update Cursor

`encodeDeviceCursor` encodes `discoveredAt` and `machineId` through `OsUpdateKeysetCursor`. The private `after` method applies the corresponding exclusive boundary:

- records with an earlier `discoveredAt`, or
- records with the same `discoveredAt` and a lower `machineId`.

This is keyset pagination rather than offset pagination. It avoids repeatedly scanning and skipping earlier pages as the result set grows.

```mermaid
flowchart TD
    PendingRequest["Pending Update Page Request"] --> TenantPlatform["Match Tenant, Platform, and Identifier"]
    TenantPlatform --> DeviceFilter["Apply Included and Excluded Machine Filters"]
    DeviceFilter --> CursorCheck{{"Cursor Supplied?"}}
    CursorCheck -->|"No"| SortPending["Sort by Discovered Time and Machine ID"]
    CursorCheck -->|"Yes"| Boundary["Apply Exclusive Keyset Boundary"]
    Boundary --> SortPending
    SortPending --> LimitPending["Limit Page Size"]
    LimitPending --> PendingRows["Pending Device Rows"]
```

## Device State Repository

`CustomDeviceOsStateRepositoryImpl` implements OS-version summary paging over `DeviceOsState` documents.

### OS-Version Aggregation

`findOsVersionPage` first restricts records to the tenant and platform. It excludes records whose `osVersion` is null and can additionally restrict the input to a collection of machine IDs.

The aggregation has three logical phases:

1. Group by OS version, OS build, and product name, counting the records in each combination.
2. Group the intermediate results by OS version, collecting build counts and product-name counts into arrays.
3. Sort by the grouped `_id` in descending order and limit the page.

The result is mapped to `OsVersionDeviceCounts`. Each result represents an OS version and contains nested counts for its builds and product names.

### OS-Version Cursor

The method treats the cursor as an OS-version boundary. With no cursor, it accepts every non-null OS version. With a cursor, it requires `osVersion` to be less than the cursor value, matching the descending page order.

Because the method groups by OS version before sorting and limiting, the page contains version-level summaries rather than individual device records.

```mermaid
flowchart TD
    StateRequest["OS Version Summary Request"] --> MatchState["Match Tenant, Platform, and Optional Machines"]
    MatchState --> VersionFilter["Require OS Version and Apply Cursor"]
    VersionFilter --> GroupDetails["Group by Version, Build, and Product"]
    GroupDetails --> GroupVersion["Group by OS Version"]
    GroupVersion --> SortVersions["Sort Versions Descending"]
    SortVersions --> LimitVersions["Limit Summary Page"]
    LimitVersions --> VersionProjection["OsVersionDeviceCounts"]
```

## Update History Repository

`CustomDeviceOsUpdateHistoryRepositoryImpl` provides both event-history paging and device-level installation summaries.

### Per-Device History

`findPage` restricts `DeviceOsUpdateHistoryEntry` records to one tenant and machine. It sorts by `installedAt` descending and MongoDB `_id` descending, then applies the requested limit.

The history cursor is encoded as epoch milliseconds, a pipe separator, and the hexadecimal MongoDB object ID. The private `after` method validates and parses both parts:

- an invalid timestamp produces a `BadRequestException`;
- an invalid object ID produces a `BadRequestException`;
- a valid cursor selects older installation timestamps, or the same timestamp with a lower object ID.

The object ID tie-breaker preserves a stable order for entries installed at the same instant.

### Latest Successful Installation Per Device

`findInstalledDevicePage` returns one row per device for a specified update identifier. It considers only install operations whose result is either `SUCCEEDED` or `SUCCEEDED_WITH_ERRORS`.

The aggregation:

1. Matches the tenant, update identifier, successful install results, and optional machine IDs.
2. Groups by machine ID and retains the maximum `installedAt` value.
3. Applies an optional keyset boundary.
4. Sorts newest installations first.
5. Limits the page and maps rows to `InstalledOsUpdateDevice`.

`encodeInstalledDeviceCursor` uses installation time and machine ID. After grouping, the machine ID is the aggregation row identifier, which is why the cursor boundary compares the grouped `_id` to the machine ID from the cursor.

```mermaid
flowchart LR
    History["Update History Documents"] --> InstallFilter["Tenant, Identifier, Operation, and Result Filter"]
    InstallFilter --> Latest["Group by Machine and Keep Latest Install"]
    Latest --> HistoryCursor["Apply Installation Cursor"]
    HistoryCursor --> HistorySort["Sort Newest First"]
    HistorySort --> HistoryLimit["Limit Page"]
    HistoryLimit --> InstalledDevices["Installed Device Projection"]
```

## OS Update Repository

`CustomOsUpdateRepositoryImpl` is the most feature-rich implementation in the module. It supports filtered update lists, cursor pagination, option counts, total counts, and stale-record selection for enrichment.

### Filter Construction

The private `matching` method always starts with tenant equality and conditionally adds:

- platform equality;
- classification membership;
- severity membership;
- an explicit null-severity option when `withoutSeverity` is enabled;
- a case-insensitive search across display name, knowledge-base article IDs, and CVE IDs;
- an explicit set of OS update IDs.

Search input is trimmed and passed through `Pattern.quote` before creating the regular expression. This means search text is treated literally rather than as a caller-supplied regular expression.

### Sorted Update Paging

`findPage` supports the sortable fields `firstSeenAt` and `publishedAt`. The default sort is newest `firstSeenAt` first.

The method deliberately handles records with and without a value in the selected sort field as two segments:

1. Rows with a non-null sort value are read first, using the selected sort direction and `_id` as the tie-breaker.
2. Once those rows are exhausted, rows with a null sort value are read, ordered by `_id`.

A cursor contains the selected timestamp when the prior row has a value. When the prior row has no value, the cursor identifies the object ID in the null-value segment. This preserves a predictable ordering even when a sortable field is missing.

`isSortableField` prevents unsupported sort fields from being accepted, while `getDefaultSort` supplies the newest-first `firstSeenAt` behavior.

```mermaid
flowchart TD
    UpdateRequest["OS Update Page Request"] --> BuildFilters["Build Tenant and Optional Filters"]
    BuildFilters --> ParseCursor["Parse Optional Keyset Cursor"]
    ParseCursor --> ValueRows["Read Rows with Sort Value"]
    ValueRows --> ValueComplete{{"Page Still Has Capacity?"}}
    ValueComplete -->|"Yes"| NullRows["Read Rows without Sort Value"]
    ValueComplete -->|"No"| UpdatePage["Return Update Page"]
    NullRows --> UpdatePage
```

### Counting Operations

`count` applies the complete filter set and returns the number of matching `OsUpdate` documents.

`countByClassification` removes classification filtering while preserving the other filters, then groups matching updates by classification. `countBySeverity` similarly removes severity filtering and the without-severity flag before grouping by severity. Both methods return `OsUpdateOptionCount` projections, allowing callers to display option counts without letting the selected option hide its own count.

### Enrichment Selection

`findEnrichedBefore` selects records for enrichment when `enrichedAt` is null or earlier than the supplied threshold. It scopes the query to a tenant, optionally starts after a supplied object ID, sorts by `_id` ascending, and applies a limit.

This produces a stable, forward-moving work page for enrichment processing. Invalid `afterId` values are rejected as `BadRequestException` through object ID parsing.

```mermaid
flowchart TD
    EnrichmentRequest["Enrichment Work Request"] --> TenantScope["Match Tenant"]
    TenantScope --> StaleCheck["Match Never Enriched or Enriched Before Threshold"]
    StaleCheck --> IdBoundary{{"After ID Supplied?"}}
    IdBoundary -->|"Yes"| ApplyId["Require Higher Object ID"]
    IdBoundary -->|"No"| EnrichmentSort["Sort by Object ID Ascending"]
    ApplyId --> EnrichmentSort
    EnrichmentSort --> EnrichmentLimit["Limit Work Page"]
    EnrichmentLimit --> EnrichmentRows["OS Updates for Enrichment"]
```

## Cursor And Ordering Model

The module uses compound keyset ordering in every operation that exposes a page cursor. The general rule is:

```text
primary sort value, then stable tie-breaker
```

The concrete keys are:

| Operation | Primary Key | Tie-Breaker | Direction |
| --- | --- | --- | --- |
| Pending device updates | `discoveredAt` | `machineId` | Descending |
| Device history | `installedAt` | MongoDB `_id` | Descending |
| Installed device summaries | latest `installedAt` | grouped machine ID | Descending |
| OS update list with a value | selected timestamp | MongoDB `_id` | Requested direction |
| OS update list without a value | none | MongoDB `_id` | Requested direction |
| Enrichment work | none | MongoDB `_id` | Ascending |

Cursor parsing is intentionally strict where a cursor contains typed values. This prevents malformed timestamps and IDs from silently changing query behavior.

## Component Interaction

```mermaid
sequenceDiagram
    participant Caller as Repository Caller
    participant Impl as Repository Implementation
    participant Cursor as Cursor Parser
    participant Mongo as MongoTemplate
    participant Store as MongoDB

    Caller->>Impl: Request a filtered page
    Impl->>Cursor: Parse cursor when present
    Cursor-->>Impl: Typed boundary
    Impl->>Mongo: Execute query or aggregation
    Mongo->>Store: Read documents and grouped results
    Store-->>Mongo: Database result
    Mongo-->>Impl: Mapped documents or projections
    Impl-->>Caller: Page and cursor-ready rows
```

## Error Handling And Boundary Conditions

The implementations explicitly handle several boundary cases:

- Blank cursors are treated as the first page.
- Null optional machine collections mean no machine-ID restriction; a supplied collection becomes an inclusion filter.
- Excluded machine IDs are applied to pending-device queries.
- Missing sortable timestamps are placed after rows that have values.
- A null OS update severity can be counted through the explicit without-severity option.
- Search text is literal and case-insensitive.
- Invalid object IDs and malformed history cursor timestamps result in `BadRequestException` rather than a database query.
- Page limits are passed to MongoDB so result sets remain bounded.

## Runtime Dependencies

The module relies on the following runtime abstractions and domain types:

- Spring Data MongoDB `MongoTemplate`, `Query`, `Criteria`, and aggregation operations for persistence access.
- Spring `@Repository` for component discovery.
- Lombok `@RequiredArgsConstructor` for constructor injection.
- MongoDB `ObjectId` for stable document identity and cursor tie-breaking.
- OS update documents such as `OsUpdate`, `DeviceOsPendingUpdate`, `DeviceOsState`, and `DeviceOsUpdateHistoryEntry`.
- OS update projection models such as `OsVersionDeviceCounts`, `InstalledOsUpdateDevice`, and `OsUpdateOptionCount`.
- Shared cursor behavior through `OsUpdateKeysetCursor`.
- `BadRequestException` for malformed cursor and object-ID input.

## Maintenance Guidance

When changing one of these implementations, preserve the correspondence between query sort order and cursor boundary logic. A change to a primary sort field, direction, or tie-breaker must be reflected in both the MongoDB sort and the cursor predicate.

When adding a filter, apply it consistently to the list, count, option-count, and enrichment methods where the operation semantics require it. For aggregation methods, verify that filtering occurs before grouping unless the intended behavior is to aggregate a broader population.

Changes to repository method signatures, cursor formats, projection fields, or document field names should be coordinated with the repository interfaces, projection models, and their service callers in the surrounding OS update repository area.
