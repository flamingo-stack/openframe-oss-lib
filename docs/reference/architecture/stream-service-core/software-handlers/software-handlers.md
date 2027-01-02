# Software Handlers

The Software Handlers module consumes Fleet MDM software inventory change events and maintains the device-level software inventory used by OpenFrame. It is part of the stream processing layer and is implemented by `DeviceSoftwareHandler` and the package-private `FleetRowFields` utility.

The handler is enabled only when `openframe.fleet.software-cdc.enabled` is set to `true`. For each eligible Debezium change, it resolves the Fleet host, retrieves the authoritative software inventory, reconciles MongoDB rows, and triggers downstream title and vulnerability projections.

Source files:

- [`DeviceSoftwareHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/DeviceSoftwareHandler.java)
- [`FleetRowFields.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/FleetRowFields.java)

## Purpose and Responsibilities

The Software Handlers module has five primary responsibilities:

1. Filter malformed, irrelevant, duplicate, and intentionally skipped CDC events.
2. Resolve a Fleet host to an OpenFrame tenant and machine.
3. Fetch the current software inventory for the host and normalize it into `DeviceSoftware` documents.
4. Upsert changed software rows and remove stale rows when the source response is complete.
5. Notify projection services about affected software titles and CVEs.

The module reports `EventHandlerType.COMMON_TYPE` and writes to the `MONGO_DEVICE_SOFTWARE` destination through the stream handler contract.

## Architecture Overview

```mermaid
flowchart LR
    Debezium["Debezium software CDC"] --> Listener["Stream listener"]
    Listener --> Message["Deserialized Debezium message"]
    Message --> Handler["DeviceSoftwareHandler"]
    Handler --> Fields["FleetRowFields"]
    Handler --> Resolver["Fleet host resolver"]
    Handler --> Membership["Machine Fleet membership"]
    Handler --> Cache["Fleet host software cache"]
    Cache --> Fleet["Fleet MDM inventory"]
    Handler --> Repository["Device software repository"]
    Handler --> Machines["Machine repository"]
    Repository --> Mongo["MongoDB device software"]
    Handler --> Projection["Software projection trigger"]
    Projection --> Projections["Title and CVE projections"]
```

The handler does not treat the changed CDC row as the complete inventory. Instead, the row identifies a host whose current inventory must be refreshed. This design allows one event to reconcile additions, modifications, and removals consistently.

## Event Processing Flow

```mermaid
flowchart TD
    Start["Receive Debezium event"] --> Payload{"Payload present?"}
    Payload -->|"No"| Ignore["Ignore event"]
    Payload -->|"Yes"| SelectRow["Select before row for delete, otherwise after row"]
    SelectRow --> Host["Read host identifier"]
    Host --> Eligible{"Host eligible?"}
    Eligible -->|"No"| Ignore
    Eligible -->|"Yes"| Duplicate{"Duplicate or ignorable update?"}
    Duplicate -->|"Yes"| Ignore
    Duplicate -->|"No"| Resolve{"Fleet host resolvable?"}
    Resolve -->|"No"| Unresolved["Record temporary unresolved state"]
    Resolve -->|"Yes"| InFleet{"Machine belongs to Fleet?"}
    InFleet -->|"No"| Ignore
    InFleet -->|"Yes"| Reconcile["Reconcile complete host inventory"]
    Reconcile --> Persist["Upsert changes and delete stale rows"]
    Persist --> Notify["Trigger title and CVE projections"]
    Notify --> Mark["Record reconciliation caches"]
```

## Device Software Handler

`DeviceSoftwareHandler` implements `MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData>`. Its behavior is controlled by the `openframe.fleet.software-cdc.enabled` property and the injected `openframe.fleet.software-cdc.skipped-hosts` set.

### Event Eligibility

The handler applies the following checks in order:

- A null payload is ignored.
- Deletes use the Debezium `before` row. Creates, updates, and snapshot reads use the `after` row.
- Rows without `host_id` are ignored.
- Hosts in the configured skipped-host set are ignored.
- Updates that change only `last_opened_at` or `updated_at` can be ignored when the host was recently reconciled or is temporarily unresolved.
- Snapshot reads are suppressed after a host has already been reconciled during the snapshot window.
- Non-snapshot events are deduplicated by host and source commit identifier.

