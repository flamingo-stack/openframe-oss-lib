# Message Handlers

The Message Handlers module is the dispatch and delivery boundary for Debezium-derived tool events in the OpenFrame Stream Service Core. It accepts a deserialized change event plus enrichment data, validates the event, translates it into a destination-specific model, routes it according to the Debezium operation, and delivers it to either Kafka or Loki.

The module is implemented in the `com.openframe.stream.handler` package and publishes the common `MessageHandler` contract. It is part of the Maven artifact `com.openframe.oss:openframe-stream-service-core` version `7.3.41`.

## Responsibilities

- Define a destination-neutral handler contract through `MessageHandler`.
- Normalize Jackson deserialization settings in `GenericMessageHandler`.
- Map Debezium operation codes to `OperationType` values in `DebeziumMessageHandler`.
- Convert source messages into destination models through `LogEventMapper`.
- Publish integrated tool events to Kafka through `DebeziumKafkaMessageHandler` and `TenantDebeziumKafkaMessageHandler`.
- Persist tool-event logs to Loki through `LokiLogEventHandler` with bounded retry and duplicate detection.
- Enforce tenant identity for the primary Debezium validation path through `TenantIdRequiredDebeziumEventValidator`.

## Architecture Overview

The module uses a template-method hierarchy. The generic base class owns the lifecycle, the Debezium base class owns operation extraction and source typing, and concrete handlers own destination-specific transformation and delivery.

```mermaid
flowchart TD
    Listener["Kafka Listener"] --> Contract["MessageHandler"]
    Contract --> Generic["GenericMessageHandler"]
    Generic --> Validate["Validate Message"]
    Validate --> Transform["Transform With Enrichment"]
    Transform --> Operation["Resolve Debezium Operation"]
    Operation --> Create["Create"]
    Operation --> Read["Read"]
    Operation --> Update["Update"]
    Operation --> Delete["Delete"]
    Create --> Kafka["Kafka Handler"]
    Read --> Kafka
    Update --> Kafka
    Create --> Loki["Loki Handler"]
    Read --> Loki
    Update --> Loki
    Delete --> Drop["No Destination Action"]
```

## Handler Hierarchy

```mermaid
classDiagram
    class MessageHandler {
        <<interface>>
        +getType()
        +getDestination()
        +handle(message, extraParams)
    }
    class GenericMessageHandler {
        <<abstract>>
        #mapper
        +handle(message, extraParams)
        #isValidMessage(message)
        #pushData(data, operationType)
        #transform(message, extraParams)
        #getOperationType(message)
        #handleCreate(data)
        #handleRead(data)
        #handleUpdate(data)
        #handleDelete(data)
    }
    class DebeziumMessageHandler {
        <<abstract>>
        #getOperationType(message)
        #transform(message, extraParams)
    }
    class DebeziumKafkaMessageHandler {
        <<abstract>>
        #getTopic()
        #handleCreate(event)
        #buildMessageBrokerKey(event)
    }
    class TenantDebeziumKafkaMessageHandler {
        -topic
        #getTopic()
    }
    class LokiLogEventHandler {
        -repository
        -retry
        #handleCreate(event)
        -isSaved(event)
    }
    GenericMessageHandler ..|> MessageHandler
    DebeziumMessageHandler --|> GenericMessageHandler
    DebeziumKafkaMessageHandler --|> DebeziumMessageHandler
    TenantDebeziumKafkaMessageHandler --|> DebeziumKafkaMessageHandler
    LokiLogEventHandler --|> DebeziumMessageHandler
```

## Processing Flow

A caller invokes `handle` with a `DeserializedDebeziumMessage` and `IntegratedToolEnrichedData`. `GenericMessageHandler` first applies validation. If validation succeeds, it transforms the source message, resolves the operation, and invokes the corresponding operation hook.

