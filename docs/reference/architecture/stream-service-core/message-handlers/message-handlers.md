# Message Handlers

The Message Handlers module is the dispatch and delivery boundary for Debezium-derived stream events in the OpenFrame Stream Service Core. It validates incoming change events, enriches and transforms them into destination-specific records, routes them according to the Debezium operation code, and delivers them to Kafka or Loki.

The module is implemented in the `com.openframe.stream.handler` package and is published as part of `com.openframe.oss:openframe-stream-service-core` version `7.3.41`.

## Purpose and Scope

Message Handlers standardizes processing for events received from the stream pipeline. Its responsibilities are to:

- Expose a common handler contract through `MessageHandler`.
- Rebuild the Jackson mapper with tolerant empty-string handling.
- Validate Debezium messages before transformation.
- Translate Debezium operation codes into create, read, update, and delete actions.
- Transform source messages into destination models through `LogEventMapper`.
- Publish integrated-tool events to Kafka with stable broker keys.
- Persist tool-event logs to Loki with bounded retry and duplicate detection.
- Require a tenant identifier before events enter tenant-aware processing.

The module does not deserialize Kafka records itself, define the Kafka listener, or perform event-type mapping. Those concerns belong to adjacent stream-service modules such as the Kafka listener, event deserializers, event mapping, and enrichment services.

## Architecture Overview

The handler hierarchy separates protocol-independent dispatch from destination-specific delivery:

```mermaid
flowchart TD
    Input["Deserialized Debezium Message"] --> Contract["Message Handler Contract"]
    Contract --> Generic["Generic Message Handler"]
    Generic --> Validation["Message Validation"]
    Validation --> Transform["Destination Transformation"]
    Transform --> Operation["Operation Dispatch"]
    Operation --> Kafka["Kafka Delivery"]
    Operation --> Loki["Loki Delivery"]
    Kafka --> Integrated["Integrated Tool Event"]
    Loki --> LogEvent["Loki Log Event"]
```

`GenericMessageHandler` owns the processing template. `DebeziumMessageHandler` adds Debezium operation parsing and the shared enriched-data type. Concrete handlers then provide validation, mapping, and delivery behavior for a destination.

## Component Responsibilities

### Message Handler Contract

`MessageHandler<U, V>` is the public abstraction for a destination handler. It requires implementations to expose:

- `getType()`, which identifies the event-handler category.
- `getDestination()`, which identifies the downstream destination.
- `handle(message, extraParams)`, which processes a deserialized message and its enrichment data.

Both concrete handlers in this module report `EventHandlerType.COMMON_TYPE`, while their destinations differ: Kafka handlers use `Destination.KAFKA_PINOT`, and the Loki handler uses `Destination.LOKI_EVENT_LOG`.

Source: [`MessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/MessageHandler.java)

### Generic Message Handler

`GenericMessageHandler<T, U, V>` defines the reusable processing template:

1. A Jackson `ObjectMapper` is rebuilt with `ACCEPT_EMPTY_STRING_AS_NULL_OBJECT` enabled.
2. `handle` calls `isValidMessage`.
3. A valid message is transformed with the supplied enrichment data.
4. The handler obtains an `OperationType`.
5. `pushData` dispatches to `handleRead`, `handleCreate`, `handleUpdate`, or `handleDelete`.

The base implementation accepts every message, but subclasses override validation when destination-specific checks are required. The operation callbacks are abstract, making delivery semantics explicit for every destination.

Source: [`GenericMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/GenericMessageHandler.java)

### Debezium Message Handler

`DebeziumMessageHandler<T, U>` specializes the generic template for `DeserializedDebeziumMessage` inputs and `IntegratedToolEnrichedData` enrichment. It maps Debezium operation codes as follows:

| Debezium code | Operation | Dispatch method |
|---|---|---|
| `c` | Create | `handleCreate` |
| `r` | Read or snapshot | `handleRead` |
| `u` | Update | `handleUpdate` |
| `d` | Delete | `handleDelete` |

A null message, a missing payload operation, or an unrecognized operation produces no dispatch because `getOperationType` returns `null`. The class leaves transformation abstract so each destination can produce its own output model.

