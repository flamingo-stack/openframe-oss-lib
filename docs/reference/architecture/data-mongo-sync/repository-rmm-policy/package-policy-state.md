# Package Policy State

The Package Policy State module provides MongoDB-backed persistence for two RMM concerns: per-machine package auto-update policies and the execution state of package update requests. It is implemented in `openframe-data-mongo-sync` and exposes focused repository interfaces for service-layer code.

The module does not execute package updates itself. Instead, it stores policy intent, applies scoped state transitions, and reports whether a state transition won the race against another worker.

## Module Scope

Package Policy State contains four repository components:

| Component | Responsibility |
| --- | --- |
| `CustomPackageAutoUpdatePolicyRepository` | Contract for enabling, updating, disabling, and discovering package auto-update policies. |
| `CustomPackageAutoUpdatePolicyRepositoryImpl` | MongoDB implementation using `MongoTemplate`, bulk upserts, multi-document updates, and distinct queries. |
| `CustomPackageUpdateDeviceStateRepository` | Contract for completing one device's package-update state. |
| `CustomPackageUpdateDeviceStateRepositoryImpl` | Conditional MongoDB update that changes a device request from `IN_PROGRESS` to a terminal status. |

Source files:

- [`CustomPackageAutoUpdatePolicyRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageAutoUpdatePolicyRepository.java)
- [`CustomPackageAutoUpdatePolicyRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageAutoUpdatePolicyRepositoryImpl.java)
- [`CustomPackageUpdateDeviceStateRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageUpdateDeviceStateRepository.java)
- [`CustomPackageUpdateDeviceStateRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/rmm/CustomPackageUpdateDeviceStateRepositoryImpl.java)

## Architecture Overview

The implementation is a thin persistence adapter. Callers provide a policy template, target machine identifiers, tenant and software identifiers, or a request identity. The adapter translates those inputs into MongoDB criteria and updates the corresponding domain documents.

```mermaid
flowchart LR
    Caller["RMM Service Orchestrator"] --> PolicyApi["Custom Package Auto Update Policy Repository"]
    Caller --> StateApi["Custom Package Update Device State Repository"]
    PolicyApi --> PolicyImpl["Policy Repository Implementation"]
    StateApi --> StateImpl["Device State Repository Implementation"]
    PolicyImpl --> MongoTemplate["Spring Data MongoTemplate"]
    StateImpl --> MongoTemplate
    MongoTemplate --> PolicyDocument["Package Auto Update Policy Documents"]
    MongoTemplate --> StateDocument["Package Update Device State Documents"]
```

`MongoTemplate` is the only persistence dependency visible in the provided implementation. The domain types `PackageAutoUpdatePolicy`, `PackageUpdateDeviceState`, and `SoftwareActionStatus` are supplied by the RMM software document model and are not redefined in this module.

## Data Model Used by the Queries

The repository code establishes the following fields and matching rules.

### Package Auto Update Policy

A policy is addressed by tenant, machine, package manager, and package name. The implementation reads or writes these fields:

- `tenantId`: tenant ownership boundary.
- `machineId`: target device identifier.
- `softwareId`: logical software association, when available.
- `packageManager`: package ecosystem or manager.
- `packageName`: package identifier within the manager.
- `enabled`: whether the policy is active.
- `brewPackageType`: package metadata carried from the template.
- `settings`: policy configuration copied from the template.
- `lastVersion`: last known version value retained during settings updates.
- `createdBy` and `createdAt`: populated only when a policy is inserted.
- `updatedBy` and `updatedAt`: maintained on writes.

The implementation uses the package manager and package name as the package identity for per-machine upserts. It does not include `softwareId` in that upsert key, which permits a package-search run to preserve an existing software association while updating the policy.

### Package Update Device State

A device state transition is addressed by:

- `tenantId`: tenant boundary.
- `requestId`: package update request identity.
- `machineId`: target device.
- `status`: current `SoftwareActionStatus` value.
- `failedMessage`: failure detail, including when the terminal status is a failure state.
- `updatedAt`: transition timestamp.

The completion operation only matches documents whose current status is `IN_PROGRESS`.

## Package Policy Operations

### Enable Policies

