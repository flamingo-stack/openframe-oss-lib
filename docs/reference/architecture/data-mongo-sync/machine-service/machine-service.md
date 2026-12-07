# Machine Service

The Machine Service module provides small, shared building blocks for machine-related persistence and compatibility logic in the Mongo-backed data layer. It contains:

- `AgentVersion`, a utility for deciding whether a reported agent version meets a minimum version.
- `MachineFields`, a central catalog of machine properties that maps persisted field names to `Machine` setters.

The module is intentionally focused. It does not expose HTTP endpoints, perform database queries, or orchestrate machine lifecycle operations itself. Its types are consumed by higher-level repositories and services that need consistent field updates or agent-version checks.

## Architecture Overview

Machine Service sits between the machine document model and higher-level persistence or business logic. `MachineFields` supplies typed field metadata and mutation functions, while `AgentVersion` supplies a stateless comparison operation.

```mermaid
flowchart LR
    Caller["Repository or Service"] --> Fields["MachineFields field catalog"]
    Fields --> Descriptor["MachineField path and setter"]
    Descriptor --> Machine["Machine document"]
    Caller --> Version["AgentVersion.isAtLeast"]
    Version --> Decision["Version compatibility decision"]
```

The module is located in the `openframe-data-mongo-sync` artifact under the `com.openframe.data.service.machine` package. It therefore belongs to the synchronous Mongo data-access portion of OpenFrame OSS rather than to an API or transport layer.

## Components

### Agent Version

`AgentVersion` is a non-instantiable utility class with one public operation:

```java
public static boolean isAtLeast(String actual, String min)
```

Its behavior is:

1. A blank or missing actual version returns `false`.
2. A blank or missing minimum version returns `true`, provided the actual version is non-blank.
3. Otherwise, both versions are split on periods and compared numerically, segment by segment.
4. Missing segments are treated as zero.
5. A non-numeric suffix in a segment is ignored after the numeric prefix. For example, a segment such as `12-beta` contributes `12`.
6. A segment with no parseable numeric prefix contributes zero.
7. The method returns `true` when the actual version is equal to or greater than the minimum version.

The comparison is not a general semantic-version parser. It does not model prerelease precedence, build metadata, or other semantic-version rules. It implements the format expected from an OpenFrame client: dotted numeric values with an optional suffix after a number.

```mermaid
flowchart TD
    Start["Actual and minimum versions"] --> ActualCheck{"Actual version has text?"}
    ActualCheck -->|"No"| FalseResult["Return false"]
    ActualCheck -->|"Yes"| MinimumCheck{"Minimum version has text?"}
    MinimumCheck -->|"No"| TrueResult["Return true"]
    MinimumCheck -->|"Yes"| Split["Split versions into dotted parts"]
    Split --> Compare["Compare numeric prefixes"]
    Compare --> Result["Return actual greater than or equal to minimum"]
```

#### Comparison Examples

| Actual | Minimum | Result | Reason |
| --- | --- | --- | --- |
| `2.4.1` | `2.4.0` | `true` | The final numeric segment is greater. |
| `2.4` | `2.4.0` | `true` | The missing actual segment is treated as zero. |
| `2.4.0-beta` | `2.4.0` | `true` | The suffix is ignored and both numeric values are equal. |
| `2.3.9` | `2.4` | `false` | The second segment is lower. |
| blank | `1.0` | `false` | An actual version is required. |
| `1.0` | blank | `true` | No minimum imposes a threshold. |

### Machine Fields

`MachineFields` is a non-instantiable catalog of `MachineField<T>` constants. Each constant contains:

- The persisted property path used by higher-level update logic.
- A typed setter reference targeting the corresponding property on `Machine`.

The `MachineField<T>` record is the small descriptor abstraction used by the catalog. Its generic type preserves the value type expected by the setter, while its path identifies the machine property.

The catalog does not itself read or write MongoDB. It centralizes field names and setters so update code can avoid duplicating string paths and setter wiring.

## Field Catalog

### Identity and Presentation Fields

| Constant | Path | Value type |
| --- | --- | --- |
| `NICKNAME` | `nickname` | `String` |
| `DISPLAY_NAME` | `displayName` | `String` |
| `HOSTNAME` | `hostname` | `String` |
| `COMPUTER_NAME` | `computerName` | `String` |
| `SERIAL_NUMBER` | `serialNumber` | `String` |
| `MODEL` | `model` | `String` |
| `MANUFACTURER` | `manufacturer` | `String` |
| `OS_UUID` | `osUuid` | `String` |

### Connectivity, Status, and Ownership Fields

