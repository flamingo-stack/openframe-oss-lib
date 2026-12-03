# Api Dto Device

The Api Dto Device module defines the request objects used by the API service to query devices, filter device logs, and request a Windows device wipe. The classes are transport-layer data structures: they describe client-supplied input, apply boundary validation where appropriate, and leave device lookup and command execution to the API service layer.

The module is part of the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` version `7.3.41` in this repository's current ecosystem metadata.

## Module Scope

Api Dto Device contains three Lombok-backed Java DTOs in the `com.openframe.api.dto.device` package:

| DTO | Role | Primary consumers |
| --- | --- | --- |
| [`DeviceFilterInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceFilterInput.java) | Composes optional device inventory and state filters. | Device search and listing operations |
| [`DeviceLogFilterInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceLogFilterInput.java) | Constrains device-log queries by level, terms, and time range. | Device log retrieval operations |
| [`WipeWindowsDeviceInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/WipeWindowsDeviceInput.java) | Carries the machine identifier and explicit confirmation for a Windows wipe request. | Device wipe mutation or command flow |

The module does not contain persistence, filtering algorithms, authorization decisions, or wipe execution logic. Those responsibilities remain with the API controllers, data fetchers, services, and device-management components that accept these inputs.

## Architecture Overview

The DTOs sit at the API boundary. GraphQL or other API adapters deserialize client input into these objects, after which downstream application code translates the fields into repository queries, log searches, or device actions.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Boundary"]
    Boundary --> DeviceFilter["DeviceFilterInput"]
    Boundary --> LogFilter["DeviceLogFilterInput"]
    Boundary --> WipeInput["WipeWindowsDeviceInput"]
    DeviceFilter --> DeviceQuery["Device Query and Listing"]
    LogFilter --> LogQuery["Device Log Query"]
    WipeInput --> WipeFlow["Windows Device Wipe Flow"]
    DeviceQuery --> DeviceData["Device Data and Repository Layer"]
    LogQuery --> LogData["Log Data Layer"]
    WipeFlow --> DeviceCommand["Device Command or Delivery Layer"]
```

## Data Flow

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant API as "API Boundary"
    participant Validator as "Validation and Binding"
    participant Handler as "Device Handler"
    participant Backend as "Device or Log Backend"

    Client->>API: Submit device query or action input
    API->>Validator: Bind request fields to DTO
    Validator->>Handler: Provide typed input
    alt Device or log search
        Handler->>Backend: Translate filters into a query
        Backend-->>Handler: Return matching records
    else Windows device wipe
        Handler->>Backend: Validate and dispatch wipe request
        Backend-->>Handler: Return dispatch result
    end
    Handler-->>API: Return operation result
    API-->>Client: Return response
```

## Device Filter Input

`DeviceFilterInput` is a nullable, composable filter object for device inventory queries. Its fields are collections where a caller may provide multiple acceptable values, or `null` when a criterion should not restrict the query.

| Field | Type | Meaning |
| --- | --- | --- |
| `statuses` | `List<DeviceStatus>` | Filters by device lifecycle or availability status. The enum is supplied by the device document model. |
| `connectivity` | `List<TelemetryStatus>` | Filters by telemetry connectivity state. |
| `clientOutdated` | `Boolean` | Selects devices according to whether their client is outdated. |
| `deviceTypes` | `List<DeviceType>` | Filters by device category or type. |
| `osTypes` | `List<OsType>` | Filters by operating-system type. |
| `organizationIds` | `List<String>` | Restricts results to organizations identified by their IDs. |
| `tagKeys` | `List<String>` | Filters on device tag keys. |
| `tagValues` | `List<String>` | Filters on device tag values. |
| `directorySources` | `List<DirectorySource>` | Filters by directory or identity source. |
| `userLinks` | `List<DirectoryUserLink>` | Filters by directory-user association. |
| `mdmStates` | `List<String>` | Filters by mobile-device-management state. |
| `diskEncryptionStates` | `List<String>` | Filters by disk-encryption state. |

### Filter Semantics

The DTO itself does not define whether multiple values are combined with OR, AND, or backend-specific matching rules. That interpretation belongs to the receiving query implementation. Callers should therefore treat each field as an optional criterion and rely on the API operation's documented query semantics for combination behavior.

The use of domain enums for status, connectivity, type, operating system, directory source, and user links provides a typed boundary for those dimensions. The MDM and disk-encryption fields remain strings, allowing the API to represent provider-specific or evolving state values without changing this DTO.

