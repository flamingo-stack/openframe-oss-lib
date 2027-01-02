# Kafka Streams Config

Kafka Streams Config is the Spring configuration boundary for Kafka Streams processing in the OpenFrame Stream Service Core. It enables the Kafka Streams runtime, selects the Kafka cluster, defines the Streams application identity, registers JSON serdes for fleet activity messages, and supplies the default Kafka Streams runtime properties.

The configuration is active by default and can be disabled with `kafka.stream.enabled=false`. It does not define a stream topology itself. Instead, it provides the runtime configuration and serialization building blocks that stream-processing components use to construct and run their topology.

## Purpose and Scope

Kafka Streams Config is responsible for:

- Enabling Spring Kafka Streams support.
- Creating the default `KafkaStreamsConfiguration` bean expected by Spring Kafka.
- Resolving the Kafka bootstrap-server setting for tenant, SaaS, or explicitly selected clusters.
- Namespacing the Kafka Streams `application.id` with the optional OpenFrame cluster identifier.
- Registering JSON serdes for `ActivityMessage` and `HostActivityMessage`.
- Registering an outgoing `ActivityMessage` serde that suppresses serializer type metadata.
- Setting processing, consumer, producer, threading, state-store, and stream-time behavior.

It is not responsible for defining topics, joins, windows, processors, event handlers, or business transformations. Those concerns belong to the stream service components that consume these beans.

## Position in the Stream Service

The module is a child of the Stream Service Core Kafka Config area. It works alongside the other Kafka configuration components, including the general Kafka configuration and execution-outcome configuration. The surrounding stream service supplies the topology and message-processing behavior; Kafka Streams Config supplies the runtime contract under which that topology executes.

```mermaid
flowchart TD
    SpringBoot["Spring Boot Application"] --> KafkaStreamsConfig["Kafka Streams Config"]
    KafkaStreamsConfig --> StreamsRuntime["Spring Kafka Streams Runtime"]
    KafkaStreamsConfig --> ActivitySerde["Activity Message Serde"]
    KafkaStreamsConfig --> HostSerde["Host Activity Message Serde"]
    KafkaStreamsConfig --> OutgoingSerde["Outgoing Activity Message Serde"]
    StreamsRuntime --> StreamTopology["Stream Service Topology"]
    ActivitySerde --> StreamTopology
    HostSerde --> StreamTopology
    OutgoingSerde --> StreamTopology
    StreamTopology --> KafkaCluster["Configured Kafka Cluster"]
```

## Configuration Lifecycle

`KafkaStreamsConfig` is a Spring `@Configuration` class and is discovered as part of application startup. `@EnableKafkaStreams` activates the Spring Kafka Streams infrastructure. The `@ConditionalOnProperty` annotation makes the complete configuration conditional:

- Property: `kafka.stream.enabled`
- Required value to enable explicitly: `true`
- Default when the property is absent: enabled
- Disable value: `false`

The default Streams configuration bean is exposed under `KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME`. This is the bean name Spring Kafka uses to bootstrap the default Streams instance.

```mermaid
sequenceDiagram
    participant App as Spring Boot Application
    participant Config as Kafka Streams Config
    participant SpringKafka as Spring Kafka Streams
    participant Kafka as Kafka Cluster
    App->>Config: Discover configuration
    Config->>Config: Evaluate kafka.stream.enabled
    Config->>SpringKafka: Register default Streams configuration
    SpringKafka->>Config: Resolve application ID and bootstrap servers
    SpringKafka->>Kafka: Create Streams client
    Kafka-->>SpringKafka: Return metadata and assignments
    SpringKafka->>App: Start configured topology
```

If `kafka.stream.enabled` is `false`, Spring does not create this configuration through the conditional configuration path, so the Kafka Streams runtime supplied by this module is not enabled.

## Kafka Cluster Selection

The `bootstrapServers` field uses a nested property fallback chain. The first non-empty property value selected by Spring is:

1. `openframe.stream.kafka-streams.bootstrap-servers`
2. `spring.oss-tenant.kafka.bootstrap-servers`
3. `spring.saas.kafka.bootstrap-servers`
4. An empty string when none of the properties is supplied

