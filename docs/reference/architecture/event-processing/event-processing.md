# Event Processing

The Event Processing module consumes published aggregate events from Kafka and applies them to registered projections. It is an opt-in Spring Boot auto-configuration that coordinates projection listeners, Mongo-backed projection versioning, transaction boundaries, topic validation, retry behavior, and dead-letter handling.

The module is published as `com.openframe.oss:openframe-event-processing` at version `7.3.41`.

## Purpose and Scope

Event Processing sits between the event-publishing layer and service-specific projection implementations:

- The publishing layer supplies aggregate specifications, published topic metadata, and the event envelope contract.
- Event Processing creates the processing infrastructure and registers listeners for projection specifications supplied by the host service.
- Kafka carries event records and dead-letter records.
- MongoDB stores projection state and projection version information, and supplies the transaction boundary used by projection work.
- Management or another provisioning process creates the event topics. Event Processing checks topic availability but does not create the topics itself.

The module does not contain the projection implementations themselves. `ProjectionRunner` and `PublishedEventListeners` are imported or constructed as infrastructure components, while projection specifications are supplied by the consuming service through the aggregate specification registry.

## Architecture Overview

```mermaid
flowchart LR
    Publisher["Event Publishing"] -->|"published aggregate records"| Kafka["Kafka Event Topics"]
    Kafka --> Listener["Published Event Listeners"]
    Listener --> Runner["Projection Runner"]
    Runner --> Mongo["MongoDB Projection State"]
    Runner --> Version["Projection Version Repository"]
    Runner --> Transaction["Mongo Transaction Runner"]
    Listener -->|"retryable failures"| Retry["Exponential Backoff"]
    Retry --> Kafka
    Listener -->|"non-retryable or exhausted"| DLT["Dead-Letter Topic"]
    DLT --> Kafka
    Registry["Aggregate Specification Registry"] --> Listener
    Registry --> TopicCheck["Event Topic Check"]
    Topics["Published Aggregate Topics"] --> TopicCheck
    TopicCheck --> Kafka
```

### Runtime Roles

| Role | Responsibility | Primary component |
| --- | --- | --- |
| Bootstrap | Enables the processing infrastructure only when events are enabled | `EventProcessingAutoConfiguration` |
| Kafka transport | Builds the dedicated producer, consumer, listener container, and error handler | `EventProcessingKafkaAutoConfiguration` |
| Topic validation | Verifies that configured aggregate topics match registered specifications | `EventTopicsAutoConfiguration` and `EventTopicCheck` |
| Projection coordination | Runs registered projections and records projection progress | Imported `ProjectionRunner` and `ProjectionVersionRepository` |
| Persistence boundary | Provides Mongo transaction support for projection writes | `MongoTransactionRunner` |
| Topic naming | Centralizes event, listener, group, and dead-letter topic naming | `EventTopicNames` |
| Large-update policy | Defines the threshold at which an update is deferred to a projection task | `LargeUpdateProperties` |

## Startup and Conditional Activation

Event Processing is deliberately disabled unless the Boolean property `openframe.events.enabled` is enabled. This condition applies to the main processing auto-configuration and the topic-check auto-configuration.

When enabled, `EventProcessingAutoConfiguration`:

1. Runs after aggregate specification and outbox auto-configuration.
2. Enables `EventProcessingKafkaProperties` and `LargeUpdateProperties`.
3. Imports the projection runner and processing metrics.
4. Provides a `ProjectionVersionRepository` when the application has not already supplied one.
5. Provides a `MongoTransactionRunner` when the application has not already supplied one.

The comments in the configuration make an important operational guarantee explicit: projections are listed rather than component-scanned, and processing is off by default. Consequently, a listener does not start before the application has opted into event processing and its topics are expected to exist.

```mermaid
flowchart TD
    Start["Application Startup"] --> Enabled{{"Events Enabled?"}}
    Enabled -->|"No"| Disabled["No Event Processing Beans"]
    Enabled -->|"Yes"| Core["Create Processing Infrastructure"]
    Core --> Specs["Load Aggregate Specifications"]
    Specs --> KafkaConfig["Create Kafka Listener Infrastructure"]
    Specs --> TopicCheck["Create Topic Check"]
    KafkaConfig --> Ready["Listeners Ready"]
    TopicCheck --> Ready
```

## Kafka Processing Pipeline

`EventProcessingKafkaAutoConfiguration` creates a Kafka setup dedicated to projection processing instead of relying on Spring Boot's default Kafka factory. It also enables Kafka explicitly, so the listeners do not require the host application to have separately enabled Spring Kafka auto-configuration.

### Producer and Template

