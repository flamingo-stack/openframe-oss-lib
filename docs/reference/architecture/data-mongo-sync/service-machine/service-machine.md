# Service Machine

The Service Machine module provides the shared vocabulary and update primitives used to manage machine records in the synchronous Mongo data layer. It is intentionally small: one utility compares client-reported agent versions, while the other publishes typed field descriptors for updating `Machine` documents.

The module does not own persistence, request handling, or device policy workflows. Instead, it gives repository and service code stable field paths, type information, and setters for machine-related updates.

## Module Location

- **Source package:** `com.openframe.data.service.machine`
- **Library:** `openframe-data-mongo-sync`
- **Primary model:** `Machine`
- **Core components:** `AgentVersion` and `MachineFields`

## Responsibilities

The Service Machine module has two responsibilities:

1. **Agent version gating:** Determine whether an agent-reported version satisfies a minimum version requirement without relying on lexical string ordering.
2. **Machine field registration:** Describe writable machine fields as `(path, setter)` pairs, including nested operational state such as Windows lock, wipe, MDM enrollment, and disk encryption.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Repository or Service Caller"] --> Version["AgentVersion"]
    Caller --> Fields["MachineFields"]
    Version --> Compare["Numeric dotted version comparison"]
    Fields --> Descriptor["MachineField path and setter"]
    Descriptor --> Machine["Machine aggregate"]
    Machine --> Mongo["Mongo persistence layer"]
```

`AgentVersion` is a stateless decision utility. `MachineFields` is a catalog of descriptors that can be selected by update code and applied to a `Machine` instance through the setter held by each descriptor. The persistence operation itself belongs to the surrounding Mongo repository layer.

## Components

### Agent Version

[Agent Version](agent_version.md) documents the version comparison utility. Its public operation is `isAtLeast(actual, min)`, which:

- rejects a blank actual version;
- treats a blank minimum version as satisfied when the actual version is present;
- compares dotted numeric components from left to right;
- treats missing components as zero;
- ignores a suffix beginning at the first non-digit character in each component;
- treats malformed numeric components as zero.

The comparison is therefore suited to client versions such as `7.3.41` and versions with a trailing channel or build suffix. It is not a general semantic-version parser: qualifiers are ignored rather than ordered.

### Machine Fields

[Machine Fields](machine_fields.md) documents the field catalog. Each constant is a typed `MachineField<T>` containing a persisted path and a setter for `Machine`.

The catalog groups fields into these areas:

- identity and naming, including nickname, display name, hostname, enrollment ID, and user ID;
- lifecycle and connectivity, including status, telemetry, first connection, last-seen, pending, and notification timestamps;
- organization and platform metadata, including organization, device type, operating system, timezone, and agent version;
- package-manager state and package-manager details;
- hardware facts used by Fleet host fact backfill;
- directory integration summaries;
- Windows lock state;
- Windows wipe state;
- MDM enrollment state;
- disk encryption and BitLocker state; and
- the aggregate update timestamp.

## Machine Field Model

A `MachineField<T>` is a small record with two values:

- `path`: the persisted field path, such as `hostname` or `diskEncryption.required`;
- `setter`: a typed `BiConsumer<Machine, T>` that applies a value to a machine.

The static `field` factory creates these descriptors. The design keeps the path used by update or projection code next to the Java setter used to mutate the aggregate, reducing the chance that a persisted path and its setter diverge.

```mermaid
flowchart LR
    Selection["Selected MachineField"] --> Path["Persisted path"]
    Selection --> Setter["Typed Machine setter"]
    Value["Incoming value"] --> Setter
    Setter --> Aggregate["Machine instance"]
    Path --> Update["Mongo update or field mapping"]
