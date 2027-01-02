# Repository Device

The Repository Device module provides the MongoDB-backed query and field-update boundary for device inventory. It is part of the `openframe-data-mongo-sync` library and specializes the generic data layer for `Machine` documents.

The module has two responsibilities:

- `CustomMachineRepository` defines the application-facing contract for machine search, filtering, pagination, faceting, scheduling eligibility, inventory maintenance, and software-dispatch reservations.
- `CustomMachineRepositoryImpl` translates that contract into Spring Data MongoDB queries, aggregations, projections, and targeted updates.
- `MachineOrganizationLookup` performs a small, reusable lookup that associates machine identifiers with their current organization for RBAC-aware records.

The implementation is tenant-aware for normal inventory reads and scheduling operations. It also deliberately uses narrow, field-level updates for heartbeat and background-maintenance markers so those changes do not publish inventory events.

## Module Location

- Java package: `com.openframe.data.repository.device`
- Parent library: `com.openframe.oss:openframe-data-mongo-sync`
- Published library version: `7.3.41`
- Persistence technology: Spring Data MongoDB through `MongoTemplate` and `MongoOperations`

## Architecture Overview

The module sits between application services and the MongoDB `Machine` collection. Callers provide tenant, filter, search, cursor, and scheduling inputs. The repository composes those inputs into MongoDB predicates or aggregation pipelines and returns domain objects, identifiers, counts, facets, or cursors.

```mermaid
flowchart LR
    Caller["Application Service"] --> Contract["CustomMachineRepository"]
    Contract --> Implementation["CustomMachineRepositoryImpl"]
    Implementation --> QueryBuilder["Tenant and Device Query Builder"]
    Implementation --> Aggregations["Search Facets and Keyset Aggregations"]
    Implementation --> FieldUpdates["Field Level Updates"]
    QueryBuilder --> Mongo["MongoDB Machine Collection"]
    Aggregations --> Mongo
    FieldUpdates --> Mongo
    Caller --> OrganizationLookup["MachineOrganizationLookup"]
    OrganizationLookup --> Mongo
    Implementation --> DomainTypes["Machine and Device Filter Types"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| [`CustomMachineRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepository.java) | Stable repository contract for machine reads, counts, facets, cursors, maintenance, and reservation operations. |
| [`CustomMachineRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepositoryImpl.java) | MongoDB implementation, query construction, keyset pagination, aggregation-based ranking, and targeted writes. |
| [`MachineOrganizationLookup.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/MachineOrganizationLookup.java) | Tenant-scoped machine-to-organization lookup and distinct organization extraction for RBAC-related records. |

## Read And Filter Model

All ordinary machine reads begin with a device query and then add the tenant predicate. Unless the caller explicitly supplies status constraints or exclusions, deleted devices are excluded by default.

The filter model supports the following dimensions:

- Device status, including explicit exclusions.
- Telemetry connectivity.
- Client version support through the configured minimum supported agent version.
- Device type and operating-system type.
- Organization identifiers.
- Explicit machine-identifier restrictions.
- Package-manager manageability.
- Exact hostname and nickname/display-name matching.
- Wildcard or literal name patterns.
- Directory sources and directory-user-link state, including the `NONE` state.
- Windows MDM status and disk-encryption state.
- Device tags, resolved through tenant-scoped `Tag` and `TagAssignment` queries.
- Free-text search across hostname, display name, nickname, IP, serial number, manufacturer, model, and directory username.

Name and free-text searches use case-insensitive regular expressions. User-provided search strings are quoted before they are used as regular expressions, while wildcard name patterns deliberately translate `*` and `?` into pattern operators.

```mermaid
flowchart TD
    Request["Machine Request"] --> Base["Build Device Predicate"]
    Base --> Tenant["Add Tenant Predicate"]
    Tenant --> Tags{{"Tag Filters Present?"}}
    Tags -->|"Yes"| TagLookup["Resolve Device Tag Assignments"]
    Tags -->|"No"| Search{{"Search Text Present?"}}
    TagLookup --> Search
    Search -->|"Yes"| SearchFields["Match Searchable Machine Fields"]
    Search -->|"No"| Read["Execute MongoDB Read"]
    SearchFields --> Read
```

## Query And Result Operations

### Collection Reads And Counts

