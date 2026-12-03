# Event Processing

The Event Processing module provides the Spring Boot infrastructure that consumes published aggregate events from Kafka and applies registered projections. It connects the event-publishing contract to projection runners, Mongo-backed projection versioning, transaction handling, topic validation, retry behavior, and dead-letter publishing.

The module is delivered as the Maven artifact `com.openframe.oss:openframe-event-processing` at version `7.3.41`. It is a library module rather than a standalone application: a host service supplies projection specifications and enables processing through configuration.

## Purpose and Scope

Event Processing is responsible for:

- Enabling projection processing only when `openframe.events.enabled` is true.
- Creating the projection runner and metrics integration through Spring auto-configuration.
- Building a dedicated Kafka consumer and producer path for projection listeners.
- Deserializing event envelopes as raw bytes until the registered projection logic processes them.
- Checking that required event topics exist and are correctly configured.
- Applying exponential retry behavior to transient Mongo and projection-conflict failures.
- Publishing failed records to a derived dead-letter topic without changing their key or value bytes.
- Selecting inline processing or a deferred projection task for large updates through the configured inline limit.

It does not create Kafka topics itself. Topic creation is owned by management infrastructure, while this module validates topic availability and derives the names used by listeners and dead-letter recovery.

## Architecture Overview

```mermaid
flowchart LR
    Published["Published Aggregate Topics"] --> Check["Event Topic Check"]
    Published --> Listener["Published Event Listeners"]
    Kafka["Kafka Event Topic"] --> Listener
    Listener --> Runner["Projection Runner"]
    Runner --> Projection["Service Projection Specifications"]
    Runner --> Mongo["Mongo Projection State"]
    Runner --> Version["Projection Version Repository"]
    Runner --> Transaction["Mongo Transaction Runner"]
    Listener --> Error["Kafka Error Handler"]
    Error --> Retry["Exponential Retry"]
    Error --> DLT["Dead Letter Topic"]
    Large["Large Update Policy"] --> Runner
```

The runtime path has three cooperating layers:

1. **Activation and infrastructure**: `EventProcessingAutoConfiguration` creates the core runner dependencies when processing is enabled.
2. **Kafka transport**: `EventProcessingKafkaAutoConfiguration` creates the dedicated consumer factory, producer factory, listener container, event listeners, and error handler.
3. **Topic and update policy**: `EventTopicsAutoConfiguration`, `EventTopicNames`, and `LargeUpdateProperties` validate naming and control topic and large-update behavior.

## Activation Model

Event Processing is opt-in. The main and topic auto-configurations are conditional on the Boolean property `openframe.events.enabled`. This prevents listeners from starting before the host service has enabled the event stream and provisioned its topics.

Kafka infrastructure is additionally conditional on the presence of a `ProjectionRunner`. In practice, this means the Kafka listener path is created only after the core processing configuration has been activated.

The auto-configuration ordering is significant:

- Core processing runs after aggregate specification and outbox auto-configuration.
- Kafka processing runs after core processing.
- Topic checks run after aggregate specification auto-configuration.

This ordering lets the module discover service-provided aggregate and projection specifications before constructing listeners and validating topics.

## Component Responsibilities

### Event Processing Auto-Configuration

`EventProcessingAutoConfiguration` is the entry point for the core processing beans. It enables `EventProcessingKafkaProperties` and `LargeUpdateProperties`, imports `ProjectionRunner` and `EventProcessingMetrics`, and supplies two fallback beans:

- `ProjectionVersionRepository`, backed by `MongoOperations`, tracks projection version state.
- `MongoTransactionRunner`, backed by `MongoDatabaseFactory`, supplies transaction execution for projection writes.

Both fallback beans use `ConditionalOnMissingBean`. This permits tests or host applications to provide replacements, including contexts that do not configure MongoDB.

### Kafka Auto-Configuration

`EventProcessingKafkaAutoConfiguration` owns the projection listener transport. It enables Spring Kafka independently of Spring Boot's Kafka auto-configuration and exposes the listener container factory under the name `eventProcessingKafkaListenerContainerFactory`.

The configuration creates:

- A `DefaultKafkaProducerFactory<String, byte[]>` for dead-letter publishing.
- A `KafkaTemplate<String, byte[]>` that preserves failed record bytes.
- A `ConcurrentKafkaListenerContainerFactory<String, byte[]>` for projection listeners.
- `PublishedEventListeners`, connected to the aggregate specification registry, projection runner, processing properties, listener factory, and published topic catalog.

The consumer and producer use string keys and byte-array values. This keeps transport handling lossless and allows the event listener layer to interpret the event envelope with its own mapper and registered specifications.

### Topic Auto-Configuration

