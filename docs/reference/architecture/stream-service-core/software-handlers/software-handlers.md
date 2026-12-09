# Software Handlers

The Software Handlers module consumes Fleet host-software change events from the Debezium stream and reconciles them into the device-software projection used by OpenFrame. It belongs to the `openframe-stream-service-core` library and contains two components:

| Component | Responsibility |
| --- | --- |
| `DeviceSoftwareHandler` | Filters, deduplicates, resolves, transforms, and persists host software changes for Fleet-managed machines. |
| `FleetRowFields` | Provides package-private helpers for interpreting Debezium row fields, operation codes, timestamps, booleans, and vulnerability severity. |

The handler is enabled only when `openframe.fleet.software-cdc.enabled` is set to `true`.

## Purpose and Scope

Fleet reports installed software as host-level titles with one or more installed versions. The Software Handlers module converts that representation into tenant- and machine-scoped `DeviceSoftware` records. Its reconciliation model is authoritative for the host: each successful reconciliation compares the complete Fleet software list with the existing projection, updates changed titles, and removes titles no longer reported.

The module also protects the projection from common stream-processing problems:

- Debezium snapshots and repeated change events can overlap.
- A host can be referenced before its Fleet identity is resolvable.
- CDC rows may change only bookkeeping columns that do not affect software content.
- Multiple events can represent the same source commit.
- A host may no longer belong to the Fleet machine set when a delayed event arrives.

It does not itself consume Kafka records or deserialize event payloads. Those responsibilities are provided by the surrounding stream listener, Debezium message handler, deserializer, and enrichment pipeline.

## Architecture Overview

```mermaid
flowchart LR
    Source["Fleet host software CDC"] --> Debezium["Deserialized Debezium message"]
    Debezium --> Handler["Device Software Handler"]
    Handler --> Resolver["Fleet host resolver"]
    Handler --> Membership["Machine Fleet membership"]
    Handler --> Cache["Fleet host software cache"]
    Cache --> Handler
    Handler --> Repository["Device software repository"]
    Repository --> Projection["Software projection trigger"]
    Handler --> RowFields["Fleet row field helpers"]
```

At runtime, `DeviceSoftwareHandler` implements `MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData>`. Its handler type is `COMMON_TYPE`, and its destination is `MONGO_DEVICE_SOFTWARE`. The `IntegratedToolEnrichedData` parameter is accepted as part of the common message-handler contract; software reconciliation derives its source data from the Debezium payload and the Fleet host software cache.

## Event Processing Flow

```mermaid
sequenceDiagram
    participant CDC as "Debezium CDC"
    participant Handler as "Device Software Handler"
    participant Resolver as "Fleet Host Resolver"
    participant Membership as "Fleet Membership"
    participant Fleet as "Fleet Software Cache"
    participant Mongo as "Device Software Repository"
    participant Projection as "Projection Trigger"

    CDC->>Handler: Deliver host_software row event
    Handler->>Handler: Select before row for delete, otherwise after row
    Handler->>Handler: Apply host, snapshot, commit, and refresh guards
    Handler->>Resolver: Check host resolvability
    Resolver-->>Handler: Fleet host reference
    Handler->>Membership: Check current machine membership
    Membership-->>Handler: In Fleet or out of Fleet
    Handler->>Fleet: Load complete host software titles
    Fleet-->>Handler: Host software snapshot
    Handler->>Mongo: Load projected software for tenant and machine
    Handler->>Mongo: Save changed rows and delete stale rows
    Handler->>Projection: Notify changed titles and CVEs
```

## Component Responsibilities

### Device Software Handler

`DeviceSoftwareHandler` is the orchestration component. It is a Spring `Component`, uses constructor injection through Lombok, and is conditional on the software CDC feature flag. Its responsibilities are divided into four stages:

1. **Admission control**: reject malformed, irrelevant, duplicate, or intentionally skipped events.
2. **Host resolution**: map the Fleet host identifier to a tenant and machine, then verify current Fleet membership.
3. **Authoritative reconciliation**: read the complete software state and compare it with MongoDB.
4. **Projection notification**: publish title and CVE changes after persistence.

### Fleet Row Fields

`FleetRowFields` is a non-instantiable package-private utility class. It centralizes low-level JSON interpretation so the handler can express stream decisions without duplicating Debezium parsing rules.

It provides:

- Operation checks for delete (`d`), update (`u`), and snapshot read (`r`) events.
- Comparison of two JSON objects while ignoring selected fields.
- Nullable string, integer, long, double, and boolean extraction.
- Boolean conversion from either JSON booleans or numeric flags.
- Timestamp conversion from epoch values, ISO instants, and offset date-times.
- CVSS-to-severity mapping from `NONE` through `CRITICAL`.

