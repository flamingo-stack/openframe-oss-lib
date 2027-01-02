# Repository Rmm Osupdate

## Purpose

The Repository Rmm Osupdate module provides MongoDB-backed persistence and query operations for remote management and monitoring operating-system update data. It is part of the `openframe-data-mongo-sync` library and focuses on three related concerns:

- Reading the current operating-system state reported by devices.
- Listing operating-system updates and their device-level status.
- Recording and paging through a device's operating-system update history.

The module uses Spring Data MongoDB's `MongoTemplate` for custom queries and aggregations. Repository interfaces define the application-facing contract, while repository implementations encode tenant isolation, filtering, sorting, aggregation, and cursor-based pagination.

## Module Location

Repository Rmm Osupdate is a child of the MongoDB synchronous data-access module:

`openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate`

The module works with OS-update document types from the `com.openframe.data.document.rmm.osupdate` package, including `DeviceOsState`, `DeviceOsUpdateHistoryEntry`, `OsUpdate`, `OsUpdateOnDevice`, `OsPlatform`, and the associated status and filter types.

## Architecture Overview

```mermaid
flowchart TD
    Consumers["RMM Services and API Data Access"] --> Contracts["Repository Interfaces"]
    Contracts --> UpdateRepo["OS Update Repository"]
    Contracts --> DeviceRepo["OS Update on Device Repository"]
    Contracts --> StateRepo["Device OS State Repository"]
    Contracts --> HistoryRepo["Device OS Update History Repository"]
    UpdateRepo --> MongoTemplate["Spring MongoTemplate"]
    DeviceRepo --> MongoTemplate
    StateRepo --> MongoTemplate
    HistoryRepo --> MongoTemplate
    MongoTemplate --> MongoDB["MongoDB Collections"]
    UpdateRepo --> Projections["Aggregation Projection Types"]
    DeviceRepo --> Projections
    StateRepo --> Projections
```

The interfaces separate the query contract from MongoDB-specific implementation details. The implementations are Spring repositories and are constructor-injected with `MongoTemplate`. Projection classes represent aggregation results without becoming persistence entities themselves.

## Responsibilities

### Operating-System Update Catalog

`CustomOsUpdateRepository` supports tenant-scoped update discovery. It provides:

- Cursor-based pages sorted by `firstSeenAt` or `publishedAt`.
- Filtering by platform, classification, severity, update identifiers, and literal text search.
- Counts for the full filtered result set.
- Facet-style counts by classification and severity.
- Selection of updates that were never enriched or whose enrichment is stale.

Missing sort values are deliberately placed after rows with values for either sort direction. This makes pagination deterministic when update metadata is incomplete.

### Device Update State

`CustomOsUpdateOnDeviceRepository` queries the relationship between an update and the devices that report it. It supports:

- Filtering by update identity, device status, and organization.
- Paging device rows by pending time, installation time, stability, or the associated device's last scan time.
- Paging all update rows for one device by status timestamp.
- Product-name aggregation for identifiers and platforms.
- Cursor encoding and validation for every supported sort mode.

The `lastScanAt` mode is a two-stage query. It first pages `DeviceOsState` records, then retrieves matching update rows for the selected machine IDs. Devices without a state record are not returned for that sort mode.

### Current Device OS State

`CustomDeviceOsStateRepository` aggregates device states by operating-system version, build, and product name. It supports an optional machine filter and returns versions in descending order. A cursor limits the page to versions lower than the supplied version cursor.

### Device Update History

`CustomDeviceOsUpdateHistoryRepository` reads one machine's installed-update history in newest-first order. Its cursor combines the installation timestamp and MongoDB object identifier, allowing records with identical timestamps to be paged without duplication.

## Query Flow

```mermaid
sequenceDiagram
    participant Caller as "RMM Query Caller"
    participant Contract as "Repository Contract"
    participant Implementation as "Mongo Repository Implementation"
    participant Mongo as "MongoTemplate"
    participant Store as "MongoDB"

    Caller->>Contract: Request tenant-scoped page or aggregate
    Contract->>Implementation: Apply filter, sort, and cursor
    Implementation->>Mongo: Build Criteria, Query, or Aggregation
    Mongo->>Store: Execute indexed query or pipeline
    Store-->>Mongo: Documents or grouped results
    Mongo-->>Implementation: Map result objects
    Implementation-->>Caller: Page, projection, or count
```

