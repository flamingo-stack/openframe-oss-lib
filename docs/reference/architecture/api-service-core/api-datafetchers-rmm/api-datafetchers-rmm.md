# Api Datafetchers Rmm

The Api Datafetchers Rmm module is the GraphQL boundary for OpenFrame's remote monitoring and management capabilities. It exposes device command execution, operating-system updates, software inventory and deployment, vulnerability reporting, scripts, scheduled jobs, and the relationships between those resources.

The module is implemented as Netflix DGS components in `openframe-api-service-core`. Each fetcher translates GraphQL arguments into service-layer requests, enforces permissions, decodes Relay identifiers where required, and maps domain results into connection or response DTOs. Business rules and persistence remain in the injected services and repositories rather than in the resolvers.

## Module Scope

The module contains 22 core components:

- **Command execution:** `CommandDataFetcher`.
- **Operating-system lifecycle:** `DeviceOsDataFetcher`, `OsUpdateDataFetcher`, `OsUpdateDeviceCommandDataFetcher`, `OsUpdateInstallDataFetcher`, `OsUpdatePolicyDataFetcher`, `OsUpdateSettingsDataFetcher`, and `OsVersionDataFetcher`.
- **Script operations:** `ScriptDataFetcher`, `ScriptExecutionDataFetcher`, `ScriptScheduleDataFetcher`, and `ScheduleRunDataFetcher`.
- **Software lifecycle:** `SoftwareDataFetcher`, `SoftwareBundleDataFetcher`, `SoftwareActionDataFetcher`, `SoftwareInstallUpdatedDataFetcher`, `SoftwareScheduleDataFetcher`, and `SoftwareNameDataFetcher`.
- **Security and exposure reporting:** `VulnerabilityDataFetcher`.
- **Shared pagination:** `PageCursors`.

The source package is [the RMM datafetcher package](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/rmm).

## Architecture Overview

The fetchers sit between the GraphQL schema and RMM application services. DGS invokes top-level query and mutation methods directly, while `@DgsData` methods resolve nested fields only when requested by a client.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Dgs["Netflix DGS Runtime"]
    Dgs --> Fetchers["RMM Datafetchers"]
    Fetchers --> Security["Permission Annotations and Authentication"]
    Fetchers --> Mappers["GraphQL Mappers and Relay ID Codec"]
    Fetchers --> Loaders["Request Scoped DataLoaders"]
    Fetchers --> Services["RMM Application Services"]
    Services --> Repositories["Mongo and Read Model Repositories"]
    Services --> Dispatch["Command and Event Dispatch"]
    Loaders --> Shared["Machine, User, Tag, and RMM Related Data"]
