# Device Repository

The Device Repository is the MongoDB persistence boundary for tenant-scoped device inventory in OpenFrame. It combines filtered machine discovery, cursor-based pagination, device facets, scheduling eligibility, lifecycle field updates, secure wipe transitions, host-fact backfill selection, and software-dispatch reservations.

The module is implemented in `openframe-data-mongo-sync` and is centered on `CustomMachineRepository` and `CustomMachineRepositoryImpl`. It also defines the projections and aggregate publication contract used when machine changes need to update ticket-oriented read models.

## Purpose and Scope

The Device Repository provides four closely related capabilities:

- **Inventory reads:** Search, filter, count, facet, and select machines or machine identifiers within a tenant.
- **Stable pagination:** Use row identifiers and keyset cursors for ordinary fields, ranked fields, and schedule-assignment buckets.
- **Operational writes:** Update heartbeat and host-fact timestamps without creating inventory events, coordinate device wipes, and reserve machine versions for software operations.
- **Publication support:** Convert a `Machine` into a compact machine event and expose ticket views consumed by machine projections.

The repository deliberately keeps persistence concerns in the synchronous Mongo data module. Higher-level API, management, RMM, and stream services can use the repository contract without embedding Mongo query construction or update atomicity rules.

## Architecture Overview

```mermaid
flowchart LR
    Caller["API, management, or RMM caller"] --> Contract["CustomMachineRepository"]
    Contract --> Implementation["CustomMachineRepositoryImpl"]
    Implementation --> Mongo["MongoTemplate"]
    Mongo --> Machines["Machine documents"]
    Implementation --> Tags["Tag and TagAssignment documents"]
    Implementation --> Threshold["ClientVersionThreshold"]
    Implementation --> Cursor["KeysetCursor and CursorPosition"]
    Implementation --> Wipe["Device wipe state"]
    Implementation --> Reservation["Software reservation version"]
    MachineSpec["MachineAggregateSpec"] --> Event["MachineEvent"]
    Event --> Projections["Ticket machine projections"]
    Machines --> MachineSpec
```

### Component Responsibilities

| Component | Responsibility |
|---|---|
| `CustomMachineRepository` | Stable application-facing contract for machine queries, pagination, facets, lifecycle writes, and reservation operations. |
| `CustomMachineRepositoryImpl` | Builds tenant-aware Mongo queries, aggregation pipelines, cursor predicates, atomic updates, and derived ranking fields. |
| `MachineIdView` | Minimal projection containing only `machineId` for consumers that do not need a complete `Machine`. |
| `MachineAggregateSpec` | Publishes the machine aggregate type `machines`, maps selected machine fields to `MachineEvent`, and registers ticket projections. |
| `TicketClientOwnerView` | Minimal ticket view containing tenant, status, and owner data needed to reconcile client-ticket machine projections. |
| `TicketDeviceView` | Minimal ticket view containing tenant, device identifier, and hostname data needed to reconcile machine-ticket projections. |

## Query Model

Every public tenant-scoped read builds a base device query and then adds the tenant criterion. Unless callers explicitly constrain or exclude statuses, deleted devices are excluded by default.

### Tenant and Filter Semantics

`buildDeviceQuery` combines the following optional predicates:

- Device status, including explicit inclusions and exclusions.
- Telemetry connectivity and client-outdated state.
- Device type, operating-system type, and organization identifiers.
- Explicit machine-id restrictions.
- Package-manager manageability, including devices without package-manager data.
- Exact hostname or visible-name matching, or wildcard name patterns using `*` and `?`.
- Directory source and directory-user-link state, with `NONE` also matching missing or null links.
- A case-insensitive search over hostname, display name, nickname, IP, serial number, manufacturer, model, and directory username.

Tag filters are resolved in a second step. Tag keys are translated to tenant-scoped tag identifiers, matching assignments are read for device entities, and the resulting entity IDs are added to the machine query.

