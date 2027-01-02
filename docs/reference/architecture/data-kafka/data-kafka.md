# Data Kafka

The Data Kafka module provides the shared Kafka integration layer for OpenFrame services. It supplies Spring Kafka auto-configuration for the OSS tenant cluster, an optional audit producer, topic and administrator configuration, Jackson-compatible JSON serialization, shared message contracts, and producer error classification.

The module is published as `com.openframe.oss:openframe-data-kafka` at version `7.3.41`.

## Purpose and Scope

Data Kafka standardizes how OpenFrame applications:

- Connect to the primary OSS tenant Kafka cluster.
- Optionally publish to a second cluster during migration or dual-write operation.
- Create and configure inbound topics through application properties.
- Produce and consume JSON values with the OpenFrame Jackson compatibility configuration.
- Represent machine, integrated-tool, Fleet MDM, Windows profile, and Debezium events.
- Add stable Kafka headers such as `message-type`.
- Send records asynchronously or synchronously with explicit retry classification.
- Apply recovery logging when a higher-level retry or recovery mechanism gives up.

The module is infrastructure rather than a domain workflow. Domain modules provide the payloads and listeners that use these factories, templates, and message contracts.

## Architecture Overview

```mermaid
flowchart LR
    Application["OpenFrame Application"] --> AutoConfig["OSS Tenant Kafka Auto-Configuration"]
    AutoConfig --> ProducerFactory["Producer Factory"]
    AutoConfig --> ConsumerFactory["Consumer Factory"]
    AutoConfig --> ListenerFactory["Listener Container Factory"]
    AutoConfig --> Admin["Kafka Admin and Topics"]
    ProducerFactory --> JsonSerdes["Jackson-Compatible JSON Serdes"]
    ConsumerFactory --> JsonSerdes
    ProducerFactory --> Template["Kafka Template"]
    Template --> Producer["Generic Kafka Producer"]
    Producer --> Cluster["OSS Tenant Kafka Cluster"]
    ConsumerFactory --> Cluster
    Admin --> Cluster
    AuditConfig["Audit Kafka Auto-Configuration"] --> AuditTemplate["Audit Kafka Template"]
    AuditTemplate --> AuditCluster["Audit Kafka Cluster"]
```

`OssKafkaConfig` enables Spring Kafka annotations while excluding Spring Boot's default `KafkaAutoConfiguration`. This prevents the standard, single-cluster setup from competing with the module's named OSS tenant beans.

## Configuration Layers

### OSS Tenant Cluster

`OssTenantKafkaAutoConfiguration` is active when `spring.oss-tenant.kafka.enabled=true`. The corresponding `OssTenantKafkaProperties` object is bound under `spring.oss-tenant` and contains a nested standard `KafkaProperties` instance. This preserves Spring Kafka's producer, consumer, listener, template, and admin settings while placing them under the module-specific prefix.

The auto-configuration creates these named beans:

| Bean | Responsibility |
| --- | --- |
| `ossTenantKafkaProducerFactory` | Creates string-key, JSON-value producers. |
| `ossTenantKafkaTemplate` | Sends records through the OSS tenant producer factory and applies an optional default topic. |
| `ossTenantKafkaConsumerFactory` | Creates string-key, JSON-value consumers. |
| `ossTenantKafkaListenerContainerFactory` | Configures listener concurrency, acknowledgement mode, polling, idle events, and container logging. |
| `ossTenantKafkaProducer` | Provides the module's higher-level OSS tenant producer abstraction. |
| `ossTenantKafkaAdmin` | Registers a Kafka admin client when admin support is enabled. |
| `kafkaTopics` | Converts configured inbound topic definitions into `NewTopic` declarations. |

The listener acknowledgement mode defaults to `RECORD` when no explicit mode is supplied. This makes each successfully processed record the default acknowledgement unit.

### Audit Cluster

`AuditKafkaAutoConfiguration` is active only when `openframe.audit.kafka.bootstrap-servers` is configured. It creates an independent string-to-string producer factory and `auditKafkaTemplate`. Its producer configuration sets `max.block.ms` to 1 second, limiting how long a send can block while obtaining producer metadata or buffer capacity.

This separate configuration lets audit traffic use a dedicated bootstrap-server setting rather than the OSS tenant cluster.

### Kafka Administration and Topic Creation

`KafkaAdminSettings` applies the standard `spring.kafka.admin.*` settings to a manually constructed `KafkaAdmin`. It copies:

- Whether topics may be auto-created.
- Whether broker unavailability is fatal during startup.
- Whether topic configurations may be modified.
- Operation and close timeouts.

`KafkaTopicProperties` is bound under `openframe.oss-tenant.kafka.topics`. It contains an `autoCreate` flag and an `inbound` map of `TopicConfig` values. Each topic configuration supplies a name, partition count, and replication factor. `OssTenantKafkaAutoConfiguration` registers only entries with a nonblank name.

Topic registration depends on Kafka admin being enabled. The effective broker behavior still depends on the admin settings, including `spring.kafka.admin.auto-create`.

## Serialization and Message Contracts

### Jackson-Compatible JSON