Source: [`DebeziumMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/DebeziumMessageHandler.java)

## Kafka Delivery Path

`DebeziumKafkaMessageHandler` converts a Debezium message and its enriched data into an `IntegratedToolEvent` using `LogEventMapper`. Create, read, and update operations all publish through the same `handleCreate` path. Delete is intentionally a no-op in the current implementation because the destination represents event records rather than a mutable entity projection.

The Kafka message key is selected in this order:

1. Device ID plus tool type, when a device ID exists.
2. User ID plus tool type, when a user ID exists and there is no device ID.
3. Tool type, as the fallback.

This key strategy groups related events while preserving a usable key when an event has no device or user identity. The handler publishes through `BaseRetryingKafkaProducer`, allowing the injected producer implementation to provide retry behavior.

Kafka validation requires both conditions below:

- The Debezium message is visible: `isVisible` must be `true`.
- The injected `DebeziumEventValidator` accepts the message.

The abstract `getTopic()` method keeps topic selection outside the common Kafka behavior.

Source: [`DebeziumKafkaMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/DebeziumKafkaMessageHandler.java)

### Tenant Kafka Handler

`TenantDebeziumKafkaMessageHandler` is the Spring component that supplies tenant-specific Kafka configuration. It is created only when an `OssTenantRetryingKafkaProducer` bean exists, using `@ConditionalOnBean`.

The outbound topic is read from:

```text
openframe.oss-tenant.kafka.topics.outbound.integrated-tool-events
```

This design keeps the shared transformation and keying logic in the abstract handler while allowing tenant deployments to opt into Kafka delivery through configuration and bean availability.

Source: [`TenantDebeziumKafkaMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/TenantDebeziumKafkaMessageHandler.java)

## Loki Delivery Path

`LokiLogEventHandler` maps each accepted Debezium message to a `LokiLogEvent` and saves it through `LokiLogEventRepository`. Create, read, and update operations share the save path. Delete is currently a no-op, matching the append-oriented nature of tool-event logs.

The handler uses a `RetryTemplate` configured with:

- Six maximum attempts.
- An initial one-second delay.
- Exponential backoff with a multiplier of two.
- A maximum delay of thirty seconds.
- Retries for `LokiPushException` and `LokiQueryException`.
- No retry for `LokiPushRejectedException`.

A rejected push is checked for idempotency by querying Loki with tenant ID, tool type, event timestamp, and tool-event ID. If the event is already present, the rejection is logged as an already-held event. Otherwise, the handler logs that the event details were lost. Non-rejection retry failures are logged with the attempt number and total attempt count.

Unlike the Kafka handler, Loki validation delegates directly to `DebeziumEventValidator` and does not add the Kafka visibility check.

Source: [`LokiLogEventHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/LokiLogEventHandler.java)

## Tenant Validation

`TenantIdRequiredDebeziumEventValidator` is the primary Spring implementation of `DebeziumEventValidator`. It rejects a message when its tenant ID is null or blank and logs the associated tool-event ID. Otherwise, it accepts the message.

Because the validator is marked `@Primary`, it is the default validator when multiple validator implementations are available in the application context. This ensures that tenant identity is enforced consistently for injected handler dependencies.

