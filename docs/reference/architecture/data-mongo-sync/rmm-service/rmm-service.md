# Rmm Service

The Rmm Service module records the outcome of remote device-wipe operations and coordinates the cleanup that follows a successful wipe. It is implemented in the `openframe-data-mongo-sync` artifact as a Spring service that combines repository state transitions with tenant-scoped removal of device-related operational data.

The module is intentionally small at its public boundary. `DeviceWipeRecorder` exposes two operations: one for a completed wipe and one for a failed wipe. Both operations add a five-second clock-drift allowance when asking the machine repository to apply the transition. A successful completion additionally invokes `DeletedMachineCleanup` so the wiped device no longer participates in schedules, software inventory, or OS-update state.

## Module Scope

Rmm Service is a child module of `data-mongo-sync`. Its directly identified core component is:

| Component | Role |
| --- | --- |
| `DeviceWipeRecorder` | Spring service that records successful or failed wipe results and triggers post-wipe cleanup. |

The recorder depends on two collaborators:

- `MachineRepository`, which owns the persistence-level wipe transition.
- `DeletedMachineCleanup`, which removes tenant-scoped records associated with a wiped machine.

`DeletedMachineCleanup` is an implementation dependency used by the recorder even though it is outside the module's listed core component. Its behavior is included here because it defines the observable consequences of a successful wipe.

## Architecture Overview

The module sits between a caller that receives a wipe result and the Mongo-backed machine and cleanup services. The recorder does not directly manipulate MongoDB documents. Instead, it delegates the state transition to `MachineRepository` and only starts cleanup when the repository reports that a matching transition was applied.

```mermaid
flowchart LR
    Caller["Wipe Result Caller"] --> Recorder["DeviceWipeRecorder"]
    Recorder --> MachineRepo["MachineRepository"]
    MachineRepo --> MachineStore["Machine Persistence"]
    Recorder --> Cleanup["DeletedMachineCleanup"]
    Cleanup --> Schedules["Script And Software Schedules"]
    Cleanup --> Inventory["Software Inventory"]
    Cleanup --> OsState["OS Update State"]
    Cleanup --> Projections["Software Projections"]
```

### Artifact Placement

The implementation belongs to the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact. The artifact is published at version `7.3.41` according to the repository ecosystem metadata. The source files are available in the repository at:

