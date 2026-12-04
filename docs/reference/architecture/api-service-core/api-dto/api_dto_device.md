# Api Dto Device

The Api Dto Device module defines the device-oriented request objects used by the API service layer. It groups three immutable-in-intent, mutable-at-runtime data-transfer shapes for device discovery, device-log searches, and Windows-device wipe requests.

The module is deliberately thin: it does not query persistence, perform authorization, execute a wipe, or interpret device state. Instead, it supplies typed input values to API controllers and data fetchers, where validation, filtering, and command execution occur.

## Module Scope

Api Dto Device belongs to the API Service Core artifact and uses the `com.openframe.api.dto.device` package. Its classes are ordinary Lombok-backed Java DTOs with:

- A no-argument constructor for framework binding.
- An all-argument constructor for direct construction.
- A builder for readable programmatic construction.
- Getters, setters, `equals`, `hashCode`, and `toString` through Lombok `@Data`.

The DTOs are input models rather than domain entities. They reference device-domain enums and value types, but they do not own or transform those types.

## Architecture Overview

```mermaid
flowchart LR
    Client["API Client"] --> ApiBinding["API Binding Layer"]
    ApiBinding --> DeviceFilter["DeviceFilterInput"]
    ApiBinding --> LogFilter["DeviceLogFilterInput"]
    ApiBinding --> WipeInput["WipeWindowsDeviceInput"]
    DeviceFilter --> DeviceQuery["Device Query or Data Fetcher"]
    LogFilter --> LogQuery["Device Log Query"]
    WipeInput --> WipeCommand["Device Wipe Command"]
    DeviceQuery --> DeviceDomain["Device Domain Types"]
    LogQuery --> LogDomain["Device Log Types"]
    WipeCommand --> DeviceService["Device Service"]
```

At the API boundary, request data is bound into one of the DTOs. The downstream API component then decides how to apply the values. This separation keeps transport shape definitions independent from query implementation and operational side effects.

## Component Relationships

```mermaid
classDiagram
    class DeviceFilterInput {
        +List~DeviceStatus~ statuses
        +List~TelemetryStatus~ connectivity
        +Boolean clientOutdated
        +List~DeviceType~ deviceTypes
        +List~OsType~ osTypes
        +List~String~ organizationIds
        +List~String~ tagKeys
        +List~String~ tagValues
        +List~DirectorySource~ directorySources
        +List~DirectoryUserLink~ userLinks
        +List~String~ mdmStates
        +List~String~ diskEncryptionStates
    }
    class DeviceLogFilterInput {
        +List~DeviceLogLevel~ levels
        +List~String~ contains
        +List~String~ excludes
        +Instant from
        +Instant to
    }
    class WipeWindowsDeviceInput {
        +String machineId
        +String confirmation
    }
    class DeviceDomainTypes {
        DeviceStatus
        DeviceType
        TelemetryStatus
        DirectorySource
        DirectoryUserLink
        OsType
    }
    class DeviceLogLevel {
        Device log severity enum
    }
    DeviceFilterInput --> DeviceDomainTypes : references
    DeviceLogFilterInput --> DeviceLogLevel : references
```

`DeviceLogLevel` is defined in the API library, while the device and operating-system types used by `DeviceFilterInput` come from the data/document model libraries. The DTO module therefore acts as an API-facing composition point across those shared types.

## Device Filter Input

`DeviceFilterInput` represents optional criteria for narrowing a device collection. Every property is nullable because callers may provide any subset of criteria. A missing property should be treated by the consuming query as “do not filter by this dimension,” rather than as an empty or negative criterion unless the consumer explicitly defines different semantics.

| Property | Type | Purpose |
| --- | --- | --- |
| `statuses` | `List<DeviceStatus>` | Selects devices by lifecycle or operational status. |
| `connectivity` | `List<TelemetryStatus>` | Selects devices by telemetry or connectivity state. |
| `clientOutdated` | `Boolean` | Filters according to whether the client is outdated. |
| `deviceTypes` | `List<DeviceType>` | Selects one or more device categories. |
| `osTypes` | `List<OsType>` | Selects devices by operating-system type. |
| `organizationIds` | `List<String>` | Restricts results to organization identifiers. |
| `tagKeys` | `List<String>` | Filters using device tag keys. |
| `tagValues` | `List<String>` | Filters using device tag values. |
| `directorySources` | `List<DirectorySource>` | Filters by directory-origin metadata. |
| `userLinks` | `List<DirectoryUserLink>` | Filters by directory-user association state. |
| `mdmStates` | `List<String>` | Filters by mobile-device-management state. |
| `diskEncryptionStates` | `List<String>` | Filters by disk-encryption state. |

