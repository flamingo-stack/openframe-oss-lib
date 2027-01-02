# Api Dto Device

## Overview

The Api Dto Device module defines the request-side data transfer objects used to filter devices and device log records in the OpenFrame API service. It contains two Lombok-backed Java input models in the `com.openframe.api.dto.device` package:

- `DeviceFilterInput` expresses device inventory and management-state filters.
- `DeviceLogFilterInput` expresses log severity, text inclusion and exclusion, and time-range filters.

The module is intentionally limited to transport-layer models. It does not query storage, enforce tenant access, load related entities, or execute device and log operations. Those responsibilities remain with API data fetchers, security instrumentation, data loaders, and repository or service layers.

## Module Location

The source files are located under `openframe-api-service-core/src/main/java/com/openframe/api/dto/device/`:

| Class | Responsibility |
| --- | --- |
| `DeviceFilterInput` | Carries optional criteria for selecting devices. |
| `DeviceLogFilterInput` | Carries optional criteria for selecting device log entries. |

Both classes use Lombok `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`. This provides mutable properties, generated accessors, builder construction, and both no-argument and all-argument constructors for framework binding and application code.

## Architecture Overview

Api Dto Device sits between an API boundary and the application components that interpret filter criteria. A controller or GraphQL data fetcher binds incoming request fields into one of these DTOs, then passes the populated object to application logic. The downstream logic translates the values into repository queries or other device and log operations.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Boundary"]
    Boundary --> DeviceInput["DeviceFilterInput"]
    Boundary --> LogInput["DeviceLogFilterInput"]
    DeviceInput --> DeviceFetcher["Device Data Fetching"]
    LogInput --> LogFetcher["Device Log Data Fetching"]
    DeviceFetcher --> DeviceQuery["Device Query And Access Logic"]
    LogFetcher --> LogQuery["Log Query And Access Logic"]
    DeviceQuery --> DeviceStore["Device Data Sources"]
    LogQuery --> LogStore["Log Data Sources"]
```

The DTOs do not define a new persistence abstraction. Their enum fields reuse device-domain and operating-system types, while their text and temporal fields use standard Java collection and time types.

## Component Responsibilities

### Device Filter Input

`DeviceFilterInput` is a composite filter for device inventory and device-management views. Every field is optional at the Java model level, allowing callers to submit only the criteria they need. Lists support multi-value selection, such as requesting devices in several states or organizations.

| Field | Type | Meaning |
| --- | --- | --- |
| `statuses` | `List<DeviceStatus>` | Restricts results to one or more device lifecycle or operational statuses. |
| `connectivity` | `List<TelemetryStatus>` | Restricts results by telemetry or connectivity state. |
| `clientOutdated` | `Boolean` | Selects devices according to whether their client is outdated. |
| `deviceTypes` | `List<DeviceType>` | Restricts results to selected device categories. |
| `osTypes` | `List<OsType>` | Restricts results to selected operating-system types. |
| `organizationIds` | `List<String>` | Restricts results to selected organization identifiers. |
| `tagKeys` | `List<String>` | Restricts results by tag keys. |
| `tagValues` | `List<String>` | Restricts results by tag values. |
| `directorySources` | `List<DirectorySource>` | Restricts results by the directory source associated with a device or user relationship. |
| `userLinks` | `List<DirectoryUserLink>` | Restricts results by directory-user linkage state or type. |
| `mdmStatuses` | `List<DeviceMdmStatus>` | Restricts results by mobile-device-management status. |
| `diskEncryptionStates` | `List<DiskEncryptionState>` | Restricts results by disk-encryption state. |

The enum-valued fields preserve domain vocabulary at the API boundary rather than accepting arbitrary strings. The string-valued organization and tag fields remain identifiers or labels whose interpretation belongs to downstream query logic.

### Device Log Filter Input

`DeviceLogFilterInput` is a bounded filter for log searches associated with devices.

| Field | Type | Meaning |
| --- | --- | --- |
| `levels` | `List<DeviceLogLevel>` | Restricts results to selected log severity levels. |
| `contains` | `List<String>` | Includes log records matching any or all downstream-defined text terms, subject to validation limits. |
| `excludes` | `List<String>` | Excludes log records matching downstream-defined text terms, subject to validation limits. |
| `from` | `Instant` | Lower time boundary for the log search. |
| `to` | `Instant` | Upper time boundary for the log search. |

The class does not itself specify whether the time boundaries are inclusive, how multiple terms are combined, or how text matching is performed. Those semantics must be supplied by the consuming fetcher or query implementation.

## Validation Rules

`DeviceLogFilterInput` applies Jakarta Bean Validation constraints to text-term lists:

- `contains` can contain no more than five terms.
- Each `contains` term can contain no more than 256 characters.
- `excludes` can contain no more than five terms.
- Each `excludes` term can contain no more than 256 characters.

These constraints protect log-search boundaries from excessively broad term lists and oversized individual terms. They are declarative constraints and require the API validation pipeline to be invoked by the consuming endpoint or framework. No equivalent size constraints are declared in `DeviceFilterInput`; validation or normalization for organization identifiers, tags, and list cardinality must therefore be handled elsewhere if required.

## Request Processing Flow

```mermaid
flowchart TD
    Request["Incoming Filter Request"] --> Bind["Bind Request Fields"]
    Bind --> DeviceDecision{{"Device Inventory Filter?"}}
    DeviceDecision -->|"Yes"| DeviceDto["Create DeviceFilterInput"]
    DeviceDecision -->|"No"| LogDto["Create DeviceLogFilterInput"]
    DeviceDto --> ValidateDevice["Apply Boundary And Access Validation"]
    LogDto --> ValidateLog["Apply Bean Validation And Access Validation"]
    ValidateDevice --> TranslateDevice["Translate Device Criteria"]
    ValidateLog --> TranslateLog["Translate Log Criteria"]
    TranslateDevice --> ExecuteDevice["Execute Device Query"]
    TranslateLog --> ExecuteLog["Execute Device Log Query"]
    ExecuteDevice --> Response["Return API Response"]
    ExecuteLog --> Response
