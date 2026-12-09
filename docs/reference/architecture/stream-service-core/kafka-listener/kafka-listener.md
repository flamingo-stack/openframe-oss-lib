# Kafka Listener

The Kafka Listener module is the tenant-cluster ingress point for integrated-tool Debezium events in the OpenFrame stream service. It binds Spring Kafka to four configured inbound topics, converts the Kafka message type header into a `MessageType`, and delegates the decoded Debezium envelope to `GenericJsonMessageProcessor` for deserialization, enrichment, routing, and destination-specific handling.

The module is intentionally thin: it owns listener activation, topic subscription, consumer-group identity, and extraction of the message-type header. It does not transform event payloads or implement business handlers itself.

## Purpose and Scope

Kafka Listener provides the following responsibilities:

- Registers a Spring-managed Kafka consumer service.
- Activates the consumer for tenant-cluster deployments.
- Subscribes to the configured MeshCentral and Fleet MDM inbound topics.
- Receives a `CommonDebeziumMessage` payload.
- Reads the `KafkaHeader.MESSAGE_TYPE_HEADER` header as a `MessageType`.
- Sends the envelope and message type to `GenericJsonMessageProcessor`.
- Uses the configured tenant consumer group so Kafka distributes records among instances of the stream service.

The following concerns are outside this module:

- Payload-to-domain conversion, which is handled by message deserializers.
- Enrichment of event data, which is selected by message type.
- Destination routing and business-side effects, which are handled by registered message handlers.
- Kafka Streams topology configuration, which is separate from this record listener.

## Position in the Stream Service

Kafka Listener belongs to the `stream-service-core` library. Its immediate downstream collaborator is `GenericJsonMessageProcessor`. The processor assembles the deserializers, enrichment services, and message handlers contributed by the wider stream service.

```mermaid
flowchart LR
    Kafka["Tenant Kafka Cluster"] --> Topics["Configured Inbound Topics"]
    Topics --> Listener["JsonKafkaListener"]
    Listener --> Header["MessageType Header"]
    Listener --> Envelope["CommonDebeziumMessage Payload"]
    Header --> Processor["GenericJsonMessageProcessor"]
    Envelope --> Processor
    Processor --> Deserialize["Typed Event Deserializer"]
    Deserialize --> Enrich["Data Enrichment Service"]
    Enrich --> Route["Message Handler Routing"]
    Route --> Destinations["Configured Destinations"]
```

## Component Structure

### JsonKafkaListener

`JsonKafkaListener` is a Spring `@Service` with one injected dependency: `GenericJsonMessageProcessor`.

Its public listener method is:

```java
public void listenIntegratedToolsEvents(
        @Payload CommonDebeziumMessage debeziumMessage,
        @Header(KafkaHeader.MESSAGE_TYPE_HEADER) MessageType messageType)
```

The method has no branching or local error policy. Once Spring Kafka resolves the payload and header, it calls `messageProcessor.process(debeziumMessage, messageType)`.

