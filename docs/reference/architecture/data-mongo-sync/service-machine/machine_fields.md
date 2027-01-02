# Machine Fields

The Machine Fields module defines the canonical field descriptors used to update `Machine` records in the synchronous Mongo data layer. It groups field names, value types, and setter behavior into reusable `MachineField` constants, including support for nested Windows lock, wipe, MDM enrollment, and disk-encryption state.

The module is implemented by the `MachineFields` utility class in the `openframe-data-mongo-sync` artifact. It does not perform persistence itself. Instead, downstream machine-writing code can select a descriptor and use its key and setter consistently when applying partial updates, handling machine synchronization, or recording device state transitions.

Source: [MachineFields.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/machine/MachineFields.java)

## Purpose And Scope

Machine Fields provides a strongly typed vocabulary for machine updates:

- Each descriptor has a persisted field path such as `hostname` or `diskEncryption.required`.
- Each descriptor constrains the accepted value type through `MachineField<T>`.
- Each descriptor applies the value to a `Machine` instance through a method reference or lambda.
- Nested paths are represented explicitly, so callers do not need to duplicate setter wiring.
- Hardware fact fields are collected in `FLEET_HOST_FACTS` for Fleet backfill decisions.

The class is `final`, exposes only static descriptors, and has a private constructor. It is therefore a registry rather than an object that is instantiated per machine or per request.

## Architectural Position

Machine Fields sits between machine-update workflows and the device document model. The update workflow supplies a field descriptor and value; the descriptor applies the value to the corresponding property on `Machine`. Persistence remains the responsibility of the surrounding repository or service layer.

```mermaid
flowchart LR
    UpdateWorkflow["Machine Update Workflow"] --> FieldRegistry["Machine Fields"]
    FieldRegistry --> FieldAbstraction["MachineField<T>"]
    FieldAbstraction --> MachineDocument["Machine Device Document"]
    MachineDocument --> Persistence["Mongo Persistence Layer"]
    FieldRegistry --> DeviceTypes["Device State Types"]
    FieldRegistry --> PackageTypes["Package Manager Types"]
```

The class belongs to `com.openframe.data.service.machine` and is packaged in `com.openframe.oss:openframe-data-mongo-sync`. Its descriptors reference device-document types such as `Machine`, `DeviceLock`, `DeviceWipe`, `DeviceMdmEnrollment`, and `DeviceDiskEncryption`, along with package-search and RMM operating-system types.

## Descriptor Model

Every descriptor is created through the static `field` factory imported from `MachineField`:

```java
public static final MachineField<String> HOSTNAME =
        field("hostname", Machine::setHostname);
```

Conceptually, a descriptor contains two pieces of behavior:

1. A persisted path, used to identify the field in an update or change record.
2. A typed updater, used to apply the value to a `Machine` object.

The descriptor model keeps field-path spelling and setter behavior together. This reduces the risk that one caller writes a path that differs from the Java property it updates.

```mermaid
flowchart TD
    Input["Field Path And Typed Value"] --> Lookup["Select MachineField<T>"]
    Lookup --> Apply["Apply Descriptor Updater"]
    Apply --> Scalar["Set Machine Scalar Property"]
    Apply --> Nested["Set Nested Device Property"]
    Scalar --> Machine["Updated Machine"]
    Nested --> Machine
```

## Field Catalog

`MachineFields` exports 62 descriptors. The descriptors are organized below by the part of the machine document they update.

### Core Machine Identity And Lifecycle

These fields update the machine's identifying, enrollment, connectivity, ownership, and lifecycle metadata.

