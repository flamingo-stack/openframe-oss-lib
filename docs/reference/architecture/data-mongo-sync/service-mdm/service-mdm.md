# Service Mdm

## Overview

The Service Mdm module is the MongoDB-backed domain service layer for Fleet MDM state on managed devices. It belongs to the `openframe-data-mongo-sync` library and coordinates four responsibilities:

- Recording Fleet enrollment and disk-encryption observations on a machine.
- Deriving user-facing MDM and disk-encryption states from persisted machine data.
- Recording MDM requests and their device-event history with concurrency guards.
- Retiring devices after a confirmed wipe while preserving archived and deleted records.

The module is implemented in Java and uses Spring services, MongoDB criteria updates, and shared machine-domain types. Its current components are `DeviceMdmStateRecorder`, `DeviceMdmStatuses`, `DiskEncryptionStates`, `MdmRequestRecorder`, `WindowsMdmMachines`, and `WipedDeviceRetirement`.

The containing Maven artifact is `com.openframe.oss:openframe-data-mongo-sync:7.3.41`. The repository publishes this library from [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib). The artifact is consumed by OpenFrame OSS Tenant, where the ecosystem snapshot records version `7.0.11`; the snapshot coverage is partial, so this is not an exhaustive consumer list.

## Architecture Overview

Service Mdm sits between Fleet/device observations, the machine persistence model, and higher-level API or workflow services. It does not expose an HTTP endpoint itself. Instead, callers provide device facts or requests, and this module applies guarded updates to the `Machine` aggregate.

```mermaid
flowchart LR
    Fleet["Fleet MDM observations"] --> Recorder["Device MDM state recorder"]
    Caller["MDM request workflow"] --> RequestRecorder["MDM request recorder"]
    Machine["Machine aggregate"] --> Statuses["Derived MDM statuses"]
    Machine --> Encryption["Derived disk encryption state"]
    Machine --> Eligibility["Windows MDM eligibility"]
    Recorder --> Writer["Machine writer"]
    RequestRecorder --> Writer
    RequestRecorder --> Events["MDM device event recorder"]
    Wipe["Wipe workflow"] --> Retirement["Wiped device retirement"]
    Retirement --> Deletion["Fleet host deletion request"]
    Retirement --> WipedRepo["Wiped machine repository"]
    Writer --> Mongo["MongoDB"]
    Events --> Mongo
    WipedRepo --> Mongo
```

### Component Responsibilities

| Component | Role | Main collaboration |
|---|---|---|
| `DeviceMdmStateRecorder` | Persists the newest enrollment and disk-encryption facts | `MachineRepository`, `MachineWriter` |
| `DeviceMdmStatuses` | Maps machine and enrollment data to a `DeviceMdmStatus` | `Machine`, MDM enrollment state |
| `DiskEncryptionStates` | Maps MDM eligibility and BitLocker facts to a disk-encryption state | `WindowsMdmMachines`, machine disk-encryption data |
| `MdmRequestRecorder` | Abstract workflow base for recording requests and responses | `MachineWriter`, `MdmDeviceEventRecorder` |
| `WindowsMdmMachines` | Defines whether a machine is currently in the Windows MDM population | OS, device status, management and wipe flags |
| `WipedDeviceRetirement` | Converts a confirmed wipe into Fleet deletion and a persisted `WIPED` status | `MachineRepository`, `WipedMachineRepository`, deletion-request service |

## Device State Recording

`DeviceMdmStateRecorder` accepts observations from Fleet and writes them to the machine document. It separates enrollment state from disk-encryption state because the two observations can arrive independently.

### Enrollment and BitLocker Updates

`recordHostMdm` first loads the machine's MDM enrollment projection for the tenant and machine identifier. If the machine exists, it evolves the current enrollment through `DeviceMdmEnrollment.after(facts)` and writes:

- The resulting MDM enrollment object.
- Whether BitLocker is enabled.
- The BitLocker conversion status.

The update is guarded by the Fleet observation timestamp. An observation is accepted only when the stored timestamp is absent or older than the incoming timestamp. Deleted devices are excluded by the update criteria. A missing machine produces an informational log and returns `false`.

`recordDiskEncryption` writes the encryption requirement, error, recovery-key presence, recovery-key timestamp, recovery-key protector identifier, and requirement-update timestamp. It uses the same monotonic timestamp rule, so an older Fleet response cannot overwrite newer state.

```mermaid
sequenceDiagram
    participant Fleet as "Fleet MDM"
    participant Recorder as "DeviceMdmStateRecorder"
    participant Repo as "MachineRepository"
    participant Writer as "MachineWriter"
    participant Mongo as "MongoDB"

    Fleet->>Recorder: Host MDM facts with fleetUpdatedAt
    Recorder->>Repo: Find enrollment by tenant and machine
    Repo-->>Recorder: Current enrollment projection
    Recorder->>Writer: Update if stored timestamp is absent or older
    Writer->>Mongo: Guarded machine update
    Mongo-->>Writer: Updated or not matched
    Writer-->>Recorder: Write result
    Recorder-->>Fleet: Boolean recorded result
```

### Out-of-Order and MongoDB Edge Cases

