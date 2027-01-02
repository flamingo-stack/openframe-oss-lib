# Aggregation

The Aggregation module provides MongoDB-backed read operations for software inventory rollups in the RMM software repository. It converts device-level `DeviceSoftware` documents into title-level and CVE-level views, and exposes the machine identifiers needed to drill into those views.

The module is intentionally query-focused. `DeviceSoftwareAggregationRepositoryImpl` owns filtering, aggregation-pipeline construction, and mapping of BSON documents into rollup values. `SoftwareTitleQuery` is the immutable criteria object used by surrounding software-title queries, while `MongoReplacements` provides a small persistence helper for replacement documents.

## Module Position

Aggregation is a child of the synchronous MongoDB repository layer and specifically belongs to the RMM software repository area. Its primary data source is the `DeviceSoftware` MongoDB collection, accessed through Spring Data's `MongoTemplate`.

```mermaid
flowchart TD
    Consumers["RMM software services and repository callers"] --> Repository["DeviceSoftwareAggregationRepositoryImpl"]
    Repository --> Template["Spring Data MongoTemplate"]
    Template --> Collection["DeviceSoftware collection"]
    Collection --> TitleRollup["SoftwareTitleRollup"]
    Collection --> CveRollup["CveRollup"]
    Criteria["SoftwareTitleQuery"] --> Repository
    Replacement["MongoReplacements"] --> Template
```

The surrounding repository and service modules determine when these queries are invoked. This module does not own device ingestion, CVE enrichment, package matching, or API presentation; it reads the persisted inventory state produced by those concerns.

## Responsibilities

- Aggregate connected devices by tenant and software title.
- Produce normalized software-title metadata, including versions, package identifiers, installer information, application identifiers, and system-component state.
- Count distinct devices affected by a CVE and group those devices by software title.
- Return machine identifiers for a CVE or software title.
- Apply null, blank-string, and duplicate-value handling in the MongoDB pipeline.
- Represent the dimensions used by software-title filtering through `SoftwareTitleQuery`.
- Serialize an entity through the configured Mongo converter while removing its Mongo `_id` before a replacement operation.

## Component Architecture

```mermaid
flowchart LR
    Query["SoftwareTitleQuery"] --> Filter["Title filtering criteria"]
    Filter --> Repository["DeviceSoftwareAggregationRepositoryImpl"]
    Repository --> TitlePipeline["Title rollup pipeline"]
    Repository --> CvePipeline["CVE rollup pipeline"]
    Repository --> DistinctQueries["Distinct machine queries"]
    TitlePipeline --> TitleValue["SoftwareTitleRollup"]
    CvePipeline --> CveValue["CveRollup"]
    DistinctQueries --> MachineIds["Machine identifier lists and maps"]
    Repository --> Helpers["Mongo aggregation helpers"]
    Helpers --> Mongo["MongoTemplate and DeviceSoftware"]
    Replacement["MongoReplacements"] --> Mongo
```

### DeviceSoftwareAggregationRepositoryImpl

This Spring repository is the executable core of the module. It receives a required `MongoTemplate` through constructor injection and uses two access patterns:

- `MongoTemplate.aggregate` for multi-stage rollups.
- `MongoTemplate.findDistinct` for direct machine identifier lookups.

The implementation filters every inventory query by tenant and connected-machine state where the operation is inventory-facing. A title rollup also filters by `softwareTitleId`; a CVE rollup filters by the requested vulnerability identifier.

### SoftwareTitleQuery

`SoftwareTitleQuery` is a Lombok-generated builder value object with getters and value equality. It captures the dimensions needed to search tenant software titles:

- Tenant and lower-case name fragment.
- Vulnerability-only mode.
- Whether a title is manageable, unmanaged, or left unconstrained.
- Fleet manager and operating-system source collections.
- Installer-source and stored-match selections.
- Auto-update policy status and title-ID sets.
- Package-manager adoption candidates.

The class documents an important domain distinction: a title can be considered managed because a Fleet source installed it or because a stored package match exists. A stored adoption match from another manager does not by itself make the title eligible for adoption.

This class is criteria data rather than an aggregation stage. The provided implementation does not consume it directly, so the query-building service or repository layer around Aggregation is responsible for translating its fields into Mongo criteria.

### MongoReplacements

