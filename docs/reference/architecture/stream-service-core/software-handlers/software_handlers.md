# Software Handlers

The Software Handlers module consumes Fleet host-software change events and reconciles them into the device software inventory used by OpenFrame. It is implemented in the stream-service layer and is deliberately host-oriented: each relevant event causes the handler to refresh the complete software view for one Fleet host, then persist only the rows and vulnerability projections that changed.

The module contains two core components:

- [`DeviceSoftwareHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/DeviceSoftwareHandler.java), the Spring message handler and reconciliation coordinator.
- [`FleetRowFields.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/FleetRowFields.java), a package-private utility for interpreting Debezium rows and normalizing primitive values.

## Responsibilities

Software Handlers sits between Fleet CDC events and the device software persistence and projection layers. Its responsibilities are to:

1. Ignore malformed, irrelevant, skipped, duplicate, and non-resolvable host events.
2. Resolve a Fleet host to the OpenFrame tenant and machine identity.
3. Obtain the host's current software titles through the Fleet software cache.
4. Map Fleet software titles and installed versions into `DeviceSoftware` records.
5. Upsert changed software rows and remove stale rows when the Fleet response is complete.
6. Notify downstream projections about affected software titles and CVEs.
7. Suppress redundant reconciliation caused by snapshots, repeated commits, refresh noise, or unresolved hosts.

The handler is active only when `openframe.fleet.software-cdc.enabled` is set to `true`. The skipped-host list is supplied by `openframe.fleet.software-cdc.skipped-hosts`.

## Position in the Stream Processing Pipeline

The module implements `MessageHandler<DeserializedDebeziumMessage, IntegratedToolEnrichedData>`. Its destination is `Destination.MONGO_DEVICE_SOFTWARE`, and its handler type is `EventHandlerType.COMMON_TYPE`.

```mermaid
flowchart LR
    FleetCDC["Fleet host software CDC"] --> Debezium["Deserialized Debezium message"]
    Debezium --> Handler["Device Software Handler"]
    Handler --> Resolver["Fleet host resolver"]
    Handler --> Membership["Machine Fleet membership"]
    Handler --> SoftwareCache["Fleet host software cache"]
    Handler --> Repository["Device software repository"]
    Handler --> Projection["Software projection trigger"]
    Repository --> Inventory["Mongo device software inventory"]
    Projection --> Indexes["Title and CVE projections"]
```

The handler does not itself consume raw Kafka records or define the Fleet API model. Those concerns are represented by the deserialized message, Fleet resolver, cache, and SDK model collaborators injected into `DeviceSoftwareHandler`.

## Component Design

### Device Software Handler

`DeviceSoftwareHandler` is a Spring `@Component` with constructor-injected collaborators. Its main entry point is `handle`, which performs event gating before calling `reconcile`.

The injected collaborators have these roles:

| Collaborator | Role in reconciliation |
| --- | --- |
| `FleetHostResolver` | Determines whether a Fleet host can be resolved and returns its tenant and machine reference. |
| `MachineFleetMembership` | Confirms that the resolved machine still belongs to the Fleet integration. |
| `FleetHostSoftwareCache` | Supplies the current software titles for a tenant, host, and commit marker. |
| `DeviceSoftwareRepository` | Reads existing inventory, upserts changed rows, and deletes stale rows. |
| `MachineRepository` | Reads the machine's current organization assignment. |
| `SoftwareProjectionTrigger` | Invalidates or refreshes projections for affected titles and CVEs. |

### Fleet Row Fields

`FleetRowFields` centralizes Debezium operation checks and tolerant JSON conversion. It recognizes create, update, delete, and snapshot-read operation codes where needed, compares before and after objects while excluding configured fields, and converts numeric or textual values into Java types.

The current handler uses the following helpers directly:

- `isDelete` to select the `before` image for deleted rows.
- `isUpdate` and `differsOnlyIn` to identify updates that affect only untracked columns.
- `isSnapshotRead` to apply snapshot-specific de-duplication.
- `longOrNull` to extract `host_id` safely.

The class also provides reusable conversion and severity helpers for related stream handlers, including nullable strings, numbers, booleans, timestamps, and CVSS severity labels.

## Event Admission and De-Duplication

The handler treats an incoming CDC record as a signal to reconcile a host, rather than as a row-level mutation to apply directly. Admission occurs in the following order:

1. Return when the message payload is absent.
2. Select `before` for a delete, otherwise `after`; return when the selected row is absent.
3. Extract `host_id`; return when it is missing or configured in `skippedHosts`.
4. Detect updates that changed only `last_opened_at` or `updated_at`.
5. Suppress untracked-only updates for recently reconciled or unresolved hosts.
6. Suppress duplicate snapshot reads for hosts reconciled within 24 hours.
7. Build a host-and-commit key for non-snapshot events and suppress commits seen within one hour.
8. Resolve the Fleet host. Unresolvable hosts are skipped and, for snapshot or untracked-only events, remembered for five minutes.
9. Confirm that the host's machine remains in the Fleet membership.
10. Reconcile the complete host inventory and record the host as recently reconciled.

```mermaid
flowchart TD
    Start["CDC event"] --> Payload{"Payload present?"}
    Payload -->|"No"| Stop["Ignore"]
    Payload -->|"Yes"| Row["Select before for delete, otherwise after"]
    Row --> RowPresent{"Row present?"}
    RowPresent -->|"No"| Stop
    RowPresent -->|"Yes"| Host["Read host_id"]
    Host --> HostValid{"Host valid and not skipped?"}
    HostValid -->|"No"| Stop
    HostValid -->|"Yes"| Duplicate{"Known snapshot, commit, refresh, or unresolved duplicate?"}
    Duplicate -->|"Yes"| Stop
    Duplicate -->|"No"| Resolve["Resolve Fleet host"]
    Resolve --> Resolvable{"Resolvable and in Fleet?"}
    Resolvable -->|"No"| Stop
    Resolvable -->|"Yes"| Reconcile["Reconcile complete host inventory"]
    Reconcile --> Mark["Record reconciliation windows"]
    Mark --> Stop
```

### Reconciliation Windows

The in-memory Caffeine caches protect the process from repeated work. They are process-local and expire automatically.

| Cache | Lifetime or capacity | Purpose |
| --- | --- | --- |
| `snapshotReconciledHosts` | 24 hours | Prevents repeated full reconciliation for snapshot reads from the same host. |
| `unresolvedHosts` | 5 minutes | Dampens repeated snapshot or untracked events for hosts that cannot yet be resolved. |
| `reconciledCommits` | 1 hour, maximum 100,000 entries | Prevents the same host and source commit from being reconciled repeatedly. |
| `recentlyReconciledHosts` | 6 hours, maximum 100,000 entries | Suppresses untracked-only updates and limits refresh churn. |

These caches are optimization and safety controls, not durable state. A process restart can cause an event to be reconciled again; the content comparison and repository operations keep the result idempotent.

## Reconciliation Flow

Once a host is admitted, `reconcile` performs a host-level inventory comparison:

1. Read the tenant and machine IDs from `FleetHostRef`.
2. Request the current software titles from `FleetHostSoftwareCache` using the event commit marker.
3. Load existing rows for the tenant and machine.
4. Read the machine's current organization assignment.
5. Index existing rows by `softwareTitleId`.
6. Convert every reported Fleet title into a `DeviceSoftware` row.
7. Compare the reported row with the stored row.
8. Upsert changed rows and remove stale rows only when the cache says the response is complete.
9. Trigger title and CVE projections for the affected sets.

```mermaid
sequenceDiagram
    participant Event as CDC Event
    participant Handler as Device Software Handler
    participant Cache as Fleet Software Cache
    participant Repo as Device Software Repository
    participant Machine as Machine Repository
    participant Trigger as Projection Trigger

    Event->>Handler: handle(deserialized message)
    Handler->>Cache: hostSoftware(tenant, host, commit)
    Cache-->>Handler: titles and completeness
    Handler->>Repo: find existing rows by tenant and machine
    Handler->>Machine: find current organization
    Machine-->>Handler: organization mapping
    Handler->>Handler: build and compare DeviceSoftware rows
    Handler->>Repo: upsert changed rows
    Handler->>Repo: delete stale rows when complete
    Handler->>Trigger: titlesChanged(tenant, affected titles)
    Handler->>Trigger: cvesChanged(tenant, affected CVEs)
```

## Fleet-to-Inventory Mapping

`reportedRow` converts one `HostSoftwareTitle` into a `DeviceSoftware` record. The row is stamped with the resolved tenant and machine, the current organization assignment, and `machineConnected = true`.

### General Software Fields

The handler maps or derives:

- Display name, normalized through `SoftwareNames.displayable`.
- Fleet source and software title ID.
- Distinct installed versions.
- Upgrade code and vendor.
- ARP keys, package family names, and installer types.
- System-component status.
- Winget ID.
- Distinct vulnerability identifiers.