## Tenant Isolation

Every primary query adds `tenantId` to its criteria. Device-level queries additionally constrain `machineId`, and update-on-device queries constrain the update's platform and identifier where applicable. Tenant filtering is applied before pagination and aggregation so that counts, cursors, and returned rows remain tenant-specific.

Callers should pass the tenant identifier supplied by the surrounding service layer rather than attempting to filter results after retrieval.

## Pagination Model

The module uses keyset pagination rather than skip-based pagination. Cursors include the sorted value and a tie-breaker identifier. The tie-breaker is important because multiple records may share the same timestamp, stability score, or pending time.

### Rows With Missing Sort Values

For update and update-on-device pages, the implementation reads rows in two phases:

1. Rows with a non-null sort value, ordered by the requested value and `_id`.
2. Rows without a sort value, ordered by `_id`.

The cursor records whether it belongs to the first or second phase. Consequently, null-valued rows remain at the end for both ascending and descending value sorts.

### Cursor Validation

Malformed cursors are rejected with `BadRequestException`. Depending on the repository, validation covers:

- Timestamp parsing.
- Numeric stability-score parsing.
- MongoDB `ObjectId` parsing.
- Required cursor separators in history cursors.

This prevents a malformed client cursor from silently changing the result window.

## Repository Components

The module is split into two documented concerns:

- [Repository Queries](repository-rmm-osupdate/repositories/repositories.md) describes the four repository contracts and their MongoDB query strategies.
- [Aggregation Projections](repository-rmm-osupdate/projections/projections.md) describes the result objects used by grouped counts and identifier/product-name lookups.

## Data and Result Relationships

```mermaid
flowchart LR
    OsUpdate["OsUpdate"] --> UpdateDevice["OsUpdateOnDevice"]
    DeviceState["DeviceOsState"] --> UpdateDevice
    UpdateDevice --> StatusCount["Status Counts"]
    UpdateDevice --> ProductNames["Product Names by Identifier"]
    DeviceState --> VersionCounts["OS Version Counts"]
    OsUpdate --> OptionCounts["Classification and Severity Counts"]
    History["Device OS Update History"] --> Device["One Machine"]
```

`OsUpdate` represents an update catalog entry. `OsUpdateOnDevice` represents the update's device-specific state. `DeviceOsState` represents the device's current operating-system report and is also used for version distributions and last-scan sorting. History entries provide an installed-update timeline for one machine.

## Operational Considerations

### Index Alignment

The implementation intentionally keeps tenant, platform, identifier, organization, and product-name fields in the matching and grouping paths used for device product-name aggregation. The source comments identify this path as index-sensitive; changing the aggregation shape or adding fields to the match should be evaluated with the corresponding MongoDB indexes.

### Stable Ordering

When adding a new sortable field, the implementation must define all of the following together:

- Whether the field is accepted by `isSortableField` or `isSortableFieldOfDevice`.
- The stored MongoDB field used for filtering and ordering.
- The conversion from a result row to a cursor value.
- Cursor parsing and comparison semantics.
- The default sort, if the field becomes the default.

### Aggregation Semantics

Some count projections intentionally contain one row per build and product-name combination. Consumers must sum rows when they need a total for a build or product name across multiple combinations. Null projection keys represent missing values where documented by the projection class.

## Extension Guidance

When extending Repository Rmm Osupdate:

1. Preserve tenant criteria in every new query.
2. Prefer keyset pagination with `_id` as a deterministic tie-breaker.
3. Keep null-sort behavior consistent with existing pages.
4. Validate all cursor components and report malformed values as bad requests.
5. Add a projection type when an aggregation returns a shape that is not an existing document.
6. Check index coverage before adding fields to an aggregation match or group.
7. Keep repository interfaces independent of `MongoTemplate` so callers remain decoupled from MongoDB details.

## Source Files

- [CustomDeviceOsStateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepository.java)
- [CustomDeviceOsStateRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepositoryImpl.java)
- [CustomDeviceOsUpdateHistoryRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepository.java)
- [CustomDeviceOsUpdateHistoryRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepositoryImpl.java)
- [CustomOsUpdateOnDeviceRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateOnDeviceRepository.java)
- [CustomOsUpdateOnDeviceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateOnDeviceRepositoryImpl.java)
- [CustomOsUpdateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepository.java)
- [CustomOsUpdateRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepositoryImpl.java)