| Constant | Path | Value type |
| --- | --- | --- |
| `STATUS` | `status` | `DeviceStatus` |
| `TELEMETRY_STATUS` | `telemetryStatus` | `TelemetryStatus` |
| `FIRST_CONNECTED_AT` | `firstConnectedAt` | `Instant` |
| `LAST_SEEN` | `lastSeen` | `Instant` |
| `ORGANIZATION_ASSIGNED_AT` | `organizationAssignedAt` | `Instant` |
| `ORGANIZATION_ID` | `organizationId` | `String` |
| `USER_ID` | `userId` | `String` |
| `ENROLLMENT_ID` | `enrollmentId` | `String` |
| `TIMEZONE` | `timezone` | `String` |
| `PENDING_SINCE` | `pendingSince` | `Instant` |
| `STUCK_NOTIFIED_AT` | `stuckNotifiedAt` | `Instant` |

### Agent and Operating-System Fields

| Constant | Path | Value type |
| --- | --- | --- |
| `AGENT_VERSION` | `agentVersion` | `String` |
| `AGENT_VERSION_KEY` | `agentVersionKey` | `Long` |
| `TYPE` | `type` | `DeviceType` |
| `OS_TYPE` | `osType` | `OsType` |
| `OS_VERSION` | `osVersion` | `String` |
| `OS_BUILD` | `osBuild` | `String` |
| `WITHHELD_TOOL_AGENTS` | `withheldToolAgents` | `Set<String>` |
| `PACKAGE_MANAGERS` | `packageManagers` | `Map<PackageManagerType, PackageManagerState>` |

### Directory and Audit Fields

| Constant | Path | Value type |
| --- | --- | --- |
| `DIRECTORY_SOURCES` | `directorySources` | `List<DirectorySource>` |
| `DIRECTORY_USER_LINK` | `directoryUserLink` | `DirectoryUserLink` |
| `DIRECTORY_USER_IDS` | `directoryUserIds` | `List<String>` |
| `DIRECTORY_USER_NAME` | `directoryUserName` | `String` |
| `FETCHED_LOG_KEY_CREATED_AT` | `fetchedLogKeyCreatedAt` | `Instant` |
| `UPDATED_AT` | `updatedAt` | `Instant` |

## Fleet Host Fact Backfill

`FLEET_HOST_FACTS` is an immutable ordered list containing these five field descriptors:

1. `SERIAL_NUMBER`
2. `MODEL`
3. `MANUFACTURER`
4. `OS_UUID`
5. `COMPUTER_NAME`

The source comment identifies these as hardware facts. They are copied from the registration request and can later be filled from the Fleet host when still blank. The same list defines which facts a backfill process checks when determining whether a machine needs a Fleet read.

```mermaid
flowchart TD
    Registration["Registration request"] --> MachineRecord["Machine document"]
    MachineRecord --> MissingFacts{"Any Fleet host fact blank?"}
    MissingFacts -->|"Yes"| FleetRead["Read Fleet host facts"]
    FleetRead --> Backfill["Fill missing hardware fields"]
    MissingFacts -->|"No"| Complete["No hardware backfill needed"]
```

`FLEET_HOST_FACTS` is a grouping of descriptors, not a separate persistence operation. The caller remains responsible for deciding how to detect blank values and how to obtain or save Fleet data.

## Data Flow

A typical higher-level update path can use the module as follows:

```mermaid
sequenceDiagram
    participant Caller as "Update Logic"
    participant Catalog as "MachineFields"
    participant Descriptor as "MachineField"
    participant Machine as "Machine document"

    Caller->>Catalog: Select field descriptor
    Catalog-->>Caller: Path and typed setter
    Caller->>Descriptor: Apply value through setter
    Descriptor->>Machine: Invoke Machine setter
    Machine-->>Caller: Updated in-memory document
    Caller->>Caller: Persist through repository layer
```

This separation keeps the field catalog independent from the persistence mechanism. A repository may use the path for a database update, the setter for an in-memory update, or both, while the `MachineFields` definitions remain the single source of field-to-setter mapping.

## Integration Boundaries

Machine Service depends on the following model concepts:

- `Machine` as the target document type.
- Device enums and value types such as `DeviceStatus`, `DeviceType`, and `TelemetryStatus`.
- Directory models such as `DirectorySource` and `DirectoryUserLink`.
- Package-manager models such as `PackageManagerType` and `PackageManagerState`.
- RMM operating-system type `OsType`.
- Spring's `StringUtils.hasText` for blank-value handling in `AgentVersion`.

The module does not define those models and does not own their persistence. It only references their types while defining compatibility logic and field descriptors.

## Operational Guidance

- Use `AgentVersion.isAtLeast` when evaluating the client-reported version format supported by this module.
- Treat a missing actual version as incompatible with every explicit minimum version.
- Treat a missing minimum as no minimum only when an actual version is present.
- Prefer the constants in `MachineFields` over repeating machine property strings in update logic.
- Use `FLEET_HOST_FACTS` when implementing checks for incomplete hardware facts so the check stays aligned with the catalog.
- Preserve the typed value associated with each `MachineField` when adding or changing update paths.
- Remember that `MachineFields` provides metadata and setters; repositories and services still own validation, authorization, persistence, and transaction behavior.

## Source Files

- [`AgentVersion.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/machine/AgentVersion.java)
- [`MachineFields.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/service/machine/MachineFields.java)
