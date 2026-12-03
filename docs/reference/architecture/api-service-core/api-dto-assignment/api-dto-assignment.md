# Api Dto Assignment

The Api Dto Assignment module defines the API-facing value object used to report how many items are assigned to a particular target type. It currently contains one Java DTO, `AssignedItemCount`, in the `com.openframe.api.dto.assignment` package.

The DTO is part of the `openframe-api-service-core` module. The library publishes that module as `com.openframe.oss:openframe-api-service-core` version `7.3.41`.

## Purpose

`AssignedItemCount` provides a compact pair of values:

- `targetType`: the assignment target category, represented by `AssignmentTargetType` from the data document layer.
- `count`: the number of items assigned to that category, represented as a primitive `int`.

The class is intentionally a data-transfer type rather than a service or persistence component. It carries an aggregate count across the API boundary without embedding assignment lookup, filtering, or storage behavior.

## Module Location

The implementation is located at:

`openframe-api-service-core/src/main/java/com/openframe/api/dto/assignment/AssignedItemCount.java`

The package declaration is:

`com.openframe.api.dto.assignment`

The source file can be reviewed in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/assignment/AssignedItemCount.java).

## Architecture Overview

Api Dto Assignment sits at the API service's data-contract boundary. It depends on the domain-specific assignment target type, while callers are responsible for obtaining and interpreting the count.

```mermaid
flowchart LR
    AssignmentDomain["Assignment Data Model"] -->|"AssignmentTargetType"| AssignedItemCount["AssignedItemCount DTO"]
    AssignedItemCount --> ApiService["API Service Layer"]
    ApiService --> ApiConsumer["API Consumer"]
```

The module itself has one component:

| Component | Package | Responsibility |
| --- | --- | --- |
| `AssignedItemCount` | `com.openframe.api.dto.assignment` | Carries an assignment target type and its item count. |

## Component Structure

`AssignedItemCount` is a Lombok-backed Java bean with two private fields:

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssignedItemCount {
    private AssignmentTargetType targetType;
    private int count;
}
```

The annotations provide the following generated behavior:

- `@Data` generates accessors, mutators, `toString`, `equals`, and `hashCode`.
- `@Builder` provides a fluent builder for constructing instances.
- `@NoArgsConstructor` provides a no-argument constructor.
- `@AllArgsConstructor` provides a constructor accepting `targetType` and `count`.

No validation annotations, transformation logic, persistence annotations, or API-specific resolver logic are declared in this class.

## Data Model

### Target Type

`targetType` has the type `AssignmentTargetType`, imported from `com.openframe.data.document.assignment`. This keeps the DTO aligned with the assignment document model rather than duplicating target-type values as strings or as a second API-only enum.

The provided component does not include the definition of `AssignmentTargetType`, so its concrete enum values and serialization behavior are outside the verified scope of this module document.

### Count

`count` is a primitive `int`. A value of zero is representable directly. Because the field is primitive, the DTO does not distinguish between an absent count and a zero count in its Java object model.

## Object Construction

The generated constructors and builder support two common construction styles.

```java
AssignedItemCount value = new AssignedItemCount(targetType, count);
```

```java
AssignedItemCount value = AssignedItemCount.builder()
        .targetType(targetType)
        .count(count)
        .build();
```

The no-argument constructor and generated setters also support frameworks that instantiate and populate Java beans reflectively.

## Data Flow

The DTO represents the final transfer stage of an assignment-count calculation. The calculation itself is not implemented in this module.

```mermaid
flowchart TD
    Source["Assignment-aware service or repository"] --> Aggregate["Aggregate counts by target type"]
    Aggregate --> Construct["Construct AssignedItemCount"]
    Construct --> Serialize["Serialize as an API value"]
    Serialize --> Consumer["API client or downstream service"]
```

The verified code establishes the DTO shape only. It does not establish a particular controller, GraphQL field, repository query, or serialization format for the object.

## Component Interaction

The interaction boundary is small and type-safe:

```mermaid
sequenceDiagram
    participant Producer as Assignment Producer
    participant Dto as AssignedItemCount
    participant Consumer as API Consumer
    Producer->>Dto: Supply targetType and count
    Dto-->>Consumer: Expose assignment count value
```

`AssignedItemCount` does not call other components. Its only declared dependency is the `AssignmentTargetType` type used by `targetType`.

## Dependency Relationships

### Declared Dependency

The source file imports:

```java
import com.openframe.data.document.assignment.AssignmentTargetType;
```

This is the module's only explicit application-level import. Lombok annotations also introduce a build-time code-generation dependency.

```mermaid
flowchart TD
    Lombok["Lombok annotations"] --> AssignedItemCount["AssignedItemCount"]
    AssignmentType["AssignmentTargetType"] --> AssignedItemCount
    AssignedItemCount --> ApiContracts["API data contract"]
```

### Related Assignment Areas

The module tree contains other assignment-related areas, including API relay assignment types and a Mongo assignment repository. Those areas may participate in producing or routing assignment data, but the supplied `AssignedItemCount` source does not declare direct references to them. They should therefore be treated as neighboring integration areas rather than dependencies of this DTO unless their concrete code confirms a relationship.

## Process Flow

A typical processing sequence using this DTO is:

```mermaid
flowchart TD
    Start["Receive assignment data"] --> Group["Group items by target type"]
    Group --> Count["Count items in each group"]
    Count --> Build["Build AssignedItemCount values"]
    Build --> Return["Return values through an API contract"]
```

The DTO does not perform any of these steps. It is the result container created after the grouping and counting work has been completed elsewhere.

## API and Serialization Considerations

The class uses conventional JavaBean accessors generated by Lombok. This makes it suitable for frameworks that inspect properties through getters and setters, and for serializers that use bean conventions.

The exact external representation is not defined in the supplied class. In particular, the source does not declare:

- JSON property annotations
- GraphQL annotations
- Nullability constraints
- Custom serializers or deserializers
- Validation rules
- A fixed ordering for collections of `AssignedItemCount`

Consumers should rely on the service-level contract that exposes this DTO for the authoritative wire representation.

## Equality and Debugging Behavior

Because `@Data` generates `equals`, `hashCode`, and `toString`, equality and diagnostic output include both declared fields:

- Two instances compare equal when their `targetType` values and `count` values compare equal.
- The `count` value participates in the generated hash code.
- The generated string representation includes the DTO's field values.

`AssignmentTargetType` therefore contributes its own equality and string behavior to the corresponding generated methods.

## Operational Characteristics

Api Dto Assignment has no runtime lifecycle of its own:

- It does not open connections.
- It does not access MongoDB, Kafka, NATS, Redis, or external services.
- It does not cache values.
- It does not schedule work.
- It does not log or emit events.

Its runtime cost is limited to object allocation, field access, and the generated value-object methods.

## Extension Guidelines

When extending `AssignedItemCount`, preserve its role as a transport object:

1. Keep assignment-count calculation in the service or repository layer.
2. Reuse `AssignmentTargetType` for target classification rather than introducing a parallel string field.
3. Add validation only when the owning API contract defines the required invariant.
4. Coordinate changes to field names or types with all consumers of `openframe-api-service-core`.
5. If a new assignment result needs different semantics, prefer a separate DTO over adding ambiguous optional fields to this one.

The published API-service artifact is consumed by OpenFrame OSS Tenant, so public DTO changes should be treated as cross-repository contract changes.

## Summary

Api Dto Assignment is a focused API contract module containing `AssignedItemCount`. The DTO binds an `AssignmentTargetType` to an integer count, with Lombok-generated construction and bean behavior. It contains no business logic and serves as a stable handoff between assignment-count producers and API consumers.
