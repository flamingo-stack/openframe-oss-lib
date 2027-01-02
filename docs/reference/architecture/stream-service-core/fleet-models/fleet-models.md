# Fleet Models

## Overview

The Fleet Models module defines the strongly typed Java data objects used by the stream service when it processes fleet activity events. It bridges serialized fleet records and the stream-processing pipeline by providing Jackson-compatible domain models and typed Debezium message wrappers.

The module contains four core components:

| Component | Responsibility |
|---|---|
| `ActivityMessage` | Represents a Debezium message whose `before` and `after` values are typed as `Activity`. |
| `HostActivity` | Represents the relationship between a host and an activity. |
| `HostActivityMessage` | Represents a Debezium message whose `before` and `after` values are typed as `HostActivity`. |
| `PolicyMembership` | Represents a host's membership in a fleet policy, including pass state and lifecycle metadata. |

The models are deliberately lightweight. They do not perform persistence, event routing, enrichment, validation, or business-rule evaluation. Those responsibilities belong to the stream service components that consume these models.

## Architectural Role

Fleet Models sits at the boundary between event deserialization and downstream stream processing. Debezium envelopes are represented by generic infrastructure types, while the models in this module supply the fleet-specific payload types needed by handlers, deserializers, enrichment services, and activity mapping logic.

```mermaid
flowchart LR
    SourceEvents["Fleet Change Events"] --> Deserializers["Event Deserializers"]
    Deserializers --> TypedMessages["Typed Debezium Messages"]
    TypedMessages --> StreamHandlers["Stream Handlers"]
    StreamHandlers --> Enrichment["Enrichment Services"]
    Enrichment --> ActivityMapping["Activity Mapping"]
    FleetRecords["Fleet Records"] --> FleetModels["Fleet Models"]
    FleetModels --> TypedMessages
    FleetModels --> StreamHandlers
```

The two message classes are adapters around the shared `DebeziumMessage<T>` abstraction. They preserve the common Debezium envelope while replacing an untyped JSON payload with a fleet-specific Java type.

```mermaid
classDiagram
    class DebeziumMessage~T~ {
        +T before
        +T after
        +metadata
    }

    class ActivityMessage {
        +Activity before
        +Activity after
    }

    class HostActivityMessage {
        +HostActivity before
        +HostActivity after
    }

    class Activity {
        <<external fleet model>>
    }

    class HostActivity {
        +Integer hostId
        +Integer activityId
    }

    DebeziumMessage~T~ <|-- ActivityMessage
    DebeziumMessage~T~ <|-- HostActivityMessage
    ActivityMessage --> Activity
    HostActivityMessage --> HostActivity
```

## Data Models

### Activity Message

`ActivityMessage` extends `DebeziumMessage<Activity>`. It is the typed envelope for activity-topic records. The inherited `before` and `after` accessors return `Activity` values rather than generic JSON nodes, allowing consumers to use compile-time types when handling inserts, updates, and deletes.

The class uses Lombok's data and equality annotations, including superclass equality. It declares no additional fields or behavior, so its purpose is to bind the generic Debezium envelope to the fleet activity payload.

### Host Activity

`HostActivity` models the association between a host and an activity. It contains two integer identifiers:

| JSON field | Java property | Meaning |
|---|---|---|
| `host_id` | `hostId` | Identifier of the host associated with the activity. |
| `activity_id` | `activityId` | Identifier of the associated activity. |

The class supports no-argument construction, all-argument construction, a builder, generated accessors, and generated equality methods through Lombok. Jackson annotations explicitly map the snake-case event fields to Java camel-case properties.

### Host Activity Message

`HostActivityMessage` extends `DebeziumMessage<HostActivity>`. It provides the typed envelope for host-activity topic records and gives consumers typed `before` and `after` values during change-event processing.

Like `ActivityMessage`, it adds no event-handling logic. Its value is the type specialization that lets deserialization and stream handlers work with `HostActivity` without manually navigating JSON trees.

### Policy Membership

`PolicyMembership` models the relationship between a policy and a host, together with the membership evaluation state and audit-like timestamps.

