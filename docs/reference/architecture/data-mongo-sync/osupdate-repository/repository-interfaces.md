# Repository Interfaces

The Repository Interfaces module defines the custom persistence contracts for remote-management operating-system update data. It is part of the synchronous MongoDB data layer and provides the boundary between application services and repository implementations for update catalogs, device operating-system state, pending updates, update history, and installed-update reporting.

The module contains four Java interfaces in the `com.openframe.data.repository.rmm.osupdate` package. The interfaces describe query inputs, cursor-based pagination, sorting, aggregation, and tenant scoping without exposing MongoDB implementation details.

## Module Scope

Repository Interfaces is the interface-only portion of the `osupdate-repository` area in the synchronous MongoDB data module. Its sibling implementation area supplies the concrete repository behavior, while projection models supply result types used by several query methods.

The published library contains this module as part of `com.openframe.oss:openframe-data-mongo-sync` version `7.3.41`.

### Source Files

- [CustomDeviceOsPendingUpdateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsPendingUpdateRepository.java)
- [CustomDeviceOsStateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepository.java)
- [CustomDeviceOsUpdateHistoryRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepository.java)
- [CustomOsUpdateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepository.java)

## Architecture Overview

The interfaces form a narrow query boundary. Callers provide tenant, device, filter, sort, and cursor inputs; implementations return domain documents or projection models. Cursor encoders convert the final item in a page into an opaque continuation value for the next request.

```mermaid
flowchart LR
    Service["RMM OS Update Service"] --> Contracts["Repository Interfaces"]
    Contracts --> Documents["OS Update Documents"]
    Contracts --> Projections["Projection Models"]
    Contracts --> Implementations["Repository Implementations"]
    Implementations --> Mongo["Synchronous MongoDB Data Access"]
    Mongo --> Collections["MongoDB Collections"]
```

### Component Responsibilities

| Component | Responsibility | Main Contract |
|---|---|---|
| Pending-update repository | Pages devices with pending updates and encodes device cursors | `CustomDeviceOsPendingUpdateRepository` |
| OS-state repository | Pages device counts grouped by OS version | `CustomDeviceOsStateRepository` |
| Update-history repository | Pages history entries and installed-update device results | `CustomDeviceOsUpdateHistoryRepository` |
| OS-update repository | Pages, counts, filters, sorts, and selects OS update records | `CustomOsUpdateRepository` |
| Repository implementations | Translate contracts into concrete MongoDB queries | Implementation classes in the sibling implementation area |
| Documents and projections | Carry full records or reduced aggregation results | Types imported by the interfaces |

## Contract Relationships

The four contracts cover two related query dimensions:

1. **Update catalog queries** operate on `OsUpdate` records and support filtering, sorting, counts, and enrichment-based selection.
2. **Device and history queries** operate on device-specific state, pending updates, update history, and installed-update projections.

```mermaid
flowchart TD
    Catalog["OS Update Catalog"] --> CatalogContract["CustomOsUpdateRepository"]
    CatalogContract --> Update["OsUpdate"]
    CatalogContract --> Options["OsUpdateOptionCount"]
    CatalogContract --> Filter["OsUpdateFilter"]
    CatalogContract --> Sort["OsUpdateSort"]
    DeviceState["Device OS State"] --> StateContract["CustomDeviceOsStateRepository"]
    StateContract --> VersionCounts["OsVersionDeviceCounts"]
    Pending["Pending Device Updates"] --> PendingContract["CustomDeviceOsPendingUpdateRepository"]
    PendingContract --> PendingDocument["DeviceOsPendingUpdate"]
    History["Update History"] --> HistoryContract["CustomDeviceOsUpdateHistoryRepository"]
    HistoryContract --> HistoryEntry["DeviceOsUpdateHistoryEntry"]
    HistoryContract --> Installed["InstalledOsUpdateDevice"]
```

## Interface Reference

### CustomDeviceOsPendingUpdateRepository

This contract retrieves a page of devices with pending operating-system updates.

| Method | Inputs | Result | Contract Notes |
|---|---|---|---|
| `findDevicePage` | Tenant ID, platform, update identifier, excluded machine IDs, optional machine IDs, cursor, page limit | `List<DeviceOsPendingUpdate>` | A `null` `machineIds` value means all devices. The exclusion collection allows callers to omit selected machines. |
| `encodeDeviceCursor` | Last `DeviceOsPendingUpdate` in a page | `String` | Produces the continuation value used by a subsequent device-page request. |