The class does not enforce relationships between `tagKeys` and `tagValues`, normalize identifiers, or validate whether enum combinations are meaningful. Those concerns belong to the API or data-access layer that consumes the object.

### Device Filter Construction

```java
DeviceFilterInput filter = DeviceFilterInput.builder()
    .organizationIds(List.of("organization-id"))
    .clientOutdated(Boolean.FALSE)
    .tagKeys(List.of("environment"))
    .tagValues(List.of("production"))
    .build();
```

The builder is generated by Lombok. The example shows the intended construction style; the DTO itself does not provide a factory method or a predefined filter policy.

## Device Log Filter Input

`DeviceLogFilterInput` describes a bounded text-and-time search over device logs. It combines severity selection, inclusion terms, exclusion terms, and an optional time window.

| Property | Type | Constraints And Meaning |
| --- | --- | --- |
| `levels` | `List<DeviceLogLevel>` | Optional log-level selection. |
| `contains` | `List<String>` | At most five terms, each at most 256 characters. Matching terms are included by the consuming query. |
| `excludes` | `List<String>` | At most five terms, each at most 256 characters. Matching terms are excluded by the consuming query. |
| `from` | `Instant` | Optional lower time boundary. |
| `to` | `Instant` | Optional upper time boundary. |

The Jakarta Validation annotations are placed on both the collections and their string elements. Consequently, a request can fail validation when it has too many terms or when an individual term is too long. The DTO does not itself verify that `from` precedes `to`, define timezone conversion, or specify whether the boundaries are inclusive.

```json
{
  "levels": ["ERROR", "WARN"],
  "contains": ["connection", "timeout"],
  "excludes": ["health-check"],
  "from": "2026-01-01T00:00:00Z",
  "to": "2026-01-31T23:59:59Z"
}
```

The accepted `levels` values are defined by `DeviceLogLevel`; clients should use the schema or API contract generated by the consuming service rather than assuming values from this DTO class.

## Wipe Windows Device Input

`WipeWindowsDeviceInput` is the command input for a Windows-device wipe operation. It contains two required strings:

| Property | Type | Constraint | Purpose |
| --- | --- | --- | --- |
| `machineId` | `String` | `@NotBlank` | Identifies the target machine. |
| `confirmation` | `String` | `@NotBlank` | Carries the caller’s required confirmation value. |

`@NotBlank` rejects `null`, an empty string, and whitespace-only input. The DTO does not compare the confirmation value with a server-side phrase, verify that the machine is Windows-based, check caller permissions, or initiate the wipe. Those checks must be performed before the destructive operation is dispatched.

```java
WipeWindowsDeviceInput input = WipeWindowsDeviceInput.builder()
    .machineId("machine-123")
    .confirmation("WIPE")
    .build();
```

## Request Processing Flow

```mermaid
flowchart TD
    Start["Incoming API Request"] --> Bind["Bind Request Fields"]
    Bind --> Select["Select Device DTO"]
    Select --> Validate["Run Jakarta Validation"]
    Validate --> Valid{{"Input valid?"}}
    Valid -->|"No"| Reject["Return Validation Error"]
    Valid -->|"Yes"| Dispatch["Dispatch to API Consumer"]
    Dispatch --> FilterQuery["Build Device or Log Query"]
    Dispatch --> WipeCheck["Run Authorization and Wipe Checks"]
    WipeCheck --> Execute["Execute Wipe Workflow"]
```

The DTO layer participates in binding and validation only. It should not be interpreted as a guarantee that a request is safe or semantically complete: domain validation and authorization remain downstream responsibilities.

## Data Flow By Use Case

