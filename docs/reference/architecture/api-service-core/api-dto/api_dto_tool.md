# Api Dto Tool

The Api Dto Tool module defines the filter input used to select tools in the OpenFrame API service layer. It contains one Java data-transfer object, `ToolFilterInput`, with optional criteria for enabled state, tool type, category, and platform category.

The module is intentionally small and declarative. It does not perform filtering, persistence, validation, authorization, or transport handling. Those responsibilities remain with the API and service components that receive this input.

## Module Scope

Api Dto Tool belongs to the API service core DTO area and represents the tool-specific part of API request data. Its single type is located in the `com.openframe.api.dto.tool` package.

```text
Api Dto Tool
└── ToolFilterInput
    ├── enabled
    ├── type
    ├── category
    └── platformCategory
```

The module tree identifies Api Dto Tool as a child of the API DTO grouping within API Service Core. The provided implementation contains no additional child types or supporting classes.

## Architecture Overview

`ToolFilterInput` is a boundary object between an API request and the application logic that applies a tool filter. A caller constructs or deserializes the object, and a higher-level API component can pass it to the relevant service or query layer.

```mermaid
flowchart LR
    Client["API Client"] -->|"Filter Criteria"| ApiLayer["API Service Layer"]
    ApiLayer -->|"Deserialize or Construct"| ToolFilter["ToolFilterInput"]
    ToolFilter -->|"Optional Criteria"| ToolService["Tool Query or Service Logic"]
    ToolService -->|"Filtered Result"| ApiLayer
    ApiLayer -->|"API Response"| Client
```

The diagram describes the DTO's architectural role rather than an implementation of filtering. `ToolFilterInput` only carries values; no query or matching operation is defined in the class.

## Core Component

### ToolFilterInput

`ToolFilterInput` is a mutable Java DTO with four nullable properties:

| Property | Type | Meaning | Default |
|---|---|---|---|
| `enabled` | `Boolean` | Optional enabled-state criterion | `null` |
| `type` | `String` | Optional tool type criterion | `null` |
| `category` | `String` | Optional tool category criterion | `null` |
| `platformCategory` | `String` | Optional platform-category criterion | `null` |

The use of wrapper `Boolean`, rather than primitive `boolean`, allows the enabled criterion to be omitted. The three string properties are also nullable, allowing a request to specify only the criteria it needs.

## Class Definition

The source class uses Lombok annotations to provide its data-object behavior:

```java
package com.openframe.api.dto.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolFilterInput {
    private Boolean enabled;
    private String type;
    private String category;
    private String platformCategory;
}
```

### Generated Behavior

The annotations imply the following generated API:

- `@Data` generates getters, setters, `equals`, `hashCode`, and `toString`.
- `@Builder` provides a fluent builder for constructing instances.
- `@NoArgsConstructor` provides a no-argument constructor, which supports framework deserialization and incremental population.
- `@AllArgsConstructor` provides a constructor accepting all four properties in declaration order.

No explicit constructors, methods, validation annotations, serialization annotations, or custom logic appear in the supplied source.

## Data Model

The DTO can represent a partial filter. Each populated property adds a possible criterion, while `null` indicates that the corresponding criterion was not supplied.

```mermaid
classDiagram
    class ToolFilterInput {
        +Boolean enabled
        +String type
        +String category
        +String platformCategory
        +ToolFilterInput()
        +ToolFilterInput(Boolean, String, String, String)
    }
```

The class does not define whether criteria are combined with conjunction, disjunction, exact matching, case-insensitive matching, or pattern matching. The receiving service or query implementation owns those semantics.

## Construction And Binding

There are two primary construction styles exposed by the class.

### Framework-Oriented Binding

A request-processing framework can instantiate the no-argument object and populate its properties through setters. This style is useful when the DTO is bound from an incoming request payload.

```java
ToolFilterInput filter = new ToolFilterInput();
filter.setEnabled(Boolean.TRUE);
filter.setCategory("security");
```

### Builder Construction

Application code can create a filter with only the desired values by using the Lombok-generated builder.