- `findMachines` returns machines matching a tenant and filter.
- `findMachinesAfter` provides a simpler machine-identifier continuation query ordered by `machineId`.
- `countMachines` counts machines under the same filter and search semantics.
- `findMachineIds` returns distinct machine identifiers rather than full documents.
- `findMachineIdsByName` finds identifiers for an exact name pattern and projects only `machineId`.
- `findMachineIdsByCriteria` and `countMachinesByCriteria` apply an additional operating-system scope, which is useful when a caller needs a device set without returning full documents.
- `countWindowsInMdm` counts machines matching the shared Windows MDM predicate.

### Matching Names

`findMatchingNames` checks requested hostnames and nicknames against the tenant's devices and returns only the requested values that exist. Hostnames are checked against `hostname`; visible names are checked against both `nickname` and `displayName`. The implementation uses a single aggregation that produces boolean flags for each requested value, avoiding one query per name.

### Facets

`facet` groups the filtered machine set by a selected `DeviceFacetDimension`. Null group keys are omitted from the returned options. `CLIENT_OUTDATED` is handled separately so that both `true` and `false` buckets are returned, including zero-count buckets. A missing or null agent version is treated as not outdated rather than outdated.

Supported sortable fields are:

- `_id`
- `hostname`
- `displayName`
- `nickname`
- `status`
- `connectivity`
- `clientOutdated`
- `lastSeen`

The default sort field is `_id`. Status, connectivity, and client-outdated sorting use computed numeric ranks so the user-facing order is stable and semantically meaningful. The implementation uses `_id` as a tie-breaker.

## Keyset Pagination

`findMachinesWithCursor` implements forward and backward keyset pagination. A cursor contains the sort field, direction, the field value or rank, and the MongoDB object identifier used as the tie-breaker.

For ordinary fields, the repository adds a range predicate to the query. It handles null values explicitly so null rows are not lost when moving between pages. For ranked fields, the repository builds an aggregation pipeline that:

1. Matches the already tenant-scoped device predicate.
2. Adds a computed rank.
3. Applies the cursor predicate over rank and `_id`.
4. Sorts by rank and `_id`.
5. Limits the result set.

The rank semantics are:

| Sort Field | Rank Behavior | Descending Order |
| --- | --- | --- |
| `status` | Known statuses use the configured status order; unknown or null values receive rank zero. | Managed, online, offline, pending, wiped, pending deletion. |
| `connectivity` | Online telemetry receives rank one, all other values rank zero. | Online devices first. |
| `clientOutdated` | An agent version below the configured threshold receives rank one. | Outdated devices first. |

Invalid, malformed, or incompatible cursors result in `InvalidCursorException`. A legacy row-id cursor can be converted into a keyset anchor when the referenced machine exists in the tenant.

## Schedule Eligibility Pagination

`findAvailableForScheduleWithCursor` uses a purpose-built four-bucket ordering. The bucket is calculated from assignment and connectivity state:

| Assignment State | Connectivity State | Bucket |
| --- | --- | ---: |
| Assigned | Online | 0 |
| Assigned | Not online | 1 |
| Unassigned | Online | 2 |
| Unassigned | Not online | 3 |

The repository paginates over `(bucket, _id)` and returns a matching keyset cursor through `availableForScheduleKeysetCursor`. This keeps assigned, online devices at the front while retaining deterministic pagination.

```mermaid
flowchart TD
    ScheduleRequest["Schedule Eligibility Request"] --> Filter["Tenant and Device Filters"]
    Filter --> Bucket["Compute Assignment and Connectivity Bucket"]
    Bucket --> Cursor["Apply Bucket and Identifier Cursor"]
    Cursor --> Sort["Sort by Bucket then Identifier"]
    Sort --> Page["Return Limited Machine Page"]
```

## Maintenance And Reservation Writes

The module performs narrowly scoped writes for operations that should not behave like full machine edits.

### Heartbeats And Host-Fact Checks

- `updateLastSeen` updates only `lastSeen` for a machine.
- `markHostFactsChecked` updates only `hostFactsCheckedAt`.
- Both operations increment the optimistic-lock version by zero. This prevents a background marker from conflicting with a user edit and avoids treating the operation as a full save.
- `findDueForFleetHostFacts` returns non-frozen devices with at least one missing or empty Fleet host fact whose check marker is absent or older than the requested cutoff. Results are ordered by check time and machine identifier and are limited server-side.

These writes intentionally bypass normal save behavior because the changed markers are not part of the Pinot inventory payload. A heartbeat or host-fact marker therefore does not publish an unnecessary inventory event.