```

### Request Lifecycle

1. DGS selects a resolver from `@DgsQuery`, `@DgsMutation`, or `@DgsData`.
2. Spring validation handles `@Valid`, `@NotBlank`, and `@Validated` constraints.
3. `@RequiresPermission` checks the capability associated with the operation. Several classes also use a class-level permission as a baseline and narrow or override it at method level.
4. Relay global identifiers are converted to raw identifiers before service calls, then encoded again in response facets or nested views where the GraphQL contract expects global IDs.
5. Cursor and sort arguments are converted into `ConnectionArgs`, `CursorPaginationCriteria`, or the shared `PageCursors` representation.
6. The resolver delegates to an application service and maps the result to a GraphQL response type.
7. Nested fields use DataLoaders for batching, and selected output fields are audited before being returned.

## Feature Areas

### Command Dispatch

`CommandDataFetcher` provides ad-hoc command execution:

- `commandExecution` looks up a result by the pair of machine ID and execution ID.
- `runCommand` dispatches a command for one target.
- `batchRunCommand` dispatches a command for multiple targets.
- `cancelExecution` requests cancellation.

All operations require `SCRIPT_RUNS_MANAGE`. The current user is read from the authenticated JWT and passed to dispatch operations, which allows the service layer to attribute the operation correctly.

### Operating-System Updates

The operating-system update surface is enabled by `openframe.rmm.os-update.enabled`. The fetchers divide responsibilities into resource reads, device actions, installation, policy management, settings, and version reporting.

#### Device OS State

`DeviceOsDataFetcher` exposes the OS state of a machine, pending updates, update history, and updates installed or available on a device. It also resolves:

- `Machine.osProductType` through `DeviceOsProductTypeDataLoader`.
- `DeviceOsState.endOfSupportAt` and `DeviceOsState.supportEnded` through the state service.
- `DeviceOsUpdate.stability` through a composite machine-and-update key and a request-scoped DataLoader.

Device state requires `DEVICES_VIEW`, while update lists, filters, and history require `SOFTWARE_VIEW`.

#### Update Inventory And Actions

`OsUpdateDataFetcher` supports:

- Tenant-scoped update lists with filters, sorting, and cursor pagination.
- Update filter facets and individual update lookup.
- Skip and unskip mutations under `SOFTWARE_MANAGE`.
- Device lists and device filter facets for one update.
- Nested counts for pending, installed, and failed devices.
- Nested stability, OS product names, skipped-by user, target machine, and device stability fields.

The update list stores its device scope in the `DataFetcherResult` local context. Nested count fields use that context so counts describe the same device scope as the row that produced them. Repeated count requests for one row share the `osUpdateDeviceCountsDataLoader` result.

#### Device Commands And Installation

`OsUpdateDeviceCommandDataFetcher` provides `scanDeviceOsUpdates` and `restartDevice`. The component is active only when both OS updates and Spring Cloud Stream are enabled. Scanning requires `SOFTWARE_MANAGE`; restarting requires `DEVICES_MANAGE`.

`OsUpdateInstallDataFetcher` provides installation and retry mutations plus preview queries. Installation and retry require `SOFTWARE_MANAGE`, while previews inherit the class-level `SOFTWARE_VIEW` permission. The authenticated principal ID is supplied to the installation service.

#### Policies, Settings, And Versions

`OsUpdatePolicyDataFetcher` manages OS update policies and their device assignments. It supports policy listing, filtering, lookup, device assignment eligibility, counts, turn-on previews, bulk activation, create, update, add, remove, and delete operations. Nested fields resolve assigned machines, filters, non-manageable machines, and devices added by a turn-on operation.

`OsUpdateSettingsDataFetcher` reads and updates tenant-level OS update settings. Reads require `SOFTWARE_VIEW`; updates require `SOFTWARE_MANAGE`.

`OsVersionDataFetcher` returns paginated OS versions and devices running a selected version. Its device rows resolve their machine through `machineDataLoader`.

### Script Library And Execution

The script area separates reusable scripts, saved schedules, schedule runs, and execution history.

#### Script Library

`ScriptDataFetcher` supports script lookup, filtered and searchable listing, facet queries, create, update, delete, archive, unarchive, run, and batch run. Script IDs, tag IDs, and author IDs use Relay global IDs at the GraphQL boundary and are decoded before service calls.

Nested behavior includes:

- `Script.envVars` masks environment-variable values through `ScriptEnvVarMapper`.
- `Script.scriptBody` is audited as `SCRIPT_OUTPUT_VIEW` when requested by a non-mutation operation.
- `Script.tags` is batched by `scriptTagDataLoader`.
- `Script.author` is batched by `userDataLoader`.

Library reads require `SCRIPT_LIBRARY_VIEW`, library changes require `SCRIPT_LIBRARY_MANAGE`, and execution dispatch requires `SCRIPT_RUNS_MANAGE`.

#### Script Schedules

`ScriptScheduleDataFetcher` manages saved schedules and their device targeting. It supports CRUD, archive state, explicit device assignment, incremental add and remove, bulk assignment based on device filters, criteria-based targeting, and run-now dispatch.

Schedule input script IDs and machine IDs are decoded from Relay IDs. Criteria targeting stores organization, device-type, and OS-type rules and is audited. Nested fields expose scripts, masked custom parameters, assigned devices, available devices, device facets, device count, and author.

The assigned and available device fields use the same filtering, sorting, and bidirectional cursor arguments as top-level device queries. Device assignment changes require `SCRIPT_RUNS_MANAGE`.

#### Schedule Runs And Execution History

`ScheduleRunDataFetcher` returns one schedule run or a paginated list for a required saved schedule. It resolves the initiator through `userDataLoader` and re-encodes initiator facet values as User Relay IDs.

`ScriptExecutionDataFetcher` uses `ExecutionOwnerScope` to share one implementation across script executions, schedule executions, and software executions. It provides owner-specific lists and filters, then resolves initiator, script name, and machine through DataLoaders. Access to stdout and stderr is audited as execution output and includes execution and machine identifiers in audit details.

### Software Inventory And Deployment

Software functionality is enabled by `openframe.rmm.software.enabled` and is split across inventory, bundles, actions, schedules, and installation management.

#### Inventory And Vulnerabilities

`SoftwareDataFetcher` provides software lookup, tenant inventory, device inventory, software-to-device views, vulnerability views, filters, OS display values, and auto-update controls. Inventory connections use `PageCursors`, which caps a request at 100 items.

`SoftwareNameDataFetcher` normalizes display names for both `Software` and `AffectedSoftware` using `SoftwareNames.displayName`. This keeps package identifiers and user-facing names consistent without changing stored values.

`VulnerabilityDataFetcher` provides vulnerability lookup, paginated tenant and device lists, device lists for a CVE, and filter facets. Sort fields are translated to Fleet read-model order keys. When the software read model is available, CVE device results are resolved through machine IDs and the standard device query path. When it is unavailable, the fetcher uses the Fleet page directly and returns empty device facets rather than implying unsupported filters.

#### Software Bundles And Actions

`SoftwareBundleDataFetcher` creates and submits software bundles, adds or removes devices, supports bulk device selection, and deletes bundles. It can narrow available devices to machines that already have a selected software package when the software read model is enabled. Device IDs and bundle IDs are Relay-decoded before service calls.

`SoftwareActionDataFetcher` lists software actions and their device-level executions. Its action identifier is decoded into execution, bundle, and schedule parts before detail queries. Standard page cursors are used, and stdout and stderr are audited as execution output.

`SoftwareInstallUpdatedDataFetcher` dispatches package installation and update operations and supports adopting software on selected machines. Installation and update mutations are audited with package names, machine IDs, and resulting execution IDs. Adopted machine IDs are returned as Relay global Machine IDs.

#### Software Schedules

`SoftwareScheduleDataFetcher` lists and manages software schedules, including create, update, delete, archive, unarchive, explicit assignment, criteria targeting, and nested assigned or available device queries. Schedule mutations decode schedule and machine Relay IDs, pass the authenticated user to the service, and record schedule changes through the audit framework.

### Shared Pagination

`PageCursors` is the local pagination adapter used by software and vulnerability read-model fetchers:

- Default page size: 20.
- Maximum page size: 100.
- `first` takes precedence over `last` when both are supplied.
- `last` requires `before`.
- Missing cursors start at page zero.
- Cursors are URL-safe Base64 encodings of non-negative page indexes.
- Invalid or negative cursor values raise `InvalidCursorException`.
- Invalid backward-pagination input raises `ValidationException`.

The helper converts page results into `CountedGenericConnection` values. All edges from a page share the page cursor, and `PageInfo` exposes the next and previous page state.

```mermaid
flowchart TD
    Args["GraphQL Connection Arguments"] --> Resolve["Resolve Page and Size"]
    Resolve --> Validate["Validate Cursor and Backward Paging"]
    Validate --> Service["Fetch One Bounded Page"]
    Service --> Convert["Build Edges and PageInfo"]
    Convert --> Connection["Counted Generic Connection"]