The recorder uses a compound guard consisting of:

1. The tenant identifier.
2. A device status other than `DELETED`.
3. A missing or older Fleet timestamp.

If MongoDB reports error code `28` (`PATH_NOT_VIABLE`) while updating a nested disk-encryption path, the recorder checks whether the disk-encryption object is BSON `null`. When it is, the recorder unsets the invalid null object and retries the intended update. Other MongoDB failures are rethrown. This repair is deliberately narrow and does not mask unrelated persistence failures.

## Derived MDM Statuses

`DeviceMdmStatuses.of` produces a `DeviceMdmStatus` from the machine's operating system, wipe/lock state, and enrollment state. Precedence matters because destructive or transitional device states override enrollment results.

```mermaid
flowchart TD
    Start["Machine"] --> Windows{{"Windows OS?"}}
    Windows -->|"No"| Unsupported["NOT_SUPPORTED"]
    Windows -->|"Yes"| Wiped{{"Wiped?"}}
    Wiped -->|"Yes"| WipedStatus["WIPED"]
    Wiped -->|"No"| WipePending{{"Wipe pending?"}}
    WipePending -->|"Yes"| WipePendingStatus["WIPE_PENDING"]
    WipePending -->|"No"| LockPending{{"Lock pending?"}}
    LockPending -->|"Yes"| LockPendingStatus["LOCK_PENDING"]
    LockPending -->|"No"| Locked{{"Locked?"}}
    Locked -->|"Yes"| LockedStatus["LOCKED"]
    Locked -->|"No"| Enrollment["Evaluate enrollment state"]
    Enrollment --> Managed{{"MANAGED?"}}
    Managed -->|"Yes"| Enrolled["ENROLLED"]
    Managed -->|"No"| Other["PENDING, OTHER_MDM, NOT_SUPPORTED, or ENROLLMENT_FAILED"]
```

The enrollment mapping is:

| Enrollment state | Derived status |
|---|---|
| No enrollment object | `PENDING` |
| `MANAGED` | `ENROLLED` |
| `PENDING` or `UNENROLLED` | `PENDING` |
| `NOT_SUPPORTED` | `NOT_SUPPORTED` |
| `OTHER_MDM` | `OTHER_MDM` |
| `ENROLLMENT_FAILED` | `ENROLLMENT_FAILED` |

## Windows MDM Eligibility

`WindowsMdmMachines.isInMdm` is the shared eligibility predicate used by disk-encryption derivation. A machine is considered in MDM only when all of the following are true:

- Its OS type is `WINDOWS`.
- Its device status belongs to `WindowsDiskEncryptionHosts.IN_ORGANIZATION`, which contains every device status except frozen statuses.
- The machine reports that it is MDM managed.
- The machine has not been wiped.

This predicate intentionally excludes non-Windows devices, frozen devices, unmanaged devices, and wiped devices before any disk-encryption state is calculated.

## Disk Encryption State Model

`DiskEncryptionStates.of` derives a `DiskEncryptionState` from MDM eligibility and the persisted BitLocker facts. The state machine is ordered to distinguish unsupported management, policy absence, failures, active conversion, and verification.

```mermaid
flowchart TD
    MachineState["Machine"] --> Eligible{{"In Windows MDM?"}}
    Eligible -->|"No"| NotManaged["NOT_MANAGED"]
    Eligible -->|"Yes"| Required{{"Encryption required?"}}
    Required -->|"No"| NotRequired["NOT_REQUIRED"]
    Required -->|"Yes"| FullyEncrypted{{"Fully encrypted?"}}
    FullyEncrypted -->|"No"| Error{{"Has encryption error?"}}
    FullyEncrypted -->|"Yes"| RecoveryKey{{"Recovery key stored?"}}
    RecoveryKey -->|"Yes"| Encrypted["ENCRYPTED"]
    RecoveryKey -->|"No"| Error
    Error -->|"Yes"| Failed["FAILED"]
    Error -->|"No"| Converting{{"Conversion in progress or paused?"}}
    Converting -->|"Yes"| Encrypting["ENCRYPTING"]
    Converting -->|"No"| PendingOrVerify["PENDING or VERIFYING"]
```

The final mapping is:

- `NOT_MANAGED` when `WindowsMdmMachines.isInMdm` is false.
- `NOT_REQUIRED` when no disk-encryption document exists or encryption is not required.
- `ENCRYPTED` when conversion is fully encrypted and the recovery key is stored.
- `FAILED` when an encryption error is present.
- `ENCRYPTING` when conversion is in progress or paused.
- `VERIFYING` when conversion is fully encrypted but the recovery key is not yet stored.
- `PENDING` for other required-encryption cases.

`errorOf` returns an error only for `FAILED`; otherwise it returns an empty `Optional`. `updatedAt` returns the newest timestamp between MDM enrollment and the disk-encryption requirement. This gives callers one freshness value even though the facts are persisted independently.

## MDM Request Recording

`MdmRequestRecorder<R>` is an abstract base class for concrete MDM request workflows. It does not define a specific request type. Instead, it supplies consistent persistence, concurrency, and audit-event behavior for request subclasses.

