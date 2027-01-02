# Api Dto Tool

The Api Dto Tool module defines the tool-filter input used by the OpenFrame API service core. It contains one Java data-transfer object, `ToolFilterInput`, whose fields represent optional criteria for filtering tools by enabled state, type, category, and platform category.

The module is intentionally small: it carries filter values between an API boundary and the component that evaluates tool queries. It does not perform filtering, access control, persistence, validation, or tool discovery itself.

## Module Scope

The Api Dto Tool module is part of the `openframe-api-service-core` source module and contains the following public component:

| Component | Package | Responsibility |
| --- | --- | --- |
| `ToolFilterInput` | `com.openframe.api.dto.tool` | Carries optional tool-filter criteria |

The implementation is available in [`ToolFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/tool/ToolFilterInput.java).

## Architecture Overview

Api Dto Tool is a boundary model rather than a service layer. An API operation can construct or deserialize `ToolFilterInput`, pass it to a tool-query component, and receive matching tool records. The filtering implementation and data source are outside this module.

```mermaid
flowchart LR
    ApiOperation["API Operation"] --> ToolFilter["ToolFilterInput"]
    ToolFilter --> ToolQuery["Tool Query Component"]
    ToolQuery --> ToolData["Tool Data Source"]
    ToolData --> ToolQuery
    ToolQuery --> ApiOperation
```

The class is located alongside the other API DTO packages in `openframe-api-service-core`. The module tree identifies neighboring DTO areas for access, device, invitation, organization, and other API concerns, but this module owns only tool-filter criteria.

## Component Design

### ToolFilterInput

`ToolFilterInput` is a mutable Java bean with four nullable properties:

| Property | Type | Meaning |
| --- | --- | --- |
| `enabled` | `Boolean` | Filters tools by whether they are enabled |
| `type` | `String` | Filters by tool type |
| `category` | `String` | Filters by tool category |
| `platformCategory` | `String` | Filters by platform-specific category |

Because `enabled` uses the wrapper type `Boolean`, it supports three states: `true`, `false`, and `null`. A null value can represent an omitted criterion, allowing callers to distinguish “enabled tools only,” “disabled tools only,” and “do not filter by enabled state.” The string fields are also nullable and can be omitted independently.

The class does not specify matching semantics such as case sensitivity, partial matching, normalization, or whether multiple criteria are combined with logical `AND` or `OR`. Those decisions belong to the consumer that applies the input.

## Java and Lombok Contract

The source declares the following Lombok annotations:

| Annotation | Effect |
| --- | --- |
| `@Data` | Generates accessors, mutators, `toString`, `equals`, and `hashCode` |
| `@Builder` | Provides a builder for constructing instances |
| `@NoArgsConstructor` | Provides a no-argument constructor |
| `@AllArgsConstructor` | Provides a constructor accepting all four fields |

The effective shape of the class is equivalent to a four-property bean with getters, setters, a no-argument constructor, an all-arguments constructor, and a builder. Lombok generates these members during compilation; they are not written explicitly in the source file.

```java
ToolFilterInput filter = ToolFilterInput.builder()
    .enabled(true)
    .type("remote")
    .category("monitoring")
    .platformCategory("desktop")
    .build();
```

The example describes the construction API exposed by `@Builder`. The accepted values and the behavior of each criterion are determined by the component that consumes the filter.

## Data Flow

A typical lifecycle for the DTO is:

```mermaid
flowchart TD
    Request["Incoming API Request"] --> Deserialize["Deserialize Filter Values"]
    Deserialize --> Input["ToolFilterInput"]
    Input --> Apply["Apply Tool Criteria"]
    Apply --> Results["Matching Tool Results"]
    Results --> Response["API Response"]
```

The DTO is the handoff point between request representation and query evaluation. It does not own the request parser, query execution, result projection, or response serialization.

## Filter Semantics

The four fields are independent criteria from the perspective of the data model:

- `enabled` carries an optional boolean state.
- `type` carries an optional tool type value.
- `category` carries an optional general category value.
- `platformCategory` carries an optional platform category value.

When several properties are populated, the consuming query layer must define how they are combined. This separation keeps the DTO reusable across API entry points and prevents query policy from being embedded in a transport object.

```mermaid
flowchart TD
    Input["ToolFilterInput"] --> Enabled["enabled"]
    Input --> Type["type"]
    Input --> Category["category"]
    Input --> PlatformCategory["platformCategory"]
    Enabled --> Criteria["Consumer-Defined Criteria"]
    Type --> Criteria
    Category --> Criteria
    PlatformCategory --> Criteria
    Criteria --> Query["Tool Query"]
```

## Validation and Error Handling

No validation annotations, custom methods, or exception handling appear in `ToolFilterInput`. Consequently:

- The class does not reject null values.
- The class does not constrain string length or allowed values.
- The class does not normalize text or resolve category aliases.
- The class does not report invalid combinations.

Validation, if required, must be implemented at the API or query-processing boundary. Consumers should also define behavior for unknown type values, unsupported platform categories, and conflicting criteria.

## Integration Considerations

### API Boundary

The class name and package place it in the API DTO layer. API handlers or data-fetching components can use it as a structured representation of tool filter input instead of passing unrelated scalar parameters through the call chain.

### Query Layer

The query layer should translate each non-null property into its corresponding tool criterion. Since the DTO contains no repository or service dependencies, it can be passed through application layers without coupling those layers to persistence details.

### Serialization

The fields are ordinary Java properties with generated accessors. Framework-specific serialization and deserialization behavior is determined by the API configuration and the caller; no serializer annotations are declared on this class.

## Usage Guidance

When creating a filter:

1. Populate only the criteria relevant to the request.
2. Leave `enabled` null when enabled state should not constrain results.
3. Preserve the distinction between null and `false` for `enabled`.
4. Treat string values as domain values whose accepted vocabulary is defined by the consumer.
5. Keep query execution and validation outside the DTO.

```java
ToolFilterInput enabledTools = ToolFilterInput.builder()
    .enabled(true)
    .build();

ToolFilterInput platformTools = ToolFilterInput.builder()
    .platformCategory("desktop")
    .build();
```

## Maintenance Notes

`ToolFilterInput` is a public boundary type within the API service library. Changes to property names or types can affect request binding, generated API schemas, query adapters, and downstream clients. Before changing the class:

- Check all consumers of the `com.openframe.api.dto.tool` package.
- Preserve nullability behavior unless the API contract is intentionally changing.
- Coordinate changes to serialized field names with API clients.
- Add validation or documentation at the boundary if new constraints are introduced.
- Keep filtering policy in the query or service layer rather than in this DTO.

## Summary

Api Dto Tool provides the transport model for tool filtering through `ToolFilterInput`. Its four optional properties—enabled state, type, category, and platform category—allow callers to express filtering criteria while leaving validation, matching semantics, and data access to the surrounding API service components.