`enable(PackageAutoUpdatePolicy template, Collection<String> machineIds)` enables one policy per distinct machine identifier.

The operation behaves as follows:

1. Return immediately when the machine collection is empty.
2. Build one update from the template and a single `Instant.now()` timestamp.
3. Create unordered MongoDB bulk operations.
4. Remove duplicate machine identifiers in memory.
5. Upsert each policy using tenant, machine, package manager, and package name.
6. Execute the bulk operation.

The update sets `enabled` to `true`, copies package metadata and settings, carries `lastVersion`, and updates the actor and timestamp. `createdBy` and `createdAt` are set only for newly inserted documents. If the template has a non-null `softwareId`, it is written to the policy. If it is null, the existing software association is not explicitly cleared.

```mermaid
flowchart TD
    Start["Enable Request"] --> Empty{{"Machine Collection Empty?"}}
    Empty -->|"Yes"| Return["Return Without Database Work"]
    Empty -->|"No"| Distinct["Distinct Machine Identifiers"]
    Distinct --> Build["Build Template Update"]
    Build --> Bulk["Queue Unordered Upserts"]
    Bulk --> Execute["Execute Bulk Write"]
    Execute --> Complete["Policies Enabled"]
```

### Update Settings

`updateSettings(PackageAutoUpdatePolicy template, Collection<String> machineIds)` updates only enabled policies matching all of the following:

- the template tenant,
- the template software,
- the template package manager,
- the template package name, and
- one of the supplied machine identifiers.

It changes `settings`, `updatedBy`, and `updatedAt`. It deliberately does not change `lastVersion`, preserving the version observed by the update workflow.

An empty machine collection is a no-op. The implementation uses `updateMulti`, so all matching documents are updated in one MongoDB operation.

### Disable Policies by Software

`disableBySoftwareId` finds all enabled policies for a tenant and software identifier, then marks them disabled. It returns MongoDB's modified-document count.

`disableBySoftwareIdAmong` applies the same operation but adds a machine allow-list through `machineId in among`. This supports callers that have already restricted the operation to an authorized subset of devices.

Both operations set:

- `enabled` to `false`,
- `updatedBy` to the supplied actor, and
- `updatedAt` to the current instant.

### Disable Other Policies for a Software

`disableOthersOfSoftware` enforces one active package policy per software on the selected machines. It disables enabled policies belonging to the same tenant and software when any of these conditions is true:

- the policy's machine is not in the selected machine collection,
- its package manager differs from the template, or
- its package name differs from the template.

The method therefore preserves the template package on the selected machines while disabling competing packages or policies on other machines.

`disableOthersOfSoftwareAmong` adds an `among` machine restriction to that same cleanup. The selected machine collection and the authorization-limited `among` collection have distinct purposes: the first identifies the intended package machines, while the second limits which existing policies may be changed.

```mermaid
flowchart TD
    Select["Selected Package And Machines"] --> Enabled["Enabled Policies For Tenant And Software"]
    Enabled --> Compare["Compare Machine, Manager, And Package"]
    Compare --> Match["Template Package On Selected Machine"]
    Compare --> Other["Other Machine Or Other Package"]
    Match --> Preserve["Preserve Policy"]
    Other --> Disable["Set Enabled False And Record Actor"]
```

### Discover Software Associations

`findSoftwareIds(String tenantId)` returns distinct non-null software identifiers linked to policies for the tenant, regardless of enabled state.

`findEnabledSoftwareIds(String tenantId)` applies the same distinct query but requires `enabled` to be `true`.

These methods return identifiers rather than policy documents, making them suitable for determining which software entities have policy links without loading every per-device record.

## Device State Completion

`finishInProgress(String tenantId, String requestId, String machineId, SoftwareActionStatus status, String failedMessage)` performs a conditional first-match update.

The query requires an exact match for tenant, request, and machine, plus `status == IN_PROGRESS`. The update then writes the supplied terminal status, failure message, and current timestamp.

The method returns `true` only when MongoDB reports a modified document. A `false` result means that no matching in-progress document was modified. This can indicate a missing state record, an identity mismatch, or that another worker already completed the state transition.