### Starting a Request

`recordRequested` stores the request only when the machine is connected and either has no pending request or the previous request has been in flight long enough to be replaced. The update is conditional; if the device changed or the request is too recent, the method throws `ConflictException` rather than silently replacing the request.

After a successful write, the recorder creates a `sent` event. The event receives the request identifier, tenant identifier, machine identifier, request timestamp, requesting user, and optional subclass-provided detail. Event identity is deterministic through the request-step identifier, making duplicate event insertion safe.

### Taking Back a Request

`takeBack` restores the previous request value only while the machine still contains the request that was just started. It then removes the corresponding sent event. The guarded restoration prevents one workflow from undoing a newer request.

### Recording an Answer

The protected `answer` methods combine the tenant guard and a request-specific criterion, write the response update, and record the resulting device-event step only when the machine update matches. This couples state transition and event creation to the same successful conditional write path.

```mermaid
sequenceDiagram
    participant Workflow as "MDM workflow"
    participant Recorder as "MdmRequestRecorder"
    participant Writer as "MachineWriter"
    participant Events as "MdmDeviceEventRecorder"
    participant Mongo as "MongoDB"

    Workflow->>Recorder: recordRequested(machineId, request, stillInFlightSince)
    Recorder->>Writer: Conditional update for connected device
    Writer->>Mongo: Store request if requestable
    Mongo-->>Writer: Machine write result or no match
    Writer-->>Recorder: Started request
    Recorder->>Events: Record sent event
    Events->>Mongo: Insert deterministic event ID
    Recorder-->>Workflow: MachineWriteResult
    Workflow->>Recorder: answer(...)
    Recorder->>Writer: Tenant and request guarded update
    Writer->>Mongo: Store device answer
    Recorder->>Events: Record answer event on successful update
```

The companion event recorder treats duplicate-key errors as an already-recorded event, and logs other data-access failures. This gives request workflows idempotent event insertion without weakening the machine-state guards.

## Wiped Device Retirement

`WipedDeviceRetirement.retire` protects against stale wipe callbacks. It reads the machine from the primary node and proceeds only if:

- The machine is currently marked wiped.
- Its stored wipe timestamp equals the timestamp supplied by the callback.

If the device was restored, wiped again, or otherwise changed, the callback is ignored and the method logs that the device is no longer the matching wiped device.

For a matching wipe, the service:

1. Requests deletion of the corresponding Fleet host.
2. Changes the machine status to `WIPED` through `WipedMachineRepository`.
3. Preserves `ARCHIVED` and `DELETED` statuses instead of replacing them.

The repository update is itself guarded by tenant, wipe state, wipe timestamp, and the set of statuses that must be preserved. This makes repeated or delayed retirement calls safe.

```mermaid
flowchart TD
    Callback["Wipe callback"] --> Primary["Read machine from primary"]
    Primary --> Match{{"Still wiped at callback timestamp?"}}
    Match -->|"No"| Ignore["Log and stop"]
    Match -->|"Yes"| FleetDelete["Request Fleet host deletion"]
    FleetDelete --> Mark["Mark machine WIPED"]
    Mark --> Keep{{"Already ARCHIVED or DELETED?"}}
    Keep -->|"Yes"| Preserve["Preserve existing status"]
    Keep -->|"No"| Wiped["Persist WIPED status"]
```

## Persistence and Consistency Rules

The module relies on several consistent rules across its services:

- **Tenant isolation:** machine updates include the tenant identifier in their criteria.
- **Monotonic observations:** Fleet timestamps prevent older observations from overwriting newer state.
- **Primary reads for races:** wipe retirement reads from MongoDB primary because the callback can arrive immediately after a write.
- **Conditional writes:** requests, answers, and retirement updates require the expected current state.
- **Soft lifecycle handling:** deleted, archived, frozen, and wiped states are treated explicitly rather than inferred from missing data.
- **Idempotent event identity:** request events use request-step identifiers, allowing duplicate notifications to be recognized.
- **Narrow repair behavior:** only the known MongoDB null nested-path failure is repaired and retried.

## Operational Notes

When diagnosing MDM behavior, inspect the machine document and compare these timestamps:

- MDM enrollment Fleet update timestamp.
- Disk-encryption requirement update timestamp.
- Recovery-key stored timestamp.
- Wipe timestamp.

A `NOT_MANAGED` disk-encryption result does not necessarily mean the machine lacks encryption. It means the machine fails the Windows MDM eligibility predicate. A `VERIFYING` result means BitLocker reports full encryption but the recovery key has not yet been recorded. A `PENDING` MDM status can represent either absent enrollment data or an enrollment state of `PENDING` or `UNENROLLED`.

## Module Boundaries

Service Mdm is a focused child of the `data-mongo-sync` module. It depends on shared machine services and device documents, while persistence implementations are supplied by repositories in the same MongoDB synchronization library. Higher-level API, stream, or management modules should call these services rather than duplicate MongoDB criteria or state precedence rules.

The module does not define transport protocols, Fleet API endpoints, or UI components. Those concerns belong to the consuming service layers; Service Mdm provides the durable state transitions and derived state calculations they consume.
