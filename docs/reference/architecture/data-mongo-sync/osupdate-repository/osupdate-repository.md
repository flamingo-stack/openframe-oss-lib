# Osupdate Repository

The Osupdate Repository module provides the MongoDB persistence boundary for operating-system update data in OpenFrame. It belongs to the synchronous MongoDB data layer and supports four related concerns:

- browsing and filtering the catalog of available operating-system updates;
- finding devices with a pending update;
- summarizing device operating-system versions, builds, and product names; and
- reading update history and determining which devices successfully installed an update.

The module is implemented with Spring Data MongoDB's `MongoTemplate`. Its public interfaces define application-facing queries, while repository implementations translate those queries into MongoDB criteria, sorted pages, and aggregation pipelines.

## Module Scope

Osupdate Repository is the `rmm.osupdate` repository slice of the data-mongo-sync module. It works with document types from the operating-system-update domain, including `OsUpdate`, `DeviceOsPendingUpdate`, `DeviceOsState`, and `DeviceOsUpdateHistoryEntry`. Those document definitions are outside the supplied component set; this documentation therefore describes their observed fields and repository contracts without inventing document behavior.

The module exposes sixteen core components:

| Area | Components | Responsibility |
| --- | --- | --- |
| Pending updates | `CustomDeviceOsPendingUpdateRepository`, `CustomDeviceOsPendingUpdateRepositoryImpl` | Tenant-, platform-, identifier-, and device-scoped pages of pending updates. |
| Device OS state | `CustomDeviceOsStateRepository`, `CustomDeviceOsStateRepositoryImpl` | Aggregated OS-version pages with build and product-name counts. |
| Update history | `CustomDeviceOsUpdateHistoryRepository`, `CustomDeviceOsUpdateHistoryRepositoryImpl` | Per-device history and latest successful installation per device. |
| Update catalog | `CustomOsUpdateRepository`, `CustomOsUpdateRepositoryImpl` | Filtered and sorted update pages, counts, facet counts, and enrichment work queues. |
| Result models | `InstalledOsUpdateDevice`, `OsUpdateDeviceCount`, `OsUpdateIdentifiersOfPlatform`, `OsUpdateOptionCount`, `OsUpdatePendingDeviceCount`, `OsVersionBuildCount`, `OsVersionDeviceCounts`, `OsVersionProductNameCount` | Stable mappings for query and aggregation results. |

## Architecture Overview

The interfaces form a narrow query contract. The implementations own MongoDB field names, filtering rules, keyset pagination, sorting, aggregation, and cursor validation. Result models carry either ordinary documents or aggregation projections back to callers.

```mermaid
flowchart LR
    Caller["RMM service or API caller"] --> Contracts["Repository interfaces"]
    Contracts --> Pending["Pending update repository"]
    Contracts --> State["Device OS state repository"]
    Contracts --> History["Update history repository"]
    Contracts --> Catalog["OS update repository"]
    Pending --> Mongo["MongoTemplate and MongoDB"]
    State --> Mongo
    History --> Mongo
    Catalog --> Mongo
    Mongo --> Projections["Result and aggregation models"]
```

The module is read-oriented in the supplied code. It does not define update, insert, or delete operations. It instead supports read paths used to display update inventories, calculate device coverage, inspect installation outcomes, and select stale catalog entries for enrichment.

## Query Responsibilities

### Pending Update Pages

`CustomDeviceOsPendingUpdateRepository` provides `findDevicePage`, where a `null` `machineIds` value means all devices. The implementation requires a tenant, platform, and update identifier, excludes the supplied machine IDs, optionally restricts results to an explicit machine-ID collection, and applies a cursor when present.

Results are ordered by `discoveredAt` descending and then `machineId` descending. The two-field order is important: it provides a deterministic tie-breaker when several devices discovered the same update at the same instant. `encodeDeviceCursor` serializes those fields through `OsUpdateKeysetCursor`.

```mermaid
flowchart TD
    Request["Pending update page request"] --> Scope["Tenant, platform, and identifier"]
    Scope --> Exclusions["Exclude machine IDs"]
    Exclusions --> Optional["Apply optional machine-ID allowlist"]
    Optional --> Cursor["Apply discoveredAt and machineId cursor"]
    Cursor --> Sort["Newest discovered first"]
    Sort --> Page["Return limited DeviceOsPendingUpdate rows"]
```

### Operating-System Version Summaries