The implementation also supports an excluded-field mode for facet counting. This removes the facet's own predicate while retaining the other active filters, allowing the UI to show counts for all values under the current filter context.

## Inventory Reads and Pagination

The primary read methods are:

- `findMachines` for a tenant-scoped filtered list.
- `findMachinesAfter` for simple ascending machine-id pagination.
- `countMachines` and `findMachineIds` for totals and identifier-only operations.
- `findMachinesByCriteria` and `countMachinesByCriteria` for operating-system-scoped selection.
- `findMatchingNames` to report which requested hostnames or visible names actually exist.

### Sortable Fields

The implementation accepts `_id`, `hostname`, `displayName`, `nickname`, `status`, `connectivity`, `clientOutdated`, and `lastSeen`. The default sort field is `_id`. Unknown fields are rejected through `isSortableField`, preventing callers from injecting arbitrary Mongo sort paths.

For ordinary fields, the sort is deterministic because `_id` is used as a tie-breaker. Null sort values receive explicit handling so that moving forward or backward does not silently skip rows.

### Keyset Cursor Flow

```mermaid
flowchart TD
    Request["Paged machine request"] --> Position["Read CursorPosition"]
    Position --> Kind{{"Cursor kind?"}}
    Kind -->|"None"| Base["Build tenant and filter query"]
    Kind -->|"RowId"| Anchor["Load anchor machine"]
    Kind -->|"KeysetCursor"| Validate["Validate sort and direction"]
    Kind -->|"Unrecognised"| Reject["Throw InvalidCursorException"]
    Anchor --> Validate
    Validate --> Ranked{{"Ranked sort?"}}
    Base --> Ranked
    Ranked -->|"No"| Criteria["Apply field and id cursor criteria"]
    Ranked -->|"Yes"| Pipeline["Add rank, cursor, and sort stages"]
    Criteria --> Fetch["Fetch bounded page"]
    Pipeline --> Fetch
    Fetch --> Result["Return machines"]
```

Ranked sorts use aggregation fields rather than relying on lexical enum order:

- **Status:** `MANAGED`, `ONLINE`, `OFFLINE`, `PENDING`, `WIPED`, and `PENDING_DELETION` are assigned a defined descending rank; unknown values rank lowest.
- **Connectivity:** online telemetry receives the leading rank.
- **Client outdated:** the configured `ClientVersionThreshold` determines whether `agentVersionKey` is below the supported threshold. Unknown versions are treated as not outdated.

The cursor stores the derived rank and machine object identifier. This makes page boundaries stable even when many machines share the same status, connectivity, or outdatedness value.

### Schedule-Availability Pagination

`findAvailableForScheduleWithCursor` uses a four-bucket ordering based on assignment and connectivity:

| Bucket priority | Assigned | Online |
|---:|---|---|
| 0 | Yes | Yes |
| 1 | Yes | No |
| 2 | No | Yes |
| 3 | No | No |

The bucket and `_id` form the cursor key. This ordering prioritizes devices already associated with the schedule and then prefers online devices within each assignment group. A legacy encoded cursor format is still decoded, while a row-id cursor is rejected for this specialized query.

## Facets and Selection

`facet` groups filtered machines by the requested `DeviceFacetDimension` and returns value-to-count mappings. Null group keys are omitted because they are not valid UI options. The client-outdated facet is special: it always returns both `true` and `false`, including zero counts, and treats missing or null version keys as not outdated.

The criteria-specific methods return identifiers or counts for machines matching an operating-system scope. They are intended for bulk software operations where fetching complete documents would be unnecessary.

## Operational Writes

### Low-Noise Background Stamps

`updateLastSeen` and `markHostFactsChecked` update only their respective timestamps. Both increment the optimistic-lock version by zero so the background write does not conflict with a user edit. They intentionally bypass ordinary save paths and machine publication because these markers are not part of the inventory payload.