## Device Log Filter Input

`DeviceLogFilterInput` provides the search constraints for device logs:

- `levels` accepts a list of `DeviceLogLevel` values.
- `contains` accepts up to five terms, with each term limited to 256 characters.
- `excludes` accepts up to five terms, with each term limited to 256 characters.
- `from` and `to` define optional `Instant` boundaries for the requested time range.

The collection and element constraints are expressed with Jakarta Validation annotations. A request containing more than five inclusion or exclusion terms, or a term longer than 256 characters, should fail boundary validation before the log backend is queried. The DTO does not enforce that `from` precedes `to`; that consistency check, along with timezone and inclusivity semantics, belongs to the log-query layer.

```mermaid
flowchart TD
    LogRequest["Device Log Request"] --> LevelFilter["Optional Log Levels"]
    LogRequest --> TextFilter["Contains and Excludes"]
    LogRequest --> TimeFilter["From and To Instants"]
    TextFilter --> CountCheck{{"At most 5 terms each"}}
    TextFilter --> LengthCheck{{"At most 256 characters per term"}}
    LevelFilter --> LogQuery["Log Query"]
    CountCheck --> LogQuery
    LengthCheck --> LogQuery
    TimeFilter --> RangeCheck["Backend Time Range Validation"]
    RangeCheck --> LogQuery
```

## Wipe Windows Device Input

`WipeWindowsDeviceInput` carries the minimum information required to request a Windows-device wipe:

| Field | Type | Validation | Purpose |
| --- | --- | --- | --- |
| `machineId` | `String` | `@NotBlank` | Identifies the machine on which the wipe is requested. |
| `confirmation` | `String` | `@NotBlank` | Captures the caller's explicit confirmation value. |

`@NotBlank` rejects `null`, empty, and whitespace-only values. It does not establish the accepted confirmation text, authorization policy, device ownership, or whether the machine is actually running Windows. Those checks must be implemented by the operation that processes the request.

Because a wipe is destructive, handlers should validate the authenticated principal and tenant context, resolve the machine identifier, verify the confirmation contract, and only then dispatch the operation.

```mermaid
flowchart TD
    WipeRequest["WipeWindowsDeviceInput"] --> RequiredCheck{{"Machine ID and confirmation present"}}
    RequiredCheck -->|"No"| Reject["Reject Request"]
    RequiredCheck -->|"Yes"| AuthCheck["Authorize Caller and Tenant"]
    AuthCheck -->|"No"| Reject
    AuthCheck -->|"Yes"| MachineCheck["Resolve Windows Machine"]
    MachineCheck -->|"No"| Reject
    MachineCheck -->|"Yes"| Dispatch["Dispatch Wipe Operation"]
```

## Construction and Serialization

All three DTOs use Lombok annotations:

- `@Data` supplies accessors and standard object methods.
- `@Builder` supports programmatic construction in tests and application code.
- `@NoArgsConstructor` supports framework binding.
- `@AllArgsConstructor` supports complete object construction.

These annotations make the classes mutable Java beans suitable for API argument binding. They do not add validation or business behavior beyond the explicit Jakarta Validation annotations on `DeviceLogFilterInput` and `WipeWindowsDeviceInput`.

## Operational Considerations

### Validation Boundary

Validation is uneven by design. Log search terms and wipe identifiers have explicit bean-validation constraints, while device filter fields rely primarily on their declared types. Downstream handlers should still validate unknown, contradictory, or unsupported combinations before issuing backend requests.

### Time Handling

`DeviceLogFilterInput` uses `Instant`, which represents an absolute point in time and avoids an implicit local timezone. Query implementations should document whether `from` and `to` are inclusive and should reject or normalize an invalid range consistently.

### Compatibility

These DTOs are part of the public API-service library surface and can be consumed by applications such as OpenFrame OSS Tenant. Changes to field names, field types, enum dependencies, validation limits, or confirmation behavior can affect generated API schemas and downstream clients. Prefer additive changes and coordinate breaking changes with consumers.

## Related Runtime Components

The module is consumed by the broader API-service runtime rather than executing independently. In the supplied module tree, the closest integration points are the API controllers, device and device-log data fetchers, RMM data fetchers, and data loaders in `openframe-api-service-core`. This page intentionally does not link to their documentation because separate documentation files were not generated or verified in this run.

## Source Files

- [DeviceFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceFilterInput.java)
- [DeviceLogFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceLogFilterInput.java)
- [WipeWindowsDeviceInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/WipeWindowsDeviceInput.java)