| JSON field | Java property | Type | Meaning |
|---|---|---|---|
| `policy_id` | `policyId` | `Integer` | Identifier of the fleet policy. |
| `host_id` | `hostId` | `Integer` | Identifier of the host evaluated against the policy. |
| `passes` | `passes` | `Boolean` | Whether the host currently passes the policy. |
| `created_at` | `createdAt` | `String` | Creation timestamp as supplied by the event payload. |
| `updated_at` | `updatedAt` | `String` | Most recent update timestamp as supplied by the event payload. |
| `automation_iteration` | `automationIteration` | `Integer` | Automation iteration associated with the membership evaluation. |

All fields are nullable reference types. This is consistent with event-driven deserialization, where a partial record may occur in a change envelope or where a source system may omit a value.

## Event Data Flow

The following flow shows how a fleet record becomes a typed object available to downstream processing. The module itself supplies the model and envelope types; deserializers and handlers perform the surrounding work.

```mermaid
sequenceDiagram
    participant Source as "Fleet Event Source"
    participant Deserializer as "Fleet Deserializer"
    participant Message as "Typed Message"
    participant Handler as "Stream Handler"
    participant Service as "Enrichment Service"

    Source->>Deserializer: Serialized Debezium record
    Deserializer->>Message: Build ActivityMessage or HostActivityMessage
    Message->>Handler: Expose typed before and after values
    Handler->>Service: Forward fleet payload and event context
    Service-->>Handler: Enriched activity data
```

For policy membership records, the same model can be passed through the relevant stream-processing path as a `PolicyMembership` value. The model maps event field names but does not determine whether a membership passes or how automation iterations are applied.

## Serialization And Naming Contract

The fleet payloads use snake-case JSON field names. `HostActivity` and `PolicyMembership` declare `@JsonProperty` mappings so Jackson can deserialize those names into Java properties without requiring a global naming strategy.

The message wrappers rely on the generic type parameter passed to `DebeziumMessage<T>`:

```java
ActivityMessage extends DebeziumMessage<Activity>
HostActivityMessage extends DebeziumMessage<HostActivity>
```

As a result, the payload type is part of the Java API exposed to consumers. A consumer can distinguish an activity change from a host-activity change through the wrapper type while retaining the common Debezium envelope behavior.

## Responsibilities And Boundaries

### Responsibilities

- Define fleet-specific payload shapes used by stream processing.
- Map snake-case event fields to Java property names.
- Specialize generic Debezium envelopes with concrete payload types.
- Provide Lombok-generated construction, accessors, and equality behavior where appropriate.
- Preserve nullable values received from event sources through wrapper types such as `Integer`, `Boolean`, and `String`.

### Non-Responsibilities

- Consuming Kafka records.
- Selecting event handlers or mapping source event types.
- Enriching fleet activity data.
- Persisting records or updating projections.
- Validating policy membership semantics.
- Parsing timestamps into a domain-specific time type.

These boundaries keep Fleet Models stable as a shared contract between deserialization and processing layers.

## Usage Guidance

Use `ActivityMessage` when the Debezium payload represents an activity record and `HostActivityMessage` when it represents a host-activity relationship. Read the inherited `before` and `after` values according to the operation represented by the Debezium envelope.

Use `HostActivity` for the compact relationship payload and `PolicyMembership` for policy evaluation state. Treat identifier and status fields as nullable unless the consuming workflow has already established the source record's completeness.

When adding a field, preserve the source JSON name with an explicit `@JsonProperty` mapping if it is not identical to the Java property name. Changes to message wrapper generic types should be treated as API changes because downstream handlers and deserializers depend on those types.

## Component Summary

```mermaid
flowchart TD
    ActivityModel["Activity"] --> ActivityMessage["ActivityMessage"]
    HostActivityModel["HostActivity"] --> HostActivityMessage["HostActivityMessage"]
    PolicyMembershipModel["PolicyMembership"] --> FleetProcessing["Fleet Processing"]
    ActivityMessage --> FleetProcessing
    HostActivityMessage --> FleetProcessing
```

Fleet Models is therefore a small contract module with a broad integration surface: it supplies the typed records that allow the stream service to process fleet events without coupling every consumer to raw JSON structures.
