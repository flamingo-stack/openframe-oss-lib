# Api Datafetchers Rmm

The Api Datafetchers Rmm module is the GraphQL resolver layer for OpenFrame's remote monitoring and management (RMM) capabilities. It exposes device commands, scripts, script schedules and executions, operating-system updates, software inventory and deployment, software schedules, software bundles, and vulnerability inventory through Netflix DGS components.

The module is part of `openframe-api-service-core`. Its resolvers deliberately keep transport concerns at the GraphQL boundary: they validate inputs, decode Relay identifiers, translate connection arguments, obtain the authenticated user, invoke a domain service, and map domain results into GraphQL connection or response types.

## Responsibilities

The Api Datafetchers Rmm module is responsible for:

- Registering GraphQL queries, mutations, and nested field resolvers with DGS.
- Translating Relay global identifiers into tenant-scoped raw identifiers before service calls.
- Translating raw facet identifiers back into Relay identifiers in filter responses.
- Applying cursor pagination, bounded page pagination, filtering, searching, and sorting.
- Resolving related users, machines, scripts, tags, and counts through request-scoped DataLoaders.
- Enforcing feature availability for OS-update and software-management areas with Spring conditional properties.
- Obtaining the current authenticated user for user-attributed commands, scripts, schedules, bundles, and package operations.
- Marking sensitive reads and state-changing operations for audit logging.

## Architecture Overview

The resolvers sit between the GraphQL schema and the RMM services. They do not implement persistence directly. Service classes perform tenant scoping and business operations, while mappers translate GraphQL input and domain results.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> DGS["DGS Resolver Layer"]
    DGS --> Identity["Relay ID and Auth Translation"]
    DGS --> Pagination["Pagination and Mapping"]
    Identity --> Services["RMM Domain Services"]
    Pagination --> Services
    Services --> Data["Repositories and Read Models"]
    DGS --> Loaders["Request DataLoaders"]
    Loaders --> Related["Users, Machines, Scripts, Tags, and Counts"]
    DGS --> Audit["Audit Interceptors"]