`MongoReplacements` is package-private and implemented as a Lombok utility class. Its `withoutId` method asks the configured Mongo converter to serialize an entity into a BSON `Document`, then removes `_id`. This makes the resulting document suitable for replacement semantics without carrying the original Mongo identifier.

## Software-Title Rollup

`rollUpTitle(String tenantId, Long softwareTitleId)` returns an empty `Optional` when no connected device matches both the tenant and title. Otherwise, it returns one `SoftwareTitleRollup` assembled from a MongoDB facet result.

```mermaid
flowchart TD
    Start["Title and tenant requested"] --> Match["Match tenantId, softwareTitleId, machineConnected"]
    Match --> Sort["Sort by machineId"]
    Sort --> Facet["Run summary and devicesByVersion facets"]
    Facet --> SummaryGroup["Group all matching documents"]
    SummaryGroup --> SummaryProject["Project normalized summary fields"]
    Facet --> VersionUnwind["Unwind versions"]
    VersionUnwind --> VersionMatch["Keep string versions"]
    VersionMatch --> VersionGroup["Count devices by version"]
    SummaryProject --> EmptyCheck{{"Summary exists?"}}
    EmptyCheck -->|"No"| Empty["Return Optional.empty"]
    EmptyCheck -->|"Yes"| Map["Map BSON documents to SoftwareTitleRollup"]
    VersionGroup --> Map
    Map --> Result["Return Optional.of rollup"]
```

### Summary Fields

The summary facet groups all matching documents into one record and calculates:

- `devicesCount`: increments only when `machineId` is a string.
- `names`: non-blank names retained for display-name selection.
- `source`: the first source encountered after sorting by machine ID.
- `vendor` and `upgradeCode`: the first retained non-blank values.
- `versions`: the set-union of all version lists.
- `cveCount`: the number of distinct non-null CVE values.
- `arpKeys`, `packageFamilyNames`, `installerTypes`, and `appFileNames`: set-unions of nested lists.
- `wingetIds`: distinct stored Winget identifiers.
- `bundleIdentifier`: the minimum non-blank bundle identifier.
- `topLevelApp`: the maximum observed value.
- `systemComponent`: true only when at least one boolean value was reported and every reported boolean value is true.

The mapping step removes blank strings and sorts string collections. The final display name is selected by `SoftwareNames.firstDisplayable`, so raw name ordering is not exposed as the title's presentation rule.

### Version Counts

The second facet pipeline unwinds each document's `versions` list, retains string values, and groups by version. The resulting map associates each version with its count of matching inventory records. It is passed alongside the summary document to the rollup mapper.

The implementation does not explicitly deduplicate machines in this facet. Consequently, the count represents matching inventory records for each version, while the summary's `devicesCount` is based on valid machine identifiers.

## CVE Rollup

`rollUpCve(String tenantId, String cveId)` returns an optional `CveRollup`. It considers connected devices whose `vulnerabilities` array contains the requested CVE.

```mermaid
flowchart TD
    Start["CVE and tenant requested"] --> Match["Match tenantId, vulnerabilities, machineConnected"]
    Match --> Sort["Sort by machineId"]
    Sort --> ByTitle["Group by softwareTitleId"]
    ByTitle --> TitleData["Collect machines, first name, source, and installed version"]
    TitleData --> Titles["Build one title entry per software title"]
    Titles --> AllMachines["Union title machine sets"]
    AllMachines --> Project["Project titles and distinct device count"]
    Project --> Map["Map to CveRollup"]
    Map --> Result["Return Optional result"]
```

The pipeline has two grouping levels:

1. Group matching documents by `softwareTitleId`, collecting unique machine IDs and retaining representative name, source, and installed version values.
2. Group those title groups into one document, push title summaries, union their machine sets, and calculate the overall distinct device count.

The first non-null value from the `versions` list is used as `installedVersion`. Title and machine counts exclude null identifiers through set-difference against a singleton null list.

If no documents match, `aggregateOne` returns no mapped document and the method returns `Optional.empty()`.

## Machine Lookup Operations

The module provides two direct lookup methods in addition to rollups.

### Machines With a CVE

`machineIdsWithCve` creates a Spring Data `Query` matching the tenant, CVE membership, and connected state. It calls `findDistinct` on `machineId`, removes null values, and returns a list of machine IDs.

