# Data Kafka

The Data Kafka module provides the OpenFrame Kafka integration layer for Spring applications. It centralizes Kafka cluster configuration, producer and consumer factories, topic registration, JSON serialization, event message models, asynchronous and synchronous publishing, and failure classification.

The module is published as `com.openframe.oss:openframe-data-kafka:7.3.41`. It is designed for the OSS tenant Kafka cluster and is enabled through the `spring.oss-tenant.kafka.enabled` property.

## Purpose and Scope

Data Kafka gives application modules a consistent way to:

- Configure an OSS tenant Kafka cluster without relying on Spring Boot's default Kafka auto-configuration.
- Construct producer, consumer, listener-container, template, and admin beans with predictable names.
- Preserve the OpenFrame Jackson compatibility behavior when Kafka serializes and deserializes message values.
- Register inbound topics with partition and replication settings.
- Publish arbitrary payloads with optional keys and Kafka record headers.
- Distinguish fatal publishing failures from failures suitable for retry.
- Represent common OpenFrame event payloads and Debezium change-event envelopes.

It does not define business-specific consumers. Consumer services, stream-processing services, and event handlers build on the factories and message contracts supplied here.

## Architecture Overview

The module is organized around four cooperating areas: configuration, serialization, message contracts, and publishing.

```mermaid
flowchart LR
    App["OpenFrame application"] --> Auto["Oss tenant Kafka auto configuration"]
    Props["spring.oss-tenant properties"] --> Auto
    Auto --> ProducerFactory["Producer factory"]
    Auto --> ConsumerFactory["Consumer factory"]
    Auto --> ListenerFactory["Listener container factory"]
    Auto --> Admin["Kafka admin and topics"]
    ProducerFactory --> Serdes["Kafka JSON serializers"]
    ConsumerFactory --> Serdes
    ProducerFactory --> Template["Kafka template"]
    Template --> Producer["Kafka producers"]
    Producer --> Broker["Kafka cluster"]
    Broker --> ConsumerFactory
    ConsumerFactory --> ListenerFactory
```

`OssKafkaConfig` enables Spring Kafka annotations while excluding `KafkaAutoConfiguration`. `OssTenantKafkaAutoConfiguration` then supplies the custom OSS tenant beans when the cluster is enabled. The producer and consumer factories receive serializer instances rather than only serializer class names, allowing the module to apply the OpenFrame Jackson compatibility configuration.

## Main Components

### Configuration Components

- `OssKafkaConfig` enables Kafka support and prevents Spring Boot's default Kafka auto-configuration from creating competing infrastructure.
- `OssTenantKafkaProperties` binds `spring.oss-tenant`. Its nested `KafkaProperties` instance carries standard producer, consumer, listener, template, admin, and bootstrap-server settings. The `enabled` flag defaults to `true`.
- `KafkaTopicProperties` binds `openframe.oss-tenant.kafka.topics`. It contains inbound topic definitions, including topic name, partition count, and replication factor.
- `KafkaAdminSettings` copies standard `spring.kafka.admin.*` settings onto a manually constructed `KafkaAdmin`. This includes auto-creation, fail-fast behavior, topic-config modification, operation timeout, and close timeout.
- `OssTenantKafkaAutoConfiguration` creates and wires the OSS tenant Kafka infrastructure when `spring.oss-tenant.kafka.enabled=true`.

### Serialization Components

`KafkaJsonSerdes` creates `JacksonJsonSerializer` and `JacksonJsonDeserializer` instances backed by a rebuilt enhanced `JsonMapper`. The mapper is passed through `Jackson2Compatibility`, preserving the message shape expected during the Jackson 2 to Jackson 3 compatibility transition.

The factory still invokes Kafka serializer configuration. Therefore, configured trusted packages, type mappings, and type headers remain effective while the actual mapper is controlled by the application library.

### Message Contract Components

`KafkaMessage` is the marker interface for OpenFrame Kafka message models.

`IntegratedToolEvent` represents an integrated-tool event. It carries tenant, organization, device, execution, event classification, severity, summary, and event-time fields.

`MachinePinotMessage` represents machine-related changes intended for downstream Pinot ingestion. It includes machine identity, tenant and organization context, connectivity and operating-system information, agent version, tag projections, directory metadata, and ingestion time.

`DebeziumMessage<T>` models a Debezium envelope. Its payload contains:

- `before`, the prior record state when available.
- `after`, the resulting record state when available.
- `source`, which describes the connector, database or collection, schema, table, snapshot state, and source timestamps.
- `operation`, mapped from Debezium's `op` field.
- `timestamp`, mapped from Debezium's `ts_ms` field.