The processing producer uses the Kafka settings from `EventProcessingKafkaProperties` and requires at least one bootstrap server. It serializes keys as strings and values as raw byte arrays. The byte-array value is intentional: when a record is sent to a dead-letter topic, its key and value bytes are preserved exactly as received.

The producer factory and `KafkaTemplate` are marked with `defaultCandidate = false`. This allows Spring Boot to retain its own default Kafka beans while ensuring that the processing listener infrastructure uses the dedicated factory and template.

### Consumer and Listener Container

The processing consumer also requires bootstrap servers and uses string keys with byte-array values. The listener factory is exposed under the constant bean name `eventProcessingKafkaListenerContainerFactory`.

The factory copies the relevant `spring.kafka.listener` settings from Spring Boot's `KafkaProperties.Listener`, including:

- Concurrency and automatic startup.
- Acknowledgment mode, asynchronous acknowledgments, acknowledgment count, and acknowledgment time.
- Client ID, poll timeout, idle intervals, and no-poll threshold.
- Missing-topic behavior and immediate-stop behavior.
- Authentication retry interval and container configuration logging.

This copying is necessary because the listener factory is constructed manually rather than obtained from Spring Boot's Kafka auto-configuration.

### Published Event Listener Registration

The `publishedEventListeners` bean combines:

- The `AggregateSpecRegistry`, which describes available aggregate and projection specifications.
- The `ProjectionRunner`, which executes projection work.
- Processing Kafka properties.
- The dedicated listener container factory.
- `PublishedAggregateTopics`, which identifies the published aggregate topics.
- A Jackson mapper configured for event-envelope compatibility.

The envelope mapper is based on Spring Kafka's enhanced mapper. Unknown JSON fields are ignored, and an enum value introduced by a newer producer is read as `null` rather than immediately producing a dead-letter record. This allows consumers to tolerate additive producer evolution where the envelope remains readable.

## Retry and Dead-Letter Behavior

The processing error handler uses Spring Kafka's `DefaultErrorHandler` with an exponential backoff. The initial interval, maximum interval, and multiplier come from the processing Kafka backoff properties.

The handler classifies failures as follows:

| Failure category | Behavior |
| --- | --- |
| `MongoUnavailableException` | Retry with exponential backoff without a fixed retry limit |
| `ProjectionConflictException` | Retry with exponential backoff without a fixed retry limit |
| `EventProcessingFailedException` | Do not retry; recover to the dead-letter topic |
| Other failures | Use the handler's default non-retryable behavior and recover to the dead-letter topic |

The handler calls `defaultFalse()`, so exceptions are not retried unless they are explicitly classified as retryable. The processing wrapper itself is not retried.

When recovery is required, `DeadLetterPublishingRecoverer` routes the record to the dead-letter topic derived by `EventTopicNames.deadLetterTopicOf`. The destination uses an unconstrained partition value, allowing Kafka to select the destination partition. Before publishing, the module logs the source topic, partition, offset, key, destination topic, and failure. This log is emitted for every recovered record, including records whose values could not be read by a processor.

```mermaid
flowchart TD
    Record["Kafka Event Record"] --> Process["Run Projection"]
    Process --> Success["Commit Processing"]
    Process --> Failure{{"Failure Type?"}}
    Failure -->|"Mongo Unavailable or Projection Conflict"| Backoff["Exponential Backoff"]
    Backoff --> Process
    Failure -->|"Processing Wrapper or Other Failure"| Recover["Log Recovery and Publish"]
    Recover --> DLT["Dead-Letter Topic"]
```

## Topic Naming and Validation

`EventTopicNames` is the shared naming utility for listeners, dead-letter recovery, and topic checks. The actual event topic format is delegated to `EventTopicCatalog` from the event-publishing module, keeping topic naming consistent between publishing and processing.

The utility provides four responsibilities:

- `topicOf` delegates aggregate topic construction to `EventTopicCatalog`.
- `buildListenerName` creates a stable listener identifier in the form `<type>.<projection>`.
- `deadLetterTopicOf` delegates dead-letter topic construction to `EventTopicCatalog`.
- `requireTopicPrefix` and `requireGroupPrefix` reject missing or blank prefixes when event processing or topic checks are enabled.

A service must supply both prefixes. There is intentionally no default prefix because development environments sharing a Kafka cluster must not accidentally share event topics or consumer groups.

`EventTopicsAutoConfiguration` creates an `EventTopicCheck` using the aggregate specification registry, published aggregate topics, and processing properties. The check verifies topic expectations when an aggregate type is switched on. Topic creation itself belongs to management or the surrounding deployment process.

## Projection Persistence and Consistency

Projection processing depends on MongoDB for two related concerns:

1. `ProjectionVersionRepository` records the version or progress state needed to manage projection evolution.
2. `MongoTransactionRunner` supplies the transaction boundary for projection writes.

Both beans are conditional on absence of an existing bean. This lets an application replace either implementation while retaining sensible defaults. The fallback beans also support tests that run without a full Mongo configuration, as described by the configuration source comments.

The processing auto-configuration starts after outbox auto-configuration. This ordering keeps event publication and projection processing infrastructure initialization consistent when both capabilities are enabled in the same application.

## Large Updates

`LargeUpdateProperties` is bound to `openframe.events.processing.large-updates` and exposes the positive integer property `inlineLimit`.

The default is `5000`. An event that changes at least this many items is intended to be handled as a projection task rather than as one inline write. MongoDB count operations without a limit are treated as zero by the policy comment, so consumers should preserve the distinction between an explicitly bounded count and an unbounded count when implementing large-update decisions.

Example configuration:

```yaml
openframe:
  events:
    enabled: true
    processing:
      large-updates:
        inline-limit: 5000
```

The Kafka bootstrap server, topic prefix, and group prefix are required when processing or topic checking is enabled. The exact property namespace used by the module is `openframe.events.processing.kafka`.

```yaml
openframe:
  events:
    enabled: true
    processing:
      kafka:
        bootstrap-servers:
          - kafka:9092
        topic-prefix: openframe
        group-prefix: tenant-processing
```

Backoff values and listener behavior are supplied through the same Kafka processing properties object. Host applications should validate the resolved configuration at startup and ensure that the configured Kafka cluster is reachable before enabling event processing.

## Component Reference

### `EventProcessingAutoConfiguration`

The primary opt-in auto-configuration. It enables processing properties, imports the projection runner and metrics, and supplies conditional Mongo-backed infrastructure beans.

[View `EventProcessingAutoConfiguration.java` on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-processing/src/main/java/com/openframe/processing/config/EventProcessingAutoConfiguration.java)

### `EventProcessingKafkaAutoConfiguration`

Builds the dedicated Kafka producer, template, consumer factory, listener container factory, published-event listener registration, compatibility mapper, retry policy, and dead-letter recoverer.

[View `EventProcessingKafkaAutoConfiguration.java` on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-processing/src/main/java/com/openframe/processing/config/EventProcessingKafkaAutoConfiguration.java)

### `EventTopicsAutoConfiguration`

Creates the topic checker when events are enabled. It connects aggregate specifications and published topic metadata to the processing Kafka properties.

[View `EventTopicsAutoConfiguration.java` on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-processing/src/main/java/com/openframe/processing/config/EventTopicsAutoConfiguration.java)

### `LargeUpdateProperties`

Defines the validated large-update threshold, defaulting to an inline limit of `5000` changed items.

[View `LargeUpdateProperties.java` on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-processing/src/main/java/com/openframe/processing/config/properties/LargeUpdateProperties.java)

### `EventTopicNames`

Provides the topic and listener naming contract shared by processing listeners, dead-letter recovery, and topic validation.

[View `EventTopicNames.java` on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-processing/src/main/java/com/openframe/processing/topic/EventTopicNames.java)

## Operational Considerations

- Keep `openframe.events.enabled` disabled until the corresponding Kafka topics and consumer-group naming are provisioned.
- Configure a non-empty bootstrap server list, topic prefix, and group prefix for every enabled environment.
- Monitor dead-letter topics and the recovery logs emitted by the processing recoverer.
- Treat Mongo availability and projection conflicts as recoverable conditions; they are the only explicitly retryable exception types.
- Review the large-update threshold against expected aggregate sizes. A low threshold can increase projection-task volume, while a high threshold can increase inline transaction duration.
- Preserve event envelope compatibility when adding producer fields. Unknown fields are tolerated, but unreadable payloads and processing failures still go to dead-letter topics.
- If a service supplies custom projection version or transaction beans, verify that they preserve the consistency guarantees expected by its projection implementations.

## Integration Boundary

Event Processing is consumed as the Maven artifact `com.openframe.oss:openframe-event-processing:7.3.41`. Its runtime integration is primarily with the event-publishing abstractions in this library: aggregate specifications, published aggregate topics, topic catalogs, and Mongo transaction support. The module also uses Spring Kafka and MongoDB infrastructure supplied by the host service.

At the repository level, the library publishes the event-processing artifact alongside related event-publishing and event-job artifacts. The repository's ecosystem metadata lists OpenFrame OSS Tenant as a downstream Maven consumer of related OpenFrame library artifacts; this module's code-level contract is therefore intended for reuse by service applications that provide their own aggregate specifications and projection implementations.
