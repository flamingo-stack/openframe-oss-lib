# Api Dto Rmm Osupdate

## Overview

The Api Dto Rmm Osupdate module defines the input objects used by the API layer to filter operating-system updates, filter update records on devices, select operating-system versions by tenant, and identify all devices assignable to an operating-system update policy.

The module is intentionally narrow: it contains four Java data-transfer objects in the `com.openframe.api.dto.rmm.osupdate` package. These classes provide a boundary between API input handling and the RMM operating-system update domain model. They do not perform persistence, authorization, validation, update scheduling, or device assignment themselves.

The inputs are compatible with the project’s GraphQL/DGS binding style. Lombok supplies the ordinary DTO behavior, including getters, setters, builders, a no-argument constructor, and an all-arguments constructor.

## Module Responsibilities

The module supports four related query and policy-selection concerns:

| DTO | Responsibility | Main Consumers of the Input |
| --- | --- | --- |
| `OsUpdateDeviceFilterInput` | Restricts update-on-device results by status and organization | Device-level update status queries |
| `OsUpdateFilterInput` | Filters available operating-system updates by platform, classification, severity, text, and organization | Update catalog and update search queries |
| `OsUpdatePolicyAllAssignableDevicesInput` | Combines device filtering with free-text search when selecting policy targets | Update policy assignment workflows |
| `OsVersionFilterInput` | Restricts operating-system version results by organization | Operating-system version queries |

The DTOs use domain enums from the RMM operating-system update model for structured values:

- `OsUpdateOnDeviceStatus` represents the state of an update as applied to a device.
- `OsPlatform` identifies the operating-system platform.
- `OsUpdateClassification` identifies the update classification.
- `OsUpdateSeverityFilter` represents the API-level severity filter.
- `DeviceFilterInput` reuses the API device-filter contract when selecting assignable policy targets.

## Architecture Overview

The module sits between API transport binding and RMM update query or assignment logic. The API framework creates and populates these input objects, while downstream data fetchers and services interpret their fields.

```mermaid
flowchart LR
    Client["API Client"] --> Binding["GraphQL or DGS Input Binding"]
    Binding --> Inputs["Api Dto Rmm Osupdate Inputs"]
    Inputs --> Queries["RMM Update Queries"]
    Inputs --> Assignment["Policy Assignment Selection"]
    Queries --> Domain["RMM Operating-System Update Domain"]
    Assignment --> DeviceFilter["Device Filter Input"]
    DeviceFilter --> Domain
```

The module depends on two kinds of contracts:

1. **RMM domain values** — operating-system platform, classification, and device-update status enums.
2. **API composition values** — `DeviceFilterInput` and the API-specific `OsUpdateSeverityFilter` type.

This design keeps the transport-facing shape separate from repositories and services. A caller can provide filter criteria without knowing how update records or devices are stored.

## Input Flow

A typical request follows this sequence:

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Dgs as "DGS Input Binder"
    participant Dto as "Api Dto Rmm Osupdate"
    participant Fetcher as "RMM Data Fetcher"
    participant Data as "Update or Device Data"

    Client->>Dgs: Submit filter or policy-selection arguments
    Dgs->>Dto: Construct DTO and bind fields
    Dto->>Fetcher: Pass structured criteria
    Fetcher->>Data: Apply platform, status, text, or organization constraints
    Data-->>Fetcher: Return matching records
    Fetcher-->>Client: Return API result
