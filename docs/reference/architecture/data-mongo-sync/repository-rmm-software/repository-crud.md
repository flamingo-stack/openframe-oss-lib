# Repository Crud

The Repository Crud module provides custom MongoDB persistence operations for RMM software data. It is located in the synchronous Mongo data layer and complements standard Spring Data repositories with explicit replacement, upsert, bulk-write, filtering, and pagination behavior.

The module manages three document families:

- `Software`, representing software titles and their device, vulnerability, package-management, and adoption state.
- `DeviceSoftware`, representing a software title as installed on a particular machine.
- `Vulnerability`, representing a CVE record for a tenant.

The module exposes small repository interfaces and Spring-managed implementations backed by `MongoTemplate`. The implementations use replacement semantics so a projection can be refreshed as a complete row rather than incrementally mutating individual fields.

## Module Location And Scope

Repository Crud is a child of the RMM software repository area within the synchronous Mongo data module. Its source package is `com.openframe.data.repository.rmm.software`.

The module does not define document classes, matching enums, or the `SoftwareTitleQuery` value object. Those types are inputs to the repository contracts and are supplied by the surrounding data model and RMM software repository code.

## Architecture Overview

```mermaid
flowchart TD
    Caller["RMM software service or projection job"] --> Contracts["Repository contracts"]
    Contracts --> SoftwareRepo["CustomSoftwareRepositoryImpl"]
    Contracts --> DeviceRepo["CustomDeviceSoftwareRepositoryImpl"]
    Contracts --> VulnerabilityRepo["CustomVulnerabilityRepositoryImpl"]
    SoftwareRepo --> Template["Spring MongoTemplate"]
    DeviceRepo --> Template
    VulnerabilityRepo --> Template
    Template --> SoftwareCollection["Software collection"]
    Template --> DeviceCollection["DeviceSoftware collection"]
    Template --> VulnerabilityCollection["Vulnerability collection"]
```

The interfaces isolate callers from MongoDB query construction:

| Contract | Main operation | Persistence key or behavior |
| --- | --- | --- |
| `CustomSoftwareRepository` | `findTitles` | Tenant-scoped filtering with pageable results |
| `CustomSoftwareRepository` | `upsertByTitle` | `tenantId` plus `softwareTitleId` |
| `CustomDeviceSoftwareRepository` | `upsertByTitle` | `tenantId`, `machineId`, and `softwareTitleId` |
| `CustomVulnerabilityRepository` | `upsertByCve` | `tenantId` plus `cveId` |

All three implementations are annotated with `@Repository`, use constructor injection through Lombok's `@RequiredArgsConstructor`, and receive a shared `MongoTemplate`.

## Component Responsibilities

### Custom Software Repository

`CustomSoftwareRepository` defines two operations:

```java
Page<Software> findTitles(SoftwareTitleQuery titles, Pageable pageable);
void upsertByTitle(Software software);
```

`CustomSoftwareRepositoryImpl` implements both operations:

- Builds a tenant-scoped title query.
- Requires `devicesCount > 0`, limiting results to titles currently represented on at least one device.
- Optionally filters by a lower-cased name fragment, vulnerability count, manageability, operating-system source, installer source, and automatic-update status.
- Counts matching documents before applying the requested page and returns a `PageImpl<Software>`.
- Replaces or inserts a complete software document using `tenantId` and `softwareTitleId` as the logical key.
- Removes the Mongo identifier from the replacement document through `MongoReplacements.withoutId`, allowing MongoDB to preserve or generate the stored identifier correctly during replacement and upsert operations.

### Custom Device Software Repository

`CustomDeviceSoftwareRepository` defines a batch operation:

```java
void upsertByTitle(List<DeviceSoftware> rows);
```

`CustomDeviceSoftwareRepositoryImpl` implements the operation with unordered bulk replacement:

- Returns immediately when the input list is empty.
- Creates `BulkOperations` in `UNORDERED` mode for `DeviceSoftware`.
- Builds one replacement operation per row.
- Matches each row by tenant, machine, and software title.
- Enables upsert for every replacement.
- Executes the accumulated bulk operation once.

The implementation carries `@CustomerScopeBypass` because it writes the stream's device-software projection as a system-level operation. The annotation explains that the template still scopes the bulk operation when a caller context is present. This is an explicit boundary in the module and should be preserved when changing the write path.

### Custom Vulnerability Repository

`CustomVulnerabilityRepository` defines one operation:

```java
void upsertByCve(Vulnerability vulnerability);
```

`CustomVulnerabilityRepositoryImpl` replaces or inserts a complete vulnerability document using the compound logical key `tenantId` and `cveId`. As with the other replacement operations, the identifier-free replacement is produced by `MongoReplacements.withoutId`.

## Query And Persistence Flow

```mermaid
sequenceDiagram
    participant Caller as RMM caller
    participant Contract as Repository contract
    participant Impl as Repository implementation
    participant Template as MongoTemplate
    participant Mongo as MongoDB

    Caller->>Contract: Invoke query or upsert
    Contract->>Impl: Dispatch to custom implementation
    alt Title search
        Impl->>Impl: Build tenant and filter criteria
        Impl->>Template: Count matching Software documents
        Template->>Mongo: Execute count query
        Mongo-->>Template: Return total
        Impl->>Template: Find matching page
        Template->>Mongo: Execute pageable query
        Mongo-->>Template: Return page content
        Template-->>Impl: Return content
        Impl-->>Caller: Return Page of Software
    else Single replacement
        Impl->>Impl: Build logical key and replacement
        Impl->>Template: Replace with upsert enabled
        Template->>Mongo: Replace or insert document
        Mongo-->>Template: Complete write
        Template-->>Impl: Complete operation
        Impl-->>Caller: Return normally
    else Bulk device replacement
        Impl->>Impl: Build unordered replacement batch
        Impl->>Template: Execute bulk operations
        Template->>Mongo: Replace or insert each row
        Mongo-->>Template: Complete bulk write
        Template-->>Impl: Complete operation
        Impl-->>Caller: Return normally
    end
```

## Software Title Filtering

The title search starts with two mandatory predicates:

- `tenantId` equals the tenant in `SoftwareTitleQuery`.
- `devicesCount` is greater than zero.

Optional predicates are combined with an `andOperator` when present. The implementation uses the following behavior:

### Name And Vulnerability Filters

When `nameLower` contains text, the value is escaped with `Pattern.quote` and applied as a regular-expression filter against `nameLower`. This avoids treating caller-provided text as a regular-expression expression.

When `vulnerableOnly` is enabled, the query requires `cveCount > 0`.

### Manageability Filter

When `manageable` is supplied, the implementation selects one of two criteria groups:

- Managed titles match an allowed manager source or have `packageMatch.state = MATCHED`.
- Unmanaged titles have a source outside the configured manager sources and a package-match state other than `MATCHED`.

The unmanaged branch deliberately uses `$ne` for the match state. That includes documents with no match state, which is important for titles that have not yet been seen by the matcher.

### Source Filters

Operating-system sources are matched directly against `source`.

Installer-source filtering is an `orOperator` containing the selected installed sources and, when requested:

- Matched Windows package titles where the package manager is `WINGET`.
- Titles classified as unmanaged by the manageability criteria.

### Automatic-Update Status

Automatic-update filtering maps each requested `SoftwareAutoUpdateStatus` to a separate criterion and combines the selected statuses with `orOperator`.

- `ON` selects software title IDs enabled by policy.
- `OFF` selects policy titles not enabled by policy, or titles without policy that are already matched or are brew sources without a `NO_PACKAGE` state.
- `NO_PACKAGE` selects titles without policy and without a package, excluding adoptable matches.
- `NEEDS_ADOPTION` selects titles without policy, not already package matched, that have an adoption match managed by one of the requested adoption managers.

The implementation distinguishes a package match from an adoption match. In particular, a missing `packageMatch` can cause the adoption match to determine whether a title is adoptable or has no package.

## Upsert Semantics

```mermaid
flowchart LR
    Input["Incoming document"] --> Key["Build logical key"]
    Key --> Replacement["Remove document identifier"]
    Replacement --> Existing{{"Matching document exists?"}}
    Existing -->|"Yes"| Replace["Replace complete document"]
    Existing -->|"No"| Insert["Insert complete document"]
    Replace --> Stored["Stored projection"]
    Insert --> Stored
```

The repository implementations use full-document replacement rather than partial updates. This is appropriate for projection rows whose incoming value represents the current complete state, but it also means callers must supply all fields that should remain in the document.

Logical keys are:

```text
Software:       tenantId + softwareTitleId
DeviceSoftware: tenantId + machineId + softwareTitleId
Vulnerability:  tenantId + cveId
```