The platform and identifier parameters let callers narrow results to a particular operating-system context and update identity. Tenant scoping is explicit and must be supplied by the caller.

### CustomDeviceOsStateRepository

This contract retrieves operating-system version counts for devices.

| Method | Inputs | Result | Contract Notes |
|---|---|---|---|
| `findOsVersionPage` | Platform, optional machine IDs, cursor, page limit, tenant ID | `List<OsVersionDeviceCounts>` | Results are ordered with the highest OS version first. A `null` `machineIds` value means all devices. |

The result is an aggregation-oriented projection rather than a full device document. This keeps the interface focused on version distribution and supports incremental retrieval through a cursor.

### CustomDeviceOsUpdateHistoryRepository

This contract provides both per-device history and installed-update reporting.

| Method | Inputs | Result | Contract Notes |
|---|---|---|---|
| `findPage` | Tenant ID, machine ID, cursor, page limit | `List<DeviceOsUpdateHistoryEntry>` | Retrieves a paginated history for one machine. |
| `encodeCursor` | Last `DeviceOsUpdateHistoryEntry` in a page | `String` | Produces the continuation value for the history page. |
| `findInstalledDevicePage` | Tenant ID, update identifier, optional machine IDs, cursor, page limit | `List<InstalledOsUpdateDevice>` | A `null` `machineIds` value means all devices. Retrieves devices associated with an installed update. |
| `encodeInstalledDeviceCursor` | Last `InstalledOsUpdateDevice` in a page | `String` | Produces the continuation value for installed-device results. |

The two cursor encoders are separate because history entries and installed-device projections can use different result shapes and ordering keys.

### CustomOsUpdateRepository

This is the broadest contract in the module. It supports catalog browsing, filter facets, ordering, total counts, and enrichment-based processing.

| Method | Inputs | Result | Contract Notes |
|---|---|---|---|
| `findPage` | Tenant ID, `OsUpdateFilter`, `OsUpdateSort`, cursor, page limit | `List<OsUpdate>` | Paginates updates. Values missing from the sort field are placed last regardless of sort direction. |
| `encodeCursor` | Last `OsUpdate`, active `OsUpdateSort` | `String` | Encodes a continuation value consistent with the active sort. |
| `isSortableField` | Field name | `boolean` | Indicates whether a requested field is supported for sorting. |
| `getDefaultSort` | None | `OsUpdateSort` | Supplies the default catalog ordering. |
| `count` | Tenant ID, `OsUpdateFilter` | `long` | Counts updates matching the tenant and filter. |
| `countByClassification` | Tenant ID, `OsUpdateFilter` | `List<OsUpdateOptionCount>` | Returns classification facet counts. |
| `countBySeverity` | Tenant ID, `OsUpdateFilter` | `List<OsUpdateOptionCount>` | Returns severity facet counts. |
| `findEnrichedBefore` | Tenant ID, enrichment cutoff, starting ID, page limit | `List<OsUpdate>` | Selects records that have never been enriched or were enriched before the given instant, in ascending ID order. A `null` `afterId` starts from the beginning. |

## Query And Pagination Model

All page-oriented methods accept a cursor and limit. The interfaces do not expose an offset-based contract, which supports stable continuation through potentially changing datasets and avoids requiring callers to know database offsets.

```mermaid
sequenceDiagram
    participant Service as RMM Service
    participant Contract as Repository Contract
    participant Store as MongoDB Implementation
    Service->>Contract: Request page with filters, cursor, and limit
    Contract->>Store: Execute repository query
    Store-->>Contract: Return domain records or projections
    Contract-->>Service: Return page
    Service->>Contract: Encode the last result as a cursor
    Contract-->>Service: Return opaque continuation value
    Service->>Contract: Request next page with cursor
```

### Cursor Rules

- A cursor is represented as a `String` at the interface boundary.
- Each result shape has a matching encoder where needed.
- Callers should treat cursors as opaque values and should not construct or parse them themselves.
- The cursor should be generated from the final item returned by the current page.
- The active sort must be preserved when calling `CustomOsUpdateRepository.encodeCursor` for catalog pagination.
- Page limits are supplied by callers; validation and operational limits are implementation or service concerns not specified in these interfaces.

## Filtering, Sorting, And Aggregation

`CustomOsUpdateRepository` separates concerns across dedicated types:

- `OsUpdateFilter` describes selection criteria.
- `OsUpdateSort` describes ordering and is also required for cursor encoding.
- `OsUpdateOptionCount` represents grouped counts for classification and severity facets.
- `OsUpdate` represents the catalog record returned by page and enrichment queries.