The explicit stream-specific property has the highest precedence. This supports deployments where the application has more than one Kafka cluster configured and the Streams topology must run against a particular cluster. For example, a topology may need to read shared-cluster Debezium topics even when the tenant Kafka setting points to a different cluster.

```text
openframe.stream.kafka-streams.bootstrap-servers
                 |
                 | fallback when absent
                 v
spring.oss-tenant.kafka.bootstrap-servers
                 |
                 | fallback when absent
                 v
spring.saas.kafka.bootstrap-servers
                 |
                 | fallback when absent
                 v
empty value
```

The class passes the resolved value directly to `StreamsConfig.BOOTSTRAP_SERVERS_CONFIG`. Broker availability and connection validation therefore occur when the Streams client starts, rather than in the configuration class itself.

## Streams Application Identity

Kafka Streams uses `application.id` to identify a logical application, coordinate consumer groups, and namespace internal topics and state. Kafka Streams Config builds that value with `buildStreamsApplicationId()`:

- If `clusterId` is `null`, the result is `applicationName`.
- If `clusterId` is blank after trimming, the result is `applicationName`.
- Otherwise, the result is `applicationName + "-" + trimmedClusterId`.

The source of these values is:

- `applicationName`: `spring.application.name`
- `clusterId`: `openframe.cluster-id`, defaulting to an empty string

The cluster suffix prevents separate tenant or cluster deployments from unintentionally sharing the same Streams application identity when they use the same application name.

```mermaid
flowchart TD
    ApplicationName["spring.application.name"] --> BuildId["Build Streams Application ID"]
    ClusterId["openframe.cluster-id"] --> BuildId
    BuildId --> MissingCluster["Missing Or Blank Cluster ID"]
    BuildId --> PresentCluster["Non-Blank Cluster ID"]
    MissingCluster --> BaseId["applicationName"]
    PresentCluster --> ScopedId["applicationName + Cluster Suffix"]
    BaseId --> ApplicationId["Streams application.id"]
    ScopedId --> ApplicationId
```

For example, an application name of `openframe-stream-service` and a cluster identifier of `tenant-y0-1` produce the application identity `openframe-stream-service-tenant-y0-1`.

## Serialization Components

Kafka Streams Config uses the injected application `JsonMapper` for all message serdes. This keeps the Kafka Streams serialization behavior aligned with the mapper configuration used by the application instead of creating an independent JSON mapper.

### Activity Message Serde

`activityMessageSerde()` returns a `Serde<ActivityMessage>` assembled with:

- `JacksonJsonSerializer<ActivityMessage>` for writing values.
- `JacksonJsonDeserializer<ActivityMessage>` for reading values.
- The injected `JsonMapper` for both directions.

The deserializer is constructed with `ActivityMessage.class`, so it targets the activity message model directly.

### Host Activity Message Serde

`hostActivityMessageSerde()` follows the same pattern for `HostActivityMessage`:

- JSON serialization uses the injected mapper.
- JSON deserialization targets `HostActivityMessage.class`.
- The result is a standard Kafka `Serde<HostActivityMessage>`.

### Outgoing Activity Message Serde

`outgoingActivityMessageSerde()` creates a `JacksonJsonSerde<ActivityMessage>` using the injected mapper and then calls `setAddTypeInfo(false)` on its serializer. Outgoing activity messages therefore preserve the application's JSON shape without adding Jackson serializer type metadata to the payload.

This distinction matters at the message boundary: consumers receive the intended activity message structure rather than an additional type-information field introduced by the serializer.

```mermaid
flowchart LR
    IncomingActivity["Incoming Activity JSON"] --> ActivityDeserializer["Jackson JSON Deserializer"]
    ActivityDeserializer --> ActivityObject["Activity Message"]
    ActivityObject --> ActivitySerializer["Jackson JSON Serializer"]
    ActivitySerializer --> OutgoingActivity["Outgoing Activity JSON"]
    IncomingHost["Incoming Host Activity JSON"] --> HostDeserializer["Jackson JSON Deserializer"]
    HostDeserializer --> HostObject["Host Activity Message"]
    Mapper["Application JsonMapper"] --> ActivityDeserializer
    Mapper --> ActivitySerializer
    Mapper --> HostDeserializer
```