### Machines With a Title

`machineIdsWithTitle` follows the same pattern, matching `tenantId`, `softwareTitleId`, and `machineConnected`, then returning distinct non-null machine IDs.

### Machines by Title With a CVE

`machineIdsByTitleWithCve` uses an aggregation pipeline to match the tenant, vulnerability, and connected state, then groups by software title ID and collects unique non-null machine IDs. It ignores malformed groups whose `_id` is not numeric and converts numeric IDs to `Long` values.

```mermaid
flowchart LR
    Request["Tenant and lookup key"] --> Match["Connected DeviceSoftware match"]
    Match --> Distinct["Distinct machine lookup"]
    Match --> Group["Group by softwareTitleId"]
    Distinct --> List["Machine ID list"]
    Group --> Map["Title ID to machine ID map"]
```

## Null, Blank, and Duplicate Handling

MongoDB expressions are used to make rollups resilient to inconsistent inventory documents:

- `orEmpty` converts a null array into an empty array before set operations.
- `nonNullOrRemove` retains string values and removes other BSON types from pushed arrays.
- `nonBlankOrRemove` trims a value for the blank check and removes null or whitespace-only values.
- `union` reduces an array of arrays with `$setUnion`, producing one combined set.
- `distinctCount` computes the size of a set after removing null.
- `ifString` counts a value only when its BSON type is string.
- `firstVersionOrRemove` filters null versions before selecting the first remaining entry.
- `strings` removes blank Java strings and sorts the remaining values before returning them.

These rules keep missing fields from becoming misleading metadata while preserving valid values collected from different devices.

## Data Flow and Mapping Boundary

```mermaid
sequenceDiagram
    participant Caller as "Repository caller"
    participant Impl as "Aggregation repository"
    participant Mongo as "MongoTemplate"
    participant DB as "DeviceSoftware collection"
    Caller->>Impl: "Request title or CVE rollup"
    Impl->>Mongo: "Build aggregation stages"
    Mongo->>DB: "Execute match, sort, group, facet, and project"
    DB-->>Mongo: "Mapped BSON documents"
    Mongo-->>Impl: "Summary and count documents"
    Impl->>Impl: "Normalize strings and counts"
    Impl-->>Caller: "Optional rollup value"
```

The MongoDB pipeline is the boundary between persistence representation and domain representation. BSON documents may contain nulls, mixed types, or nested arrays; the Java mapper converts them into typed rollups and applies final display-oriented cleanup.

## Operational Considerations

- Tenant filtering is part of every public aggregation and lookup path, preventing cross-tenant inventory results when callers provide the correct tenant identifier.
- Only `machineConnected: true` inventory contributes to title and CVE results, so disconnected devices are intentionally excluded.
- Sorting by `machineId` establishes deterministic representative values for `$first` fields such as source, name, and installed version.
- The title pipeline uses a facet so the summary and per-version counts are produced from the same filtered input.
- The repository expects numeric software-title IDs in grouped aggregation output and safely skips groups with incompatible identifiers.
- Collection and field indexes are not declared in the provided classes. Query performance therefore depends on MongoDB index configuration outside this module and on the cardinality of tenant, title, vulnerability, and connection fields.

## Extension Guidance

Changes to aggregation behavior should preserve the distinction between:

- Device-level records in `DeviceSoftware`.
- Title-level metadata in `SoftwareTitleRollup`.
- CVE-level impact in `CveRollup`.
- Direct machine drill-down results.

When adding a field, update both the MongoDB group or projection stage and the corresponding mapper. When adding a nested collection, decide explicitly whether it needs null removal, blank removal, set union, sorting, or distinct counting. When changing representative-value selection, review the preceding sort because `$first` is order-dependent.

When modifying `SoftwareTitleQuery`, keep its nullable dimensions and manager-adoption semantics intact. The class is a shared criteria contract for the surrounding RMM software query layer, even though the provided aggregation implementation does not directly consume every field.

## Source Components

The module consists of the following source components:

- `DeviceSoftwareAggregationRepositoryImpl`: MongoDB aggregation, direct lookups, helper expressions, and rollup mapping.
- `MongoReplacements`: converter-backed replacement-document creation without `_id`.
- `SoftwareTitleQuery`: immutable builder-based criteria for tenant software-title searches.