### Software Dispatch Reservations

- `reserveForSoftwareReconnect` increments the machine version only when tenant, machine identifier, observed version, and managed status all match.
- `reserveForSoftwareAssignments` increments the version for the requested tenant and machine identifiers when their statuses are managed.

Both operations use an aggregation update that treats a missing version as zero and increments it atomically. They return MongoDB's modified-document count and do not publish inventory changes.

## Organization Lookup And RBAC Context

`MachineOrganizationLookup.currentOrganizations` performs one projected query for a collection of machine identifiers. It removes null identifiers and duplicates, optionally scopes the query by tenant, and includes only machines with a non-null `organizationId`. The result maps each machine identifier to its current organization.

A missing machine or a machine without an organization has no map entry. This distinction lets callers avoid attaching a stale or fabricated organization to a record produced by a device.

`distinctOrganizations` converts the lookup map into a sorted, distinct organization list for records covering multiple devices. Unknown devices and devices without a known organization contribute nothing.

```mermaid
sequenceDiagram
    participant Producer as "Device Record Producer"
    participant Repository as "Custom Machine Repository"
    participant Lookup as "Machine Organization Lookup"
    participant Mongo as "MongoDB"

    Producer->>Repository: findCurrentOrganizationIds(tenant, machineIds)
    Repository->>Lookup: currentOrganizations(mongo, tenant, machineIds)
    Lookup->>Mongo: Project machineId and organizationId
    Mongo-->>Lookup: Current organization rows
    Lookup-->>Repository: Machine-to-organization map
    Repository-->>Producer: RBAC context for produced record
    Producer->>Lookup: distinctOrganizations(map, machineIds)
    Lookup-->>Producer: Sorted distinct organization identifiers
```

## Data And Dependency Boundaries

The module relies on shared types from the data layer rather than defining device documents or filter DTOs itself. Important collaborators include:

- `Machine`, `DeviceStatus`, `TelemetryStatus`, and MDM-related device types for persisted state.
- `MachineQueryFilter` and `DeviceFacetDimension` for caller-supplied filtering and facet selection.
- `CursorPosition` and `KeysetCursor` for stable pagination.
- `WindowsMdmCriteria` for reusable MDM and disk-encryption predicates.
- `MachineFields.FLEET_HOST_FACTS` for the set of Fleet host facts used by the backfill query.
- `ClientVersionThreshold` for consistent outdated-client classification.
- `Tag` and `TagAssignment` for tenant-scoped device-tag filtering.
- Spring Data MongoDB query, aggregation, conversion, and update APIs for persistence.

The repository is intentionally not an HTTP or GraphQL boundary. API-facing modules should call it through their service or data-access layers, allowing query semantics, tenant scoping, cursor validation, and event-suppression rules to remain centralized.

## Operational Invariants

- Normal machine reads include the requested tenant identifier.
- Deleted devices are excluded unless the caller explicitly controls status inclusion or exclusion.
- Sortable fields are allow-listed by `isSortableField`; callers should reject unsupported sort fields before requesting a page.
- Cursor sort metadata must agree with the requested sort field and direction.
- `_id` is used as a deterministic tie-breaker for keyset pagination.
- Unknown agent versions are not classified as outdated.
- Organization lookup never invents an organization for a missing or unassigned machine.
- Heartbeat and host-fact marker writes do not trigger full machine-save or inventory-publication behavior.
- Software reservation updates are conditional and atomic with respect to the stored machine version.

## Extension Guidance

When adding a new machine filter or sort mode:

1. Add the field to the appropriate shared filter or facet type.
2. Add the predicate to `buildDeviceQuery` or a dedicated shared criteria helper.
3. If it is sortable, add it to the allow-list and define its cursor representation and null behavior.
4. If it requires computed ordering, add a rank field, rank aggregation stage, and rank cursor handling.
5. Preserve tenant scoping in both ordinary queries and aggregation pipelines because aggregation execution does not rely on template-level scoping.
6. Decide explicitly whether a write belongs in the full machine publication path or is a marker/reservation update that must avoid publication.
7. Add tests for forward and backward pagination, null values, tenant isolation, deleted-device behavior, and any event-publication side effects.

## Source Files

The complete implementation is available in the following verified source files:

- [`CustomMachineRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepository.java)
- [`CustomMachineRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepositoryImpl.java)
- [`MachineOrganizationLookup.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/MachineOrganizationLookup.java)