The current `DeviceSoftwareHandler` uses the operation checks, ignored-column comparison, and nullable long extraction directly. The remaining helpers are shared package-level parsing capabilities for related stream handlers.

## Admission Control and Deduplication

The handler returns without writing when any of the following applies:

- The Debezium payload is absent.
- The selected row is absent. Deletes use `before`; all other operations use `after`.
- `host_id` is missing.
- The host is listed in `openframe.fleet.software-cdc.skipped-hosts`.
- The update changes only `last_opened_at` or `updated_at` and the host was recently reconciled or is unresolved.
- The event is a snapshot read and the host was already reconciled during the snapshot window.
- A non-snapshot event has a commit identifier already reconciled for the same host.
- Fleet cannot resolve the host identifier.
- The resolved machine is not currently a member of the Fleet.

The in-memory Caffeine caches provide process-local suppression rather than durable stream state:

| Cache | Key | Expiration or capacity | Purpose |
| --- | --- | --- | --- |
| `snapshotReconciledHosts` | Host ID | 24 hours | Prevent repeated snapshot reconciliation for one host. |
| `unresolvedHosts` | Host ID | 5 minutes | Avoid repeatedly processing snapshot or bookkeeping events for an unresolved host. |
| `reconciledCommits` | Host ID and commit | 1 hour, up to 100,000 entries | Suppress duplicate non-snapshot commits. |
| `recentlyReconciledHosts` | Host ID | 6 hours, up to 100,000 entries | Suppress redundant refreshes after reconciliation. |

The commit identifier is selected in this order: Debezium GTID, source timestamp, emitted payload timestamp, or the sentinel value `0`. Snapshot reads and events without a meaningful commit do not enter the host-commit cache.

If a host cannot be resolved during a snapshot or bookkeeping-only update, it is placed in the unresolved cache and the event is skipped. A later event can be processed after the five-minute expiration window.

## Reconciliation Model

When a host is resolvable and belongs to Fleet, the handler calls `reconcile` with the resolved tenant ID, machine ID, host ID, and commit identifier.

The reconciliation algorithm is authoritative and title-based:

1. Load all `HostSoftwareTitle` records for the host from `FleetHostSoftwareCache`.
2. Load all existing `DeviceSoftware` rows for the tenant and machine.
3. Index existing rows by `softwareTitleId`.
4. Convert every reported title into a `DeviceSoftware` row.
5. For an existing title, retain its database ID and compare content before saving.
6. Mark changed titles and their old and new vulnerabilities as affected.
7. Treat remaining existing rows as stale and delete them.
8. Save changed rows and delete stale rows.
9. Notify `SoftwareProjectionTrigger` of affected title IDs and CVE identifiers.

A title with identical content is not rewritten. This reduces database traffic and avoids unnecessary downstream projection work. A title that changes keeps its existing row identity. A title that disappears is deleted from the device projection.

```mermaid
flowchart TD
    Start["Reconciliation starts"] --> LoadFleet["Load complete Fleet title list"]
    LoadFleet --> LoadExisting["Load existing device software rows"]
    LoadExisting --> Compare["Compare by software title ID"]
    Compare --> Changed["Collect changed or new rows"]
    Compare --> Stale["Collect unreported rows for deletion"]
    Changed --> Persist["Save changed rows"]
    Stale --> Persist
    Persist --> Notify["Notify affected titles and CVEs"]
    Notify --> Finish["Reconciliation complete"]
```

## Software Field Mapping

`reportedRow` maps Fleet data into the device projection as follows:

| Fleet input | Device software field | Transformation |
| --- | --- | --- |
| Host reference | `tenantId`, `machineId` | Taken from the resolved Fleet host. |
| Title ID | `softwareTitleId` | Required identity; titles without an ID are ignored. |
| Title name | `name` | Normalized through `SoftwareNames.displayable`. |
| Title source | `source` | Preserved from Fleet. |
| Installed versions | `versions` | Null versions are removed and values are deduplicated. Homebrew retains only the newest version according to `SoftwareVersions.compare`. |
| Upgrade code | `upgradeCode` | Preserved from the title. |
| Installed version metadata | `vendor` | First nonblank vendor. |
| Installed version metadata | `arpKeys`, `packageFamilyNames`, `installerTypes` | Distinct, nonblank values across installed versions. |
| System-component flags | `systemComponent` | Null when no version reports a flag; otherwise true only when every reported flag is true. |
| Installed version metadata | `wingetId` | First nonblank value. |
| Application paths | `appFileNames` | Extracted from paths ending in `.app`, deduplicated, and sorted. |
| Application paths | `topLevelApp` | True when at least one path matches a top-level Applications path; null when no path is supplied. |
| Application paths | `userApplicationsOnly` | True only when all detected top-level application paths are under a user Applications directory. |
| Installed version vulnerabilities | `vulnerabilities` | Flattened, nonblank, and deduplicated CVE identifiers. |
| Source classification | `bundleIdentifier` and application paths | Populated only for `FleetSource.APPS`. |
| Reconciliation state | `machineConnected` | Set to true for every reported row. |