```mermaid
sequenceDiagram
    participant Listener as "Kafka Listener"
    participant Handler as "Message Handler"
    participant Validator as "Event Validator"
    participant Mapper as "Log Event Mapper"
    participant Destination as "Kafka or Loki"

    Listener->>Handler: handle(message, enrichment)
    Handler->>Validator: Validate source message
    Validator-->>Handler: Valid or invalid
    alt message is valid
        Handler->>Mapper: Transform source and enrichment
        Mapper-->>Handler: Destination model
        Handler->>Handler: Resolve operation code
        Handler->>Destination: Deliver create, read, or update
        Destination-->>Handler: Delivery result
    else message is invalid
        Handler-->>Listener: Drop event
    end
```

## Core Components

### Message Handler

`MessageHandler` is the public contract for all handlers in this module. It exposes two classification methods and one processing method:

- `getType()` identifies the handler category through `EventHandlerType`.
- `getDestination()` identifies the downstream destination through `Destination`.
- `handle(message, extraParams)` processes a Debezium message with enrichment data.

The generic bounds require source messages to extend `DeserializedDebeziumMessage` and enrichment data to extend `IntegratedToolEnrichedData`. This keeps all implementations aligned with the stream service's event model.

### Generic Message Handler

`GenericMessageHandler` provides the reusable lifecycle:

1. Rebuild the supplied Jackson `ObjectMapper`.
2. Enable `ACCEPT_EMPTY_STRING_AS_NULL_OBJECT` on the rebuilt mapper.
3. Validate the message.
4. Transform the message and enrichment data.
5. Resolve the operation type.
6. Dispatch to `handleCreate`, `handleRead`, `handleUpdate`, or `handleDelete`.

The default validator accepts every message, so concrete handlers must override `isValidMessage` when destination-specific checks are required. An unknown or missing operation produces no dispatch because `pushData` is called only when an operation type is resolved.

### Debezium Message Handler

`DebeziumMessageHandler` specializes the generic lifecycle for Debezium records. It translates the Debezium operation codes as follows:

| Debezium code | Operation |
|---|---|
| `c` | Create |
| `r` | Read or snapshot read |
| `u` | Update |
| `d` | Delete |
| Any other value | No operation |

The class leaves transformation abstract and supplies `IntegratedToolEnrichedData` as the enrichment type. It is the shared parent for both Kafka and Loki delivery paths.

### Debezium Kafka Message Handler

`DebeziumKafkaMessageHandler` transforms a Debezium message into an `IntegratedToolEvent` using `LogEventMapper`, then publishes it with `BaseRetryingKafkaProducer`.

Its destination metadata is fixed to:

- Handler type: `EventHandlerType.COMMON_TYPE`
- Destination: `Destination.KAFKA_PINOT`

Create, read, and update all publish to the configured topic. Delete is intentionally a no-op in this implementation. The broker key is deterministic:

1. Use `deviceId-toolType` when a device ID exists.
2. Otherwise use `userId-toolType` when a user ID exists.
3. Otherwise use `toolType`.

This ordering favors device-level event grouping while retaining a user-level fallback.

### Tenant Debezium Kafka Message Handler

`TenantDebeziumKafkaMessageHandler` is the Spring-managed tenant delivery implementation. It is created only when an `OssTenantRetryingKafkaProducer` bean is available, due to `@ConditionalOnBean`.

The target topic is injected from:

```text
openframe.oss-tenant.kafka.topics.outbound.integrated-tool-events
```

This class supplies the tenant producer and topic while reusing all validation, transformation, operation dispatch, and key construction from its parent.

### Loki Log Event Handler

`LokiLogEventHandler` transforms a Debezium message into a `LokiLogEvent` and saves it through `LokiLogEventRepository`.

Its destination metadata is fixed to:

- Handler type: `EventHandlerType.COMMON_TYPE`
- Destination: `Destination.LOKI_EVENT_LOG`

The handler uses a `RetryTemplate` with the following policy:

- Up to six attempts.
- Initial delay of one second.
- Exponential multiplier of two.
- Maximum delay of 30 seconds.
- Retry `LokiPushException` and `LokiQueryException`.
- Do not retry `LokiPushRejectedException`.