### Device Discovery And Filtering

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Binding as API Binding
    participant Filter as DeviceFilterInput
    participant Query as Device Query
    participant Store as Device Store
    Client->>Binding: Submit device filter criteria
    Binding->>Filter: Bind enum and scalar values
    Binding->>Query: Pass validated filter
    Query->>Store: Apply supported criteria
    Store-->>Query: Return matching devices
    Query-->>Client: Return device results
```

The filter is a transport object. The query implementation determines how lists are combined, how null values are handled, and whether unsupported combinations are rejected.

### Device Log Search

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Binding as API Binding
    participant Filter as DeviceLogFilterInput
    participant Logs as Log Query
    Client->>Binding: Submit log search
    Binding->>Filter: Bind levels, terms, and Instants
    Binding->>Binding: Enforce term count and length limits
    Binding->>Logs: Pass validated time and text filters
    Logs-->>Client: Return filtered log entries
```

### Windows Device Wipe

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Binding as API Binding
    participant Input as WipeWindowsDeviceInput
    participant Security as Authorization and Confirmation Checks
    participant Service as Wipe Service
    Client->>Binding: Submit machine ID and confirmation
    Binding->>Input: Bind required fields
    Binding->>Security: Pass non-blank input
    Security->>Service: Approve a valid wipe request
    Service-->>Client: Return operation result
```

The confirmation string is not validated beyond non-blank content in this module. A security-sensitive consumer must perform the actual confirmation comparison and authorization checks.

## Validation And Error Boundaries

Validation responsibility is split into three levels:

1. **Binding validation:** Framework binding converts request values into Java fields and enum values. Conversion failures are handled by the API boundary.
2. **Declarative DTO validation:** `DeviceLogFilterInput` limits term collections to five entries and each term to 256 characters. `WipeWindowsDeviceInput` requires both strings to be non-blank.
3. **Domain validation:** Consumers must validate time-range ordering, filter compatibility, organization access, machine ownership, platform eligibility, confirmation correctness, and authorization.

`DeviceFilterInput` has no Jakarta Validation annotations. Its fields are therefore syntactically permissive, and its consumer controls semantic interpretation.

## Dependencies And Integration

The module integrates with the following shared types:

- `DeviceStatus`, `DeviceType`, `TelemetryStatus`, `DirectorySource`, and `DirectoryUserLink` from the device document model.
- `OsType` from the RMM script model.
- `DeviceLogLevel` from the API library.
- `List` from the Java standard library and `Instant` from `java.time`.
- Lombok annotations for generated DTO mechanics.
- Jakarta Validation annotations for request constraints.

The module is packaged in `com.openframe.oss:openframe-api-service-core` version `7.3.41` according to the repository ecosystem metadata. The surrounding API service core contains the controllers, data fetchers, and services that give these input shapes operational meaning.

## Source Files

- [`DeviceFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceFilterInput.java)
- [`DeviceLogFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/DeviceLogFilterInput.java)
- [`WipeWindowsDeviceInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/WipeWindowsDeviceInput.java)

## Testing Considerations

The code graph identifies device-related API tests that import these DTOs, including device data-fetcher, device-wipe, vulnerability, mapper, and GraphQL exception-handler tests. Useful coverage should verify:

- Each optional `DeviceFilterInput` field can be bound independently.
- Multiple filter lists preserve enum and identifier values.
- `contains` and `excludes` reject a sixth term and terms longer than 256 characters.
- `from` and `to` bind as UTC-capable `Instant` values.
- Blank or missing `machineId` and `confirmation` fail validation.
- Domain-level checks reject invalid time ranges, unauthorized organizations, invalid confirmations, and non-eligible wipe targets.

These tests should assert behavior at the API boundary and consumer layers rather than adding business logic to the DTOs.

## Design Summary

Api Dto Device provides a stable, typed boundary between API requests and device-related application logic. `DeviceFilterInput` supports broad device discovery criteria, `DeviceLogFilterInput` constrains log-search terms and carries an optional time window, and `WipeWindowsDeviceInput` carries the minimum required fields for a destructive Windows-device command. Lombok keeps the classes lightweight, while Jakarta Validation supplies only the constraints that can be expressed safely at the transport boundary.