| Constant | Path | Type |
| --- | --- | --- |
| `NICKNAME` | `nickname` | `String` |
| `DISPLAY_NAME` | `displayName` | `String` |
| `HOSTNAME` | `hostname` | `String` |
| `FETCHED_LOG_KEY_CREATED_AT` | `fetchedLogKeyCreatedAt` | `Instant` |
| `STATUS` | `status` | `DeviceStatus` |
| `ENROLLMENT_ID` | `enrollmentId` | `String` |
| `ENROLLED_VIA` | `enrolledVia` | `EnrolledVia` |
| `TELEMETRY_STATUS` | `telemetryStatus` | `TelemetryStatus` |
| `FIRST_CONNECTED_AT` | `firstConnectedAt` | `Instant` |
| `ORGANIZATION_ASSIGNED_AT` | `organizationAssignedAt` | `Instant` |
| `TYPE` | `type` | `DeviceType` |
| `LAST_SEEN` | `lastSeen` | `Instant` |
| `ORGANIZATION_ID` | `organizationId` | `String` |
| `AGENT_VERSION` | `agentVersion` | `String` |
| `AGENT_VERSION_KEY` | `agentVersionKey` | `Long` |
| `OS_TYPE` | `osType` | `OsType` |
| `OS_VERSION` | `osVersion` | `String` |
| `OS_BUILD` | `osBuild` | `String` |
| `WITHHELD_TOOL_AGENTS` | `withheldToolAgents` | `Set<String>` |
| `USER_ID` | `userId` | `String` |
| `TIMEZONE` | `timezone` | `String` |
| `STUCK_NOTIFIED_AT` | `stuckNotifiedAt` | `Instant` |
| `PENDING_SINCE` | `pendingSince` | `Instant` |
| `UPDATED_AT` | `updatedAt` | `Instant` |

`PACKAGE_MANAGERS` and `PACKAGE_MANAGER_DETAILS` are also machine-level fields, but are listed separately because they use package-manager keyed maps.

### Package Manager State

| Constant | Path | Type |
| --- | --- | --- |
| `PACKAGE_MANAGERS` | `packageManagers` | `Map<PackageManagerType, PackageManagerState>` |
| `PACKAGE_MANAGER_DETAILS` | `packageManagerDetails` | `Map<PackageManagerType, MachinePackageManagerDetails>` |

The map key identifies the package manager. The first map stores its state, while the second stores additional machine-specific details.

### Fleet Host Hardware Facts

The following fields represent hardware and host facts:

| Constant | Path | Type |
| --- | --- | --- |
| `SERIAL_NUMBER` | `serialNumber` | `String` |
| `MODEL` | `model` | `String` |
| `MANUFACTURER` | `manufacturer` | `String` |
| `OS_UUID` | `osUuid` | `String` |
| `COMPUTER_NAME` | `computerName` | `String` |

The source comments define these values as facts copied from the registration request and later filled from the Fleet host when blank. `FLEET_HOST_FACTS` contains all five descriptors in a fixed list. A machine missing any of these facts is considered eligible for a Fleet read by the backfill workflow.

```mermaid
flowchart TD
    Registration["Registration Request"] --> MachineFacts["Machine Hardware Facts"]
    FleetHost["Fleet Host"] --> Backfill["Fleet Facts Backfill"]
    Backfill --> MachineFacts
    MachineFacts --> FactCheck["Check FLEET_HOST_FACTS"]
    FactCheck --> Complete["Facts Complete"]
    FactCheck --> Missing["Fact Missing, Read Fleet"]
```

### Directory Summary

Directory fields are intended to be written by an external directory integration only.

| Constant | Path | Type |
| --- | --- | --- |
| `DIRECTORY_SOURCES` | `directorySources` | `List<DirectorySource>` |
| `DIRECTORY_USER_LINK` | `directoryUserLink` | `DirectoryUserLink` |
| `DIRECTORY_USER_IDS` | `directoryUserIds` | `List<String>` |
| `DIRECTORY_USER_NAME` | `directoryUserName` | `String` |

The descriptors do not enforce the integration boundary at runtime. The ownership rule is documented in the source and must be respected by the callers that choose which fields to write.

### Windows Lock State

`LOCK` replaces the complete `DeviceLock` value. The remaining descriptors update individual nested properties under `lock`.