```

### Resolver Boundaries

Each resolver is a Spring-managed `@DgsComponent`. Query methods use `@DgsQuery`, mutation methods use `@DgsMutation`, and nested fields use `@DgsData`. Lombok constructor injection makes the service and mapper dependencies explicit.

The principal flow is:

1. DGS invokes a resolver for a GraphQL operation.
2. Bean validation checks annotated inputs such as required identifiers and structured input objects.
3. Relay identifiers are decoded where the schema exposes global IDs.
4. Connection arguments are converted to `CursorPaginationCriteria`, or to the bounded page format used by inventory lists.
5. The resolver delegates to the relevant RMM service.
6. Mapper classes convert service results to GraphQL connections and responses.
7. Nested fields are resolved synchronously or through DataLoaders.

## Functional Areas

### Command Dispatch

`CommandDataFetcher` exposes ad-hoc command execution:

- `runCommand` dispatches a command to a target using the current authenticated user.
- `batchRunCommand` dispatches a command to multiple targets.
- `cancelExecution` requests cancellation of an execution.

The resolver delegates to `CommandDispatchService`. The user ID is extracted from the authenticated JWT through `AuthPrincipal`, so command attribution does not depend on a client-supplied actor.

### Operating-System Updates

The OS-update resolvers are enabled only when `openframe.rmm.os-update.enabled` is `true`.

`DeviceOsDataFetcher` provides device-centric views:

- `deviceOsState` returns the current OS state for a machine.
- `deviceOsPendingUpdates` lists pending updates for a machine.
- `deviceOsUpdateHistory` returns cursor-paginated update history.

`OsUpdateDataFetcher` provides organization-wide update views:

- `osUpdates` lists updates using filters, sorting, cursor pagination, and a calculated device scope.
- `osUpdateFilters` returns available facets for the current scope.
- `osUpdate` retrieves one update.
- `osUpdateDevices` lists devices associated with an update, optionally by status and organization.
- `pendingDeviceCount`, `installedDeviceCount`, and `failedDeviceCount` resolve update counts through one request-scoped count loader.
- `OsUpdateDevice.machine` resolves the associated machine through `machineDataLoader`.

The `osUpdates` resolver stores the computed `OsUpdateDeviceScope` in the GraphQL local context. The count resolver uses that context to ensure counts describe the same device scope as the list row. Multiple count fields for one update share the same `osUpdateDeviceCountsDataLoader` request cache.

`OsVersionDataFetcher` exposes OS-version inventory and version-to-device relationships. Its `machine` field also uses `machineDataLoader`.

`OsUpdatePolicyDataFetcher` manages OS-update policies. It supports listing and retrieving policies, finding the policy for a device, querying assignable devices, counting devices by organization, and creating, updating, or deleting policies. All OS-update fetchers use the same feature property, so disabling OS updates removes the complete resolver group from the application context.

### Scripts

`ScriptDataFetcher` is the primary script CRUD and dispatch resolver. It supports:

- Script retrieval and filtered, searched, sorted, bidirectional connections.
- Script filter facets, with author and tag global IDs decoded before service calls and re-encoded in facet responses.
- Script creation, update, deletion, archive, and unarchive operations.
- Manual single-target and batch script execution.
- Masked environment-variable output.
- Batched tag and author resolution.
- Audited script-body access.

Script IDs use the Relay `SCRIPT` node type. Tag and author IDs use `TAG` and `USER` node types. Creation records `ScriptCreationSource.MANUAL`; manual execution records `ExecutionSource.MANUAL`.

Secret environment variables are never returned as values. The `envVars` field passes through `ScriptEnvVarMapper.mask`, while schedule custom parameters use equivalent masking logic.

### Script Schedules and Execution History

`ScriptScheduleDataFetcher` manages saved script schedules and their device assignments. It supports:

- Schedule retrieval, listing, filtering, searching, sorting, and pagination.
- Create, update, delete, archive, and unarchive operations.
- Replace, add, or remove selected device assignments.
- Add or remove all devices matching a device filter and search.
- Criteria-based device selection, which is resolved dynamically as devices change.
- Immediate schedule execution.
- Nested scripts, custom parameters, assigned devices, available devices, device facets, device counts, and authors.

Schedule and machine IDs are decoded with `RelayIdCodec`. Custom parameter script IDs are decoded before persistence and re-encoded when returned. Device assignment mutations use the authenticated principal and are therefore attributable to a user. Criteria changes and archive transitions are audited.

`ScheduleRunDataFetcher` provides the schedule-run view. A schedule ID is required for list and facet operations. The resolver decodes the schedule Relay ID, delegates tenant scoping to `ScheduleRunService`, and resolves each run's initiator through `userDataLoader`. Facet initiators are converted back to `USER` global IDs before being returned.

`ScriptExecutionDataFetcher` shares one implementation across script, schedule, and software execution histories. `ExecutionOwnerScope` selects the owner type, allowing the service layer to use the same filtering and pagination machinery for:

- Executions belonging to a script.
- Executions belonging to a schedule.
- Executions associated with a package-manager software action.

Execution nested fields resolve the initiator, script name, and machine through DataLoaders. Standard output and standard error are audited when non-empty, with execution and machine identifiers included in audit details.

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Resolver as "Script Resolver"
    participant Codec as "Relay ID Codec"
    participant Service as "Script Service"
    participant Loader as "DataLoader Registry"

    Client->>Resolver: Query scripts or execute script
    Resolver->>Codec: Decode script, tag, and user IDs
    Codec-->>Resolver: Raw identifiers
    Resolver->>Service: Validate, scope, and execute operation
    Service-->>Resolver: Script or dispatch response
    Resolver->>Loader: Batch related tags, users, or machines
    Loader-->>Resolver: Related records
    Resolver-->>Client: GraphQL response
```

### Software Inventory and Deployment

The software resolvers are enabled only when `openframe.rmm.software.enabled` is `true`.

`SoftwareDataFetcher` exposes software inventory:

- `software` retrieves one software record.
- `softwares` lists inventory with vulnerability filtering, search, sorting, and bounded pagination.
- `deviceSoftware` lists software installed on one device.
- `softwareDevices` lists devices associated with one software item.
- `softwareVulnerabilities` lists vulnerabilities associated with one software item.
- Filter operations provide inventory and device-level facets.
- `softwareAutoUpdatePolicy` reads an automatic-update policy.
- Mutations turn software automatic updates on or off.

The software resolver uses `FleetSoftwareOs` to derive a display OS from the inventory source. It also translates the GraphQL `bundleId` from a Relay `SOFTWARE_BUNDLE` ID before enabling automatic updates.

