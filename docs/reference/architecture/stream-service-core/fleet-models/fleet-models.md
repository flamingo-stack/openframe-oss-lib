# Fleet Models

The Fleet Models module defines the typed Java data contracts used by the stream service for fleet activity, host-activity relationships, and policy-membership records. It is located in the `com.openframe.stream.model.fleet` package within the `openframe-stream-service-core` artifact.

The module is intentionally small: it contains four model classes and does not implement persistence, message consumption, enrichment, validation, or stream orchestration. Its role is to make fleet events safe and predictable to deserialize, pass between stream components, and serialize back to the field names expected by external event payloads.

## Module Location and Artifact

- **Package:** `com.openframe.stream.model.fleet`
- **Artifact:** `com.openframe.oss:openframe-stream-service-core`
- **Published version in this repository:** `7.3.41`
- **Source directory:** `openframe-stream-service-core/src/main/java/com/openframe/stream/model/fleet`

The models are consumed by adjacent stream-service concerns such as event deserializers, event mapping, message handlers, and enrichment services. Those concerns are represented in the module tree, but this document covers only the four fleet model definitions.

## Architecture Overview

Fleet Models form the typed data layer between serialized fleet events and stream-processing components. The two message wrapper classes specialize the shared `DebeziumMessage<T>` contract, while the two plain models represent the records carried by those messages or used by downstream fleet processing.

```mermaid
flowchart LR
    Source["Fleet change event"] --> Deserialize["Event deserializer"]
    Deserialize --> ActivityMessage["ActivityMessage"]
    Deserialize --> HostActivityMessage["HostActivityMessage"]
    ActivityMessage --> Activity["Activity payload"]
    HostActivityMessage --> HostActivity["HostActivity payload"]
    HostActivity --> HostLink["Host and activity identifiers"]
    PolicyEvent["Policy membership event"] --> PolicyMembership["PolicyMembership"]
    ActivityMessage --> Handler["Stream message handler"]
    HostActivityMessage --> Handler
    PolicyMembership --> Handler
```

`Activity` is the generic payload type referenced by `ActivityMessage`; its definition is outside the four components supplied for this module. Consequently, this module establishes the typed boundary for an activity message without duplicating the activity domain model.

## Core Components

### Activity Message

`ActivityMessage` is a typed Debezium message for the activities topic. It extends `DebeziumMessage<Activity>` and inherits the common Debezium envelope behavior from the shared Kafka model library.

Its important contract is the generic payload type:

- `getAfter()` returns an `Activity` rather than a raw `JsonNode`.
- `getBefore()` returns an `Activity` rather than a raw `JsonNode`.
- Lombok `@Data` supplies the usual data-class methods.
- Lombok `@EqualsAndHashCode(callSuper = true)` preserves equality behavior across the inherited Debezium envelope.

The class declares no additional fields or methods. Its value is compile-time typing at the boundary where an activities-topic record enters the stream pipeline.

### Host Activity

`HostActivity` represents the relationship between a host and an activity. It contains two nullable Java `Integer` identifiers:

| JSON field | Java property | Type | Meaning |
|---|---|---|---|
| `host_id` | `hostId` | `Integer` | Identifies the host associated with the activity. |
| `activity_id` | `activityId` | `Integer` | Identifies the activity associated with the host. |

Jackson `@JsonProperty` annotations preserve the snake_case wire format while Java code uses camelCase. Lombok provides a builder, no-argument constructor, all-argument constructor, accessors, `equals`, `hashCode`, and `toString` through `@Builder`, `@NoArgsConstructor`, `@AllArgsConstructor`, and `@Data`.

### Host Activity Message

`HostActivityMessage` is a typed Debezium message for the `host_activities` topic. It extends `DebeziumMessage<HostActivity>` and therefore carries a `HostActivity` payload in the Debezium `before` and `after` positions.

Its contract parallels `ActivityMessage`:

- `getAfter()` returns `HostActivity`.
- `getBefore()` returns `HostActivity`.
- The inherited Debezium metadata remains available through the superclass.
- Lombok generates data methods and equality that includes the superclass.

No topic configuration or deserialization logic is embedded in the class; those responsibilities remain with stream-service infrastructure around the model.

### Policy Membership

`PolicyMembership` represents a host's membership and evaluation state for a policy. It exposes the following serialized fields:

