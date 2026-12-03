# Software Repository

The Software Repository module is the MongoDB persistence and aggregation layer for software inventory within OpenFrame. It provides two complementary capabilities:

- **Title search:** filters tenant software titles using text, vulnerability, operating-system source, package-manager, manageability, and automatic-update criteria.
- **Inventory rollups:** derives title-level and CVE-level summaries from connected device software records, including device counts, versions, package metadata, and affected machines.

The module is implemented in the `openframe-data-mongo-sync` Maven artifact and uses Spring Data MongoDB. It is consumed by higher-level RMM and API services rather than exposing an HTTP endpoint directly.

## Module Scope

The module contains four core components:

| Component | Responsibility |
| --- | --- |
| `CustomSoftwareRepository` | Declares paginated software-title search. |
| `CustomSoftwareRepositoryImpl` | Builds MongoDB criteria for title search and returns a Spring `Page`. |
| `DeviceSoftwareAggregationRepositoryImpl` | Executes MongoDB aggregations for title and CVE rollups and distinct machine lookups. |
| `SoftwareTitleQuery` | Immutable builder-based filter object defining the title-search dimensions. |

The source files are available in the repository:

- [`CustomSoftwareRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepository.java)
- [`CustomSoftwareRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepositoryImpl.java)
- [`DeviceSoftwareAggregationRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/DeviceSoftwareAggregationRepositoryImpl.java)
- [`SoftwareTitleQuery.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/SoftwareTitleQuery.java)

## Architecture Overview

The module sits between application services and MongoDB document collections. Search operates on `Software` title documents, while inventory aggregation operates on `DeviceSoftware` documents. Both paths enforce tenant scoping, and inventory aggregation additionally limits results to connected machines.

```mermaid
flowchart LR
    Service["RMM or API Service"] --> TitleQuery["SoftwareTitleQuery"]
    TitleQuery --> Search["CustomSoftwareRepository"]
    Search --> Software["Software Documents"]
    Service --> Rollup["Device Software Aggregation Repository"]
    Rollup --> DeviceSoftware["DeviceSoftware Documents"]
    Software --> Mongo["MongoDB"]
    DeviceSoftware --> Mongo
    Mongo --> Page["Paginated Title Results"]
    Mongo --> Summary["Title and CVE Rollups"]
```

## Search Responsibilities

### Query Construction

`SoftwareTitleQuery` captures all optional and required search dimensions:

- `tenantId` scopes every search to one tenant.
- `nameLower` applies a case-normalized title fragment search.
- `vulnerableOnly` restricts results to titles with one or more CVEs.
- `manageable` distinguishes titles managed by a configured package manager from titles that are not managed.
- `managerSources` identifies Fleet sources that represent manager-installed software.
- `osSources` filters by reported operating-system source.
- `installerSources` selects installer sources and can be combined with matched or unmanaged choices.
- `autoUpdateStatuses` selects automatic-update states.
- `enabledPolicyTitleIds` and `policyTitleIds` classify titles with enabled or any automatic-update policy.
- `adoptionManagers` identifies package managers eligible for adoption matching.

The builder and value equality supplied by Lombok make the query object convenient to construct, compare, and pass between service layers.

### Base Criteria

Every title search begins with two predicates:

1. The document belongs to the requested tenant.
2. At least one device reports the title, represented by `devicesCount > 0`.

If a name fragment is present, the implementation applies a quoted regular expression to `nameLower`. Quoting the fragment prevents user-supplied regular-expression metacharacters from changing the intended search pattern.

When `vulnerableOnly` is enabled, the query requires `cveCount > 0`.

### Manageability Filtering

A title is considered managed when either of the following is true:

- Its Fleet `source` is one of the configured manager sources.
- Its stored package match has state `MATCHED`.

The unmanaged branch requires both that the source is outside the manager sources and that the package match state is not `MATCHED`. The implementation intentionally uses a not-equal condition so titles that have not yet been examined by a matcher remain in the unmanaged result when their source is not managed.

### Installer-Source Filtering

Installer filtering combines independent choices with an `OR` expression:

- Installed titles whose source is in `installerSources`.
- Matched Winget titles when `matchedChosen` is enabled.
- Unmanaged titles when `unmanagedChosen` is enabled.

The resulting installer criteria are then combined with the base criteria and any other selected dimensions through `AND`.

### Automatic-Update States