`KafkaJsonSerdes` creates value serializer and deserializer instances with a rebuilt enhanced JSON mapper passed through `Jackson2Compatibility`. Passing mapper instances into the producer and consumer factories is intentional: configuring serializers by class name would cause Kafka to instantiate them with a mapper that does not necessarily inherit Spring-managed Jackson behavior.

The factory still invokes serializer configuration, so trusted packages, type mappings, and type headers supplied through Kafka properties continue to apply.

### Common Header

`KafkaHeader` defines the `message-type` header name. Producers can pass extra headers through `GenericKafkaProducer.sendAsync` or `sendAndAwait`. The JSON serializer may also add its type header based on the runtime payload class.

### Base Message Marker

`KafkaMessage` is a marker interface for module-level message models. It provides a common type boundary without imposing fields or serialization behavior.

### Integrated Tool Events

`IntegratedToolEvent` carries an integrated-tool event across tenant, user, device, organization, and event dimensions. Its fields include:

- Tenant, user, device, hostname, and organization identifiers.
- Tool type, event type, severity, summary, and event timestamp.
- Execution and script-creation sources.
- An ingest-day value for downstream partitioning or reporting use.

### Machine Pinot Events

`MachinePinotMessage` represents machine changes intended for Kafka consumers that project data into Pinot. It includes machine identity, organization, device type, status, connectivity, operating system, agent version, tags, directory metadata, MDM state, disk-encryption state, and ingestion time.

The tag and directory collections are represented as lists for multi-value indexing. `agentVersionKey` uses `null` as the missing-value signal described by the model, while `ingestionTime` records the event ingestion time.

### Fleet MDM State Events

`FleetHostMdmStateEventData` represents either host MDM state or disk-encryption state. The `kind` discriminator has two values: `HOST_MDM` and `DISK_ENCRYPTION`. The two `of` factory methods map the corresponding source row shape into a typed event payload and attach the tenant identifier.

Host MDM events carry enrollment, MDM, edition, BitLocker, check-in, and update information. Disk-encryption events carry requirement, client-error, key-storage, key-protector, update, and deletion information.

### Windows Profile Status Events

`WindowsProfileStatusEventData` carries a Fleet profile status to the workspace owning a PC. It includes profile, host, source-position, occurrence, operation, status, detail, snapshot, and deletion fields. The model defines constants for install and remove operations and for pending, verifying, verified, and failed statuses.

### Debezium Change Events

`DebeziumMessage<T>` models the envelope emitted by Debezium. Its payload contains:

- `before` and `after` values of type `T`.
- Operation and event timestamps.
- Connector source metadata such as database, schema, table or collection, snapshot state, sequence, and log position.

This generic shape allows stream-processing modules to deserialize database changes while retaining source-position information needed for ordering, recovery, or replay.

## Producer Behavior

`GenericKafkaProducer` is the common sending base class around `KafkaTemplate<String, Object>`.

### Asynchronous Sends

`sendAsync` validates the topic, sends either a keyed or keyless record, and returns Spring Kafka's `CompletableFuture<SendResult<String, Object>>`. Completion callbacks log success metadata or classify the log message by failure type. The callback logs only; it does not throw because throwing from the callback cannot change the already-created future's state.

The overload accepting headers builds a Spring `Message`, sets the Kafka topic and optional key headers, and copies caller-provided headers into the record.

### Synchronous Sends

`sendAndAwait` joins the asynchronous future and converts a `CompletionException` into a dedicated runtime exception suitable for controlled retry policies:

| Kafka condition | Classification |
| --- | --- |
| Record too large | Non-retryable |
| Authorization failure | Non-retryable |
| Serialization failure | Non-retryable |
| Invalid topic | Non-retryable |
| Unknown topic or partition | Transient, because auto-creation may still be completing |
| Other send failures | Transient |

A null or blank topic is rejected immediately as a non-retryable error. Keys are shortened in normal logs, and payloads are abbreviated for failure diagnostics to reduce accidental log volume.

## Recovery Handling

`KafkaRecoveryHandlerImpl` implements the recovery callback used after a send has reached the surrounding retry or recovery boundary. It logs a structured summary containing the topic, key, headers, exception class and message, and a string representation of the payload, followed by the stack trace.

It does not enqueue to a broker or persist a dead-letter record itself. The implementation is therefore an observability endpoint for recovery handling; durable recovery behavior must be supplied by the integrating application if required.

## Runtime Data Flow

```mermaid
sequenceDiagram
    participant App as "OpenFrame Application"
    participant Producer as "Generic Kafka Producer"
    participant Template as "Kafka Template"
    participant Serializer as "JSON Serializer"
    participant Broker as "Kafka Broker"
    participant Recovery as "Recovery Handler"

    App->>Producer: sendAsync or sendAndAwait
    Producer->>Producer: Validate topic and build record
    Producer->>Template: Send key and payload
    Template->>Serializer: Serialize value with compatible mapper
    Serializer->>Broker: Produce record and headers
    Broker-->>Template: Send result or failure
    Template-->>Producer: Complete future
    alt Send succeeds
        Producer-->>App: Future or completed send
    else Synchronous transient failure
        Producer->>Recovery: Retry boundary may invoke recovery
        Recovery-->>App: Structured failure log
    else Non-retryable failure
        Producer-->>App: Non-retryable Kafka exception
    end
```