`EventTopicsAutoConfiguration` creates an `EventTopicCheck` bean. The check receives the aggregate specification registry, published aggregate topics, and processing properties. Its role is validation: management creates the topics, and the processing stream verifies that topics for enabled event types are available.

### Large Update Properties

`LargeUpdateProperties` binds the prefix `openframe.events.processing.large-updates`. Its `inlineLimit` defaults to `5000` and must be positive.

An event affecting at least this many items is routed to a projection task instead of being handled as one inline write. Mongo count operations without a limit are treated as having a count of zero by the documented policy, so the runner can distinguish bounded inline work from large or deferred work.

### Event Topic Names

`EventTopicNames` centralizes naming rules used by topic checks, listeners, and dead-letter recovery:

- `topicOf` delegates canonical topic construction to `EventTopicCatalog`.
- `buildListenerName` combines a type and projection as `<type>.<projection>`.
- `deadLetterTopicOf` delegates dead-letter derivation to `EventTopicCatalog`.
- `requireTopicPrefix` validates the Kafka topic prefix.
- `requireGroupPrefix` validates the Kafka consumer group prefix.

There are no defaults for the topic or group prefixes. A service must set both values when event processing or the topic check is enabled. This avoids accidental sharing between development environments on the same Kafka cluster.

## Kafka Configuration and Data Flow

```mermaid
sequenceDiagram
    participant Kafka as "Kafka Event Topic"
    participant Factory as "Listener Container Factory"
    participant Listener as "Published Event Listeners"
    participant Registry as "Aggregate Specification Registry"
    participant Runner as "Projection Runner"
    participant Mongo as "MongoDB"
    participant Recoverer as "Dead Letter Recoverer"

    Kafka->>Factory: "Deliver key and value bytes"
    Factory->>Listener: "Invoke projection listener"
    Listener->>Registry: "Resolve aggregate and projection specification"
    Registry-->>Listener: "Return registered specification"
    Listener->>Runner: "Apply published event"
    Runner->>Mongo: "Write projection state in transaction"
    Mongo-->>Runner: "Commit or report failure"
    Runner-->>Listener: "Acknowledge success"
    Listener-->>Recoverer: "Send failed record after retry policy"
    Recoverer->>Kafka: "Publish unchanged bytes to dead letter topic"
```

`EventProcessingKafkaAutoConfiguration` requires non-empty bootstrap servers before creating either the producer or consumer path. If they are absent, startup fails with a message identifying `openframe.events.processing.kafka.bootstrap-servers`.

The configuration maps Spring Boot listener settings onto the hand-built container factory, including concurrency, auto-startup, acknowledgement mode, asynchronous acknowledgements, client ID, polling and idle intervals, missing-topic behavior, and authentication retry interval. This preserves the familiar `spring.kafka.listener` controls even though the module owns its own factory.

## Failure Handling

The error handler uses an exponential backoff configured through the processing Kafka properties. It retries only the failures considered transient by the module:

- `MongoUnavailableException`
- `ProjectionConflictException`

`EventProcessingFailedException` is explicitly non-retryable. The wrapper failure is also not retried by default. This keeps permanent processing failures from repeatedly blocking a partition while allowing infrastructure unavailability and optimistic projection conflicts time to recover.

After retry exhaustion, the `DeadLetterPublishingRecoverer` derives the dead-letter topic from the original topic and publishes to any partition of that topic. The module logs the original key, topic, partition, offset, destination topic, and failure before publishing. The key and value remain byte-for-byte unchanged.

```mermaid
flowchart TD
    Record["Kafka Record"] --> Process["Process Projection"]
    Process --> Result{{"Processing Result"}}
    Result -->|"Success"| Commit["Commit Offset"]
    Result -->|"Mongo Unavailable"| Retry["Exponential Retry"]
    Result -->|"Projection Conflict"| Retry
    Retry --> Process
    Result -->|"Permanent Failure"| Dead["Dead Letter Topic"]
    Retry -->|"Retries Exhausted"| Dead
    Dead --> Preserve["Preserve Key and Value Bytes"]
```

## Configuration Contract

The following properties are required or supported by the components documented here:

| Property | Requirement or default | Purpose |
|---|---|---|
| `openframe.events.enabled` | Required to activate processing | Enables core processing and topic validation |
| `openframe.events.processing.kafka.bootstrap-servers` | Required when processing is enabled | Kafka brokers used by the dedicated consumer and producer |
| `openframe.events.processing.kafka.topic-prefix` | Required when processing or topic checks are enabled | Prefix used to derive event topics |
| `openframe.events.processing.kafka.group-prefix` | Required when processing or topic checks are enabled | Prefix used to derive consumer groups |
| `openframe.events.processing.large-updates.inline-limit` | Defaults to `5000`, must be positive | Threshold for inline versus deferred projection work |
| Kafka backoff properties | Configurable | Initial interval, maximum interval, and multiplier for transient retries |
| `spring.kafka.listener.*` | Optional | Listener concurrency, acknowledgement, polling, startup, and idle behavior |