The automatic-update filter maps each requested status to MongoDB criteria:

- **ON:** the title ID is in the enabled-policy set.
- **OFF:** the title has a policy that is not enabled, or has no policy and is either matched or is a Homebrew title with a non-`NO_PACKAGE` match state.
- **NO_PACKAGE:** the title has no policy, no package match, and no adoptable match.
- **NEEDS_ADOPTION:** the title has no policy, is not already package-matched, and has an adoption match from one of the eligible managers.

Homebrew has a special case: a title projected before matching may not have a package-match state yet. Such a title remains in the off state until a later synchronization supplies the match information.

### Pagination

`CustomSoftwareRepositoryImpl.findTitles` performs two MongoDB operations:

1. Counts documents using the unpaged criteria.
2. Applies the requested `Pageable` to retrieve the current page.

The results are returned as `PageImpl<Software>`, preserving the requested page metadata and the total count.

## Inventory Aggregation Responsibilities

`DeviceSoftwareAggregationRepositoryImpl` works against `DeviceSoftware` records and provides four public operations:

| Operation | Result |
| --- | --- |
| `rollUpTitle(tenantId, softwareTitleId)` | Optional title summary for connected devices. |
| `rollUpCve(tenantId, cveId)` | Optional CVE summary grouped by software title. |
| `machineIdsWithCve(tenantId, cveId)` | Distinct connected machine IDs affected by a CVE. |
| `machineIdsByTitleWithCve(tenantId, cveId)` | Machine IDs grouped by software title for a CVE. |
| `machineIdsWithTitle(tenantId, softwareTitleId)` | Distinct connected machine IDs containing a title. |

The aggregation implementation uses Spring `MongoTemplate`, MongoDB aggregation stages, facets, set operations, and defensive conversion helpers for incomplete inventory data.

## Title Rollup Flow

A title rollup matches one tenant, one software title ID, and `machineConnected = true`. It sorts by machine ID before aggregating, which provides deterministic first-value selection for fields such as source, vendor, and upgrade code.

The aggregation produces:

- Total reporting device count.
- A display name selected through `SoftwareNames.firstDisplayable`.
- Source, vendor, and upgrade code.
- Distinct software versions.
- CVE count after removing null values.
- ARP keys, package-family names, installer types, Winget IDs, application file names, and bundle identifier.
- Whether the software is a top-level application.
- Whether the software is a system component.
- Device counts by installed version.

The system-component flag is conservative. It is true only when at least one device explicitly reported a Boolean value and every reported Boolean value was true. Missing or non-Boolean values do not cause the rollup to claim that the title is a system component.

```mermaid
flowchart TD
    Start["Connected Device Software"] --> Match["Match Tenant and Software Title"]
    Match --> Sort["Sort by Machine ID"]
    Sort --> Facet["Run Summary and Version Facets"]
    Facet --> Summary["Collect Title Metadata"]
    Facet --> Versions["Count Devices by Version"]
    Summary --> Normalize["Remove Null and Blank Values"]
    Versions --> Result["Build SoftwareTitleRollup"]
    Normalize --> Result
```

### Aggregation Normalization

The implementation treats missing values explicitly:

- Null arrays become empty arrays before set operations.
- Blank strings are removed from names and metadata collections.
- Null values are removed before distinct counts.
- Version lists are flattened and sorted.
- Multiple device-level arrays are unioned into one title-level set.
- An absent aggregation result returns `Optional.empty()` rather than an incomplete rollup.

This normalization allows inventory records from different agent versions and operating systems to contribute safely to one title summary.

## CVE Rollup Flow

A CVE rollup matches connected devices containing the requested vulnerability, groups records by `softwareTitleId`, and then creates a title summary for each affected title. Each title includes its display name, source, first installed version, and distinct affected-device count. A second distinct count across all title machine sets produces the total number of affected devices.

```mermaid
flowchart LR
    Cve["CVE Identifier"] --> Filter["Connected Device Software with CVE"]
    Filter --> GroupTitle["Group by Software Title"]
    GroupTitle --> TitleData["Name, Source, Version, Devices"]
    GroupTitle --> MachineSets["Distinct Machine Sets"]
    TitleData --> CveResult["CveRollup"]
    MachineSets --> CveResult
```

The direct machine lookup methods complement the rollups when callers need identifiers instead of summary objects. They use distinct MongoDB queries and filter out null machine IDs before returning results.