`SoftwareInstallUpdatedDataFetcher` handles installation, update, and adoption operations. Installation and update results are audited with package, machine, and execution details. Adoption decodes machine global IDs on input and re-encodes the returned machine IDs for the GraphQL response.

`SoftwareNameDataFetcher` centralizes display-name formatting for both `Software` and `AffectedSoftware`. It delegates naming rules to `SoftwareNames.displayName`, allowing bundle identifiers to participate in a consistent user-facing name.

### Software Bundles and Schedules

`SoftwareBundleDataFetcher` manages a staged collection of software targets:

- Create and retrieve bundle stubs.
- Add or remove selected devices.
- Add or remove all devices matching filters and search.
- Optionally narrow device selection to machines containing a software item when the software read model is enabled.
- Submit or delete a bundle.
- Resolve assigned and available device connections and device facets.
- Return the number of assigned machines.

All bundle and machine IDs crossing the GraphQL boundary are encoded or decoded with the appropriate Relay node type. Package-manager availability constrains device filtering. Secret user context is taken from the authenticated JWT for mutations.

`SoftwareScheduleDataFetcher` manages recurring or scheduled software actions. It supports retrieval and listing, create and update, deletion, archive and unarchive, direct device assignment, and criteria-based assignment. Nested fields expose assigned and available devices, device facets, counts, and the author. State-changing operations carry specific audit actions, including creation, update, deletion, archive, unarchive, and criteria changes.

### Software Actions

`SoftwareActionDataFetcher` presents execution-level details for software actions:

- `softwareAction` retrieves an action by ID.
- `softwareActions` lists actions with filters, search, sorting, and bounded pagination.
- `softwareActionFilters` returns action facets.
- `softwareActionExecutions` lists device-level execution results.
- `softwareActionExecutionFilters` returns device-execution facets.
- Standard output and standard error are audited when read and non-empty.

Software action IDs are composite values decoded by `SoftwareActionId`, yielding execution, bundle, and schedule identifiers for the detail service.

### Vulnerability Inventory

`VulnerabilityDataFetcher` exposes vulnerability and affected-device views:

- `vulnerability` retrieves a vulnerability by CVE ID.
- `vulnerabilities` lists vulnerabilities with search, severity, exploitation, sorting, and pagination.
- `vulnerabilityFilters` returns vulnerability facets.
- `deviceVulnerabilities` lists vulnerabilities on one machine.
- `vulnerabilityDevices` lists machines affected by a CVE.
- `deviceVulnerabilityFilters` returns device facets for a CVE.

The resolver maps GraphQL sort fields to Fleet read-model order keys. When the software read model is enabled, affected devices are queried through the device service so normal device filtering and sorting apply. Otherwise, the resolver uses the Fleet page result directly. The fallback returns empty device facets because the legacy source cannot provide those filters.

## Pagination and Connection Semantics

The module uses two compatible pagination styles.

### Cursor Connections

Script, schedule, execution, device, OS-update, OS-version, and policy device operations use `ConnectionArgs` and mapper-specific conversion to `CursorPaginationCriteria`. They support forward arguments (`first`, `after`) and, where implemented, backward arguments (`last`, `before`). The service receives a normalized pagination object rather than raw GraphQL arguments.

### Bounded Page Connections

Software inventory, software actions, vulnerabilities, and related legacy inventory operations use `PageCursors`. Its rules are:

- Default page size is 20.
- Maximum page size is 100.
- `first` takes precedence over `last`.
- Missing or non-positive sizes use the default.
- `last` requires `before`.
- Cursors are URL-safe Base64-encoded page numbers without padding.
- Invalid or negative cursors raise an invalid-cursor error.
- Every returned edge on a page carries the page cursor, while `PageInfo` exposes next and previous state.

This bound prevents a list request from loading an unbounded inventory set.

## Identity, Authentication, and Tenant Safety

Relay IDs are part of the public GraphQL contract. Resolvers decode identifiers at the boundary and pass raw values only to domain services. Responses and facet values are re-encoded using the correct node type. This prevents clients from mixing identifiers for scripts, schedules, users, machines, tags, bundles, or executions.

Authenticated user IDs are obtained either from `@AuthenticationPrincipal AuthPrincipal` or from the Spring security context's JWT. They are passed to services for command dispatch, script creation and execution, schedule changes, software deployment, bundle operations, and audit attribution.

Tenant scoping is intentionally delegated to the service layer. The resolver does not accept a tenant ID from the caller as an authority boundary. This is especially explicit in schedule and execution services, which resolve tenant context internally.

