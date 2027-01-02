# Kafka Listener

The Kafka Listener module is the tenant-cluster consumer entry point for integrated-tool Debezium events in the OpenFrame stream service. It uses Spring Kafka to subscribe to the configured inbound topics, receives a deserialized `CommonDebeziumMessage` together with its message-type header, and delegates processing to `GenericJsonMessageProcessor`.

The listener intentionally contains very little domain logic. Topic selection, activation conditions, message binding, and delegation are its responsibilities. Event deserialization, validation, enrichment, routing, and downstream handling remain in the stream-service processing pipeline.

## Purpose and Scope

Kafka Listener provides the boundary between Kafka and the stream-service event processor for tenant deployments. It:

- Registers a Spring service named `JsonKafkaListener`.
- Activates by default for tenant-cluster operation.
- Subscribes to four configured integrated-tool inbound topics.
- Binds each record payload to `CommonDebeziumMessage`.
- Converts the `KafkaHeader.MESSAGE_TYPE_HEADER` header to `MessageType` through the Kafka configuration layer.
- Passes the payload and message type to `GenericJsonMessageProcessor`.

It does not directly transform Debezium operations, enrich events, publish derived events, or write to a data store.

## Architecture Overview

```mermaid
flowchart LR
    Producer["Integrated Tool Producers"] --> Topics["Tenant Kafka Inbound Topics"]
    Topics --> Listener["JsonKafkaListener"]
    Headers["Message Type Header"] --> Listener
    Listener --> Processor["GenericJsonMessageProcessor"]
    Processor --> Deserializers["Event Deserializers"]
    Deserializers --> Handlers["Message Handlers"]
    Handlers --> Outputs["Stream Service Outputs"]
```

The listener is one stage in the broader Stream Service Core module. The `data-kafka` module supplies Kafka-related models and enumerations used by the listener, while Stream Service Core supplies the processor and subsequent event pipeline.

## Component Inventory

| Component | Role |
| --- | --- |
| `JsonKafkaListener` | Spring Kafka consumer facade and processor delegator. |
| `GenericJsonMessageProcessor` | Processing boundary that receives the Debezium message and its `MessageType`. |
| `CommonDebeziumMessage` | Common payload model bound from the Kafka record body. |
| `MessageType` | Event-family discriminator supplied through the Kafka header. |
| `KafkaHeader.MESSAGE_TYPE_HEADER` | Header key used to locate the message-type metadata. |
| `KafkaConfig.messageTypeConverter` | Converts the UTF-8 header value into a `MessageType`, returning `null` for an unknown value. |