## Data And Consistency Boundaries

### Tenant Isolation

Tenant identity is a mandatory predicate for both title search and device aggregation. The repository does not provide an unscoped variant of these operations. Callers should therefore pass the tenant context associated with the authenticated request or scheduled tenant operation.

### Connected-Device Semantics

Inventory rollups and machine lookups include only records where `machineConnected` is true. Disconnected or stale device records are excluded from current software and vulnerability counts.

### Missing Data

The aggregation code expects partial and historically varied inventory documents. It avoids dereferencing absent arrays, removes null and blank values, and returns empty collections where appropriate. A title or CVE with no matching connected records is represented by an empty `Optional` for rollup methods.

### Query Semantics

The title search combines dimensions with `AND`, while alternatives inside one dimension use `OR`. This distinction is important when adding filters: a new dimension should narrow the result, whereas a new option within an existing dimension should broaden that dimension's alternatives.

## Component Interaction

```mermaid
classDiagram
    class SoftwareTitleQuery {
        +String tenantId
        +String nameLower
        +boolean vulnerableOnly
        +Boolean manageable
        +Collection managerSources
        +Collection osSources
        +Collection installerSources
        +Collection autoUpdateStatuses
        +Collection adoptionManagers
    }
    class CustomSoftwareRepository {
        +findTitles(SoftwareTitleQuery, Pageable) Page~Software~
    }
    class CustomSoftwareRepositoryImpl {
        -MongoTemplate mongoTemplate
        +findTitles(SoftwareTitleQuery, Pageable) Page~Software~
    }
    class DeviceSoftwareAggregationRepositoryImpl {
        -MongoTemplate mongoTemplate
        +rollUpTitle(String, Long) Optional
        +rollUpCve(String, String) Optional
        +machineIdsWithCve(String, String) List
        +machineIdsByTitleWithCve(String, String) Map
        +machineIdsWithTitle(String, Long) List
    }
    SoftwareTitleQuery --> CustomSoftwareRepository : configures
    CustomSoftwareRepository <|.. CustomSoftwareRepositoryImpl : implements
    CustomSoftwareRepositoryImpl --> Software : queries
    DeviceSoftwareAggregationRepositoryImpl --> DeviceSoftware : aggregates
```

## Operational Considerations

- **Indexes:** Query performance depends on indexes supporting tenant, title, source, match-state, vulnerability, policy, and connected-machine predicates. Index changes should be evaluated against both paginated searches and aggregation workloads.
- **Regular expressions:** Name searches use quoted regular-expression fragments. They are safe from regex interpretation, but leading-wildcard behavior can still affect index use.
- **Aggregation cost:** Title and CVE rollups can scan many device software records. Keep tenant and connected-device predicates at the first aggregation stage, as the implementation does.
- **Deterministic projections:** Several fields use first-value or minimum-value projections. The preceding machine-ID sort and the data contract should be preserved when changing those projections.
- **Package-manager evolution:** New package managers or match states must be reflected consistently in `SoftwareTitleQuery`, source criteria, adoption criteria, and automatic-update classification.

## Extension Guidance

When extending the module:

1. Preserve tenant scoping in every new query or aggregation stage.
2. Preserve `machineConnected = true` for current-inventory operations unless the operation explicitly targets historical data.
3. Add new search dimensions to `SoftwareTitleQuery` and combine them with the existing base criteria using the same `AND` versus `OR` semantics.
4. Normalize nullable MongoDB fields before applying set, size, or string operations.
5. Update title and CVE rollup conversion logic together with any new aggregation fields.
6. Keep repository interfaces focused on domain operations and place MongoDB-specific criteria construction in implementations.

## Related Module Context

The Software Repository module is a child of the `data-mongo-sync` persistence library. It shares document and infrastructure conventions with the other MongoDB repositories in that library, while its package-manager matching concepts align with the broader RMM software workflow. For deployment, API exposure, and service orchestration details, refer to the owning application service documentation.

## Summary

The Software Repository module provides a tenant-safe read model over software inventory. Its search path supplies flexible, pageable software-title filtering, while its aggregation path converts device-level records into title and vulnerability summaries suitable for RMM views, policy decisions, and remediation workflows. The implementation deliberately handles disconnected devices, incomplete agent data, package-manager matching states, and nullable MongoDB fields so higher layers receive stable domain results.