When Loki rejects a write, the handler checks whether the event is already present by tenant, tool type, event timestamp, and tool-event ID. An already stored event is treated as an idempotent success and logged at debug level. If it is not present, the event is logged as lost at error level. As with the Kafka handler, read and update reuse create behavior and delete is a no-op.

### Tenant ID Required Debezium Event Validator

`TenantIdRequiredDebeziumEventValidator` is the primary Spring bean implementing `DebeziumEventValidator`. It rejects messages whose resolved tenant ID is null or blank, logs the tool-event ID, and prevents the event from entering the destination pipeline.

The validator is used by the Kafka handler through constructor injection. `LokiLogEventHandler` also receives a validator, but its overridden validation path delegates directly to that injected validator. The validator therefore provides the tenant boundary for both destination flows when selected by Spring configuration.

## Validation and Delivery Semantics

The effective validation path is destination-specific:

- Kafka requires the message to be visible and to pass the injected `DebeziumEventValidator`.
- Loki delegates validity to its injected event validator.
- The primary validator rejects missing tenant identity.
- Invalid messages are dropped before transformation and delivery.
- Unknown operation codes are ignored after validation and transformation because no operation hook is selected.
- Delete operations currently have no side effect in either concrete destination handler.

```mermaid
flowchart LR
    Source["Deserialized Debezium Message"] --> Visible{{"Visible for Kafka?"}}
    Visible -->|"No"| Dropped["Dropped"]
    Visible -->|"Yes"| Tenant{{"Tenant ID Present?"}}
    Tenant -->|"No"| Dropped
    Tenant -->|"Yes"| Mapped["Map to Destination Model"]
    Mapped --> Op{{"Operation Code"}}
    Op -->|"c, r, or u"| Delivered["Deliver Event"]
    Op -->|"d"| Ignored["No-op Delete"]
    Op -->|"Other or missing"| Ignored
```

## Configuration Surface

The module itself requires collaborators supplied by the surrounding stream service:

| Collaborator | Role |
|---|---|
| Jackson `ObjectMapper` | Base mapper rebuilt with tolerant empty-string handling |
| `DebeziumEventValidator` | Validates source events, including tenant identity |
| `LogEventMapper` | Creates Kafka and Loki destination models |
| `BaseRetryingKafkaProducer` | Publishes integrated tool events |
| `OssTenantRetryingKafkaProducer` | Tenant-specific Kafka producer |
| `LokiLogEventRepository` | Saves and queries Loki tool events |
| `IntegratedToolEnrichedData` | Carries enrichment used during transformation |

The tenant Kafka topic is configured with `openframe.oss-tenant.kafka.topics.outbound.integrated-tool-events`. The tenant handler is conditional on the tenant producer bean, allowing deployments without that producer to omit the tenant Kafka path.

## Operational Considerations

- Monitor dropped-event logs from `TenantIdRequiredDebeziumEventValidator`; they indicate unresolved tenant context.
- Monitor Loki retry warnings and terminal rejection errors. A rejection can represent either an already stored duplicate or a genuinely lost event, so the follow-up lookup is significant.
- Preserve the broker-key construction rules when changing event identity fields, because they affect Kafka partitioning and event grouping.
- Treat delete handling as an explicit product behavior. Adding deletion delivery requires changes to both concrete handlers and the destination data model.
- Keep operation-code handling aligned with Debezium conventions, especially the distinction between `r` snapshot reads and `c` inserts.

## Module Boundaries

The Message Handlers module coordinates with adjacent stream-service concerns but does not define them. Kafka input registration belongs to the Kafka listener layer, source-to-model conversion belongs to mapping and model components, and destination clients belong to the Kafka and Loki data modules. This module owns the orchestration policy that connects those concerns.

The repository publishes the stream handler implementation as part of `com.openframe.oss:openframe-stream-service-core:7.3.41`. Consumers should depend on the public handler contract and configured destination behavior rather than on private operation-hook implementations.