```java
ToolFilterInput filter = ToolFilterInput.builder()
        .enabled(Boolean.TRUE)
        .type("agent")
        .platformCategory("desktop")
        .build();
```

The examples show object construction only. They do not establish the accepted vocabulary for `type`, `category`, or `platformCategory`; those values are defined by the consuming API and domain logic.

## Request Processing Flow

The expected processing sequence separates transport concerns from filtering concerns:

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Api as API Service Layer
    participant Dto as ToolFilterInput
    participant Logic as Tool Query Logic
    Client->>Api: Send tool filter request
    Api->>Dto: Bind enabled and category criteria
    Api->>Logic: Pass ToolFilterInput
    Logic->>Logic: Apply supported filter semantics
    Logic-->>Api: Return matching tool data
    Api-->>Client: Return API response
```

`ToolFilterInput` participates as the bound request value. It does not initiate calls, access a database, or produce a response by itself.

## Filtering Semantics Boundary

The DTO defines the available input dimensions, but not their interpretation. Implementations consuming it should explicitly decide:

1. Whether `null` means no restriction for a property.
2. Whether an empty string is different from an omitted string.
3. Whether multiple populated properties are combined with logical AND or another strategy.
4. Whether string comparisons are exact, normalized, case-sensitive, or case-insensitive.
5. How an invalid or unsupported type, category, or platform category is handled.
6. Whether `enabled` distinguishes `false` from an omitted value.

Keeping those decisions outside the DTO avoids coupling the transport model to a particular persistence or query implementation.

## Dependency Relationships

The source has two categories of dependencies:

- **Lombok annotations:** Used at compile time to generate boilerplate methods, constructors, and the builder.
- **Java standard types:** `Boolean` and `String` model the filter values.

There are no explicit dependencies on repositories, services, repositories, database clients, messaging systems, or other DTO types in the supplied file.

```mermaid
flowchart TD
    Lombok["Lombok Annotations"] --> ToolFilter["ToolFilterInput"]
    JavaTypes["Java Boolean and String"] --> ToolFilter
    ToolFilter --> ApiConsumers["API Consumers and Service Logic"]
```

## Compatibility Considerations

`ToolFilterInput` is part of the API-facing DTO surface. Changes can affect request binding, callers that use the generated builder, and code that relies on generated accessor or constructor signatures.

When evolving the class:

- Preserve existing property names when compatibility is required.
- Treat changing a property type as a request-contract change.
- Consider the impact of adding fields on serialization and generated constructors.
- Avoid removing or renaming fields without checking API callers and downstream consumers.
- Preserve the distinction between `null` and `false` for `enabled`.
- Keep validation and filter semantics documented at the API or service boundary where they are enforced.

## Testing Guidance

Tests for this module should focus on DTO behavior and its contract with the receiving layer:

- Verify no-argument construction.
- Verify all-argument construction and property ordering.
- Verify builder population for each field.
- Verify getters and setters for nullable values.
- Verify equality and hash-code behavior for equivalent field values.
- Verify serialization and deserialization if the API framework binds this DTO directly.
- Verify consumer-level filtering separately, including omitted criteria and `enabled = false`.

Because the class contains no filtering algorithm, query correctness belongs in tests for the service or repository that consumes the DTO.

## Operational Notes

Api Dto Tool has no runtime configuration, background processing, external connections, or lifecycle hooks. Its runtime footprint is the object instance created while handling an API request and any serialized representation produced by the surrounding API layer.

The main operational risks are contract mismatches rather than internal failures: a client may send an unsupported value, a consumer may interpret `null` incorrectly, or a field rename may break binding. These concerns should be addressed at the API boundary and in compatibility testing.

## Summary

Api Dto Tool provides the `ToolFilterInput` request model for optional tool filtering. The class is a Lombok-backed mutable DTO with four fields: `enabled`, `type`, `category`, and `platformCategory`. It carries criteria between the API boundary and application logic while leaving validation, matching semantics, persistence, and response construction to its consumers.