```

## DataLoader And Nested Field Strategy

Nested fields are deliberately resolved separately from top-level queries. This lets clients request only the fields they need and prevents repeated lookups across a page.

Important loaders used by this module include:

| Loader | Purpose |
|---|---|
| `machineDataLoader` | Resolves machines for OS updates, script executions, versions, and policy-related rows. |
| `userDataLoader` | Resolves authors, initiators, and the user who skipped an OS update. |
| `scriptDataLoader` | Resolves a script name from an execution. |
| `scriptTagDataLoader` | Resolves tags for a script. |
| `deviceOsProductTypeDataLoader` | Resolves a machine's OS product type. |
| `deviceOsUpdateStabilityDataLoader` | Resolves per-device OS update stability. |
| `osUpdateDeviceCountsDataLoader` | Batches pending, installed, and failed update counts. |
| `osUpdateOsProductNamesDataLoader` | Resolves OS product names represented by an update. |
| `osUpdateTenantStabilityDataLoader` | Resolves tenant-level update stability. |
| `deviceOsUpdatePolicyDataLoader` | Resolves the policy assigned to a machine. |
| `scriptScheduleDeviceCountDataLoader` | Resolves schedule device counts. |

DataLoader calls return `CompletableFuture` values where batching is useful. Synchronous nested queries are used where the service already performs the scoped query directly, such as assigned device connections.

## Security, Identity, And Auditing

The module applies authorization at the resolver boundary. Common permissions are:

- `DEVICES_VIEW` and `DEVICES_MANAGE` for device state and restart operations.
- `SOFTWARE_VIEW` and `SOFTWARE_MANAGE` for inventory, OS updates, software, vulnerabilities, and package actions.
- `SCRIPT_LIBRARY_VIEW` and `SCRIPT_LIBRARY_MANAGE` for script library access.
- `SCRIPT_RUNS_VIEW` and `SCRIPT_RUNS_MANAGE` for schedules, executions, and dispatch.

Relay IDs prevent raw database identifiers from being exposed in GraphQL-facing inputs and outputs. Fetchers decode IDs for service and repository operations, and re-encode facet values and selected nested fields before returning them.

Auditing covers script and schedule archive changes, script body and execution output access, software installation and update dispatch, software schedule lifecycle changes, and device-criteria changes. Audit metadata may include package names, machine IDs, execution IDs, organizations, device types, OS types, and the acting user.

## Configuration And Feature Flags

The RMM fetchers are conditionally registered according to feature properties:

- `openframe.rmm.os-update.enabled` controls OS update resources.
- `spring.cloud.stream.enabled` is additionally required for OS update device commands and installation dispatch.
- `openframe.rmm.software.enabled` controls software, action, bundle, schedule, and vulnerability resources.

Command and script fetchers without a conditional property are available whenever their containing API service is active. Their downstream services still determine whether dispatch or persistence dependencies are usable.

## Operational Considerations

- Keep GraphQL pagination bounded. `PageCursors` prevents unbounded software and vulnerability reads, while mapper-based connections preserve the shared API pagination contract elsewhere.
- Preserve Relay ID types when adding fields. A Machine ID must not be decoded as a Script, Schedule, Software Bundle, User, or Tag ID.
- Prefer DataLoaders for repeated nested machine, user, script, or tag lookups to avoid per-row database calls.
- Preserve local context in OS update list results because nested counts depend on the scope selected by the parent query.
- Treat stdout, stderr, and script bodies as sensitive operational data. New output fields should follow the existing audit pattern.
- Keep feature-property conditions aligned with the services and event infrastructure required by the resolver.

## Component Responsibility Matrix

| Component | Main GraphQL responsibility | Primary service dependencies | Principal permissions |
|---|---|---|---|
| `CommandDataFetcher` | Ad-hoc command dispatch and result lookup | `CommandDispatchService`, `CommandExecutionService` | `SCRIPT_RUNS_MANAGE` |
| `DeviceOsDataFetcher` | Per-device OS state, updates, and history | OS state, pending, history, and on-device services | `DEVICES_VIEW`, `SOFTWARE_VIEW` |
| `OsUpdateDataFetcher` | Tenant update inventory and update-device views | `OsUpdateService`, `OsUpdateOnDeviceService` | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `OsUpdateDeviceCommandDataFetcher` | Scan and restart device commands | `OsUpdateDeviceCommandService` | `SOFTWARE_MANAGE`, `DEVICES_MANAGE` |
| `OsUpdateInstallDataFetcher` | Install, retry, and preview updates | `OsUpdateInstallService` | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `OsUpdatePolicyDataFetcher` | Policy CRUD and device targeting | `OsUpdatePolicyService`, `DeviceService` | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `OsUpdateSettingsDataFetcher` | OS update settings | `OsUpdateSettingsService` | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `OsVersionDataFetcher` | OS version and device inventory | `OsVersionService` | `SOFTWARE_VIEW` |
| `ScriptDataFetcher` | Script library and dispatch | `ScriptService`, `ScriptDispatchService`, filter service | Script library and run permissions |
| `ScriptExecutionDataFetcher` | Script, schedule, and software execution history | `ScriptExecutionService`, filter service | `SCRIPT_RUNS_VIEW`, `SOFTWARE_VIEW` |
| `ScriptScheduleDataFetcher` | Script schedules and targeting | schedule, device, and dispatch services | `SCRIPT_RUNS_VIEW`, `SCRIPT_RUNS_MANAGE` |
| `ScheduleRunDataFetcher` | Runs for a saved script schedule | schedule run and filter services | `SCRIPT_RUNS_VIEW` |
| `SoftwareDataFetcher` | Software inventory and auto-update | inventory, auto-update, and bundle services | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `SoftwareBundleDataFetcher` | Software bundle targeting and submission | bundle, inventory, and device services | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `SoftwareActionDataFetcher` | Software action history and output | action and detail services | `SOFTWARE_VIEW` |
| `SoftwareInstallUpdatedDataFetcher` | Software install, update, and adoption | install/update management service | `SOFTWARE_MANAGE` |
| `SoftwareNameDataFetcher` | Display-name normalization | `SoftwareNames` utility | Inherited from parent resource |
| `SoftwareScheduleDataFetcher` | Software schedule lifecycle and targeting | schedule and device services | `SOFTWARE_VIEW`, `SOFTWARE_MANAGE` |
| `VulnerabilityDataFetcher` | Vulnerability inventory and affected devices | vulnerability inventory and device services | `SOFTWARE_VIEW` |
| `PageCursors` | Bounded page and connection conversion | None | Not applicable |

## Extension Guidance

When adding a resolver to this module:

1. Put orchestration in an application service and keep the fetcher focused on GraphQL concerns.
2. Add the narrowest `@RequiresPermission` possible, including method-level overrides for mutations.
3. Decode Relay IDs at the boundary and use the correct `NodeType`.
4. Use the existing mapper and connection DTOs instead of creating a one-off pagination format.
5. Add a DataLoader for repeated nested relationships.
6. Audit sensitive output and state-changing operations with the existing audit annotations.
7. Gate the component with the same feature property as the service it exposes.
8. Preserve tenant scoping by delegating to services that resolve the current tenant context.