Source: [`TenantIdRequiredDebeziumEventValidator.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/TenantIdRequiredDebeziumEventValidator.java)

## End-to-End Processing Flow

```mermaid
sequenceDiagram
    participant Listener as "Kafka Listener"
    participant Handler as "Message Handler"
    participant Validator as "Event Validator"
    participant Mapper as "Log Event Mapper"
    participant Destination as "Kafka or Loki"

    Listener->>Handler: Deserialized message and enriched data
    Handler->>Validator: Validate message
    Validator-->>Handler: Accept or reject
    alt message rejected
        Handler-->>Listener: No destination write
    else message accepted
        Handler->>Mapper: Transform message
        Mapper-->>Handler: Destination model
        Handler->>Handler: Parse operation code
        Handler->>Destination: Dispatch create, read, update, or delete
        Destination-->>Handler: Delivery result
        Handler-->>Listener: Processing complete
    end
```

For a valid Kafka event, the detailed flow is:

```mermaid
flowchart LR
    Debezium["Debezium Message"] --> Visible["Visible and Tenant Valid"]
    Visible --> MapKafka["Map to Integrated Tool Event"]
    MapKafka --> Key["Build Device, User, or Tool Key"]
    Key --> Topic["Resolve Configured Topic"]
    Topic --> Publish["Publish with Retrying Producer"]

    Debezium --> MapLoki["Map to Loki Log Event"]
    MapLoki --> Save["Save with Retry Template"]
    Save --> Rejected{{"Push Rejected?"}}
    Rejected -->|"No"| Complete["Complete"]
    Rejected -->|"Yes"| Query["Check Existing Event"]
    Query --> Complete
```

## Operation Semantics

The current operation behavior is intentionally uniform for append-style destinations:

| Operation | Kafka | Loki |
|---|---|---|
| Create | Publish an integrated-tool event | Save a Loki log event |
| Read | Publish through the create path | Save through the create path |
| Update | Publish through the create path | Save through the create path |
| Delete | No-op | No-op |

The read-to-create reuse is suitable for snapshot and replay events because both destinations receive an event representation rather than an in-place update command. Delete handling remains an extension point for future destination-specific deletion or tombstone behavior.

## Dependencies and Integration Boundaries

Message Handlers depend on the following adjacent contracts and services:

- `DeserializedDebeziumMessage` supplies the Debezium payload, visibility, tenant, device, user, and tool-event identity fields.
- `IntegratedToolEnrichedData` carries enrichment produced earlier in the stream pipeline.
- `LogEventMapper` creates `IntegratedToolEvent` and `LokiLogEvent` output models.
- `DebeziumEventValidator` provides pluggable event validation, with tenant-required validation as the primary implementation.
- `BaseRetryingKafkaProducer` and `OssTenantRetryingKafkaProducer` provide Kafka publication.
- `LokiLogEventRepository` provides Loki persistence and lookup for duplicate detection.
- `OperationType`, `Destination`, and `EventHandlerType` provide the common routing vocabulary.

The Kafka listener and event deserializer modules should provide already-deserialized inputs. The enrichment services should populate `IntegratedToolEnrichedData` before invoking a handler. The event mapping and fleet-model modules define the source classifications and models consumed upstream; they are not duplicated here.

## Error Handling and Observability

- Invalid Kafka messages are dropped before transformation when they are invisible or fail validation.
- Missing tenant IDs are logged as errors with the tool-event ID.
- Unknown or missing Debezium operation codes result in no operation dispatch.
- Loki transient push and query failures are retried with exponential backoff.
- Loki rejected pushes are not retried blindly; the repository is queried to distinguish an already-persisted event from a genuinely lost event.
- Retry failures other than explicit push rejection are logged as warnings with retry context.
- The handlers do not throw a destination-specific exception from their normal operation-dispatch methods after handling the configured retry scenarios; surrounding stream infrastructure controls the broader consumer lifecycle.

## Extension Points

A new destination handler should generally:

1. Implement or extend `MessageHandler` and the Debezium handler hierarchy.
2. Define destination metadata through `getType()` and `getDestination()`.
3. Implement destination-specific validation.
4. Transform `DeserializedDebeziumMessage` plus `IntegratedToolEnrichedData` into the destination model.
5. Define create, read, update, and delete semantics explicitly.
6. Decide whether operation handling is idempotent and how retries are bounded.
7. Register the handler with Spring only when its required infrastructure beans are available.

When adding a Kafka specialization, retain the common key-building behavior unless the destination has a documented partitioning requirement. When adding a persistence destination, provide duplicate detection if the downstream service can reject records that are already stored.

## Source Files

- [`DebeziumKafkaMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/DebeziumKafkaMessageHandler.java)
- [`DebeziumMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/DebeziumMessageHandler.java)
- [`GenericMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/GenericMessageHandler.java)
- [`LokiLogEventHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/LokiLogEventHandler.java)
- [`MessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/MessageHandler.java)
- [`TenantDebeziumKafkaMessageHandler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/TenantDebeziumKafkaMessageHandler.java)
- [`TenantIdRequiredDebeziumEventValidator.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/handler/TenantIdRequiredDebeziumEventValidator.java)