```

At a high level, the lifecycle is:

1. An API boundary receives filter fields.
2. Framework binding constructs the appropriate DTO through its no-argument constructor and generated setters, or application code constructs it with the builder.
3. Validation and authorization checks are applied by the surrounding API service.
4. The consuming data-fetching or service component translates the DTO into query criteria.
5. A device or log data source is queried and the resulting records are mapped to the API response.

## Construction And Binding

The generated Lombok API supports both framework-oriented and programmatic construction. A conceptual Java usage pattern is:

```java
DeviceFilterInput filter = DeviceFilterInput.builder()
    .clientOutdated(Boolean.FALSE)
    .organizationIds(List.of("organization-id"))
    .tagKeys(List.of("environment"))
    .tagValues(List.of("production"))
    .build();

DeviceLogFilterInput logFilter = DeviceLogFilterInput.builder()
    .levels(List.of(DeviceLogLevel.ERROR))
    .contains(List.of("timeout"))
    .from(Instant.parse("2024-01-01T00:00:00Z"))
    .to(Instant.parse("2024-01-02T00:00:00Z"))
    .build();
```

The example illustrates construction only. The exact supported `DeviceLogLevel` values and the query semantics for each field are defined by the surrounding API and device-domain components, not by this DTO module.

## Dependency Boundaries

Api Dto Device depends on domain types from the device and RMM model layers:

- `DeviceStatus`
- `TelemetryStatus`
- `DeviceType`
- `DirectorySource`
- `DirectoryUserLink`
- `DeviceMdmStatus`
- `DiskEncryptionState`
- `OsType`
- `DeviceLogLevel`

It also depends on Lombok for generated boilerplate and Jakarta Validation for the bounded log-term constraints. The DTOs do not depend directly on repositories, database clients, message brokers, or HTTP clients.

```mermaid
flowchart LR
    Dto["Api Dto Device"] --> DeviceTypes["Device Domain Enums"]
    Dto --> RmmTypes["RMM Operating-System Types"]
    Dto --> Lombok["Lombok Generated Model API"]
    Dto --> Validation["Jakarta Bean Validation"]
    Dto --> Consumers["API Fetchers And Query Services"]
```

## Operational Considerations

### Optional Values

The fields are nullable by default. Consumers should distinguish between an absent criterion and an explicitly provided empty list according to the API contract. In particular, query builders should define whether an empty list means no restriction, no matches, or invalid input rather than relying on incidental collection behavior.

### Enum Compatibility

Because several fields use domain enums, adding or renaming enum values can affect request compatibility for clients. Changes to those enums should be reviewed together with schema generation, API clients, and downstream filter translation.

### Time Ranges

`Instant` provides an absolute UTC-based point in time and avoids local-time ambiguity at the DTO boundary. Consumers should define behavior for missing `from` or `to` values and for an inverted range where `from` occurs after `to`.

### Text Search Limits

The five-term and 256-character limits apply to `contains` and `excludes` when Jakarta validation runs. Query implementations should still use safe parameterization and bounded resource usage because DTO validation does not replace query-level safeguards.

## Testing Guidance

Tests for Api Dto Device should verify:

- Default construction leaves fields unset and remains bindable by the API framework.
- Builder construction preserves enum, Boolean, collection, and `Instant` values.
- Generated accessors expose and update each field as expected.
- `contains` rejects more than five terms.
- `excludes` rejects more than five terms.
- A term longer than 256 characters is rejected in either text list.
- Valid boundary values, including exactly five terms and exactly 256 characters per term, are accepted.
- Downstream consumers define and test empty-list, null, and inverted-time-range semantics.

## Summary

Api Dto Device provides the typed filter boundary for device inventory and device-log operations in the API service. `DeviceFilterInput` captures device identity, state, connectivity, organization, directory, MDM, encryption, operating-system, and tag criteria. `DeviceLogFilterInput` captures severity, bounded text-search, and temporal criteria. Both models are deliberately free of query and persistence behavior, keeping transport binding and domain filtering responsibilities separate.