Source: [`JsonKafkaListener.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/listener/JsonKafkaListener.java)

### GenericJsonMessageProcessor

The processor is the listener's application-level handoff point. At construction time it indexes three plugin collections:

1. `MessageHandler` implementations by event-handler type and destination.
2. `DataEnrichmentService` implementations by enrichment-service type.
3. `KafkaMessageDeserializer` implementations by `MessageType`.

For each received record, it:

1. Finds the deserializer for the header's `MessageType`.
2. Deserializes the common Debezium envelope.
3. Stops when deserialization returns `null` or the event is marked to skip processing.
4. Stores the message type on the deserialized event.
5. Selects the enrichment service associated with the message type.
6. Selects handlers for the event-handler type.
7. Iterates over the destinations declared by the message type.
8. Skips explicitly excluded destinations or destinations without a registered handler.
9. Invokes each applicable handler.

This design keeps the Kafka callback independent of the growing set of integrated-tool event types.

## Activation and Deployment Mode

The listener is guarded by:

```java
@ConditionalOnProperty(
        name = "openframe.cluster.mode",
        havingValue = "tenant",
        matchIfMissing = true
)
```

Therefore, it is active when `openframe.cluster.mode` is `tenant` or when the property is absent. It is not created when the property has another value. The condition is important because the topic placeholders reference tenant Kafka configuration. Creating this listener without the tenant properties would cause unresolved placeholder failures during application startup.

The class documentation identifies this component as the tenant-cluster consumer fan-in. Shared SaaS deployments use a separate listener arrangement rather than this tenant listener.

```mermaid
flowchart TD
    Start["Application Startup"] --> Mode{"Tenant Mode?"}
    Mode -->|"Yes or property missing"| Create["Create JsonKafkaListener"]
    Mode -->|"No"| Skip["Do Not Create Tenant Listener"]
    Create --> Resolve["Resolve Tenant Topic and Group Properties"]
    Resolve --> Subscribe["Subscribe to Kafka Topics"]
    Skip --> Shared["Use Deployment-Specific Shared Listener"]
```

## Topic Subscription

The listener subscribes to four topics through configuration placeholders:

| Event source | Configuration key |
| --- | --- |
| MeshCentral events | `openframe.oss-tenant.kafka.topics.inbound.meshcentral-events.name` |
| Fleet MDM events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name` |
| Fleet MDM query-result events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-query-result-events.name` |
| Fleet MDM policy-membership events | `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-policy-membership-events.name` |

The consumer group is resolved from:

```text
spring.oss-tenant.kafka.consumer.group-id
```

Topic names and the group ID are not hard-coded in Java. This allows deployment configuration to select the physical topics and lets multiple service instances share consumption through the same group.

## Message Contract

### Payload

The listener expects a `CommonDebeziumMessage`. This is the common envelope supplied by the Kafka integration layer for Debezium-originated records. The listener forwards the envelope without modifying it.

The concrete event shape is selected later by `GenericJsonMessageProcessor` using the `MessageType` header. For example, the stream service includes a Fleet event deserializer that reads fields such as `agentId`, `activity_type`, `id`, `details`, and `created_at`, then exposes the event as `MessageType.FLEET_MDM_EVENT`.

### Message-Type Header

The method extracts `KafkaHeader.MESSAGE_TYPE_HEADER` and asks Spring to provide it as a `MessageType`.

`KafkaConfig` registers a converter that:

- Decodes the header bytes as UTF-8.
- Converts the value to uppercase.
- Resolves the uppercase value with `MessageType.valueOf(...)`.
- Logs a warning and returns `null` when the value is unknown.

A missing or unrecognized type therefore affects downstream processing. The processor requires a supported type to locate a deserializer; an unknown type may result in a processing failure when no deserializer can be selected. Producers must publish a valid message-type header for every record consumed by this listener.

## End-to-End Processing Flow

```mermaid
sequenceDiagram
    participant Broker as "Tenant Kafka"
    participant Listener as "JsonKafkaListener"
    participant Processor as "GenericJsonMessageProcessor"
    participant Deserializer as "Kafka Message Deserializer"
    participant Enricher as "Data Enrichment Service"
    participant Handler as "Message Handler"

    Broker->>Listener: "Deliver payload and message-type header"
    Listener->>Processor: "process(envelope, message type)"
    Processor->>Deserializer: "Deserialize envelope for message type"
    Deserializer-->>Processor: "Typed Debezium event"
    Processor->>Enricher: "Build extra parameters"
    Enricher-->>Processor: "Integrated-tool enriched data"
    Processor->>Handler: "Handle each applicable destination"
    Handler-->>Processor: "Complete destination processing"
```

## Processing Behavior and Failure Boundaries

The listener itself performs no filtering, retry, acknowledgment, or exception translation. Those behaviors are governed by the Spring Kafka container and the downstream processor configuration.

Important downstream behavior includes:

- Unsupported message types cause the processor to throw an `IllegalArgumentException` because no deserializer is registered.
- A missing enrichment service causes an `IllegalStateException`.
- A deserializer may return `null`, or may mark an event with `skipProcessing`; the processor then returns without invoking handlers.
- A message type can declare multiple destinations. The processor evaluates each destination independently.
- An event can exclude destinations. Excluded destinations are skipped before handler invocation.
- A destination without a matching handler is logged and skipped rather than treated as a routing failure.

Because the listener delegates directly to the processor, operational handling of thrown exceptions, offset commits, retries, and dead-letter behavior must be verified in the consuming application's Spring Kafka configuration.

## Configuration Reference

| Setting | Required role | Effect |
| --- | --- | --- |
| `openframe.cluster.mode` | Deployment mode | Activates this tenant listener when set to `tenant`; defaults to tenant mode when absent. |
| `openframe.oss-tenant.kafka.topics.inbound.meshcentral-events.name` | Topic name | Supplies the MeshCentral inbound topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-events.name` | Topic name | Supplies the Fleet MDM event topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-query-result-events.name` | Topic name | Supplies the Fleet MDM query-result topic. |
| `openframe.oss-tenant.kafka.topics.inbound.fleet-mdm-policy-membership-events.name` | Topic name | Supplies the Fleet MDM policy-membership topic. |
| `spring.oss-tenant.kafka.consumer.group-id` | Consumer identity | Sets the Kafka consumer group used by the listener. |

The separate `KafkaConfig` converter must also be registered in the application context so the message-type header can be converted to `MessageType`.

## Relationship to Kafka Streams

`KafkaStreamsConfig` configures a separate Kafka Streams runtime. It selects bootstrap servers from the stream-specific setting, tenant setting, or SaaS setting, in that order, and enables at-least-once processing for stream topologies. It also configures custom JSON serdes, a single stream thread, earliest offset reset, and bounded polling.

Those settings are relevant to the broader stream service but do not change the `@KafkaListener` method's topic list or consumer group. The Kafka Listener is a record-oriented Spring Kafka consumer; Kafka Streams processing is a separate execution path.

## Operational Guidance

### Startup Checks

When the tenant listener is expected to be active, verify:

1. `openframe.cluster.mode` is `tenant` or unset.
2. All four topic-name placeholders resolve to non-empty values.
3. `spring.oss-tenant.kafka.consumer.group-id` is set consistently across service instances.
4. The listener application can reach the configured tenant Kafka cluster.
5. Producers set `KafkaHeader.MESSAGE_TYPE_HEADER` to a valid `MessageType` value.

### Runtime Checks

If records are not being processed, inspect the following in order:

1. Confirm the application started with the listener bean enabled.
2. Confirm the resolved topic names match the producer topics.
3. Confirm the consumer group has assigned partitions and is receiving records.
4. Check for warnings about unknown message-type header values.
5. Check for unsupported message types or missing deserializers.
6. Check for missing enrichment services or absent destination handlers.
7. Check downstream handler logs for destination-specific failures.

### Scaling Considerations

Kafka distributes partitions among consumers in the same group. Increasing service instances improves parallelism only when the subscribed topics have enough partitions. Changing the group ID creates an independent consumer group and causes the new group to consume according to its own offset state.

## Design Summary

Kafka Listener is an adapter between tenant Kafka and the stream service's type-driven processing pipeline. Its small surface area is deliberate:

- Configuration determines whether it exists and which topics it consumes.
- The Kafka header determines the event family.
- `GenericJsonMessageProcessor` determines deserialization, enrichment, and routing.
- Registered handlers determine destination-side effects.

This separation allows new event types and handlers to be added without changing the listener's subscription method, provided the producing side publishes the expected Debezium envelope and valid message-type header.