```

## Nested State and Initialization

Some descriptors target nested objects rather than direct `Machine` properties. Their setters assume that the corresponding nested object is available. The disk-encryption descriptors are different: they call an internal helper that creates `DeviceDiskEncryption` when it is absent before setting a nested value.

This creates an important behavioral distinction:

- `LOCK_*`, `WIPE_*`, and `MDM_ENROLLMENT_FLEET_UPDATED_AT` directly access their nested object and therefore are intended for contexts where the parent state already exists;
- `DISK_ENCRYPTION_*` descriptors are defensive and initialize disk-encryption state on demand.

The comments in `MachineFields` also document ownership boundaries. Hardware facts can be copied from registration and later filled from Fleet, directory summaries are written only by an external directory integration, and lock or wipe subfields are written only while the machine holds the relevant operation.

## Version Comparison Flow

```mermaid
flowchart TD
    Input["actual and min"] --> ActualCheck{{"Actual has text?"}}
    ActualCheck -->|"No"| Reject["Return false"]
    ActualCheck -->|"Yes"| MinimumCheck{{"Minimum has text?"}}
    MinimumCheck -->|"No"| Accept["Return true"]
    MinimumCheck -->|"Yes"| Split["Split both values on dots"]
    Split --> Parts["Parse each component numerically"]
    Parts --> Suffix["Ignore non-digit suffixes"]
    Suffix --> Compare["Compare through longest component list"]
    Compare --> Result["Return comparison at least zero"]
```

For example, a present actual version is considered sufficient when the minimum is blank. For nonblank values, `7.3.10` is lower than `7.3.41`, while `7.3.41-agent` compares as `7.3.41` because the suffix is ignored. Missing components contribute zero, so `7.3` compares equal to `7.3.0`.

## Field Groups

### Identity and Lifecycle

The direct fields cover user-facing names, host identity, enrollment, organization assignment, connection history, status, telemetry, and timestamps. The `AGENT_VERSION` and `AGENT_VERSION_KEY` fields allow the stored record to retain both the reported version and a sortable or derived key.

### Platform and Package Management

`OS_TYPE`, `OS_VERSION`, and `OS_BUILD` describe the operating system. `PACKAGE_MANAGERS` stores manager state keyed by `PackageManagerType`, while `PACKAGE_MANAGER_DETAILS` stores manager-specific details. These fields support RMM and software-management workflows without making those workflows part of this module.

### Hardware Fact Backfill

The hardware fields are `SERIAL_NUMBER`, `MODEL`, `MANUFACTURER`, `OS_UUID`, and `COMPUTER_NAME`. The `FLEET_HOST_FACTS` list is the module's explicit grouping of those fields. It is intended for code that identifies missing host facts and performs a Fleet read to fill them.

### Directory Integration

Directory-related fields store source summaries, a linked directory user, directory user identifiers, and a directory user name. The source comments establish that this group is written by an external directory integration rather than ordinary machine registration.

### Windows Lock and Wipe

Lock and wipe each expose both the complete nested object and individual nested paths. Each operation records a request identifier, state, request time, completion time, failure time, and error text. The dotted paths make it possible for update code to target one status property without replacing the entire operation object.

### MDM and Disk Encryption

MDM enrollment stores the complete enrollment object and a Fleet update timestamp. Disk encryption stores the complete encryption object plus BitLocker status, conversion status, whether encryption is required, errors, recovery-key storage metadata, the key protector identifier, requirement-update time, and recovery-key access audit fields.

### Aggregate Timestamp

`UPDATED_AT` provides a common final field for recording the time at which the machine record was changed.

## Update and Persistence Boundaries

The module supplies descriptors; it does not define when an update should occur. Callers remain responsible for:

1. choosing the correct descriptor;
2. validating the incoming value and operation context;
3. ensuring nested state exists where the descriptor requires it;
4. applying the setter to an in-memory `Machine` when needed; and
5. translating `path` into the surrounding Mongo update or projection mechanism.

This separation allows repository implementations to share a consistent field vocabulary while keeping transaction, authorization, tenant isolation, and retry behavior in their respective layers.

## Operational Considerations

- Treat agent versions as client-reported input. Blank or malformed values do not satisfy a nonblank minimum.
- Do not use `AgentVersion` as a full semantic-version precedence engine because suffixes are intentionally ignored.
- Preserve the distinction between direct and dotted field paths when building partial updates.
- Respect the ownership comments on hardware, directory, lock, and wipe fields to avoid overwriting integration-owned state.
- Use the disk-encryption descriptors when the nested object may be absent; they initialize it safely.
- Keep the persisted path and setter paired through `MachineField` rather than duplicating string paths in callers.

## Related Documentation

- [Agent Version](agent_version.md)
- [Machine Fields](machine_fields.md)

## Source Scope

This documentation is based on the two core components in `openframe-data-mongo-sync/src/main/java/com/openframe/data/service/machine`: `AgentVersion` and `MachineFields`. Supporting model types and persistence implementations are owned by the surrounding data and repository modules in the module tree.