| JSON field | Java property | Type | Meaning |
|---|---|---|---|
| `policy_id` | `policyId` | `Integer` | Identifies the policy. |
| `host_id` | `hostId` | `Integer` | Identifies the host evaluated against the policy. |
| `passes` | `passes` | `Boolean` | Records whether the membership evaluation passes. |
| `created_at` | `createdAt` | `String` | Creation timestamp as supplied by the event payload. |
| `updated_at` | `updatedAt` | `String` | Last-update timestamp as supplied by the event payload. |
| `automation_iteration` | `automationIteration` | `Integer` | Identifies the automation iteration associated with the record. |

The timestamp fields remain strings in this model. The class does not parse, normalize, validate, or otherwise interpret their format. `@JsonProperty` maps each Java property to the snake_case event representation, and Lombok `@Data` supplies the standard data-object methods.

## Data Flow

The message wrappers preserve the Debezium envelope while replacing an untyped JSON payload with a domain-specific Java type. This lets downstream handlers process fleet records without repeatedly converting `JsonNode` values.

```mermaid
sequenceDiagram
    participant Broker as "Kafka or Debezium source"
    participant Decoder as "Fleet event deserializer"
    participant Model as "Fleet Models"
    participant Handler as "Stream message handler"

    Broker->>Decoder: Fleet change record
    Decoder->>Model: Deserialize typed envelope
    Model-->>Decoder: ActivityMessage or HostActivityMessage
    Decoder->>Handler: Forward typed message
    Handler->>Model: Read before and after payloads
    Model-->>Handler: Activity, HostActivity, or policy data
```

The exact topic routing and handler selection are outside this module. The model layer only defines the types that make those interactions explicit.

## Serialization Contract

The module follows a consistent boundary convention:

1. Java property names use camelCase.
2. External payload names use snake_case where the event contract requires it.
3. Jackson annotations explicitly bind identifiers and policy fields to their wire names.
4. Debezium message subclasses retain the shared envelope and specialize only the payload type.
5. No model performs business validation or timestamp conversion.

For example, a `HostActivity` instance is represented on the wire using `host_id` and `activity_id`, while callers access `hostId` and `activityId` in Java. The same mapping approach applies to every field in `PolicyMembership`.

## Dependencies and Responsibilities

### Direct Dependency

`ActivityMessage` and `HostActivityMessage` depend on `com.openframe.kafka.model.debezium.DebeziumMessage`, supplied by the shared Kafka model library. This dependency provides the common change-event envelope and the typed `before` and `after` payload slots.

The plain models depend on Jackson annotations for field-name mapping and Lombok for generated data-object behavior. They do not directly depend on a database client, Kafka client, service framework, or stream processor.

### Responsibility Boundaries

| Concern | Owned by Fleet Models | Owned elsewhere |
|---|---:|---:|
| Typed fleet payload shape | Yes |  |
| Snake_case JSON field mapping | Yes |  |
| Debezium payload specialization | Yes |  |
| Kafka topic subscription |  | Yes |
| Event deserialization setup |  | Yes |
| Message routing and handling |  | Yes |
| Activity enrichment |  | Yes |
| Persistence |  | Yes |
| Timestamp parsing and validation |  | Yes |

This separation keeps the model classes reusable across deserializers, handlers, and enrichment code while avoiding infrastructure behavior in data contracts.

## Usage Guidance

Use `ActivityMessage` when processing records from the activities event stream and `HostActivityMessage` when processing records from the host-activities event stream. Read the inherited Debezium envelope metadata together with the typed `before` and `after` values so create, update, and delete semantics can be handled by the surrounding processor.

Use `HostActivity` when a relationship payload is needed independently of its Debezium envelope, such as when constructing or inspecting the host-to-activity association. Use `PolicyMembership` for policy evaluation and membership event data, preserving the supplied timestamp strings unless a downstream component explicitly owns timestamp parsing.

Because the repository graph has partial coverage, the absence of indexed callers or tests should not be treated as evidence that these public model classes have no consumers. They are part of the published `openframe-stream-service-core` artifact and may be used by downstream applications.

## Summary

Fleet Models provides four focused contracts:

- `ActivityMessage` gives activities-topic changes a typed `Activity` payload.
- `HostActivity` models the host-to-activity association with explicit JSON names.
- `HostActivityMessage` gives host-activities changes a typed `HostActivity` payload.
- `PolicyMembership` models policy evaluation state and lifecycle metadata.

Together, these classes create a stable typed boundary between fleet event serialization and the stream-processing components that consume those events.