## DataLoader Strategy

The module uses request-scoped DataLoaders to avoid repeated related-record queries:

- `userDataLoader` resolves authors, initiators, and other user references in batches.
- `machineDataLoader` resolves machines for OS-update, OS-version, and script-execution rows.
- `scriptDataLoader` resolves script names from execution records.
- `scriptTagDataLoader` resolves tags for scripts.
- `scriptScheduleDeviceCountDataLoader` resolves schedule device counts.
- `osUpdateDeviceCountsDataLoader` loads all requested OS-update count fields once per update and scope.

Resolvers return `CompletableFuture` for asynchronous DataLoader fields. Nullable relationships complete immediately with `null` when their source identifier is absent.

## Feature Flags

The following properties control resolver registration:

| Property | Resolver area |
|---|---|
| `openframe.rmm.os-update.enabled` | Device OS, OS updates, OS versions, and OS-update policies |
| `openframe.rmm.software.enabled` | Software inventory, bundles, actions, schedules, installation, names, and vulnerabilities |

A disabled feature is not merely hidden from a particular query. Its conditional fetcher components are not created by Spring, preventing the associated GraphQL resolver methods from being registered.

## Audit and Sensitive Data Handling

Audit annotations are attached to operations whose business significance or output sensitivity requires traceability. Examples include script archive and unarchive, script schedule changes, software installation and update, software schedule lifecycle changes, OS-policy changes through their services, and reads of script or execution output.

Sensitive values are masked before GraphQL serialization:

- Script environment-variable secrets return their names and secret flags but not their values.
- Scheduled script custom-parameter secrets follow the same rule.
- Script body and execution output are separately audited when requested.

## Error and Validation Behavior

Bean validation annotations such as `@Valid`, `@NotBlank`, and `@Validated` reject malformed GraphQL input before domain execution. Identifier codecs reject IDs with the wrong Relay node type. Pagination helpers reject missing backward cursors and invalid encoded page values. Optional nested relationships return `null` rather than attempting a lookup with a missing identifier.

The resolver layer intentionally leaves business validation, authorization decisions, tenant scoping, repository access, and dispatch state transitions to the injected service classes. This keeps GraphQL methods small and makes the same domain behavior reusable outside a particular query shape.

## Component Inventory

| Component | Primary role |
|---|---|
| `CommandDataFetcher` | Ad-hoc command dispatch and cancellation |
| `DeviceOsDataFetcher` | Per-device OS state, pending updates, and history |
| `OsUpdateDataFetcher` | OS-update lists, device lists, counts, and filters |
| `OsUpdatePolicyDataFetcher` | OS-update policy CRUD and assignable devices |
| `OsVersionDataFetcher` | OS-version inventory and device relationships |
| `PageCursors` | Bounded page-number cursor conversion |
| `ScheduleRunDataFetcher` | Saved-schedule run history and initiators |
| `ScriptDataFetcher` | Script CRUD, dispatch, filters, tags, authors, and protected body fields |
| `ScriptExecutionDataFetcher` | Script, schedule, and software execution history |
| `ScriptScheduleDataFetcher` | Script schedule CRUD, assignment, criteria, and nested device views |
| `SoftwareActionDataFetcher` | Software-action history and device execution details |
| `SoftwareBundleDataFetcher` | Software bundle staging and device selection |
| `SoftwareDataFetcher` | Software inventory, device relationships, vulnerabilities, and auto-update |
| `SoftwareInstallUpdatedDataFetcher` | Software installation, update, and adoption |
| `SoftwareNameDataFetcher` | Consistent software and affected-software display names |
| `SoftwareScheduleDataFetcher` | Software schedule lifecycle and device targeting |
| `VulnerabilityDataFetcher` | Vulnerability inventory and affected-device views |

## Extension Guidance

When adding an RMM GraphQL operation:

1. Keep input decoding, validation, pagination conversion, and response mapping at the resolver boundary.
2. Add business behavior to the appropriate service rather than querying repositories from the fetcher.
3. Use the existing Relay node type for every public identifier.
4. Prefer a DataLoader for repeated nested lookups across a connection.
5. Mask secret fields before returning them from a nested resolver.
6. Add audit metadata for state changes and sensitive output reads.
7. Apply the relevant feature condition when an operation belongs to an optional RMM capability.
8. Preserve tenant scoping in the service layer and never trust a caller-provided tenant identifier.