Values sourced from installed versions use the first non-blank value for scalar fields and distinct non-blank values for collection fields. A missing installed-version list behaves as an empty list rather than causing a null failure.

### Version Semantics

For ordinary sources, all distinct non-null installed versions are retained. For Homebrew packages and casks, only the newest version is retained. This avoids treating versions left in Homebrew's Cellar as concurrently installed versions. Ordering uses `SoftwareVersions.compare` rather than lexical comparison.

### macOS Application Semantics

For titles whose source maps to `FleetSource.APPS`, the handler additionally maps:

- Installed application paths.
- The application bundle identifier.
- Distinct application file names extracted from `.app` paths.
- Whether any path is a top-level application under `/Applications` or a user's `Applications` directory.
- Whether all detected top-level application paths are user-application paths.

The path flags are tri-state where appropriate. If Fleet supplies no paths, `topLevelApp` and `userApplicationsOnly` are `null`, representing unknown rather than false. The regular expressions are case-insensitive and support both system and user application locations.

### System Component Semantics

`systemComponent` is `null` when no installed version reports the flag. When one or more versions report it, the value is `true` only if every reporting version marks the software as a system component. This prevents an incomplete set of version-level flags from being interpreted as a definitive positive result.

### Vulnerability Aggregation

Vulnerabilities are flattened from all installed versions, with blank values removed and CVE identifiers deduplicated. When a row changes, both the previous and new CVEs are added to `affectedCves`, ensuring that projections can remove as well as add relationships.

## Upsert, Stale Removal, and Organization Ownership

Existing rows are removed from the title index as matching current titles are processed. Any rows left in the index are stale. They are deleted only if `software.complete()` is true; an incomplete cache response cannot safely prove that an absent title was uninstalled.

For changed content, the stored row ID is preserved before upsert. This supports update semantics while allowing new software titles to receive new identifiers.

Organization handling follows device ownership rules:

- A row uses the machine's current organization when one exists.
- If the machine currently has no organization, an existing row keeps its stored organization rather than being cleared.
- If the same software is unchanged but the machine moved to another organization, the row is restamped and persisted without rerunning title or CVE projections.
- A machine that has no organization does not flip an existing row from an organization to `null`.

## Change Detection and Projection Scope

`sameContent` compares the fields that define the software inventory record, including normalized name, source, versions, identifiers, application metadata, connectivity, and vulnerabilities. A timestamp-only difference is not treated as content change.

The handler tracks two affected sets during reconciliation:

- `affectedTitles`, containing software title IDs whose content changed or whose stale rows were removed.
- `affectedCves`, containing vulnerabilities from old, new, and stale rows.

After persistence, both sets are sent to `SoftwareProjectionTrigger`. This keeps derived title and vulnerability views synchronized while avoiding projection work for an unchanged row or a simple organization restamp.

## Operational Behavior and Edge Cases

- **Null payload or row:** ignored safely.
- **Missing host ID:** ignored because the handler cannot establish device scope.
- **Configured skipped host:** ignored without attempting resolution.
- **Unresolvable Fleet host:** logged at debug level and skipped; selected event types are temporarily dampened.
- **Machine outside Fleet membership:** skipped after resolution because the integration no longer owns that machine.
- **Delete event:** uses the deleted row's `before` image to identify the host. The subsequent host-level refresh determines the final inventory state.
- **Incomplete software response:** changed and existing matching rows are processed, but absent rows are not deleted.
- **Empty complete response:** all previously stored rows for the host become stale and are deleted.
- **Repeated events:** cache gates and content comparison make reconciliation repeat-safe.
- **Missing source commit metadata:** falls back from GTID to source timestamp, then emitted timestamp, and finally the sentinel commit `0`.

## Configuration and Runtime Assumptions

The module requires the stream service to provide the following runtime inputs:

- `openframe.fleet.software-cdc.enabled`, which must be `true` for the component to be created.
- `openframe.fleet.software-cdc.skipped-hosts`, the host IDs excluded from processing.
- A working Fleet host resolver and membership service.
- A Fleet host software cache capable of identifying whether a response is complete.
- Device software and machine repository implementations.
- A projection trigger for title and CVE changes.

The caches are local to one application instance. Deployments that require cross-instance de-duplication must rely on upstream delivery guarantees or add a shared coordination mechanism; this module does not provide one.

## Source References

- [DeviceSoftwareHandler.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/DeviceSoftwareHandler.java)
- [FleetRowFields.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/software/FleetRowFields.java)