`findDueForFleetHostFacts` selects non-frozen tenant machines where at least one Fleet host fact is absent, null, or empty, and where the check timestamp is missing or older than the supplied cutoff. Results are ordered by check time and machine ID and are bounded by a caller-provided limit.

### Software Reservations

The two reservation methods use conditional `updateMulti` operations:

- `reserveForSoftwareReconnect` matches one tenant, machine ID, observed version, and managed status set.
- `reserveForSoftwareAssignments` matches a tenant, a collection of machine IDs, and managed statuses.

Both increment the machine `version` atomically and return the number of modified documents. This reserves the observed inventory version without publishing a normal inventory change, allowing software dispatch workflows to detect races and avoid acting on stale state.

### Wipe State Transitions

```mermaid
stateDiagram-v2
    [*] --> Connected
    Connected --> WipePending: startWipe
    WipePending --> Connected: takeBackWipe
    WipePending --> Wiped: completeWipe
    WipePending --> Failed: failWipe
    Failed --> Wiped: completeWipe
    Wiped --> Wiped: idempotent completion
```

`startWipe` uses `findAndModify` and returns the previous machine document only when the machine is connected and no current wipe request is still in flight. A request older than the supplied in-flight boundary can be replaced.

`takeBackWipe` conditionally restores a prior wipe value only when the request ID still matches and the state is pending. `completeWipe` and `failWipe` guard transitions by tenant, machine ID, request age, and current state. Completion is idempotent for the same wipe timestamp, clears a prior error, and records the wiped timestamp. Failure records an error while retaining the request context.

## Machine Publication Contract

`MachineAggregateSpec` declares the aggregate type `machines`. It maps only the fields needed by downstream projections:

- `machineId`
- `hostname`
- `nickname`
- `organizationId`

The spec registers the machine-on-tickets and machine-on-client-tickets projections. The two ticket view classes intentionally contain only the ticket fields those projections reconcile:

- `TicketDeviceView` supplies tenant, device ID, and device hostname.
- `TicketClientOwnerView` supplies tenant, ticket status kind, and ticket owner.

This keeps publication payloads small while allowing ticket read models to react to machine changes. The repository comments also establish an important boundary: ordinary machine writes can publish through the aggregate spec, while heartbeat, host-fact, and software-reservation writes deliberately do not.

## Data Safety and Invariants

- Tenant IDs are required for the main inventory entry points and are included in all tenant-scoped Mongo predicates and tag lookups.
- Deleted devices are hidden unless the caller explicitly supplies status inclusion or exclusion rules.
- Sort fields are allowlisted, and cursors validate their sort field and direction.
- Invalid cursor encodings, invalid object IDs, unsupported cursor kinds, and malformed rank values result in `InvalidCursorException` rather than undefined paging.
- Wipe transitions use conditional updates to prevent stale requests from overwriting newer state.
- Software reservations use atomic version increments to provide a concurrency marker.
- Null and missing values are handled explicitly for names, directory links, package-manager state, client versions, host facts, and sorted fields.

## Runtime Dependencies

The Device Repository is part of the `openframe-data-mongo-sync` artifact. Its implementation relies on Spring Data MongoDB for queries, updates, aggregations, sorting, and document conversion; OpenFrame device, tag, cursor, and publishing models for domain contracts; and `ClientVersionThreshold` for client-version ranking and facets.

The repository participates in the wider library's API, management, RMM, event, and publishing flows. Those consumers should use the repository interface and its cursor/value contracts rather than depending on implementation details such as Mongo field names or aggregation aliases.

## Source References

The implementation can be reviewed in the repository source:

- [CustomMachineRepository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepository.java)
- [CustomMachineRepositoryImpl](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/CustomMachineRepositoryImpl.java)
- [MachineIdView](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/model/MachineIdView.java)
- [MachineAggregateSpec](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/MachineAggregateSpec.java)
- [TicketClientOwnerView](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/TicketClientOwnerView.java)
- [TicketDeviceView](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/TicketDeviceView.java)