`CustomDeviceOsStateRepository` provides `findOsVersionPage`. The implementation scopes by tenant and platform, ignores documents whose `osVersion` is null, optionally restricts machine IDs, and uses the cursor as an exclusive upper bound for descending version-page traversal.

The aggregation has two grouping stages:

1. group by OS version, build, and product name to count devices;
2. group by OS version to assemble build-count and product-name-count arrays.

The final groups are sorted by the aggregation key in descending order and limited. `OsVersionDeviceCounts` is the outer projection. Consumers must account for the documented duplicate dimensions: a build can occur once per product name, and a product name can occur once per build, so related rows must be added when calculating a total by only one dimension.

### Update History and Installed Devices

`CustomDeviceOsUpdateHistoryRepository` exposes two pagination modes.

- `findPage` reads the newest history entries for one tenant and machine, ordered by `installedAt` descending and MongoDB `_id` descending.
- `findInstalledDevicePage` first restricts history to install operations whose result is `SUCCEEDED` or `SUCCEEDED_WITH_ERRORS`, groups by machine ID, retains each device's latest successful installation time, and returns one `InstalledOsUpdateDevice` row per device.

The history page cursor contains epoch milliseconds and an ObjectId separated by `|`. Invalid cursors produce `BadRequestException` with a message identifying the malformed timestamp or ObjectId. The installed-device aggregation uses the shared keyset cursor representation of installation time and machine ID.

```mermaid
flowchart TD
    HistoryRequest["History query"] --> HistoryFilter["Tenant and machine scope"]
    HistoryFilter --> HistoryPage["Sort installedAt and ObjectId descending"]
    HistoryPage --> HistoryRows["History entries"]
    HistoryRequest --> InstallFilter["Install operation and successful result"]
    InstallFilter --> GroupDevice["Group by machine ID"]
    GroupDevice --> Latest["Keep latest successful installation"]
    Latest --> InstalledPage["InstalledOsUpdateDevice page"]
```

### Update Catalog Pages and Facets

`CustomOsUpdateRepository` is the catalog query boundary. It supports:

- tenant-scoped filtering by platform, classification, severity, search text, and update IDs;
- optional inclusion of updates with no severity;
- sorting by `firstSeenAt` or `publishedAt`;
- total counts;
- classification and severity facet counts; and
- selection of updates that have never been enriched or whose enrichment is older than a supplied instant.

The default sort is newest `firstSeenAt` first. The implementation deliberately separates rows with a value in the chosen sort field from rows without one. Rows with values are returned first; rows without values are then ordered by ObjectId. This preserves the contract that missing sort values come last regardless of direction.

Search input is treated as literal text rather than a regular-expression pattern. The text is trimmed, quoted with `Pattern.quote`, matched case-insensitively, and searched in `displayName`, `kbArticleIds`, and `cveIds`.

Facet methods remove their own facet filter before grouping. Consequently, classification counts are calculated under the other active filters, and severity counts include documents with no severity when requested by the filter semantics.

`findEnrichedBefore` orders stale or never-enriched updates by ObjectId ascending and accepts an optional ObjectId lower bound. This supports repeatable batch processing without using a time-based keyset for the work queue.

```mermaid
flowchart LR
    CatalogRequest["Catalog request"] --> Matching["Build tenant and filter criteria"]
    Matching --> PageQuery["Sort and keyset page"]
    Matching --> Total["Count matching updates"]
    Matching --> Classification["Group classification options"]
    Matching --> Severity["Group severity options"]
    Stale["Enrichment worker"] --> EnrichmentQuery["Find never-enriched or stale rows"]
    EnrichmentQuery --> MongoCatalog["MongoDB update documents"]
    PageQuery --> MongoCatalog
    Total --> MongoCatalog
    Classification --> MongoCatalog
    Severity --> MongoCatalog
```

## Pagination and Cursor Semantics

The module uses keyset pagination instead of skip-based pagination. This avoids the increasing cost and instability of large offsets, but requires callers to return the cursor encoded from the last row in the page.

| Query | Primary ordering | Cursor tie-breaker |
| --- | --- | --- |
| Pending device updates | `discoveredAt` descending | `machineId` descending |
| Device OS versions | `osVersion` descending | The OS-version cursor value is the exclusive boundary. |
| Device history | `installedAt` descending | MongoDB ObjectId descending |
| Installed devices | Latest `installedAt` descending | Grouped machine ID |
| OS update catalog with a sort value | Selected date ascending or descending | ObjectId in the same direction |
| OS update catalog without a sort value | ObjectId ascending or descending | ObjectId itself |
| Enrichment work queue | ObjectId ascending | ObjectId lower bound |