The exact property binding for Kafka processing is supplied by `EventProcessingKafkaProperties`, which is referenced by the provided auto-configurations but is not part of the supplied core component list. Host services should use the module's documented property prefix rather than constructing Kafka factories themselves.

## Integration Boundaries

Event Processing depends on the following library contracts:

- **Event Publishing** supplies `AggregateSpecAutoConfiguration`, `OutboxAutoConfiguration`, `AggregateSpecRegistry`, `PublishedAggregateTopics`, and `EventTopicCatalog`. These contracts define what is published and how event topics are named.
- **Spring Kafka** supplies listener containers, producer factories, error handling, and dead-letter publishing.
- **Spring Data MongoDB** supplies `MongoOperations` and `MongoDatabaseFactory` for projection versioning and transactions.
- **Host services** supply aggregate and projection specification beans. The comments in the core configuration make clear that projections are listed through service specification beans rather than discovered by component scanning.
- **Event Jobs** is the natural execution boundary for deferred projection work when an update exceeds the inline limit. The supplied Event Processing components define the threshold and routing policy, while job execution is outside the provided component set.

## Operational Lifecycle

```mermaid
flowchart TD
    Start["Application Startup"] --> Enabled{{"Events Enabled?"}}
    Enabled -->|"No"| Inactive["No Processing Listener"]
    Enabled -->|"Yes"| Beans["Create Core Processing Beans"]
    Beans --> Brokers{{"Bootstrap Servers Configured?"}}
    Brokers -->|"No"| Fail["Fail Startup"]
    Brokers -->|"Yes"| Topics["Validate Topic and Group Naming"]
    Topics --> Factory["Create Kafka Listener Factory"]
    Factory --> Registered["Register Published Event Listeners"]
    Registered --> Running["Consume and Project Events"]
```

A typical host service therefore starts by enabling event processing, supplying Kafka bootstrap servers and unique topic and group prefixes, registering aggregate projection specifications, and ensuring management has created the corresponding topics. Once active, the module owns listener transport, retry, and dead-letter behavior while the host service owns the actual projection specifications.

## Design Considerations

### Explicit Opt-In

Processing is disabled by default. This is a safety boundary: a service cannot accidentally consume events before it has configured topics, groups, and projections.

### Separate Kafka Resources

The processing listener uses a dedicated container factory and byte-oriented producer and consumer resources. Spring Boot may still create its own Kafka resources; the processing resources are marked as non-default candidates so the application can retain both configurations without ambiguous injection.

### Compatibility-Oriented Envelope Mapping

The envelope mapper is based on Spring Kafka's enhanced JSON mapper and is configured to ignore unknown fields. Unknown enum values become `null` rather than immediately sending the record to a dead-letter topic. This supports rolling upgrades where a producer may know an enum value that an older consumer does not.

### Transaction Reuse

The projection transaction runner is created only when the host has not supplied one. This permits the event-publishing and event-processing paths to share transaction infrastructure where appropriate, while keeping tests and minimal contexts replaceable.

## Troubleshooting Guide

### Processing Does Not Start

Check that `openframe.events.enabled` is true and that the host application has a `ProjectionRunner` configuration path. Also verify that the application has registered the expected projection specifications.

### Startup Reports Missing Bootstrap Servers

Set `openframe.events.processing.kafka.bootstrap-servers`. The module intentionally fails fast instead of creating a listener with an unusable broker configuration.

### Topic or Group Prefix Validation Fails

Set non-blank values for `openframe.events.processing.kafka.topic-prefix` and `openframe.events.processing.kafka.group-prefix`. Use distinct prefixes for development environments sharing a Kafka cluster.

### Records Reach the Dead Letter Topic

Inspect the logged source topic, partition, offset, key, destination topic, and exception. Mongo unavailability and projection conflicts are retried with exponential backoff. Other failures, including `EventProcessingFailedException`, are treated as permanent and are not retried indefinitely.

### A Large Update Is Not Inline

Compare the affected item count with `openframe.events.processing.large-updates.inline-limit`. Counts at or above the threshold are intended for projection-task processing rather than one inline write.

## Summary

Event Processing is the event-consumption and projection orchestration layer of the OpenFrame OSS library. It activates conservatively, derives and validates event topics through the event-publishing contract, consumes raw Kafka records through a dedicated listener path, coordinates projection execution with Mongo-backed versioning and transactions, and isolates unrecoverable records in derived dead-letter topics. Its primary extension point is the set of aggregate and projection specifications supplied by the consuming service.