The explicit `isSortableField` and `getDefaultSort` methods allow an API layer to validate client-requested ordering and apply a consistent fallback without coupling that layer to MongoDB query syntax.

```mermaid
flowchart TD
    Request["Catalog Request"] --> Validate["Validate Sort Field"]
    Validate --> Default["Apply Default Sort When Needed"]
    Default --> Page["Fetch Update Page"]
    Page --> Results["Return OsUpdate Results"]
    Request --> Count["Count Matching Updates"]
    Request --> Classification["Count By Classification"]
    Request --> Severity["Count By Severity"]
    Results --> Cursor["Encode Cursor From Last Update"]
```

The interface comment on `findPage` establishes an important ordering invariant: records without a value for the active sort field appear last in either ascending or descending order. Implementations and callers should preserve that invariant when adding or changing sort fields.

## Tenant And Device Scoping

Tenant identity is explicit on every contract method that queries tenant-owned records, except `findOsVersionPage`, where it remains an explicit final parameter. This makes tenant scope part of the repository call rather than an implicit process-wide setting.

Device scope is expressed in two ways:

- `machineId` identifies one device for update-history queries.
- `machineIds` restricts device-oriented queries to a collection of devices.
- A `null` `machineIds` value means every device for the methods whose comments define that behavior.
- `excludedMachineIds` allows pending-update queries to remove specific devices from an otherwise broad selection.

These semantics should be preserved by service-layer callers. An empty collection and `null` are not documented as equivalent; callers should use `null` only where the interface explicitly assigns it the all-devices meaning.

## Enrichment Processing Flow

The enrichment query is intentionally distinct from normal catalog pagination. It uses a time cutoff and an ID continuation value, and it always advances by ascending ID.

```mermaid
flowchart TD
    Scheduler["Enrichment Worker"] --> Cutoff["Choose Enrichment Cutoff"]
    Cutoff --> Query["findEnrichedBefore"]
    Query --> Batch["Receive Ascending ID Batch"]
    Batch --> Enrich["Enrich Update Records"]
    Enrich --> Persist["Persist Enrichment State"]
    Persist --> More{{"More Records?"}}
    More -->|"Yes"| Query
    More -->|"No"| Complete["Complete Run"]
```

The interface guarantees the selection criteria described in its comment: records are eligible when they have no enrichment value or were enriched before the supplied instant. `afterId` is the continuation boundary, and `null` begins at the first record.

## Integration Guidance

### Implementations

Concrete implementations should implement the four contracts without leaking MongoDB-specific types through the public method signatures. They are responsible for translating filters, sorts, cursors, and aggregation requests into synchronous MongoDB operations.

### Service Callers

Service callers should:

1. Supply the authenticated tenant identifier explicitly.
2. Use the default sort when no supported sort field is requested.
3. Preserve the active sort while requesting and encoding catalog pages.
4. Pass the returned cursor unchanged into the next page request.
5. Distinguish `null` machine collections from empty collections.
6. Use projection results for counts and installed-device summaries instead of assuming they are full documents.

### API And Reporting Layers

The contracts are suitable for API pagination, device dashboards, update-history views, and background enrichment jobs. They do not define HTTP routes, authorization rules, serialization formats, or error types. Those concerns belong to the consuming service layers.

## Operational Considerations

- **Stable pagination:** Cursor-based methods are preferred for large collections and repeated page retrieval.
- **Sort compatibility:** A cursor encoded under one `OsUpdateSort` should not be reused with a different sort.
- **Tenant isolation:** Every tenant-scoped query must receive the correct tenant identifier from the calling context.
- **Projection boundaries:** Count and installed-device methods return purpose-built projections, so consumers should not expect fields available only on full documents.
- **Null handling:** The documented `null` semantics apply to `machineIds`; no broader nullability contract is declared by these interfaces.
- **Index alignment:** Concrete implementations should align MongoDB indexes with tenant, device, sort, enrichment, and cursor fields. The interfaces themselves do not prescribe index names or storage schema.

## Summary

Repository Interfaces is the persistence contract for OS-update data in the synchronous MongoDB layer. It standardizes four capabilities: pending-update device pages, OS-version state aggregation, update-history and installed-device pages, and full OS-update catalog operations. Its central design choices are explicit tenant and device scoping, cursor-based pagination, typed projections, validated sorting, and a dedicated enrichment traversal contract.
