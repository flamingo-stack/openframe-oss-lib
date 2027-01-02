# Kafka Config

The Kafka Config module is the stream-service configuration boundary for Kafka message headers, Kafka Streams serialization, topology runtime properties, and execution-outcome compatibility. It lives under the Stream Service Core module and provides Spring-managed beans consumed by the stream listeners and stream-processing topology.

The module contains three focused configuration components:

- [Execution Outcome Config](kafka-config/execution_outcome_config/execution_outcome_config.md) selects the script-result classification behavior from a feature flag; see its child documentation for the bean contract.
- [Kafka Config](kafka-config/kafka_config/kafka_config.md) converts Kafka header bytes into the domain `MessageType` enum; see its child documentation for conversion semantics.
- [Kafka Streams Config](kafka-config/kafka_streams_config/kafka_streams_config.md) enables Kafka Streams, resolves its cluster and application identity, registers JSON serdes, and builds the default Streams configuration; see its child documentation for runtime settings.

## Architecture Overview

Kafka Config is not a message handler or a business service. It assembles framework infrastructure that other Stream Service Core modules use at runtime. The Kafka listener and message-handler modules consume the converter and Spring Kafka infrastructure, while stream-processing and enrichment components consume the Streams configuration and typed serdes. Execution outcome handling is independently selected during application startup.

```mermaid
flowchart TD
    Properties["Spring and OpenFrame Properties"] --> Execution["Execution Outcome Config"]
    Properties --> Streams["Kafka Streams Config"]
    KafkaHeaders["Kafka Record Headers"] --> Converter["Kafka Config MessageType Converter"]
    Streams --> Runtime["Spring Kafka Streams Runtime"]
    Converter --> Listener["Kafka Listener and Message Handlers"]
    Runtime --> Topology["Stream Processing Topology"]
    Execution --> Rmm["RMM Execution Outcome Handling"]
    JsonMapper["Application JsonMapper"] --> Serdes["Typed JSON Serdes"]
    Serdes --> Runtime
```

## Configuration Responsibilities

### Execution Outcome Selection

`ExecutionOutcomeConfig` exposes exactly one `ExecutionOutcomeClassifier` bean for the script-error-status feature. When `openframe.rmm.execution.script-error-status.enabled` is `true`, the classifier uses the newer script-error status behavior. When the property is `false` or absent, the legacy behavior is selected. The mutually exclusive conditional beans keep downstream RMM handlers independent of property parsing details.

### Header Conversion

`KafkaConfig` registers a Spring `Converter<byte[], MessageType>`. It decodes header bytes as UTF-8, uppercases the resulting text, and resolves it with `MessageType.valueOf`. Header names are not interpreted by this component; callers supply the relevant header value to the converter.

Unknown or malformed values are non-fatal: the converter logs a warning and returns `null`. Consumers should therefore treat a missing conversion result as an unrecognized message type rather than assuming that every Kafka header is valid.

### Kafka Streams Runtime

`KafkaStreamsConfig` is active by default and can be disabled with `kafka.stream.enabled=false`. It enables Spring Kafka Streams and provides:

- `ActivityMessage` and `HostActivityMessage` JSON serdes using the application `JsonMapper`.
- An outgoing `ActivityMessage` serde with Jackson type metadata disabled, preserving the expected wire shape.
- The default Kafka Streams configuration bean.

The bootstrap-server lookup uses this precedence:

1. `openframe.stream.kafka-streams.bootstrap-servers`
2. `spring.oss-tenant.kafka.bootstrap-servers`
3. `spring.saas.kafka.bootstrap-servers`
4. An empty fallback value

The Streams application ID is the Spring application name, optionally suffixed with the trimmed `openframe.cluster-id`. This prevents separate tenant or cluster deployments from sharing the same Kafka Streams application identity when a cluster ID is supplied.

## Runtime Data Flow

