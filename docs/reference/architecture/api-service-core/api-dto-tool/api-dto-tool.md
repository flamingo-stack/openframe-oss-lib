# Api Dto Tool

The Api Dto Tool module defines the request-side data transfer object used to filter tool records in the API service. It contains one Java class, `ToolFilterInput`, in the `com.openframe.api.dto.tool` package.

The class is intentionally small: it carries optional filter criteria and relies on Lombok to provide the standard Java object methods and construction patterns required by API-layer code.

## Module Scope

The Api Dto Tool module is part of the API service core and publishes the following DTO:

- `ToolFilterInput`

The module does not contain controllers, services, repositories, persistence mappings, or business rules. Its responsibility is to define the shape of tool-filter input exchanged between API entry points and the code that evaluates tool queries.

## Architecture Overview

`ToolFilterInput` sits at the boundary between an API request and tool-filtering logic. The DTO itself does not execute a query or decide how a field is interpreted. Instead, it transports the caller's selected criteria to the API-layer component that performs filtering.

```mermaid
flowchart LR
    Client["API Client"] --> Request["Tool Filter Request"]
    Request --> ToolFilter["ToolFilterInput"]
    ToolFilter --> ApiLayer["API Service Logic"]
    ApiLayer --> ToolQuery["Tool Query or Selection"]
    ToolQuery --> Result["Filtered Tool Results"]
```

## Package And Component

### `ToolFilterInput`

Package: `com.openframe.api.dto.tool`

Source file: `openframe-api-service-core/src/main/java/com/openframe/api/dto/tool/ToolFilterInput.java`

`ToolFilterInput` is a mutable Java DTO with four nullable properties:

| Property | Type | Purpose |
|---|---|---|
| `enabled` | `Boolean` | Represents an enabled-state filter. `true` can select enabled tools, `false` can select disabled tools, and `null` can represent no enabled-state restriction. |
| `type` | `String` | Carries a tool type criterion. |
| `category` | `String` | Carries a tool category criterion. |
| `platformCategory` | `String` | Carries a platform-category criterion. |

The source uses wrapper `Boolean`, rather than primitive `boolean`, so the enabled filter can distinguish an omitted criterion from an explicit `false` value. The string fields are also nullable, allowing callers to omit criteria that are not needed for a particular request.

## Construction And Object Behavior

The class is annotated with the following Lombok annotations:

- `@Data` generates accessors, mutators, `equals`, `hashCode`, and `toString`.
- `@Builder` provides a fluent builder for assembling filter instances.
- `@NoArgsConstructor` provides a no-argument constructor.
- `@AllArgsConstructor` provides a constructor accepting all four fields.

These generated members make the DTO suitable for framework binding, direct construction, and test setup without hand-written boilerplate.

```java
ToolFilterInput filter = ToolFilterInput.builder()
        .enabled(true)
        .type("monitoring")
        .category("security")
        .platformCategory("windows")
        .build();
```

The example shows the available construction API. The DTO itself does not validate whether the values are supported, normalize case, or apply matching semantics; those concerns belong to the consuming API logic.

## Field Semantics

### Enabled Filtering

`enabled` is tri-state because it uses `Boolean`:

1. `true` expresses a request for enabled tools.
2. `false` expresses a request for disabled tools.
3. `null` expresses that enabled state should not constrain the selection.

The DTO does not enforce this interpretation in code. Consumers should preserve the distinction between `false` and an absent value when translating the DTO into a query or predicate.

### Textual Filtering

`type`, `category`, and `platformCategory` are plain strings. The class does not specify whether matching is exact, case-insensitive, prefix-based, or otherwise normalized. Implementations that consume the DTO must define and consistently apply those rules.

An omitted or `null` string should be treated as an unspecified criterion unless the consuming contract explicitly defines another behavior.

## Request Processing Flow

The following flow describes the DTO's role without assigning query behavior that is not present in the class itself.

```mermaid
flowchart TD
    Start["Incoming Tool Filter Criteria"] --> Bind["Bind Request Values"]
    Bind --> Dto["Create ToolFilterInput"]
    Dto --> Check["API Logic Interprets Present Fields"]
    Check --> Enabled["Apply Enabled Criterion"]
    Check --> Text["Apply Type, Category, and Platform Criteria"]
    Enabled --> Combine["Combine Applicable Criteria"]
    Text --> Combine
    Combine --> Response["Return Tool Results"]
```

The `Check` and `Combine` stages represent responsibilities of downstream API code, not methods implemented by `ToolFilterInput`.

## Integration With The API Service Core

The module is one of the DTO areas inside the API service core. Its narrow boundary supports separation between:

- request representation, provided by `ToolFilterInput`;
- request handling, provided by API controllers or data-fetching components;
- filtering and data access, provided by downstream service and repository logic.

Because the class contains only fields and generated object methods, changes to filtering behavior should normally be made in the consumer rather than in this DTO. Changes to the DTO shape, however, can affect request binding, generated API schemas, resolver signatures, and any clients that construct the object.

## Compatibility Considerations

`ToolFilterInput` is part of the published `com.openframe.oss:openframe-api-service-core` artifact. Its published version in this repository's current ecosystem metadata is `7.3.41`.

When changing this DTO, consider the following compatibility concerns:

- Renaming a field can break request binding and clients that send the previous field name.
- Changing `Boolean` to `boolean` would remove the ability to represent an omitted enabled criterion.
- Changing a string field's name or type can affect serialized input and downstream filtering code.
- Adding a field is generally additive, but consumers must decide how an omitted value behaves.
- Removing a field is potentially breaking for callers and for API schema generation.
- Lombok-generated constructors and builder methods are part of the source-level usage contract for Java consumers.

## Testing Guidance

Tests for consumers of this DTO should cover the distinction between omitted and explicit criteria:

- an empty filter with all fields unset;
- `enabled = true`;
- `enabled = false`;
- `enabled = null` together with one or more textual criteria;
- each textual field independently;
- combinations of enabled, type, category, and platform-category criteria.

The DTO itself has no custom methods or validation branches. Tests focused solely on the class should therefore verify construction, accessor behavior, and equality semantics when those generated behaviors are part of a consumer contract. Query matching, validation, and authorization tests belong with the components that consume the DTO.

## Design Summary

The Api Dto Tool module provides a compact, reusable filter contract for tool-oriented API operations. `ToolFilterInput` keeps transport concerns separate from filtering implementation, supports both framework-style no-argument construction and fluent builder construction, and preserves optionality through nullable fields. Its most important semantic detail is the tri-state `enabled` property, which allows an API caller to distinguish enabled, disabled, and unspecified states.
