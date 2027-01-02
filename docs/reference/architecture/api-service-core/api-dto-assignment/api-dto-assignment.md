# Api Dto Assignment

The Api Dto Assignment module defines the API-layer data transfer object used to represent how many items are assigned to a particular target category. It currently contains one immutable-in-shape, mutable-by-default Java bean: `AssignedItemCount`.

The object combines an assignment target discriminator with a numeric count. This gives API services and presentation layers a compact way to return assignment totals without exposing the underlying assignment records.

## Purpose and Scope

Api Dto Assignment is a small boundary module within `openframe-api-service-core`. Its responsibilities are limited to describing an assignment-count payload:

- Identify the category of assignment with `AssignmentTargetType`.
- Carry the number of assigned items for that category.
- Provide the construction and accessor conventions expected by the surrounding Java code through Lombok.
- Keep assignment-count transport concerns separate from persistence documents and assignment business logic.

The module does not calculate counts, query MongoDB, enforce authorization, or define assignment target categories. Those concerns belong to the services, data access components, and data document model that supply or consume this DTO.

## Module Contents

| Component | Package | Responsibility |
| --- | --- | --- |
| `AssignedItemCount` | `com.openframe.api.dto.assignment` | Represents one assignment target type and its assigned-item total. |

The module has one core component and no child modules.

## Architecture Overview

`AssignedItemCount` sits between assignment-related application logic and an API response or resolver layer. The count is produced elsewhere, mapped into the DTO, and then serialized or returned to a caller according to the API mechanism in use.

```mermaid
flowchart LR
    AssignmentLogic["Assignment Logic"] -->|"target type and count"| AssignedItemCount["AssignedItemCount DTO"]
    AssignmentTargetType["AssignmentTargetType Enum"] -->|"targetType field"| AssignedItemCount
    AssignedItemCount -->|"API payload"| ApiConsumer["API Consumer"]
```