```mermaid
sequenceDiagram
    participant Header as Kafka Record
    participant Converter as MessageType Converter
    participant Listener as Stream Listener
    participant Streams as Kafka Streams Runtime
    participant Serde as JSON Serdes
    participant Topology as Processing Topology

    Header->>Converter: UTF-8 message-type header bytes
    Converter->>Listener: MessageType or null
    Header->>Streams: Activity and host-activity records
    Streams->>Serde: Deserialize JSON payload
    Serde->>Topology: Typed ActivityMessage or HostActivityMessage
    Topology->>Serde: Serialize outgoing ActivityMessage
    Serde->>Streams: JSON without type metadata
```

## Default Streams Settings

The default `KafkaStreamsConfiguration` establishes the following operational behavior:

| Area | Setting | Value or behavior |
| --- | --- | --- |
| Application identity | `application.id` | Spring application name, optionally suffixed with `-` and `openframe.cluster-id` |
| Cluster connection | `bootstrap.servers` | Resolved by the precedence described above |
| Key serialization | Default key serde | Kafka `String` serde |
| Delivery guarantee | Processing guarantee | At-least-once |
| Parallelism | Stream threads | One |
| State | State directory | `/tmp/kafka-streams` |
| Consumer recovery | `auto.offset.reset` | `earliest` |
| Consumer batching | `max.poll.records` | `100` |
| Task scheduling | `max.task.idle.ms` | `5000`, allowing stream time to advance when a partition has no data |
| Producer batching | `batch.size` | `16384` |
| Producer latency | `linger.ms` | `10` |
| Producer buffering | `buffer.memory` | `33554432` |

These values are hard-coded in the configuration component except for the property-driven bootstrap servers, application name, cluster ID, and stream enablement flag.

## Component Relationships

```mermaid
classDiagram
    class ExecutionOutcomeConfig {
        +scriptErrorOutcomeClassifier()
        +legacyOutcomeClassifier()
    }
    class KafkaConfig {
        +messageTypeConverter()
    }
    class KafkaStreamsConfig {
        +activityMessageSerde()
        +hostActivityMessageSerde()
        +outgoingActivityMessageSerde()
        +kStreamsConfig()
        -buildStreamsApplicationId()
    }
    class ExecutionOutcomeClassifier
    class MessageType
    class ActivityMessage
    class HostActivityMessage
    class KafkaStreamsConfiguration

    ExecutionOutcomeConfig ..> ExecutionOutcomeClassifier : creates conditionally
    KafkaConfig ..> MessageType : converts header to
    KafkaStreamsConfig ..> ActivityMessage : serializes
    KafkaStreamsConfig ..> HostActivityMessage : serializes
    KafkaStreamsConfig ..> KafkaStreamsConfiguration : creates
```

## Operational Considerations

- Ensure at least one bootstrap-server property resolves to a usable value when Kafka Streams is enabled. The empty fallback is syntactically valid configuration data but does not identify a Kafka cluster.
- Set `openframe.stream.kafka-streams.bootstrap-servers` when tenant and shared Kafka clusters are both configured and the topology must use a specific cluster.
- Keep `openframe.cluster-id` stable for the lifetime of a deployment. Changing it changes the Kafka Streams `application.id` and therefore the state and consumer-group identity.
- The state directory is local to the process at `/tmp/kafka-streams`; deployment environments should account for state restoration and ephemeral storage behavior.
- Treat a `null` result from the message-type converter as an invalid or unknown header value. The component deliberately logs and continues instead of throwing.
- The script-error-status flag is evaluated during bean creation. Changing it requires the application context to be recreated before the classifier behavior changes.

## Scope and Boundaries

Kafka Config owns Spring bean registration and Kafka serialization/runtime defaults. It does not define event payload models, deserialize every event type, route records to handlers, or implement the processing topology. Those responsibilities belong to the surrounding Stream Service Core components. This separation lets listeners and topology code use stable beans while deployment-specific Kafka properties remain centralized.