## Default Kafka Streams Properties

The `kStreamsConfig()` method creates a mutable property map and returns it as a `KafkaStreamsConfiguration`. The configured properties are grouped below.

### Core Runtime Properties

| Property | Value | Effect |
|---|---:|---|
| `StreamsConfig.APPLICATION_ID_CONFIG` | Computed application ID | Identifies and namespaces the Streams application. |
| `StreamsConfig.BOOTSTRAP_SERVERS_CONFIG` | Resolved bootstrap servers | Selects the Kafka cluster used by the Streams client. |
| `StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG` | String serde class name | Deserializes and serializes default record keys as strings. |
| `StreamsConfig.PROCESSING_GUARANTEE_CONFIG` | `AT_LEAST_ONCE` | Provides at-least-once processing semantics. |
| `StreamsConfig.NUM_STREAM_THREADS_CONFIG` | `1` | Runs one Kafka Streams processing thread per Streams instance by default. |

The configuration only sets the default key serde. Value serialization is supplied by the registered message serdes or by topology-specific configuration.

### State Store Properties

| Property | Value | Effect |
|---|---:|---|
| `StreamsConfig.STATE_DIR_CONFIG` | `/tmp/kafka-streams` | Stores local Kafka Streams state and task data under this directory. |

The state directory is local to the running instance. It should be writable and should be considered ephemeral unless the deployment deliberately provides durable storage and manages its lifecycle.

### Consumer Properties

Consumer properties are applied using `StreamsConfig.consumerPrefix(...)`:

| Property | Value | Effect |
|---|---:|---|
| `ConsumerConfig.AUTO_OFFSET_RESET_CONFIG` | `earliest` | Starts from the earliest available offset when no committed offset exists. |
| `ConsumerConfig.MAX_POLL_RECORDS_CONFIG` | `100` | Limits the number of records returned by a consumer poll. |

These defaults affect how a new or reset Streams task begins consuming and how much work can arrive in a single poll.

### Stream-Time Progress

`StreamsConfig.MAX_TASK_IDLE_MS_CONFIG` is set to `5000`. This permits stream time to advance when some partitions have no data for a limited period. The configuration specifically supports left-join windows that must close even when the `host-activities` topic is empty or temporarily idle.

```mermaid
flowchart TD
    ActivityPartition["Activity Partition Has Data"] --> StreamTime["Stream Time Progresses"]
    HostPartition["Host Activity Partition Is Idle"] --> IdleWindow["Wait Up To 5000 Milliseconds"]
    IdleWindow --> StreamTime
    StreamTime --> JoinWindow["Left Join Window Can Close"]
```

This setting is a bounded idle allowance, not a guarantee that a missing topic or permanently disconnected partition will be repaired. Connectivity, topic existence, and topology behavior remain operational concerns outside this class.

### Producer Properties

Producer properties are applied using `StreamsConfig.producerPrefix(...)`:

| Property | Value | Effect |
|---|---:|---|
| `ProducerConfig.BATCH_SIZE_CONFIG` | `16384` | Sets the producer batch size in bytes. |
| `ProducerConfig.LINGER_MS_CONFIG` | `10` | Allows up to 10 milliseconds for additional records to join a batch. |
| `ProducerConfig.BUFFER_MEMORY_CONFIG` | `33554432` | Allocates 32 MiB of producer buffer memory. |

These values provide the producer-side batching and buffering defaults for records emitted by the Streams topology.

## End-to-End Data Flow

The class supports an end-to-end flow in which Kafka records are decoded into domain messages, processed by a topology supplied elsewhere in the Stream Service Core, and serialized back to Kafka.

