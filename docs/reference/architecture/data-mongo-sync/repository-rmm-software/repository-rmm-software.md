# Repository Rmm Software

The Repository Rmm Software module is the synchronous MongoDB persistence boundary for software inventory, device software projections, and software vulnerabilities in OpenFrame. It belongs to the `openframe-data-mongo-sync` library and provides repository contracts, replacement-based upserts, tenant-aware title filtering, and aggregation-backed rollups for RMM software data.

The module works at three related levels:

- **Device software**: software observations associated with a tenant, machine, and software title.
- **Software titles**: tenant-level summaries of installed software, package-management state, update state, and vulnerability counts.
- **Vulnerabilities**: tenant-level CVE records and their device and title impact.

The implementation uses Spring Data MongoDB's `MongoTemplate`. It intentionally performs complete-document replacement for projection rows, while aggregation methods derive typed title and CVE views from connected device software records.

## Module Position

Repository Rmm Software is a child of the synchronous Mongo data layer. It is adjacent to other RMM persistence areas, including package and script policy repositories and operating-system update repositories. Those neighboring modules are part of the broader module tree but are not duplicated here because this documentation focuses on the software repository boundary.

```mermaid
flowchart TD
    RmmServices["RMM services and stream projections"] --> Contracts["Repository contracts"]
    Contracts --> Software["Software repository"]
    Contracts --> DeviceSoftware["Device software repository"]
    Contracts --> Vulnerability["Vulnerability repository"]
    Software --> MongoTemplate["Spring MongoTemplate"]
    DeviceSoftware --> MongoTemplate
    Vulnerability --> MongoTemplate
    MongoTemplate --> SoftwareCollection["Software documents"]
    MongoTemplate --> DeviceCollection["DeviceSoftware documents"]
    MongoTemplate --> VulnerabilityCollection["Vulnerability documents"]
```

## Architecture Overview

The module separates write contracts from MongoDB-specific implementations. Interfaces expose the operations needed by callers, while implementations own criteria construction, BSON replacement creation, bulk execution, and aggregation mapping.

```mermaid
flowchart LR
    DeviceInput["Device software input"] --> DeviceUpsert["CustomDeviceSoftwareRepositoryImpl"]
    TitleInput["Software title input"] --> TitleUpsert["CustomSoftwareRepositoryImpl"]
    CveInput["Vulnerability input"] --> CveUpsert["CustomVulnerabilityRepositoryImpl"]
    DeviceCollection["DeviceSoftware collection"] --> Aggregation["DeviceSoftwareAggregationRepositoryImpl"]
    Query["SoftwareTitleQuery"] --> TitleUpsert
    DeviceUpsert --> Mongo["MongoDB"]
    TitleUpsert --> Mongo
    CveUpsert --> Mongo
    Aggregation --> Mongo
    Aggregation --> Rollups["Software and CVE rollups"]
```

### Core Responsibilities

| Area | Responsibility |
| --- | --- |
| Device software writes | Batch upsert complete device-level rows by tenant, machine, and software title |
| Software title writes and reads | Upsert title summaries and page through tenant titles using RMM-specific filters |
| Vulnerability writes | Upsert complete CVE records by tenant and CVE identifier |
| Aggregations | Roll up connected device inventory by title or CVE and return machine drill-down data |
| Replacement handling | Serialize entities through the configured Mongo converter and remove `_id` before replacement |
| Tenant isolation | Include tenant identity in logical keys and title query criteria |

## Sub-Module Documentation

The generated detailed documentation is split by implementation concern:

- [Repository Crud](repository-crud.md) describes repository contracts, replacement upserts, bulk device writes, title filtering, and scope boundaries.
- [Aggregation](aggregation.md) describes title and CVE rollups, machine lookups, MongoDB pipeline helpers, and mapping behavior.

## Repository Contracts And Write Paths

### Device Software Upsert

`CustomDeviceSoftwareRepository` exposes `upsertByTitle(List<DeviceSoftware>)`. Its implementation returns without database work for an empty list, then creates unordered bulk replacement operations. Every row is matched by the compound logical key:

```text
tenantId + machineId + softwareTitleId
```

Each replacement is configured as an upsert. Unordered execution is appropriate because rows represent independent device software observations and do not require write ordering.

The implementation carries `@CustomerScopeBypass` because it writes a system projection for a stream's device software state. Tenant identity remains part of every row key, and the annotation documents the deliberate scope boundary rather than replacing tenant criteria.

### Software Title Upsert

`CustomSoftwareRepositoryImpl.upsertByTitle(Software)` replaces or inserts a complete title document using:

```text
tenantId + softwareTitleId
```

The repository removes the mapped Mongo identifier before calling `replace` with upsert enabled. This makes the operation suitable for refreshing a projection whose incoming object represents the complete current title state.

### Vulnerability Upsert

`CustomVulnerabilityRepositoryImpl.upsertByCve(Vulnerability)` uses the compound key:

```text
tenantId + cveId
```

It follows the same identifier-free, full-replacement pattern as software title writes.

### Replacement Semantics

```mermaid
flowchart TD
    Incoming["Incoming entity"] --> Convert["Mongo converter writes BSON"]
    Convert --> RemoveId["Remove mapped _id"]
    RemoveId --> Key["Build tenant-aware logical key"]
    Key --> Existing{{"Matching document exists?"}}
    Existing -->|"Yes"| Replace["Replace complete document"]
    Existing -->|"No"| Insert["Insert through upsert"]
    Replace --> Stored["Current projection"]
    Insert --> Stored
```