`KafkaHeader.MESSAGE_TYPE_HEADER` defines the shared `message-type` record-header name for explicit message-type metadata.

### Producer Components

`GenericKafkaProducer` is the base publishing abstraction. It wraps a `KafkaTemplate<String, Object>` and exposes four operations:

- `sendAsync(topic, key, payload)` for non-blocking publication.
- `sendAndAwait(topic, key, payload)` for blocking publication and caller-controlled retry behavior.
- `sendAsync(topic, key, payload, headers)` for non-blocking publication with additional record headers.
- `sendAndAwait(topic, key, payload, headers)` for blocking publication with headers.

The producer validates that the topic is not blank before sending. It redacts keys in logs and abbreviates payloads in failure messages to limit accidental exposure and excessive log volume.

`KafkaRecoveryHandlerImpl` is a Spring service implementing the recovery hook. It records the topic, key, headers, exception class, exception message, payload summary, and stack trace when recovery is invoked. The current implementation logs the recovery record; it does not enqueue the failed payload into a separate broker topic or durable store.

## Auto-Configured Kafka Infrastructure

When the OSS tenant Kafka configuration is active, the module creates the following beans:

| Bean | Responsibility |
|---|---|
| `ossTenantKafkaProducerFactory` | Builds producers with string keys and OpenFrame-compatible JSON values. |
| `ossTenantKafkaTemplate` | Provides Spring Kafka send operations and applies the configured default topic. |
| `ossTenantKafkaConsumerFactory` | Builds consumers with string deserialization for keys and OpenFrame-compatible JSON values. |
| `ossTenantKafkaListenerContainerFactory` | Creates listener containers and applies concurrency, acknowledgement, polling, idle-event, and logging settings. |
| `ossTenantKafkaProducer` | Exposes the OSS tenant producer abstraction over the Kafka template. |
| `dualWriteKafkaProducer` | Optionally publishes to a secondary bootstrap-server set when dual-write servers are configured. |
| `ossTenantKafkaAdmin` | Manages Kafka administration against the OSS tenant cluster when admin support is enabled. |
| `kafkaTopics` | Registers configured inbound topics with the Kafka admin. |

The listener acknowledgement mode defaults to `RECORD` when no mode is configured. The dual-write producer uses a bounded `max.block.ms` value of 1,000 milliseconds for its secondary producer factory so a secondary-cluster outage does not indefinitely block the primary publishing path.

## Configuration Model

The main cluster configuration uses the `spring.oss-tenant` prefix. Standard Kafka settings are nested under its `kafka` property, while dual-write bootstrap servers are configured directly on the OSS tenant properties.

The topic catalog uses `openframe.oss-tenant.kafka.topics`. Each inbound map entry can supply a topic name, partition count, and replication factor. Defaults are one partition and a replication factor of `-1`, which delegates replication behavior to Kafka's topic-creation configuration.

A representative configuration shape is shown below. Values are examples and must be adapted to the deployment environment.

```yaml
spring:
  oss-tenant:
    kafka:
      enabled: true
      bootstrap-servers: kafka.example.internal:9092
      producer:
        acks: all
      consumer:
        group-id: openframe-consumer
      listener:
        ack-mode: record
        concurrency: 3
    dual-write-bootstrap-servers: kafka-secondary.example.internal:9092

openframe:
  oss-tenant:
    kafka:
      topics:
        inbound:
          machine-events:
            name: openframe.machine.events
            partitions: 3
            replication-factor: 3
```

The manually created admin client reads its broker address from `spring.oss-tenant.kafka.bootstrap-servers`. Its lifecycle and topic-creation behavior are additionally influenced by `spring.kafka.admin.*`, because `KafkaAdminSettings` intentionally mirrors those standard admin settings onto the custom admin instance.

Topic registration is conditional on Kafka admin being enabled. The `KafkaTopicProperties.autoCreate` property is part of the bound topic configuration model, while the supplied auto-configuration registers all valid inbound topic definitions when its admin topic bean is active; deployments should therefore control actual creation behavior through the admin settings and broker policy as well.

## Publishing Flow

```mermaid
sequenceDiagram
    participant Caller as "Application service"
    participant Producer as "Generic Kafka producer"
    participant Template as "Kafka template"
    participant Serde as "JSON serializer"
    participant Broker as "Kafka broker"
    Caller->>Producer: Send topic, key, payload
    Producer->>Producer: Validate topic
    Producer->>Template: Send record and optional headers
    Template->>Serde: Serialize payload
    Serde->>Broker: Produce record
    Broker-->>Template: Send result or error
    Template-->>Producer: Complete future
    Producer-->>Caller: Future or classified exception
```