Application path parsing is intentionally conservative. The handler recognizes `.app` paths case-insensitively and distinguishes top-level application paths from nested paths. When Fleet sends no installation path, the application-location booleans remain unknown rather than being interpreted as false.

## Delete, Snapshot, and Update Semantics

The handler treats a delete event as a signal to reconcile using the row in `before`. It does not directly delete one projection row because the cache supplies the complete current host software state. This keeps the projection consistent when multiple source rows contribute to one software title.

Snapshot reads use the `after` row and are subject to a per-host 24-hour snapshot guard. Updates that differ only in `last_opened_at` and `updated_at` are treated as untracked changes. Such updates can be skipped after a recent reconciliation because they cannot change the projected software content.

The handler does not require the Debezium operation to be create, update, delete, or snapshot before extracting the row. Any non-delete operation selects `after`; the operation-specific guards only apply where their semantics are known.

## Projection Notifications

After persistence, the handler calls `SoftwareProjectionTrigger` twice:

- `titlesChanged(tenantId, affectedTitles)` for every new, changed, or removed software title.
- `cvesChanged(tenantId, affectedCves)` for vulnerabilities associated with old rows, new rows, or stale rows.

Including vulnerabilities from both the previous and reported state is important. A CVE can disappear from a changed title or from a deleted title, and downstream projections must be able to invalidate both the old and new associations.

Notifications are issued even when the changed-title or stale-row collections are empty. The trigger implementation determines how empty change sets are handled.

## Configuration and Operational Considerations

The module relies on the following configuration values and collaborators:

- `openframe.fleet.software-cdc.enabled`: enables or disables the Spring component.
- `openframe.fleet.software-cdc.skipped-hosts`: host IDs excluded from processing.
- `FleetHostResolver`: resolves a Fleet host ID to tenant and machine identity.
- `MachineFleetMembership`: verifies that the machine remains in Fleet.
- `FleetHostSoftwareCache`: supplies the complete host software title set.
- `DeviceSoftwareRepository`: reads and writes the MongoDB device-software projection.
- `SoftwareProjectionTrigger`: propagates title and vulnerability changes.

Because deduplication caches are local to the process, a restart clears them. The reconciliation algorithm remains safe after a restart because it compares the complete Fleet state with the persisted projection and skips writes for identical content.

The cache capacities and durations are constants in the handler. They bound memory usage for commit and host refresh suppression but do not provide a cross-instance coordination mechanism. Deployments that run multiple stream-service instances should therefore rely on the surrounding event-delivery and persistence design for broader delivery guarantees.

## Failure and Edge-Case Behavior

- **Null payload**: ignored without logging or persistence.
- **Missing selected row**: ignored.
- **Missing host ID**: ignored.
- **Skipped host**: ignored by configuration.
- **Unresolvable host**: skipped; snapshot and bookkeeping-only events are temporarily remembered as unresolved.
- **Host outside Fleet**: skipped after resolution.
- **Null title ID**: title is ignored while other titles continue processing.
- **Null installed-version list**: treated as an empty list.
- **Null vulnerability list**: treated as empty.
- **Missing application paths**: application-location booleans remain null.
- **Identical reported and persisted content**: no save for that title.
- **Stale persisted title**: deleted during reconciliation.

The code shown does not define retry, transaction, or exception policy around repository and cache calls. Those concerns are expected to be supplied by the stream-processing and persistence layers that invoke this handler.

## Related Stream Context

The Software Handlers module operates inside the stream-service pipeline alongside the Kafka listener, event deserializers, generic message handlers, event mapping, Fleet models, and enrichment services. The RMM handlers provide a neighboring pattern for command and script events, while the data Mongo modules provide the repository and software-domain types consumed here. These neighboring modules are part of the same library but are not duplicated in this document.

## Maintenance Guidance

When changing this module:

1. Preserve the distinction between snapshot, bookkeeping-only, and content-changing events.
2. Update `sameContent` whenever a persisted projection field is added to the mapping.
3. Include both old and new vulnerability sets when changing deletion or replacement behavior.
4. Keep title identity based on `softwareTitleId`; names and versions are mutable content.
5. Treat unresolved-host and refresh caches as performance guards, not as durable correctness state.
6. Recheck the repository and projection contracts when changing field normalization or application-path rules.
7. Validate changes with representative create, update, delete, snapshot, duplicate, unresolved-host, out-of-Fleet, and stale-title scenarios.