Full replacement is important operationally: fields omitted by a later complete projection are not retained through a partial update. Callers must therefore provide every field that belongs in the current representation.

## Software Title Search

`findTitles(SoftwareTitleQuery, Pageable)` begins with mandatory criteria:

- `tenantId` equals the requested tenant.
- `devicesCount` is greater than zero.

Optional dimensions are combined with Mongo criteria when supplied:

- Escaped lower-case name fragment against `nameLower`.
- Vulnerability-only mode requiring `cveCount > 0`.
- Managed or unmanaged classification.
- Operating-system source selection.
- Installer-source selection, including matched and unmanaged choices.
- Automatic-update status selection.

The method executes a count before applying pagination, then performs the pageable find and returns a `PageImpl<Software>`. This preserves the total number of matching titles in the page metadata.

### Manageability Rules

A title is considered managed when its Fleet source is one of the requested manager sources or when its stored package match has state `MATCHED`. An unmanaged title has a source outside the manager sources and a package-match state other than `MATCHED`. The latter uses Mongo's not-equal behavior so titles with no match state are included until a matcher has evaluated them.

### Automatic-Update Rules

The query maps each requested `SoftwareAutoUpdateStatus` to a criterion:

- `ON` selects title IDs enabled by policy.
- `OFF` selects disabled policy titles and eligible titles without a policy.
- `NO_PACKAGE` selects titles without policy or package, excluding adoptable matches.
- `NEEDS_ADOPTION` selects titles without policy that have a matching adoption candidate.

Package matches and adoption matches are intentionally distinct. A title can have an adoption match without being package-managed by the current manager.

## Aggregation And Drill-Down

`DeviceSoftwareAggregationRepositoryImpl` reads connected `DeviceSoftware` documents and returns title-level, CVE-level, and machine-level views. Public inventory operations filter by tenant and `machineConnected: true`.

```mermaid
flowchart TD
    Request["Tenant and title or CVE"] --> Match["Match connected DeviceSoftware"]
    Match --> TitlePipeline["Title rollup pipeline"]
    Match --> CvePipeline["CVE rollup pipeline"]
    Match --> MachineLookup["Distinct machine lookup"]
    TitlePipeline --> TitleRollup["SoftwareTitleRollup"]
    CvePipeline --> CveRollup["CveRollup"]
    MachineLookup --> MachineIds["Machine IDs"]
```

### Title Rollups

`rollUpTitle` matches a tenant, software title ID, and connected machine state. It sorts by machine ID and uses a facet with two branches:

1. A summary branch that computes device count, representative name and source, versions, CVE count, package identifiers, installer metadata, application identifiers, and system-component state.
2. A version branch that unwinds versions and counts matching records by version.

Blank strings and invalid values are removed before mapping. Nested lists are combined with set-union expressions, and the display name is selected through `SoftwareNames.firstDisplayable`.

### CVE Rollups

`rollUpCve` matches connected records whose vulnerability list contains the requested CVE. It first groups records by software title, collecting unique machine IDs and representative software metadata. A second grouping stage creates the complete title list and computes the distinct device count across all title machine sets.

### Machine Lookups

The module supports three drill-down forms:

- `machineIdsWithCve`: distinct connected machine IDs affected by a CVE.
- `machineIdsWithTitle`: distinct connected machine IDs containing a software title.
- `machineIdsByTitleWithCve`: a map from numeric software title IDs to affected machine IDs for a CVE.

Null machine IDs are removed, and malformed non-numeric title grouping keys are ignored by the map conversion.

## Data Isolation And Consistency

Tenant identity is present in every write key and in title search criteria. Aggregation methods also require the tenant identifier. Connected-device filtering ensures disconnected inventory does not contribute to current software or vulnerability views.

The repositories do not catch or translate MongoDB exceptions. Query failures, conversion failures, and bulk-write failures propagate through Spring Data to the calling service boundary.

The classes shown do not declare MongoDB indexes. Performance therefore depends on external index configuration and the cardinality of tenant, title, vulnerability, machine, and connection fields.

## Extension Guidance

When changing this module:

1. Preserve tenant identity in every logical key and public query.
2. Treat replacement operations as complete projection refreshes, not partial updates.
3. Keep the empty-list fast path for device software bulk writes.
4. Review missing-field behavior when changing `$ne`, null checks, nested match states, or adoption criteria.
5. Update both aggregation pipeline stages and Java mapping when adding rollup fields.
6. Preserve deterministic sorting before using representative `$first` values.
7. Treat `@CustomerScopeBypass` and tenant criteria as data-isolation boundaries.
8. Test combinations of manageability, installer source, operating-system source, vulnerability, and automatic-update filters.

## Published Library Context

The module is part of the Maven artifact `com.openframe.oss:openframe-data-mongo-sync` at version `7.3.41`. The library is consumed by OpenFrame services that use the shared synchronous MongoDB data layer. This module itself is a persistence library component rather than an HTTP endpoint or standalone process.

## Source Files

- [`CustomDeviceSoftwareRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomDeviceSoftwareRepository.java)
- [`CustomDeviceSoftwareRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomDeviceSoftwareRepositoryImpl.java)
- [`CustomSoftwareRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepository.java)
- [`CustomSoftwareRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepositoryImpl.java)
- [`CustomVulnerabilityRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomVulnerabilityRepository.java)
- [`CustomVulnerabilityRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomVulnerabilityRepositoryImpl.java)
- [`DeviceSoftwareAggregationRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/DeviceSoftwareAggregationRepositoryImpl.java)
- [`MongoReplacements.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/MongoReplacements.java)
- [`SoftwareTitleQuery.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/SoftwareTitleQuery.java)