Asynchronous sends return the `CompletableFuture` supplied by Spring Kafka. The completion callback logs success metadata when available and logs failures without throwing from the callback. Synchronous sends join that future and classify the resulting `CompletionException` before returning control to the caller.

## Failure Classification and Recovery

`GenericKafkaProducer` treats the following failures as non-retryable:

- `RecordTooLargeException`
- `AuthorizationException`
- `SerializationException`
- `InvalidTopicException`
- A null or blank topic supplied by the caller

These failures become `NonRetryableKafkaException` instances.

`UnknownTopicOrPartitionException` is explicitly treated as transient because a topic may still be becoming available through broker-side auto-creation. Other send failures are also wrapped as `TransientKafkaSendException`. This allows Spring Retry or another caller-owned retry mechanism to decide how and when to retry without making the asynchronous callback throw.

The recovery handler is intended for the final recovery path after retries have been exhausted. Its log entry includes operational context, but the payload is represented through `toString`; callers should avoid placing secrets in message objects or headers.

## Dual-Write Behavior

The optional `dualWriteKafkaProducer` bean is enabled when `spring.oss-tenant.dual-write-bootstrap-servers` is present. It builds a producer factory for the secondary cluster and a producer factory derived from the primary template's configuration. The secondary factory uses the same JSON serializer and a one-second maximum block time.

This design supports migration or replication scenarios in which an application writes to the normal OSS tenant cluster and a secondary Kafka cluster. The dual-write producer is explicitly conditional, so applications that do not configure secondary bootstrap servers do not receive the additional bean.

## Data and Header Semantics

Kafka values are serialized as JSON. Runtime payload types can contribute Spring Kafka type metadata, including the serializer's `__TypeId__` behavior. Applications that need an explicit message category can also use the `message-type` header defined by `KafkaHeader`.

The message models intentionally carry tenant identifiers on event payloads such as `IntegratedToolEvent`, `MachinePinotMessage`, and Debezium record contents. Consumers should preserve that tenant context when routing, indexing, or transforming records.

`MachinePinotMessage` uses list fields for multi-value Pinot columns. Its comments document important sentinel semantics: a missing agent version reads as the Pinot default of `-1`, an empty directory-source list means no sources, and `NONE` identifies a machine without a directory-user link.

## Integration Boundaries

Data Kafka is a shared infrastructure module rather than a complete event-processing application. The broader library includes separate modules for event publishing, event processing, stream services, machine delivery, and NATS delivery. Those modules can use Data Kafka's factories, serializers, message contracts, and producer behavior without duplicating Kafka setup.

The stream-service layer is responsible for deserializing and handling domain-specific event types. The event-publishing layer is responsible for deciding which domain changes should become published events and how outbox behavior is coordinated. Data Kafka supplies the transport-facing primitives used by those higher-level concerns.

## Operational Considerations

- Keep `spring.oss-tenant.kafka.enabled` disabled in applications that must not create OSS tenant Kafka infrastructure.
- Configure trusted packages and type mappings consistently between producers and consumers when polymorphic payloads are used.
- Treat synchronous sends as potentially blocking and use them only where the caller's latency and retry policy permit it.
- Monitor transient send failures separately from non-retryable failures. A transient error may indicate startup ordering, broker availability, or temporary topic creation.
- Review payload and header contents before enabling verbose logging. Keys are partially redacted, but headers are logged by the recovery handler.
- Size topic partitions and replication according to throughput and availability requirements rather than relying on the defaults.
- Ensure topic names are nonblank before adding them to the inbound topic map; invalid or blank entries are ignored during topic registration.

## Component Inventory

| Area | Components |
|---|---|
| Kafka bootstrap | `OssKafkaConfig`, `OssTenantKafkaAutoConfiguration`, `OssTenantKafkaProperties` |
| Admin and topics | `KafkaAdminSettings`, `KafkaTopicProperties`, `KafkaTopicProperties.TopicConfig` |
| Serialization | `KafkaJsonSerdes` |
| Headers | `KafkaHeader` |
| Message contracts | `KafkaMessage`, `IntegratedToolEvent`, `MachinePinotMessage`, `DebeziumMessage` |
| Publishing | `GenericKafkaProducer` |
| Recovery | `KafkaRecoveryHandlerImpl` |

## Summary

Data Kafka standardizes how OpenFrame applications connect to Kafka, serialize event values, register topics, publish records, and handle send failures. Its central design choice is to own the Kafka factories instead of using Spring Boot defaults, which makes cluster-specific configuration and Jackson-compatible serialization explicit. Higher-level event and stream modules can consequently focus on domain processing while sharing one consistent transport foundation.