Cursors are opaque to callers. They should be obtained from the repository's encoder methods and supplied unchanged on the next request. Cursor parsing is intentionally strict: malformed timestamps, ObjectIds, or keyset values are rejected rather than silently changing page boundaries.

The catalog has a two-phase cursor behavior because null sort values are placed after non-null values. A cursor identifies either a row with a date value or a row in the null-value section. The implementation then continues in the correct section and uses ObjectId ordering for null-valued rows.

## Tenant Isolation and Filtering

Tenant filtering is explicit in every query that receives a tenant ID. Pending updates, OS state, history, installed-device aggregation, catalog pages, catalog counts, facet counts, and enrichment selection all include tenant criteria. Device-level methods additionally accept machine IDs, with `null` documented as meaning all devices where applicable.

The repository implementations keep filter construction close to the query that consumes it. This makes the following behavior visible and testable:

- pending-update exclusions are applied independently from optional machine allowlists;
- history installation success includes both `SUCCEEDED` and `SUCCEEDED_WITH_ERRORS`;
- catalog severity can include a null severity value;
- catalog search is literal and case-insensitive; and
- catalog enrichment selection is limited to the requested tenant.

## Result Models

The result models are lightweight Lombok data classes with no query behavior. They make MongoDB aggregation output explicit and provide stable mapping targets.

### Installation Results

- `InstalledOsUpdateDevice` represents one machine and its latest successful installation time. Its `machineId` is the aggregation group's key.
- `OsUpdateDeviceCount` represents a count grouped by update `identifier`.
- `OsUpdatePendingDeviceCount` represents devices associated with an update identifier and separately records devices whose latest installation failed.

### Platform and Catalog Results

- `OsUpdateIdentifiersOfPlatform` maps an OS platform to its update identifiers.
- `OsUpdateOptionCount` maps a classification or severity option to its update count. A null `value` represents updates with no value.

### OS-Version Results

- `OsVersionDeviceCounts` groups counts under an `osVersion` key.
- `OsVersionBuildCount` records device counts for an OS build.
- `OsVersionProductNameCount` records device counts for a product name; a null product name means the device did not report one.

The build and product-name result classes explicitly warn that their rows are composite-dimension counts. Consumers aggregating across one dimension must add rows rather than treating each row as an independent OS-version total.

## Error Handling and Operational Considerations

The repository layer raises `BadRequestException` for invalid cursor input in the history and catalog implementations. This gives API or service layers a domain-level error instead of exposing low-level parsing failures.

The query code relies on deterministic ordering fields and should be paired with MongoDB indexes appropriate to the deployment's workload. Exact index definitions are not included in the supplied components, so this module documentation does not prescribe index names or claim that a particular index exists.

Aggregation results are limited at the outer page level. The build and product-name arrays inside each OS-version group are assembled by MongoDB and may contain multiple rows for the same build or product name across the other dimension.

## Component Documentation

The detailed component groupings generated for this module are available here:

- [Repository Interfaces](repository-interfaces.md) — public contracts for pending updates, OS state, update history, and the OS update catalog.
- [Repository Implementations](repository-implementations.md) — MongoDB criteria, aggregation pipelines, sorting, cursor encoding, and validation behavior.
- [Projection Models](projection-models.md) — installation, catalog, platform, and OS-version aggregation result types.

## Source Locations

The implementation source is in the `openframe-data-mongo-sync` module under the `com.openframe.data.repository.rmm.osupdate` package. The corresponding repository paths are:

- [Osupdate repository package](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate)
- [Custom OS update repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepositoryImpl.java)
- [Device OS state repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepositoryImpl.java)
- [Device OS update history repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepositoryImpl.java)
- [Pending device OS update repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsPendingUpdateRepositoryImpl.java)

## Summary

Osupdate Repository is a focused persistence module for OS-update inventory and device state. Its interfaces present purpose-specific query contracts; its implementations enforce tenant and device scope, construct MongoDB queries and aggregations, and provide deterministic keyset pagination; and its projection models make grouped results consumable by higher layers. Together, these components support catalog browsing, update targeting, OS-version reporting, installation history, and enrichment workflows without coupling callers to MongoDB query details.