```mermaid
sequenceDiagram
    participant Worker as Update Worker
    participant Repository as Device State Repository
    participant Mongo as MongoDB
    Worker->>Repository: finishInProgress(tenant, request, machine, status)
    Repository->>Mongo: Match IN_PROGRESS state
    alt Matching state is still in progress
        Mongo-->>Repository: Modify one document
        Repository-->>Worker: true
    else State already completed or not found
        Mongo-->>Repository: Modify zero documents
        Repository-->>Worker: false
    end
```

## Consistency And Concurrency

The module relies on MongoDB's atomic update semantics rather than a read-modify-write sequence.

- Policy enabling uses upsert operations, reducing the window in which a caller could observe a missing policy between read and write steps.
- Policy disable operations use a single `updateMulti` call and return the number of documents modified.
- Device completion uses a status predicate in the update query. Only one worker can successfully transition a matching document away from `IN_PROGRESS`; later attempts no longer match.
- The enable bulk is unordered. MongoDB may process individual machine upserts independently, and the method does not provide a per-machine result in its interface.
- Timestamps are generated by the application with `Instant.now()`.

The repository does not expose transaction boundaries, retry policy, or unique-index definitions. Those concerns must be supplied by the surrounding persistence configuration and service orchestration.

## Authorization Boundary

`CustomPackageAutoUpdatePolicyRepositoryImpl` is annotated with `@CustomerScopeBypass`. Its annotation explains that the collection stores per-device policies without a customer field and that callers are expected to have performed device checks before invoking these writes.

The `among` variants provide an additional repository-level restriction for callers that may act only on a subset of devices. They are not a replacement for upstream authorization. The repository itself does not authenticate actors or resolve customer membership.

## Failure And Edge-Case Behavior

- Empty machine collections are explicitly ignored by `enable` and `updateSettings`.
- Duplicate machine identifiers are removed by `enable`, avoiding repeated upserts in the same bulk request.
- `updateSettings` does not change `lastVersion`.
- Enabling with a null template software identifier does not clear an existing software association because the implementation conditionally omits that field from the update.
- Disable methods return modified counts, which may be zero when records are absent, already disabled, or outside the supplied scope.
- `finishInProgress` returns `false` for an already terminal state and for a missing state, without distinguishing those cases.
- No explicit validation of null templates, null collections, status values, or actor strings is performed in the shown repository code. Such validation is expected at the calling boundary or through domain constraints.

## Typical End-To-End Flow

A package policy lifecycle can use the two repository contracts together:

```mermaid
flowchart LR
    PolicyCommand["Policy Command"] --> Enable["Enable Or Update Policy"]
    Enable --> DeviceExecution["Package Update Execution"]
    DeviceExecution --> InProgress["Device State In Progress"]
    InProgress --> Result["Package Result"]
    Result --> Finish["finishInProgress"]
    Finish --> Terminal["Terminal Device State"]
    PolicyCommand --> Cleanup["Disable Competing Policies"]
    Cleanup --> PolicyStore["Policy Documents"]
    Enable --> PolicyStore
```

The policy repository controls desired configuration and active policy selection. The device-state repository records the outcome of an individual package-update request. Keeping these concerns separate allows policy changes and execution results to evolve independently while sharing the same MongoDB persistence adapter.

## Operational Guidance

When changing this module:

1. Preserve tenant criteria on every policy query and update.
2. Keep the package identity used by `key` aligned with any MongoDB uniqueness constraints.
3. Preserve the `IN_PROGRESS` predicate in device completion updates to retain single-winner behavior.
4. Maintain actor and timestamp updates for auditability.
5. Treat `among` as an authorization scope and avoid bypassing it when a restricted operation is required.
6. Verify how `PackageAutoUpdatePolicy` and `PackageUpdateDeviceState` are indexed before adding new query shapes.
7. Test empty inputs, duplicate machines, already-disabled policies, competing packages, and repeated state completion attempts.

## Relationship To The Parent RMM Repository Layer

Package Policy State is a child of the RMM repository layer within `data-mongo-sync`. Its responsibility is narrower than the neighboring script, software, OS update, and delivery repositories: it persists package policy intent and per-device package-update state, while those surrounding components own other RMM resources and workflows. Refer to the corresponding service and API layers for command validation, authorization orchestration, and transport behavior.