- [`DeviceWipeRecorder.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/DeviceWipeRecorder.java)
- [`MachineRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/MachineRepository.java)
- [`DeletedMachineCleanup.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/rmm/DeletedMachineCleanup.java)

## DeviceWipeRecorder

`DeviceWipeRecorder` is annotated with `@Service`, uses Lombok constructor injection through `@RequiredArgsConstructor`, and emits operational messages through `@Slf4j`. Its only mutable behavior is delegated to injected collaborators.

### Dependencies

| Dependency | Usage |
| --- | --- |
| `MachineRepository` | Applies the completed or failed wipe transition and returns an `Optional` indicating whether a machine matched the transition. |
| `DeletedMachineCleanup` | Runs cleanup after a successful wipe. |
| `Duration` and `Instant` | Represent the fixed clock-drift window and event timestamps. |

The recorder defines the constant `CLOCK_DRIFT` as five seconds. For either operation, it calculates an upper boundary by adding that duration to the event timestamp.

### Public Operations

#### `recordWiped`

`recordWiped(String tenantId, String machineId, Instant wipedAt)` performs the following sequence:

1. Adds five seconds to `wipedAt` to produce `requestedUntil`.
2. Calls `machineRepository.completeWipe(tenantId, machineId, wipedAt, requestedUntil)`.
3. Treats a present result as a successful transition.
4. Calls `machineCleanup.cleanUpWipedMachine(tenantId, machineId)` only after a successful transition.
5. Logs the tenant and machine identifiers.
6. Returns `true` when the transition was applied, otherwise `false`.

The cleanup is therefore conditional. A stale, unknown, or otherwise non-matching wipe event does not trigger deletion of related records.

#### `recordFailed`

`recordFailed(String tenantId, String machineId, String error, Instant failedAt)` performs the following sequence:

1. Adds five seconds to `failedAt` to produce `requestedUntil`.
2. Calls `machineRepository.failWipe(tenantId, machineId, error, requestedUntil)`.
3. Treats a present result as a recorded failure.
4. Logs the failure message when the transition succeeds.
5. Returns `true` when the transition was applied, otherwise `false`.

Unlike `recordWiped`, this operation does not invoke `DeletedMachineCleanup`. A failed wipe remains a recorded failure and does not imply that the device's schedules or inventory should be removed.

## Wipe Recording Flow

The following flow shows the common transition boundary and the different post-transition behavior for success and failure.

```mermaid
flowchart TD
    Event["Wipe Result Event"] --> Kind{{"Wipe Completed?"}}
    Kind -->|"Yes"| Complete["Call completeWipe"]
    Kind -->|"No"| Failed["Call failWipe"]
    Complete --> WindowA["Use wipedAt Plus Five Seconds"]
    Failed --> WindowB["Use failedAt Plus Five Seconds"]
    WindowA --> AppliedA{{"Transition Applied?"}}
    WindowB --> AppliedB{{"Transition Applied?"}}
    AppliedA -->|"Yes"| Cleanup["Run Wiped-Machine Cleanup"]
    AppliedA -->|"No"| ReturnFalseA["Return false"]
    AppliedB -->|"Yes"| LogFailure["Log Recorded Failure"]
    AppliedB -->|"No"| ReturnFalseB["Return false"]
    Cleanup --> ReturnTrueA["Return true"]
    LogFailure --> ReturnTrueB["Return true"]
```

## Clock-Drift Handling

The recorder passes a time interval rather than only the event timestamp to the repository transition methods:

- A completed wipe uses the interval from `wipedAt` through `wipedAt + 5 seconds`.
- A failed wipe uses the interval from `failedAt` through `failedAt + 5 seconds`.

This five-second allowance accommodates small differences between the timestamp reported by an agent or remote system and the timestamp used by persistence logic. The code does not expose configuration for this value; it is a private constant in `DeviceWipeRecorder`.

## Persistence Boundary

`MachineRepository` is a Spring Data Mongo repository for `Machine` records and also extends the custom machine repository contract. In addition to ordinary lookup and status methods, its wipe-related contract includes:

- Checking whether a tenant and machine are in a particular `DeviceWipeState`.
- Loading a machine from the primary MongoDB node when read-after-write consistency matters.
- Delegating custom wipe completion and failure transitions through its custom repository extension.

The recorder relies on the return value of the custom transition methods rather than assuming that a request succeeded. This makes the boolean result a useful signal to callers: `true` means that the persistence layer found and updated the expected machine state, while `false` means that no applicable transition was recorded.

```mermaid
sequenceDiagram
    participant Caller as Wipe Result Caller
    participant Recorder as DeviceWipeRecorder
    participant Repo as MachineRepository
    participant Cleanup as DeletedMachineCleanup

    Caller->>Recorder: recordWiped(tenantId, machineId, wipedAt)
    Recorder->>Repo: completeWipe(..., wipedAt, wipedAt plus five seconds)
    Repo-->>Recorder: Optional machine result
    alt transition applied
        Recorder->>Cleanup: cleanUpWipedMachine(tenantId, machineId)
        Cleanup-->>Recorder: cleanup complete
        Recorder-->>Caller: true
    else transition not applied
        Recorder-->>Caller: false
    end
```

## Post-Wipe Cleanup

`DeletedMachineCleanup.cleanUpWipedMachine` runs the cleanup operation inside `ScheduleMutationTransaction.runWithoutResult`. The cleanup is tenant-scoped and delegates to three broad areas:

1. **Script schedules**
   - Finds assignments for the machine.
   - Removes the assignments and first-online dispatch records.
   - Builds successful audit entries for specific-device schedules that listed the machine.

2. **Software schedules**
   - Finds software schedule assignments for the machine.
   - Removes assignments and pending reconnect dispatch records.
   - Builds successful audit entries for specific-device software schedules.

3. **Device inventory and OS updates**
   - Removes device software rows.
   - Re-triggers affected software-title and CVE projections.
   - Deletes OS state, pending-update, and update-history rows.
   - Removes the machine from OS-update policies while preserving policies that become empty.

The cleanup implementation also protects against null tenant or machine identifiers for its deletion-oriented entry points. The recorder itself passes through the identifiers supplied by its caller and relies on the collaborators to enforce their own persistence rules.

```mermaid
flowchart TD
    CleanupStart["cleanUpWipedMachine"] --> Transaction["Run Cleanup Without Result"]
    Transaction --> Script["Remove Script Schedule Assignments"]
    Transaction --> Software["Remove Software Schedule Assignments"]
    Transaction --> Inventory["Remove Device Software Inventory"]
    Transaction --> OsUpdates["Remove OS Update State"]
    Script --> ScriptAudit["Create Script Schedule Audit Entries"]
    Software --> SoftwareAudit["Create Software Schedule Audit Entries"]
    Inventory --> Projections["Refresh Software Title And CVE Projections"]
    OsUpdates --> Policies["Remove Machine From OS Update Policies"]
    ScriptAudit --> Done["Cleanup Complete"]
    SoftwareAudit --> Done
    Projections --> Done
    Policies --> Done
```

## Tenant Isolation

Every recorder operation accepts `tenantId` explicitly and passes it to both the machine transition and the cleanup service. The cleanup repositories likewise use tenant-and-machine predicates for schedule assignments, software inventory, OS state, pending updates, update history, and policy membership. This keeps a wipe operation scoped to one tenant even when machine identifiers are not globally unique.

The module does not perform cross-tenant discovery or infer a tenant from the machine identifier. Callers must provide the tenant context as part of the wipe result.

## Failure And Idempotency Characteristics

The visible contract has several important properties:

- **Conditional cleanup:** cleanup occurs only when `completeWipe` returns a present result.
- **No cleanup on failure:** `recordFailed` records the failure but leaves related device data intact.
- **Repository-mediated state changes:** the recorder does not update machine state directly.
- **Boolean outcome:** both methods report whether the requested persistence transition was applied.
- **Clock tolerance:** both transitions use a five-second upper time boundary.
- **Transactional cleanup boundary:** wiped-device cleanup is executed through the schedule mutation transaction wrapper.
- **Conflict handling in related lifecycle operations:** the cleanup collaborator converts optimistic-lock conflicts during broader deletion or re-enrollment lifecycle changes into a conflict error. The recorder's wipe path itself does not catch or translate exceptions.

These characteristics allow callers to distinguish an accepted wipe result from one that did not match the expected persisted state, without treating an unsuccessful wipe as permission to remove device data.

## Operational Logging

`DeviceWipeRecorder` emits an informational message when:

- A wipe is successfully recorded, including `machineId` and `tenantId`.
- A wipe failure is successfully recorded, including `machineId`, `tenantId`, and the supplied error text.

`DeletedMachineCleanup` emits additional informational messages when records are removed or projections are refreshed. These logs include counts for schedule assignments, dispatch records, software inventory rows, OS-update rows, and affected projection keys where applicable.

Because the failure message is logged as supplied, callers should avoid placing secrets or other sensitive data in the `error` argument.

## Testing Considerations

Tests that exercise Rmm Service should verify the boundary behavior rather than only the returned boolean:

- `recordWiped` passes the original wipe timestamp and a five-second-later upper bound to `completeWipe`.
- Cleanup is invoked exactly when `completeWipe` returns a present result.
- `recordWiped` returns `false` and skips cleanup when no machine is updated.
- `recordFailed` passes the original failure timestamp plus the five-second allowance to `failWipe`.
- `recordFailed` never invokes wiped-machine cleanup.
- Tenant and machine identifiers are forwarded unchanged.
- Cleanup removes schedule, software, and OS-update associations only for the requested tenant and machine.
- Cleanup refreshes software projections when software inventory rows are removed.

The repository graph identifies `DeviceWipeRecorder` as being referenced by API service integration tests, while the broader machine repository is imported by device and Rmm-related tests. Exact test coverage can vary with the branch and snapshot used to build the graph.

## Summary

Rmm Service provides the persistence-facing completion point for remote device wipes. `DeviceWipeRecorder` applies a tolerant, tenant-scoped machine transition, reports whether the transition was accepted, and invokes comprehensive cleanup only for a confirmed successful wipe. Its separation between recording, cleanup, and repository persistence keeps the wipe workflow small while preserving transactional and data-isolation responsibilities in the collaborating services.