The commit identifier prefers the Debezium GTID, then the source timestamp, then the emitted payload timestamp. If no timestamp is available, the handler uses the sentinel value `0` and does not create a commit-level deduplication key.

### Host Resolution and Membership

The numeric Fleet `host_id` is converted to a string for `FleetHostResolver`. If the resolver cannot map the host, snapshot and untracked-only events are remembered as unresolved for five minutes. This prevents repeated work while allowing a later event to retry resolution.

A resolved host supplies:

- The OpenFrame tenant identifier.
- The OpenFrame machine identifier.
- The Fleet host reference used to retrieve software inventory.

The handler reconciles only when `MachineFleetMembership` confirms that the machine is currently in Fleet. Events for machines outside the Fleet are logged and skipped.

### Reconciliation Algorithm

The reconciliation operation performs these steps:

1. Retrieve the host software snapshot from `FleetHostSoftwareCache` using tenant, host, and commit context.
2. Load existing `DeviceSoftware` rows for the tenant and machine.
3. Resolve the machine's current organization assignment.
4. Index existing rows by software title identifier.
5. Convert each Fleet software title into a normalized `DeviceSoftware` row.
6. Compare the normalized row with the stored row.
7. Upsert changed rows and restamp rows that moved to another organization.
8. Delete rows absent from a complete Fleet response.
9. Notify the projection trigger about affected titles and CVEs.

Rows are keyed for reconciliation by `softwareTitleId`. Existing document identifiers are preserved when content changes, so updates remain updates rather than delete-and-insert operations.

A stale row is deleted only when the Fleet cache marks the inventory as complete. Incomplete source responses never cause destructive cleanup.

### Organization Handling

The inventory follows the device's current organization when one is available. If the machine has no current organization, an existing row retains its stored organization assignment. A row is therefore not unintentionally cleared merely because a device temporarily has no customer.

When the same software content is encountered under a different current organization, the handler updates only the organization stamp. It does not mark the title or its CVEs as changed because the software content itself is unchanged.

### Normalized Software Fields

The handler maps Fleet title and installed-version data into these `DeviceSoftware` attributes:

| Field group | Normalization behavior |
| --- | --- |
| Identity | Tenant, machine, organization, and software title identifiers are assigned from the resolved host and title. |
| Display | The reported title is passed through `SoftwareNames.displayable`. |
| Versions | Null versions are removed and duplicates are eliminated. Homebrew sources keep only the newest version according to `SoftwareVersions.compare`. |
| Installer metadata | Upgrade code, vendor, ARP keys, package family names, installer types, and Winget ID are collected from installed versions. |
| System classification | `systemComponent` is null when no version reports a value, otherwise it is true only when every reporting version marks it as a system component. |
| macOS application data | Application paths, bundle identifier, application file names, top-level application status, and user-Applications-only status are derived for `APPS` sources. |
| Security | Vulnerability identifiers are flattened, filtered, and deduplicated across installed versions. |
| Connectivity | Reconciled rows are marked as machine-connected. |

Application file names are extracted from paths ending in `.app`. Top-level application detection recognizes paths under `/Applications` and `/Users/<user>/Applications`. If Fleet sends no application paths, the related Boolean fields remain unknown rather than being interpreted as false.

### Projection Notifications

The handler collects affected software title identifiers and CVE identifiers from both previous and reported rows. This ensures that a changed or removed vulnerability invalidates projections as well as a newly reported vulnerability.

After persistence, it calls:

- `SoftwareProjectionTrigger.titlesChanged(tenantId, affectedTitles)`
- `SoftwareProjectionTrigger.cvesChanged(tenantId, affectedCves)`

Notifications occur even when the affected set is empty, preserving a consistent reconciliation boundary for downstream implementations.

## Fleet Row Fields

`FleetRowFields` centralizes Debezium operation and JSON conversion logic used by stream handlers. It is package-private and has no instance state.

### Debezium Operation Helpers

The utility recognizes these operation codes:

| Code | Meaning |
| --- | --- |
| `d` | Delete |
| `u` | Update |
| `r` | Snapshot read |