The listener implementation is available in [`JsonKafkaListener.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/listener/JsonKafkaListener.java).

## Activation and Cluster Selection

`JsonKafkaListener` is guarded by:

```java
@ConditionalOnProperty(
    name = "openframe.cluster.mode",
    havingValue = "tenant",
    matchIfMissing = true
)
```

This means the bean is active when `openframe.cluster.mode` is `tenant` or when the property is absent. It is not selected when the application explicitly uses another cluster mode, such as a shared or SaaS mode. The condition prevents tenant-specific topic placeholders from being resolved in deployments that use a different Kafka listener arrangement.

The class comment identifies the complementary shared-deployment listener as `SharedMeshCentralKafkaListener`. That component is outside the Kafka Listener module documented here.

## Subscriptions

The listener declares one `@KafkaListener` method with a single consumer group and four topic placeholders:

| Event family | Configuration key |
| --- | --- |
| MeshCentral events | `openframe.oss-tenant.kafka.topics.inbound.meshcentral-events.name` |
| Fleet MDM events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name` |
| Fleet MDM query-result events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-query-result-events.name` |
| Fleet MDM policy-membership events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-policy-membership-events.name` |

The consumer group is configured with:

```text
spring.oss-tenant.kafka.consumer.group-id
```

Because these values are placeholders, the corresponding tenant Kafka configuration must be available whenever the listener bean is activated. The cluster-mode condition is therefore important: it avoids creating this listener where the tenant topic properties are not expected to exist.

## Message Contract

The method receives two values:

```java
public void listenIntegratedToolsEvents(
        @Payload CommonDebeziumMessage debeziumMessage,
        @Header(KafkaHeader.MESSAGE_TYPE_HEADER) MessageType messageType)
```

### Payload

`CommonDebeziumMessage` is the common Debezium envelope. The listener does not inspect its operation, source, or payload fields. Those concerns are delegated to the processor and downstream handlers.

The broader stream pipeline maps Debezium operation codes such as create, read, update, and delete into operation types in `DebeziumMessageHandler`. That mapping is downstream of the listener and is not performed in `JsonKafkaListener`.

### Message-Type Header

The message type is read from `KafkaHeader.MESSAGE_TYPE_HEADER`. `KafkaConfig` provides a converter that decodes the header as UTF-8, uppercases the value, and calls `MessageType.valueOf(...)`. If conversion fails, the converter logs a warning and returns `null`.

The listener itself does not reject or recover from a `null` message type. The processor and downstream validation logic therefore own the decision about how an unknown or missing type is handled.

## Processing Flow

```mermaid
sequenceDiagram
    participant Kafka as Kafka Broker
    participant Listener as JsonKafkaListener
    participant Processor as GenericJsonMessageProcessor
    participant Pipeline as Stream Processing Pipeline

    Kafka->>Listener: Payload and message type header
    Listener->>Processor: process(debeziumMessage, messageType)
    Processor->>Pipeline: Select deserializer and handler
    Pipeline-->>Processor: Processing result or failure
    Processor-->>Listener: Return from delegation
```

The listener is synchronous from the method's perspective: it receives a record and immediately invokes `process`. The supplied source does not show explicit acknowledgement, retry, error handling, or dead-letter behavior in this class. Those behaviors must be determined from the configured Spring Kafka container and the processor's surrounding configuration.

## Component Interaction

```mermaid
flowchart TD
    Configuration["Tenant Kafka Configuration"] --> Annotation["Kafka Listener Annotation"]
    Annotation --> Consumer["Spring Kafka Consumer"]
    Consumer --> Binding["Payload and Header Binding"]
    Binding --> JsonListener["JsonKafkaListener"]
    JsonListener --> Processor["GenericJsonMessageProcessor"]
    Processor --> TypeDispatch["Message Type Dispatch"]
    TypeDispatch --> Deserializer["Integrated Tool Deserializer"]
    Deserializer --> MessageHandler["Message Handler"]
```

The listener's constructor requires a `GenericJsonMessageProcessor`, making the processor an explicit dependency rather than a service looked up dynamically. This keeps the listener easy to test as a delegation boundary: a test can provide a processor double and verify that both received arguments are forwarded unchanged.

## Downstream Processing Context

After delegation, the processing pipeline can use event-specific deserializers and handlers. The Stream Service Core module includes deserializers for event families such as MeshCentral, Fleet, RMM, Microsoft 365, Google Workspace, command results, and policy activity.

The common handler hierarchy provides the downstream operation model:

1. `DebeziumMessageHandler` maps Debezium operation codes to create, read, update, or delete operations.
2. `GenericMessageHandler` validates, transforms, and dispatches by operation.
3. Specialized handlers publish or otherwise process the transformed event.

For Kafka-backed handlers, `DebeziumKafkaMessageHandler` validates visibility and event validity, transforms the event, and publishes create, read, and update results to a configured destination. Delete handling is intentionally empty in the supplied base implementation. These behaviors belong to the downstream handler layer, not to Kafka Listener.

## Configuration Reference

| Property | Required when | Purpose |
| --- | --- | --- |
| `openframe.cluster.mode` | Always recommended | Enables this listener when set to `tenant`; absence also enables it. |
| `openframe.oss-tenant.kafka.topics.inbound.meshcentral-events.name` | Tenant listener is active | Names the MeshCentral inbound topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name` | Tenant listener is active | Names the Fleet MDM event topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-query-result-events.name` | Tenant listener is active | Names the Fleet MDM query-result topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-policy-membership-events.name` | Tenant listener is active | Names the Fleet MDM policy-membership topic. |
| `spring.oss-tenant.kafka.consumer.group-id` | Tenant listener is active | Sets the Kafka consumer group. |

Kafka Streams has separate configuration in `KafkaStreamsConfig`. Its bootstrap-server and Streams application-id settings are not listener-specific and should not be confused with the `@KafkaListener` topic and group properties documented here.

## Operational Considerations

### Consumer Group Behavior

All four topics are consumed under the same configured group ID. Kafka therefore distributes partitions across the consumer instances in that group, while records from different event families enter the same listener method and are distinguished by their message-type header.

### Header Integrity

The message-type header is part of the routing contract. Producers must emit a value matching a `MessageType` name, case-insensitively. An unknown value produces a warning and a `null` header argument rather than a converter exception according to the supplied `KafkaConfig` implementation.

### Topic Configuration

The listener depends on all four topic placeholders being resolvable when the bean is enabled. A deployment that enables tenant mode without defining one of the topic names can fail during listener registration or application startup.

### Error Boundaries

`JsonKafkaListener` has no local `try`/`catch` block and does not log processing outcomes. Exceptions from message binding or `messageProcessor.process(...)` are consequently handled by the configured Spring Kafka container and application error policies. Retry, recovery, and dead-letter behavior should be configured and documented at that infrastructure layer.

## Testing Guidance

Tests for this module should focus on the listener contract rather than duplicating downstream processing tests:

- Construct the listener with a mocked or stubbed `GenericJsonMessageProcessor`.
- Invoke `listenIntegratedToolsEvents` with a representative `CommonDebeziumMessage` and `MessageType`.
- Verify that `process` receives the exact payload and message type.
- Verify that the listener declares the expected four topic placeholders and consumer group configuration through Spring context or configuration tests.
- Test activation for `tenant`, absent `openframe.cluster.mode`, and a non-tenant mode.
- Test header conversion separately through `KafkaConfig`, including case-insensitive valid values and unknown values.

Downstream deserializer, operation mapping, enrichment, and handler tests should remain in their respective modules so the listener tests stay focused and stable.

## Failure and Troubleshooting Guide

| Symptom | Likely area to inspect |
| --- | --- |
| Listener bean is absent | Check `openframe.cluster.mode`; the listener is disabled for non-tenant values. |
| Application fails while resolving listener properties | Check all four tenant topic names and the consumer group property. |
| Records arrive with a `null` message type | Inspect `KafkaHeader.MESSAGE_TYPE_HEADER` and the producer's enum value. |
| Records reach the listener but are not processed | Inspect `GenericJsonMessageProcessor` dispatch and downstream handler logs. |
| Processing exceptions cause repeated delivery | Inspect Spring Kafka container acknowledgement, retry, and error-handler configuration. |
| Events are consumed by an unexpected instance | Verify the configured consumer group and topic partition assignment. |

## Design Characteristics

- **Single fan-in boundary:** Four integrated-tool topics converge on one method.
- **Configuration-driven deployment:** Topic names and group identity are externalized.
- **Cluster-aware activation:** Tenant-specific listener properties are only used for tenant mode.
- **Thin adapter:** The class delegates rather than embedding event-specific behavior.
- **Header-assisted dispatch:** The payload envelope is accompanied by a message-type discriminator.
- **Extensible processing:** New event families can be added downstream without changing the listener contract, provided they use the established payload and header conventions.

## Source Reference

The implementation documented here is [`JsonKafkaListener.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/listener/JsonKafkaListener.java). The listener belongs to the `openframe-stream-service-core` Maven artifact published by OpenFrame OSS Library.