## Dual-Write Operation

When `spring.oss-tenant.dual-write-bootstrap-servers` is present, the auto-configuration creates `dualWriteKafkaProducer`. It builds a producer factory for the configured secondary bootstrap servers and obtains a second producer factory from the primary template configuration for the other write path. Both factories use string keys and the shared JSON serializer.

The dual-write producer is conditional and is closed by Spring at shutdown. The supplied module components show its construction and lifecycle, while the actual dual-write send policy is encapsulated by the `DualWriteKafkaProducer` abstraction.

## Configuration Reference

The following properties are the module's primary configuration surfaces:

| Property | Meaning |
| --- | --- |
| `spring.oss-tenant.kafka.enabled` | Enables the OSS tenant Kafka auto-configuration. |
| `spring.oss-tenant.kafka.*` | Standard Kafka properties for the OSS tenant cluster, including producer, consumer, listener, template, and nested admin settings. |
| `spring.oss-tenant.dual-write-bootstrap-servers` | Enables construction of the optional dual-write producer and supplies its secondary bootstrap servers. |
| `spring.oss-tenant.kafka.topics.auto-create` | Module topic auto-creation setting exposed by `KafkaTopicProperties`. |
| `spring.oss-tenant.kafka.topics.inbound.*` | Named inbound topic definitions with name, partitions, and replication factor. |
| `openframe.audit.kafka.bootstrap-servers` | Enables the dedicated audit producer and supplies its bootstrap servers. |
| `spring.kafka.admin.*` | Standard admin settings copied to the manually constructed OSS tenant `KafkaAdmin`. |

The exact nested producer, consumer, listener, template, and admin property names follow the Spring Boot `KafkaProperties` model used by this module.

## Component Map

| Component | Role |
| --- | --- |
| `OssKafkaConfig` | Enables Kafka support and disables competing default auto-configuration. |
| `OssTenantKafkaProperties` | Binds the main cluster and optional dual-write settings. |
| `OssTenantKafkaAutoConfiguration` | Builds producer, consumer, listener, template, admin, topic, and producer beans. |
| `AuditKafkaAutoConfiguration` | Builds the optional dedicated audit producer. |
| `KafkaAdminSettings` | Transfers standard admin settings to a hand-built admin client. |
| `KafkaTopicProperties` and `TopicConfig` | Describe inbound topics for registration. |
| `KafkaJsonSerdes` | Creates Jackson-compatible value serializer and deserializer instances. |
| `KafkaHeader` | Defines the shared `message-type` header. |
| `KafkaMessage` | Marks module message payloads. |
| `IntegratedToolEvent` | Models integrated-tool events. |
| `MachinePinotMessage` | Models machine projection events for Pinot-oriented consumers. |
| `FleetHostMdmStateEventData` | Models host MDM and disk-encryption state events. |
| `WindowsProfileStatusEventData` | Models Windows profile lifecycle status events. |
| `DebeziumMessage` | Models generic Debezium change-data-capture envelopes. |
| `GenericKafkaProducer` | Provides asynchronous and synchronous send APIs with error classification. |
| `KafkaRecoveryHandlerImpl` | Logs structured send failures at the recovery boundary. |

## Integration Considerations

- Use the named OSS tenant beans when an application has more than one Kafka cluster; relying on an unnamed default can bypass this module's configuration.
- Keep payload types compatible with the shared JSON mapper and configure trusted packages and type mappings consistently across producers and consumers.
- Treat `NonRetryableKafkaException` as a configuration, authorization, serialization, topic, or payload problem rather than a transient broker outage.
- Treat `TransientKafkaSendException` as eligible for the integrating application's retry policy, including the short period during which a topic may be auto-created.
- Avoid placing sensitive values in keys or payloads that will be emitted to logs; the producer redacts keys but logs abbreviated payload text on failures.
- Ensure topic creation and replication settings match the target cluster. A replication factor of `-1` delegates the effective value to Kafka's topic defaults.

## Source Files

The implementation is in the following repository paths:

- [Kafka auto-configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/config/OssTenantKafkaAutoConfiguration.java)
- [Kafka properties](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/config/OssTenantKafkaProperties.java)
- [Topic properties](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/config/KafkaTopicProperties.java)
- [JSON serializers](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/config/KafkaJsonSerdes.java)
- [Generic producer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/producer/GenericKafkaProducer.java)
- [Recovery handler](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-kafka/src/main/java/com/openframe/kafka/producer/retry/KafkaRecoveryHandlerImpl.java)

## Summary

Data Kafka centralizes OpenFrame's Kafka operational conventions: named multi-cluster beans, explicit topic administration, Jackson-compatible JSON, reusable event envelopes, and predictable producer failure semantics. Applications can adopt the module's infrastructure without reimplementing connection setup, serialization, topic registration, or send classification, while retaining control over domain payloads, listener workflows, and durable recovery policy.
