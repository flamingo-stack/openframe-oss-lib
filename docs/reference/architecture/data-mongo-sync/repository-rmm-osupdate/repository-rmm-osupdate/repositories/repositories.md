# Repository Queries

## Purpose

The Repository Queries sub-module contains the four custom repository contracts and their MongoDB implementations for Repository Rmm Osupdate. Each implementation is a Spring repository backed by `MongoTemplate` and applies tenant-aware filtering before sorting, pagination, or aggregation.

## Repository Contracts

### Custom OS Update Repository

`CustomOsUpdateRepository` queries the tenant's update catalog. Its implementation supports platform, classification, severity, identifier, and literal text filters. Text search is applied to display names, knowledge-base article identifiers, and CVE identifiers using a quoted, case-insensitive regular expression, so caller input is treated as text rather than executable regex syntax.

The repository exposes counts for the filtered catalog and independent option counts for classification and severity. It also provides a batch-oriented `findEnrichedBefore` query for updates that have never been enriched or whose enrichment timestamp is older than a supplied threshold.

Supported sort fields are `firstSeenAt` and `publishedAt`. Rows with null values are read after rows with values. Cursors combine the selected timestamp with the row's MongoDB identifier.

### Custom OS Update on Device Repository

`CustomOsUpdateOnDeviceRepository` reads device-specific update rows. A page is constrained by the update's tenant, platform, and identifier, with optional status and organization filters. The default device sort is newest pending time first.

Supported device-row sorts are:

- `pendingSince`.
- `installedAt`.
- `stability` backed by `stabilityScore`.
- `lastScanAt`, obtained from the related `DeviceOsState`.

For one device, `findPageOfDevice` filters by tenant, machine, and optional statuses and sorts by `statusAt`. The same cursor encoding rules are used for both general and per-device pages.

The `lastScanAt` path first finds distinct machine IDs from matching update rows, pages the corresponding OS states, and then loads the matching update row for those machines. This keeps the sort value tied to the device state rather than duplicating it into every update row.

### Custom Device OS State Repository

`CustomDeviceOsStateRepository` groups device states by OS version, build, and product name. It requires an `OsPlatform`, supports an optional set of machine IDs, and returns the highest OS versions first. The cursor is the lower-bound OS version for the next page.

The implementation uses two aggregation groups:

1. Count devices for each version, build, and product-name combination.
2. Group those rows by OS version and attach build-count and product-name-count lists.

### Custom Device OS Update History Repository

`CustomDeviceOsUpdateHistoryRepository` reads a single machine's update history. Results are ordered by `installedAt` descending and `_id` descending. The cursor is encoded as epoch milliseconds, a separator, and the MongoDB identifier.

The implementation uses a compound keyset condition:

- An older installation timestamp is after the cursor.
- An equal timestamp with a lower identifier is after the cursor.

Invalid separators, timestamps, and object identifiers result in `BadRequestException`.

## Common Query Pattern

```mermaid
flowchart TD
    Input["Tenant and Query Input"] --> Match["Build Tenant and Domain Criteria"]
    Match --> Cursor["Parse Optional Keyset Cursor"]
    Cursor --> ValueRows["Read Rows With Sort Value"]
    ValueRows --> MissingRows["Read Rows Without Sort Value"]
    MissingRows --> Map["Map Documents or Aggregation Results"]
    Map --> Output["Return Stable Page"]
```

## Cursor and Sort Invariants

A new sort field must be added consistently to the accepted-field method, default or caller-facing sort model, cursor encoder, cursor parser, comparison criteria, and MongoDB sort definition. The `_id` tie-breaker must be retained whenever the primary sort field can have duplicate values.

Rows lacking the primary sort value must remain in a separate phase. Mixing null and non-null values in a single cursor predicate can cause rows to be skipped or repeated when clients request subsequent pages.

## Source Files

- [CustomDeviceOsStateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepository.java)
- [CustomDeviceOsStateRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsStateRepositoryImpl.java)
- [CustomDeviceOsUpdateHistoryRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepository.java)
- [CustomDeviceOsUpdateHistoryRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomDeviceOsUpdateHistoryRepositoryImpl.java)
- [CustomOsUpdateOnDeviceRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateOnDeviceRepository.java)
- [CustomOsUpdateOnDeviceRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateOnDeviceRepositoryImpl.java)
- [CustomOsUpdateRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepository.java)
- [CustomOsUpdateRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/osupdate/CustomOsUpdateRepositoryImpl.java)