The replacement document is created without the mapped Mongo identifier. The operation then uses `replace` with upsert enabled, allowing the database to update the row matching the logical key or insert a new row when none exists.

## Bulk Device Software Writes

Device software synchronization is optimized for batches. The implementation uses unordered bulk operations, which allows MongoDB to process independent row replacements without requiring ordered execution. The method intentionally performs no database work for an empty list.

Each row is independently matched using:

```text
tenantId + machineId + softwareTitleId
```

Because the operation is a complete replacement, a later projection refresh can remove stale fields from a prior version of the same row instead of leaving those fields behind through a partial update.

## Tenant And Scope Boundaries

Tenant identity is part of every logical key and is also the base criterion for software title searches. This prevents records from different tenants from sharing an upsert target and keeps title searches tenant-scoped.

The device-software implementation is additionally marked with `@CustomerScopeBypass`. The annotation documents a deliberate exception for a system projection writer. It does not remove the requirement to include tenant identity in the replacement key.

Changes to tenant criteria, scope annotations, or logical keys should be treated as data-isolation changes and reviewed alongside the projection producers and consumers.

## Dependencies And Integration Points

The module directly relies on:

- Spring Data MongoDB `MongoTemplate`, `Query`, `Criteria`, `BulkOperations`, `ReplaceOptions`, and `FindAndReplaceOptions`.
- Spring's `Pageable`, `Page`, and `PageImpl` abstractions for title search pagination.
- Domain documents `Software`, `DeviceSoftware`, and `Vulnerability`.
- RMM software enums and query types, including `FleetSource`, `PackageManagerType`, `PackageMatchState`, `SoftwareAutoUpdateStatus`, and `SoftwareTitleQuery`.
- The shared `MongoReplacements.withoutId` helper.
- The `CustomerScopeBypass` scope annotation for the device-software projection writer.

```mermaid
flowchart TD
    QueryType["SoftwareTitleQuery"] --> SoftwareCriteria["Software criteria builder"]
    DomainDocs["Software, DeviceSoftware, Vulnerability"] --> RepositoryOps["Repository operations"]
    RmmEnums["RMM source, match, and update enums"] --> SoftwareCriteria
    ScopeRule["CustomerScopeBypass"] --> DeviceWriter["Device software bulk writer"]
    ReplacementHelper["MongoReplacements.withoutId"] --> RepositoryOps
    RepositoryOps --> MongoTemplate["MongoTemplate"]
```

## Operational Characteristics

### Read Path

Title searches perform two MongoDB operations: a count for the total result size and a pageable find for the current content. The count is intentionally executed from the unpaged criteria before the pageable query is applied, so the returned `Page` reports the complete matching total.

### Write Path

Software and vulnerability updates each issue one replacement operation. Device software updates aggregate many replacement operations and execute them as one unordered bulk request.

### Empty Input

Only the device-software batch method has an explicit empty-input fast path. Single-document methods expect a non-null domain object with the fields required to construct its logical key.

### Error Handling

The module does not catch or translate MongoDB exceptions. Errors from query construction, replacement, or bulk execution propagate through Spring Data and the calling service boundary.

## Extension And Maintenance Guidance

When adding a new filter to software title search:

1. Add the input to `SoftwareTitleQuery` in the surrounding query model.
2. Add a narrowly scoped criterion helper in `CustomSoftwareRepositoryImpl`.
3. Combine it with the existing criteria without weakening the mandatory tenant and device-count predicates.
4. Consider how missing fields should behave, especially where `$ne`, `isNull`, or nested match states are involved.
5. Add repository-level tests covering combinations of the new filter with manageability, source, and automatic-update filters.

When changing an upsert:

1. Confirm the logical key matches the projection's uniqueness model.
2. Keep tenant identity in the key.
3. Preserve identifier-free replacement construction unless there is a documented reason to change it.
4. Verify that full replacement is safe for all fields produced by the caller.
5. For bulk changes, verify unordered execution remains safe and that rows do not depend on one another's write order.

## Source Files

- [`CustomDeviceSoftwareRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomDeviceSoftwareRepository.java)
- [`CustomDeviceSoftwareRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomDeviceSoftwareRepositoryImpl.java)
- [`CustomSoftwareRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepository.java)
- [`CustomSoftwareRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomSoftwareRepositoryImpl.java)
- [`CustomVulnerabilityRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomVulnerabilityRepository.java)
- [`CustomVulnerabilityRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/software/CustomVulnerabilityRepositoryImpl.java)