```mermaid
flowchart TD
    Properties["Spring Properties"] --> ClusterResolution["Resolve Kafka Cluster"]
    Properties --> IdentityResolution["Resolve Streams Application ID"]
    ClusterResolution --> StreamsConfigBean["KafkaStreamsConfiguration"]
    IdentityResolution --> StreamsConfigBean
    StreamsConfigBean --> StreamsClient["Kafka Streams Client"]
    KafkaInput["Kafka Input Records"] --> InputSerde["Registered Input Serdes"]
    InputSerde --> DomainMessages["Activity Or Host Activity Messages"]
    DomainMessages --> Topology["Stream Service Topology"]
    Topology --> OutputSerde["Outgoing Activity Message Serde"]
    OutputSerde --> KafkaOutput["Kafka Output Records"]
    StreamsClient --> Topology
```

The topology and its topic names are not defined in `KafkaStreamsConfig.java`; this document therefore describes the configuration boundary rather than asserting a particular topic graph beyond the `host-activities` behavior documented in the source comments.

## Component Interaction Contract

The main interactions are as follows:

1. Spring injects the application `JsonMapper` through the constructor.
2. Spring resolves `spring.application.name`, `openframe.cluster-id`, and the nested bootstrap-server property expression.
3. Spring creates the serde beans so topology code can request typed serialization support.
4. Spring creates the bean named by `KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME`.
5. Spring Kafka consumes that bean when creating the Kafka Streams runtime.
6. The runtime applies the configured key serde and the producer and consumer prefixes to the underlying clients.

```mermaid
sequenceDiagram
    participant Spring as Spring Container
    participant Config as Kafka Streams Config
    participant Mapper as JsonMapper
    participant Runtime as Kafka Streams Runtime
    participant Topology as Stream Topology
    Spring->>Mapper: Provide application mapper
    Spring->>Config: Inject properties and mapper
    Config->>Config: Create typed serdes
    Config->>Runtime: Publish default Streams configuration
    Runtime->>Topology: Initialize topology runtime
    Topology->>Runtime: Request configured serialization and clients
    Runtime-->>Topology: Process records with configured defaults
```

## Operational Considerations

### Deployment Isolation

Use a distinct `openframe.cluster-id` for each deployment that must have an isolated Streams application identity. Without a cluster identifier, deployments using the same `spring.application.name` may resolve the same base application ID.

### Multiple Kafka Clusters

Set `openframe.stream.kafka-streams.bootstrap-servers` when the Streams topology must use a cluster different from the general tenant or SaaS Kafka setting. Do not rely on the fallback order to express an intentional multi-cluster choice.

### State Directory

Ensure `/tmp/kafka-streams` is writable by the application process. Because it is a temporary path, local state may be lost during restart or replacement of an instance. Kafka Streams can restore state from its changelog mechanisms where applicable, but restoration behavior depends on the topology and cluster configuration.

### Delivery Semantics

The configured processing guarantee is at least once. Downstream handlers and consumers should therefore tolerate duplicate processing when retries or restarts occur. Exactly-once behavior is not enabled by this configuration.

### Serialization Compatibility

Changes to `ActivityMessage` or `HostActivityMessage` must remain compatible with the JSON serializer and deserializer configuration used by the topology. Outgoing activity serialization deliberately disables type metadata, so consumers should rely on the agreed message shape rather than Jackson type headers or fields.

### Startup Validation

This class does not explicitly validate that bootstrap servers, application name, or the state directory are usable. Kafka client startup and the surrounding Spring configuration provide the effective validation boundary. Deployment configuration should supply a non-empty bootstrap-server value and a meaningful application name.

## Extension and Maintenance Guidance

When changing this module:

- Preserve the default Streams configuration bean name unless the Spring Kafka bootstrap contract is intentionally changed.
- Keep the bootstrap-server precedence order aligned with deployment expectations.
- Treat changes to `application.id` construction as a state and consumer-group compatibility change.
- Use the injected `JsonMapper` for new JSON serdes to maintain consistent application serialization behavior.
- Document any new serde type and whether outgoing type metadata is enabled.
- Consider the effect of consumer and producer property changes on throughput, latency, memory, and recovery behavior.
- Keep the conditional property behavior explicit when adding configuration that should only exist while Kafka Streams is enabled.

## Source Reference

The implementation documented here is `KafkaStreamsConfig.java` in the OpenFrame Stream Service Core:

[KafkaStreamsConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaStreamsConfig.java)