```

The DTOs are passive. They hold criteria and expose them through JavaBean accessors; filtering semantics remain with the data-fetching and service layers that receive them.

## DTO Details

### OsUpdateDeviceFilterInput

`OsUpdateDeviceFilterInput` filters operating-system update records associated with devices.

| Field | Type | Meaning |
| --- | --- | --- |
| `statuses` | `List<OsUpdateOnDeviceStatus>` | Limits results to selected device-level update statuses. |
| `organizationIds` | `List<String>` | Limits results to one or more organizations. |

The status field is represented by the RMM domain enum rather than an arbitrary string. This gives callers a finite, typed set of supported states and allows downstream logic to map the input directly to domain criteria.

The organization list supports multi-organization queries. An empty or absent list should be interpreted by the consuming resolver according to that resolver’s query policy; this DTO does not define default scoping behavior.

### OsUpdateFilterInput

`OsUpdateFilterInput` describes catalog-level operating-system update criteria.

| Field | Type | Meaning |
| --- | --- | --- |
| `platform` | `OsPlatform` | Restricts results to a single operating-system platform. |
| `classifications` | `List<OsUpdateClassification>` | Restricts results to selected update classifications. |
| `severities` | `List<OsUpdateSeverityFilter>` | Restricts results to selected severity values or severity ranges supported by the API contract. |
| `search` | `String` | Provides free-text filtering for the update query. |
| `organizationIds` | `List<String>` | Limits results to one or more organizations. |

Unlike `OsUpdateDeviceFilterInput`, this DTO describes update metadata rather than the state of an update on a particular device. It therefore includes platform, classification, and severity criteria.

The `search` value is intentionally a plain string. Matching rules such as fields searched, case handling, tokenization, and wildcard behavior belong to the consuming query implementation and are not specified by this DTO.

### OsUpdatePolicyAllAssignableDevicesInput

`OsUpdatePolicyAllAssignableDevicesInput` is used when a policy operation targets all devices that are assignable under a device filter.

| Field | Type | Meaning |
| --- | --- | --- |
| `filter` | `DeviceFilterInput` | Reuses the general device-filter contract to identify eligible devices. |
| `search` | `String` | Adds free-text search criteria to the device-selection operation. |

This DTO composes an existing device-level input instead of duplicating device filter fields. That composition keeps policy assignment aligned with the broader device filtering model and allows future device-filter capabilities to be reused by policy operations.

The word “all” describes the selection operation’s intent, not an unconditional bypass of filters. The supplied device filter and search criteria still define which devices are eligible.

### OsVersionFilterInput

`OsVersionFilterInput` filters operating-system version data by organization.

| Field | Type | Meaning |
| --- | --- | --- |
| `organizationIds` | `List<String>` | Limits version results to one or more organizations. |

This is the smallest DTO in the module. It contains no platform or version-text field, so any additional version-selection or pagination behavior must be provided by the surrounding API operation and its resolver.

## Relationships to the RMM API

The module forms a small set of complementary filter contracts:

```mermaid
flowchart TD
    UpdateCatalog["Operating-System Update Catalog"] --> UpdateFilter["OsUpdateFilterInput"]
    DeviceUpdates["Updates on Devices"] --> DeviceFilter["OsUpdateDeviceFilterInput"]
    PolicyTargets["Assignable Policy Devices"] --> PolicyFilter["OsUpdatePolicyAllAssignableDevicesInput"]
    VersionCatalog["Operating-System Versions"] --> VersionFilter["OsVersionFilterInput"]
    PolicyFilter --> SharedDevice["DeviceFilterInput"]
    UpdateFilter --> UpdateEnums["Platform, Classification, Severity"]
    DeviceFilter --> DeviceStatus["Device Update Status"]
    VersionFilter --> Organization["Organization Scope"]
```

These relationships separate four different dimensions of RMM update behavior:

- **What update exists** — catalog filtering through `OsUpdateFilterInput`.
- **How an update is doing on a device** — device-status filtering through `OsUpdateDeviceFilterInput`.
- **Which devices can receive a policy** — composed device filtering through `OsUpdatePolicyAllAssignableDevicesInput`.
- **Which versions are visible** — organization-scoped version filtering through `OsVersionFilterInput`.

## Construction and Binding Behavior

Each DTO uses the following Lombok annotations:

- `@Data` generates accessors and standard object methods.
- `@Builder` provides fluent construction for Java callers and tests.
- `@NoArgsConstructor` provides the default constructor required for framework binding.
- `@AllArgsConstructor` provides convenient construction with every field.

For example, Java code can construct a catalog filter with a builder:

```java
OsUpdateFilterInput input = OsUpdateFilterInput.builder()
    .platform(platform)
    .classifications(classifications)
    .severities(severities)
    .search(searchText)
    .organizationIds(organizationIds)
    .build();
```

`OsVersionFilterInput` explicitly documents why the no-argument constructor is present: DGS binds input types through a no-args constructor and setters. The same generated constructor and setter pattern is available on the other DTOs through their shared Lombok annotations.

## Validation and Scope Considerations

The DTO definitions do not declare Bean Validation annotations or enforce business rules. Consumers should therefore determine:

- Whether a filter list may be empty.
- Whether an organization list is required for a given caller.
- Whether `search` accepts blank values.
- Whether combinations such as platform and classification are valid.
- How authorization and tenant scope are applied.
- Whether a missing filter means “no restriction” or triggers a default filter.

The presence of `organizationIds` on three DTOs makes organization scope part of the input contract, but it does not replace authorization checks. Authorization and tenant isolation must remain enforced by the API security and service layers.

## Extension Guidelines

When extending this module:

1. Prefer domain enums for finite RMM concepts instead of untyped strings.
2. Reuse existing API input types when a filter has already been defined elsewhere, as `OsUpdatePolicyAllAssignableDevicesInput` does with `DeviceFilterInput`.
3. Keep DTOs passive and place query, validation, authorization, and persistence behavior in their respective layers.
4. Preserve the no-argument constructor and setters required by DGS input binding.
5. Document whether new fields are optional and how absent or empty values are interpreted by the consuming operation.
6. Treat DTO field changes as API contract changes because these classes are used at the API boundary.

## Source Package

All four DTOs are located in the `com.openframe.api.dto.rmm.osupdate` package within the `openframe-api-service-core` module. Their shared package placement groups operating-system update filters and policy-selection inputs under one API contract namespace.