`differsOnlyIn` compares the union of fields in the before and after JSON objects while excluding a supplied set. It returns false for missing or non-object values, avoiding a false claim that an incomplete event changed only ignored fields.

### JSON Conversion Helpers

The utility provides null-safe accessors for strings, integers, longs, doubles, and Booleans. Boolean conversion accepts native JSON Booleans and numeric values, treating zero as false and nonzero values as true.

`instantOrNull` accepts numeric timestamps and ISO-8601 or offset date-time strings. Large numeric values are interpreted as microseconds and converted to milliseconds; smaller values are interpreted directly as milliseconds. Invalid date values return null.

`severityOf` maps CVSS scores to `CRITICAL`, `HIGH`, `MEDIUM`, `LOW`, or `NONE` using thresholds of 9.0, 7.0, 4.0, and greater than 0.0. A null score produces null.

## Caching and Idempotency

The handler uses Caffeine caches to reduce repeated reads and protect against duplicate CDC delivery:

| Cache | Lifetime or capacity | Purpose |
| --- | --- | --- |
| Snapshot-reconciled hosts | 24 hours | Prevents repeated snapshot reconciliation for a host. |
| Unresolved hosts | 5 minutes | Suppresses repeated work for hosts that cannot yet be resolved. |
| Reconciled host commits | 1 hour, maximum 100,000 entries | Deduplicates non-snapshot events by host and source commit. |
| Recently reconciled hosts | 6 hours, maximum 100,000 entries | Suppresses updates that affect only untracked columns. |

These caches are process-local. They improve idempotency within one running consumer instance but do not replace durable event ordering, repository uniqueness, or source-level replay handling.

## Data Consistency Rules

The module follows several deliberate consistency rules:

- The source inventory is authoritative only when the cache marks it complete.
- A partial source response cannot delete existing software rows.
- Existing document IDs are retained for changed software titles.
- Previous and new CVEs are both included in projection invalidation.
- A device organization change can restamp an unchanged row without reprojecting software content.
- Homebrew historical Cellar versions are reduced to the newest installed version.
- Unknown application-path facts remain null instead of being coerced to false.

## Dependencies and Integration Points

The module depends on surrounding OpenFrame components for responsibilities outside this package:

- The stream listener and message model deliver deserialized Debezium events.
- `FleetHostResolver` maps Fleet host identifiers to tenant and machine references.
- `MachineFleetMembership` validates current Fleet membership.
- `FleetHostSoftwareCache` retrieves the Fleet software snapshot and reports whether it is complete.
- `DeviceSoftwareRepository` reads, upserts, and deletes MongoDB software documents.
- `MachineRepository` resolves the current organization for a machine.
- `SoftwareProjectionTrigger` starts downstream title and vulnerability projections.
- Fleet SDK models provide software titles and installed-version metadata.
- Core software utilities provide display-name and semantic-version normalization.

## Operational Considerations

Enable the handler only when the Fleet software CDC stream and its dependent repositories are configured. Monitor debug messages containing `[software-cdc]` for unresolved hosts and machines outside the Fleet membership set.

When diagnosing missing rows, check the following in order:

1. Confirm `openframe.fleet.software-cdc.enabled` is enabled.
2. Confirm the host is not in `openframe.fleet.software-cdc.skipped-hosts`.
3. Check whether the host resolves to a tenant and machine.
4. Check current Fleet membership for the machine.
5. Check whether the Fleet software response is complete.
6. Check repository upsert and stale-row deletion results.
7. Check projection-trigger activity for affected titles and CVEs.

Because deduplication state is held in memory, restarting a consumer clears these caches. A replay after restart can therefore perform a fresh reconciliation, which is safe when repository operations and source snapshots remain authoritative.

## Summary

Software Handlers turns Fleet host software CDC notifications into a consistent device software inventory. `DeviceSoftwareHandler` provides event filtering, host resolution, inventory reconciliation, normalization, persistence, and projection invalidation. `FleetRowFields` supplies the defensive Debezium and JSON parsing primitives that keep those decisions predictable across malformed, partial, snapshot, update, and delete events.


## Detailed Component Documentation

The generated component-level reference is available in [Software Handlers Component Details](software_handlers.md). It expands the handler contract, collaborator roles, event admission rules, normalization behavior, and reconciliation semantics.
