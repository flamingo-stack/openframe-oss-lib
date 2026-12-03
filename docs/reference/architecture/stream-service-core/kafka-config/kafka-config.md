# Kafka Config

## Overview

The Kafka Config module provides the Spring configuration used by the OpenFrame stream service to initialize Kafka Streams, normalize Kafka message headers, and select the execution-outcome behavior used by RMM processing.

It is a child module of the Stream Service Core module. The module contains three configuration classes:

- `KafkaStreamsConfig` creates the Kafka Streams runtime configuration and JSON serdes for fleet activity messages.
- `KafkaConfig` exposes a converter that maps UTF-8 Kafka header bytes to the `MessageType` enum.
- `ExecutionOutcomeConfig` conditionally selects the legacy or script-error-aware `ExecutionOutcomeClassifier`.

The module is configuration-oriented. It does not define a Kafka topology or message handler itself; those concerns are implemented by the stream-service components that consume these beans.

## Architecture Overview

```mermaid
flowchart TD
    Application["Spring Boot stream service"] --> KafkaStreamsConfig["KafkaStreamsConfig"]
    Application --> KafkaConfig["KafkaConfig"]
    Application --> ExecutionOutcomeConfig["ExecutionOutcomeConfig"]
    KafkaStreamsConfig --> StreamsRuntime["Kafka Streams runtime"]
    KafkaStreamsConfig --> ActivitySerde["ActivityMessage serde"]
    KafkaStreamsConfig --> HostSerde["HostActivityMessage serde"]
    KafkaConfig --> HeaderConversion["MessageType header conversion"]
    ExecutionOutcomeConfig --> OutcomeClassifier["ExecutionOutcomeClassifier"]
    StreamsRuntime --> StreamTopology["Stream processing topology"]
    ActivitySerde --> StreamTopology
    HostSerde --> StreamTopology
    HeaderConversion --> KafkaConsumers["Kafka consumers"]
    OutcomeClassifier --> RmmHandlers["RMM processing"]
```

At application startup, Spring registers the configuration beans. When Kafka Streams is enabled, `KafkaStreamsConfig` supplies the default `KafkaStreamsConfiguration` bean and the message serdes required by stream topology code. The stream service can then use the supplied runtime settings and serialization contracts without duplicating them in each topology component.

## Configuration Components

### Kafka Streams Runtime

`KafkaStreamsConfig` is enabled by default and can be disabled with the `kafka.stream.enabled` property. It contributes:

- The default Kafka Streams configuration bean.
- An `ActivityMessage` serde for JSON serialization and deserialization.
- A `HostActivityMessage` serde for JSON serialization and deserialization.
- An outgoing `ActivityMessage` serde with Jackson type metadata disabled.

The class receives the application `JsonMapper` through constructor injection, so the serdes use the application's mapper rather than creating an independent serialization configuration.

### Kafka Header Conversion

`KafkaConfig` contributes a `Converter<byte[], MessageType>` bean. The converter:

1. Decodes the header bytes as UTF-8.
2. Converts the resulting text to uppercase.
3. Resolves the text with `MessageType.valueOf`.
4. Logs a warning and returns `null` when the value does not match a known enum constant.

The conversion is case-insensitive because the input is uppercased before enum lookup. Invalid values do not throw an `IllegalArgumentException` back to the caller, but they are observable through the warning log.

### Execution Outcome Selection

`ExecutionOutcomeConfig` selects exactly one `ExecutionOutcomeClassifier` implementation mode using the `openframe.rmm.execution.script-error-status.enabled` property:

| Property value | Bean method | Classifier mode |
|---|---|---|
| `true` | `scriptErrorOutcomeClassifier` | Script errors receive the newer script-error status behavior. |
| `false` | `legacyOutcomeClassifier` | Legacy execution-outcome behavior is used. |
| Missing | `legacyOutcomeClassifier` | Legacy behavior is the default. |

The two bean methods use mutually exclusive `@ConditionalOnProperty` conditions. This prevents both classifier beans from being registered for the same property value.

## Kafka Streams Settings

The default `KafkaStreamsConfiguration` created by `kStreamsConfig` contains the following settings:

| Area | Setting | Value or behavior |
|---|---|---|
| Application identity | `application.id` | `spring.application.name`, optionally suffixed with `openframe.cluster-id` |
| Connection | `bootstrap.servers` | Explicit stream-specific value, then tenant Kafka servers, then SaaS Kafka servers |
| Key serialization | Default key serde | Kafka `String` serde |
| Processing guarantee | `processing.guarantee` | At-least-once |
| Parallelism | `num.stream.threads` | `1` |
| State | `state.dir` | `/tmp/kafka-streams` |
| Consumer recovery | `auto.offset.reset` | `earliest` |
| Consumer batching | `max.poll.records` | `100` |
| Task scheduling | `max.task.idle.ms` | `5000` |
| Producer batching | `batch.size` | `16384` |
| Producer delay | `linger.ms` | `10` |
| Producer buffering | `buffer.memory` | `33554432` |

The single stream thread is an explicit default for this configuration. Applications that need different throughput or state-storage characteristics must override the configuration at the application or deployment level rather than assuming that this module dynamically scales the topology.

## Bootstrap Server Resolution

The stream-specific property has highest precedence:

```text
openframe.stream.kafka-streams.bootstrap-servers
```

If it is empty or absent, the configuration falls back to the tenant deployment property, then the shared or SaaS deployment property:

```text
spring.oss-tenant.kafka.bootstrap-servers
spring.saas.kafka.bootstrap-servers
```

The effective resolution order is:

```mermaid
flowchart TD
    Explicit["openframe.stream.kafka-streams.bootstrap-servers"] --> Decision{{"Value available?"}}
    Decision -->|"Yes"| Selected["Use stream-specific cluster"]
    Decision -->|"No"| Tenant["spring.oss-tenant.kafka.bootstrap-servers"]
    Tenant --> TenantDecision{{"Value available?"}}
    TenantDecision -->|"Yes"| TenantSelected["Use tenant cluster"]
    TenantDecision -->|"No"| Saas["spring.saas.kafka.bootstrap-servers"]
    Saas --> SaasSelected["Use SaaS cluster or empty value"]
```

This allows a deployment with multiple Kafka clusters to run the Streams topology against a specific cluster without changing the general tenant Kafka setting.

## Application ID Namespacing

The Streams application ID is generated by `buildStreamsApplicationId`:

- If `openframe.cluster-id` is missing or blank, the ID is `spring.application.name`.
- If `openframe.cluster-id` contains a nonblank value, the ID is `spring.application.name` followed by `-` and the trimmed cluster ID.

For example, an application name of `stream-service` and a cluster ID of `tenant-y0-1` produce the application ID `stream-service-tenant-y0-1`.

Namespacing the application ID helps separate Kafka Streams state and consumer-group identity between tenant or cluster deployments. Changing the value can cause Kafka Streams to treat the deployment as a different application, so it should be managed deliberately during rollout.

## Serialization Contracts

### Activity Messages

`activityMessageSerde` uses Jackson JSON serialization and deserialization for `ActivityMessage`. It is intended for messages whose payload is represented by the fleet activity model and whose envelope is represented by the stream service's activity message type.

### Host Activity Messages

`hostActivityMessageSerde` uses the same application `JsonMapper` for `HostActivityMessage`. Keeping both serdes on the shared mapper makes their handling consistent with the rest of the Spring application.

### Outgoing Activity Messages

`outgoingActivityMessageSerde` uses `JacksonJsonSerde<ActivityMessage>` and disables serializer type metadata with `setAddTypeInfo(false)`. Outgoing activity records therefore preserve the application's JSON shape without adding Jackson type headers or metadata fields from this serde.

## Runtime Flow

```mermaid
sequenceDiagram
    participant Spring as "Spring application"
    participant Config as "KafkaStreamsConfig"
    participant Streams as "Kafka Streams"
    participant Topology as "Stream topology"
    participant Header as "KafkaConfig converter"
    participant Outcome as "ExecutionOutcomeConfig"

    Spring->>Config: Create configuration beans
    Config->>Streams: Register application ID and Kafka properties
    Config->>Streams: Register JSON serdes
    Spring->>Header: Register MessageType converter
    Spring->>Outcome: Select classifier by property
    Streams->>Topology: Start processing with configured serdes
    Topology->>Header: Resolve MessageType headers when needed
    Topology->>Outcome: Classify RMM execution outcomes
```

## Operational Considerations

### Missing Bootstrap Servers

If all bootstrap-server properties are absent, the resolved value is an empty string. The module does not validate connectivity or fail fast with a custom error. The resulting connection failure is therefore handled by the Kafka Streams runtime and the surrounding application lifecycle.

### Invalid Message Type Headers

An unknown header value produces a warning containing the original decoded value and returns `null`. Consumers should account for a missing converted value when headers are untrusted, produced by older versions, or contain a value outside the current `MessageType` enum.

### State Directory

The default state directory is `/tmp/kafka-streams`. Deployments that require durable local state, a different filesystem layout, or stricter container security should provide an appropriate override.

### Processing Semantics

The module configures at-least-once processing. Downstream handlers and sinks should therefore tolerate replayed records or make their side effects idempotent where duplicate processing is possible.

## Configuration Checklist

Before enabling the stream service, verify:

1. A valid bootstrap-server property is supplied through the stream-specific, tenant, or SaaS configuration path.
2. `spring.application.name` is set so the Streams application ID is stable and meaningful.
3. `openframe.cluster-id` is set when deployments need isolated application IDs per tenant or cluster.
4. `kafka.stream.enabled` is not set to `false` when the topology is expected to start.
5. The configured state directory is writable by the service process.
6. The RMM execution-outcome flag is explicitly selected when the deployment must use script-error-aware behavior.
7. Producers and consumers agree on the JSON shape represented by the activity serdes.

## Source Components

The configuration classes are located in the OpenFrame OSS Library repository:

- [`ExecutionOutcomeConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/ExecutionOutcomeConfig.java)
- [`KafkaConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaConfig.java)
- [`KafkaStreamsConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaStreamsConfig.java)

## Relationship to Stream Service Core

Kafka Config supplies shared infrastructure to the surrounding Stream Service Core module. Deserializers, message handlers, event mappings, enrichment services, and listeners use the beans and runtime assumptions established here. Their detailed behavior belongs to those sibling areas of Stream Service Core; this module focuses on making their Kafka and execution-outcome dependencies available through Spring configuration.