| Constant | Path | Type |
| --- | --- | --- |
| `LOCK` | `lock` | `DeviceLock` |
| `LOCK_REQUEST_ID` | `lock.requestId` | `String` |
| `LOCK_STATE` | `lock.state` | `DeviceLockState` |
| `LOCK_REQUESTED_AT` | `lock.requestedAt` | `Instant` |
| `LOCK_LOCKED_AT` | `lock.lockedAt` | `Instant` |
| `LOCK_FAILED_AT` | `lock.failedAt` | `Instant` |
| `LOCK_ERROR` | `lock.error` | `String` |

The source documents the nested lock fields as valid only while the machine holds a lock. Callers should therefore coordinate their use with the lock lifecycle rather than treating the nested descriptors as unrestricted general-purpose fields.

### Windows Wipe State

`WIPE` replaces the complete `DeviceWipe` value. The nested descriptors update individual properties under `wipe`.

| Constant | Path | Type |
| --- | --- | --- |
| `WIPE` | `wipe` | `DeviceWipe` |
| `WIPE_REQUEST_ID` | `wipe.requestId` | `String` |
| `WIPE_STATE` | `wipe.state` | `DeviceWipeState` |
| `WIPE_REQUESTED_AT` | `wipe.requestedAt` | `Instant` |
| `WIPE_WIPED_AT` | `wipe.wipedAt` | `Instant` |
| `WIPE_FAILED_AT` | `wipe.failedAt` | `Instant` |
| `WIPE_ERROR` | `wipe.error` | `String` |

As with lock state, the source limits nested writes to the period in which the machine holds a wipe operation.

### MDM Enrollment

| Constant | Path | Type |
| --- | --- | --- |
| `MDM_ENROLLMENT` | `mdmEnrollment` | `DeviceMdmEnrollment` |
| `MDM_ENROLLMENT_FLEET_UPDATED_AT` | `mdmEnrollment.fleetUpdatedAt` | `Instant` |

The top-level descriptor replaces the enrollment object. The nested descriptor records the time at which Fleet updated the MDM enrollment information.

### Disk Encryption

| Constant | Path | Type |
| --- | --- | --- |
| `DISK_ENCRYPTION` | `diskEncryption` | `DeviceDiskEncryption` |
| `DISK_ENCRYPTION_BITLOCKER_ON` | `diskEncryption.bitLockerOn` | `Boolean` |
| `DISK_ENCRYPTION_CONVERSION_STATUS` | `diskEncryption.conversionStatus` | `BitLockerConversionStatus` |
| `DISK_ENCRYPTION_REQUIRED` | `diskEncryption.required` | `Boolean` |
| `DISK_ENCRYPTION_ERROR` | `diskEncryption.error` | `String` |
| `DISK_ENCRYPTION_RECOVERY_KEY_STORED` | `diskEncryption.recoveryKeyStored` | `Boolean` |
| `DISK_ENCRYPTION_RECOVERY_KEY_STORED_AT` | `diskEncryption.recoveryKeyStoredAt` | `Instant` |
| `DISK_ENCRYPTION_KEY_PROTECTOR_ID` | `diskEncryption.keyProtectorId` | `String` |
| `DISK_ENCRYPTION_REQUIREMENT_UPDATED_AT` | `diskEncryption.requirementUpdatedAt` | `Instant` |
| `RECOVERY_KEY_LAST_VIEWED_AT` | `diskEncryption.recoveryKeyLastViewedAt` | `Instant` |
| `RECOVERY_KEY_LAST_VIEWED_BY` | `diskEncryption.recoveryKeyLastViewedBy` | `String` |

Disk-encryption nested descriptors use `diskEncryptionOf(machine)`. This helper lazily creates a `DeviceDiskEncryption` object when the machine does not have one, then returns it to the updater. As a result, partial disk-encryption updates can safely initialize the nested object before setting one of its properties.

## Nested Update Behavior

There are two distinct approaches to nested values in the class:

- Lock, wipe, and MDM nested setters call `machine.getLock()`, `machine.getWipe()`, or `machine.getMdmEnrollment()` directly. These paths expect the corresponding parent object to already exist when the nested field is applied.
- Disk-encryption nested setters call `diskEncryptionOf(machine)`, which initializes `DeviceDiskEncryption` if necessary.

This difference is important for update workflows. A caller applying a nested lock, wipe, or MDM descriptor must establish the parent object first, either with the top-level descriptor or through another workflow guarantee. A caller applying a disk-encryption nested descriptor does not need to perform that initialization separately.

```mermaid
flowchart TD
    Descriptor["Nested MachineField"] --> ParentCheck{{"Parent Object Exists?"}}
    ParentCheck -->|"Lock, Wipe, Or MDM"| DirectGetter["Use Existing Parent Getter"]
    ParentCheck -->|"Disk Encryption"| LazyHelper["diskEncryptionOf(machine)"]
    LazyHelper --> Existing["Return Existing Object"]
    LazyHelper --> Create["Create DeviceDiskEncryption"]
    DirectGetter --> NestedSetter["Set Nested Property"]
    Existing --> NestedSetter
    Create --> NestedSetter
```

## Update Flow

A typical partial update uses a descriptor rather than hard-coding a field path and setter in each caller.

```mermaid
sequenceDiagram
    participant Workflow as Machine Update Workflow
    participant Fields as Machine Fields
    participant Field as MachineField
    participant Machine as Machine Document
    participant Store as Mongo Repository
    Workflow->>Fields: Select a descriptor
    Workflow->>Field: Supply typed value
    Field->>Machine: Apply setter or nested updater
    Machine-->>Field: Updated in memory
    Field-->>Workflow: Completed field application
    Workflow->>Store: Persist machine changes
```

The class itself stops at the in-memory update boundary. It does not open a Mongo connection, construct a query, validate authorization, or decide whether an update is allowed.

## Integration And Ownership Rules

The comments in the source establish ownership expectations that are part of the module's contract:

- Hardware facts may originate in registration and may be backfilled from the Fleet host only when blank.
- Directory summary fields are written only by an external directory integration.
- Lock nested fields are written only while the machine holds a lock.
- Wipe nested fields are written only while the machine holds a wipe.

These rules are not encoded as access control in `MachineFields`. They must be enforced by the services, repositories, or event handlers that invoke the descriptors. A descriptor being publicly available means that it is reusable, not that every caller is authorized to modify the field.

## Verification Considerations

The most relevant verification concerns for callers and maintainers are:

1. A descriptor writes the expected persisted path.
2. A value is applied to the intended `Machine` property.
3. Nested updates preserve unrelated fields in the same parent object.
4. Disk-encryption updates initialize the parent object when absent.
5. Round-trip persistence retains the expected values and types.
6. Lifecycle-specific fields are written only by the workflow that owns them.

## Maintenance Guidance

When adding a descriptor:

1. Use the `MachineField<T>` generic type that matches the target setter.
2. Keep the persisted path aligned with the machine document property name.
3. Prefer a method reference for direct `Machine` setters.
4. For nested properties, document and enforce the parent-initialization expectation.
5. Use a helper like `diskEncryptionOf` when a nested update must tolerate a missing parent object.
6. Add or update writer and round-trip tests for both direct and nested updates.
7. Consider the descriptor a public library surface: consumers may depend on its constant name, path, and value type.

Because `MachineFields` is consumed through the `openframe-data-mongo-sync` library, renaming a constant, changing a path, or changing a generic value type can affect machine writers and downstream artifacts. Such changes should be reviewed as compatibility changes rather than as local refactoring.

## Summary

Machine Fields is the central typed registry for partial machine-document updates. It standardizes 62 machine, hardware, directory, operation-state, MDM, package-manager, and disk-encryption fields. Its most important implementation detail is the distinction between direct setters, nested setters that require an existing parent, and disk-encryption setters that lazily initialize their parent object. Persistence and policy remain outside the registry, allowing machine-update workflows to reuse one consistent field vocabulary across services and integrations.