The dependency on `AssignmentTargetType` is a type-level dependency. The DTO does not own the enum or duplicate its values. The enum is defined in the `openframe-data-mongo-common` module at [`AssignmentTargetType.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-common/src/main/java/com/openframe/data/document/assignment/AssignmentTargetType.java).

## Core Component: AssignedItemCount

`AssignedItemCount` is a Java class in the `com.openframe.api.dto.assignment` package.

```java
package com.openframe.api.dto.assignment;

import com.openframe.data.document.assignment.AssignmentTargetType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssignedItemCount {
    private AssignmentTargetType targetType;
    private int count;
}
```

### Field Model

| Field | Type | Meaning | Default behavior |
| --- | --- | --- | --- |
| `targetType` | `AssignmentTargetType` | The assignment category represented by this record. | `null` when created with the no-argument constructor and not subsequently assigned. |
| `count` | `int` | The number of items assigned to `targetType`. | `0` for a newly allocated Java object unless set otherwise. |

The class does not declare validation annotations. In particular, it does not reject a null `targetType`, constrain `count` to non-negative values, or verify that the count matches a datastore. Producers are responsible for supplying semantically valid values.

### Assignment Target Categories

The `targetType` field uses the shared `AssignmentTargetType` enum. The enum currently declares these categories:

- `ORGANIZATION`
- `DEVICE`
- `TICKET`
- `KNOWLEDGE_ARTICLE`

Keeping the discriminator as an enum avoids free-form strings and allows Java callers to switch on a known set of assignment categories. Consumers should still handle enum evolution deliberately when new target categories are introduced.

## Generated Java API

The Lombok annotations generate the standard object API at compile time:

| Annotation | Generated behavior |
| --- | --- |
| `@Data` | Getters, setters, `toString`, `equals`, and `hashCode` for the declared fields. |
| `@Builder` | A fluent builder for creating instances. |
| `@NoArgsConstructor` | A public no-argument constructor. |
| `@AllArgsConstructor` | A public constructor accepting `targetType` and `count` in declaration order. |

The effective construction options are therefore equivalent to the following usage patterns:

```java
AssignedItemCount empty = new AssignedItemCount();

AssignedItemCount constructed = new AssignedItemCount(
    AssignmentTargetType.DEVICE,
    12
);

AssignedItemCount built = AssignedItemCount.builder()
    .targetType(AssignmentTargetType.TICKET)
    .count(4)
    .build();
```

Because `@Data` generates setters, instances are mutable after construction. Treat instances as transport objects rather than immutable value objects unless the surrounding code establishes an immutability convention.

## Data Flow

The DTO represents the final, compact stage of an assignment-count flow. The module itself only carries the result.

```mermaid
flowchart TD
    Source["Assignment Records or Aggregation"] --> Aggregate["Count Items by Target Type"]
    Aggregate --> Map["Map Aggregates to AssignedItemCount"]
    Map --> Serialize["Serialize or Return API Payload"]
    Serialize --> Client["API Client"]
```

A typical producer should:

1. Determine the assignment scope and retrieve or aggregate assignment records.
2. Group the result by `AssignmentTargetType`.
3. Create one `AssignedItemCount` for each returned target category.
4. Populate `targetType` with the enum value and `count` with the resulting total.
5. Return the DTO through the surrounding API response path.

The DTO does not prescribe whether missing categories are omitted or returned with a zero count. That behavior is defined by the producer and its API contract.

## Component Interaction

The component interaction is intentionally narrow. `AssignedItemCount` depends on the shared enum, while the assignment service or data-fetching layer owns aggregation and the API layer owns delivery.

```mermaid
sequenceDiagram
    participant Consumer as API Consumer
    participant Api as API Layer
    participant Service as Assignment Service
    participant Data as Assignment Data Source
    participant Dto as AssignedItemCount
    Consumer->>Api: Request assignment totals
    Api->>Service: Request totals for scope
    Service->>Data: Read assignment records
    Data-->>Service: Return assignment records
    Service->>Dto: Build targetType and count
    Dto-->>Api: Provide assignment-count DTO
    Api-->>Consumer: Return assignment totals
```

This sequence describes the DTO's position in the flow, not an assertion that `AssignedItemCount` performs any of the service or data-source calls shown.

## Construction and Mapping Process

The mapping boundary is the important integration point. A producer should map domain or persistence results into the API DTO rather than returning persistence documents directly.

```mermaid
flowchart TD
    Records["Assignment Results"] --> Group["Group by AssignmentTargetType"]
    Group --> Entry["Create One DTO per Group"]
    Entry --> Type["Set targetType"]
    Entry --> Count["Set count"]
    Type --> Result["AssignedItemCount Result"]
    Count --> Result
```

This separation offers three practical benefits:

- The API shape remains focused on the information needed by callers.
- Storage-specific fields do not leak into the response model.
- The target category remains type-safe through `AssignmentTargetType`.

## Serialization Considerations

`AssignedItemCount` is a conventional Java bean with private fields, public accessors generated by Lombok, and no custom serialization annotations. A configured serializer can therefore expose the two properties according to the conventions of the surrounding API stack:

- `targetType` is represented using the serializer's configured enum policy.
- `count` is represented as an integer value.
- No custom field aliases, null-handling rules, or computed properties are declared by this class.

The exact wire representation is controlled by the API service configuration and schema layer. Consumers should use the published API contract rather than infer casing or enum formatting solely from this Java class.

## Validation and Error Handling

Api Dto Assignment performs no validation or error handling. The surrounding producer should decide how to handle:

- A missing or invalid assignment target type.
- Negative aggregation results, which normally indicate a producer defect.
- Overflow when converting an external total to the Java `int` range.
- Duplicate target categories in a response collection.
- Whether zero-count categories should be emitted.

When changing the DTO to add validation, annotations, or custom serialization, review all API producers and consumers because this class is part of the API service artifact's public model surface.

## Testing Guidance

Tests for this module should focus on the DTO contract and on the mapping code that creates it:

- Verify the no-argument constructor and setters preserve assigned values.
- Verify the all-arguments constructor maps the fields in the expected order.
- Verify the builder creates an equivalent object.
- Verify equality and hash-code behavior for equal field values.
- Verify aggregation or mapper code produces the expected target categories and counts.
- Verify serialization through the actual API configuration if the DTO is exposed externally.

The DTO itself contains no business logic, so service-level tests should own aggregation, scope, authorization, and persistence assertions.

## Extension Guidelines

When extending Api Dto Assignment:

1. Preserve `targetType` as the canonical discriminator unless the API contract requires a versioned replacement.
2. Add fields only when they represent API-level information needed by consumers.
3. Avoid adding datastore-specific identifiers or persistence metadata to this DTO.
4. Update mapping code and serialization or schema tests together with the class.
5. Consider compatibility for consumers of the published `com.openframe.oss:openframe-api-service-core` artifact.
6. Treat additions to `AssignmentTargetType` as an enum compatibility change and update producers, clients, and tests accordingly.

## Source References

- [`AssignedItemCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/assignment/AssignedItemCount.java)
- [`AssignmentTargetType.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-common/src/main/java/com/openframe/data/document/assignment/AssignmentTargetType.java)

## Summary

Api Dto Assignment provides a focused transport model for assignment totals. Its single class, `AssignedItemCount`, pairs an `AssignmentTargetType` enum value with an integer count and uses Lombok to supply standard construction and bean behavior. Aggregation, validation, authorization, persistence, and wire-level policy remain outside the module, allowing the DTO to act as a stable boundary between assignment logic and API consumers.
