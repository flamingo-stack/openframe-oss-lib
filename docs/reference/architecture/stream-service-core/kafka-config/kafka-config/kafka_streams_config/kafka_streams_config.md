# Kafka Streams Config

Kafka Streams Config enables Spring Kafka Streams and supplies the runtime configuration and typed JSON serdes used by the Stream Service Core topology.

Source: [KafkaStreamsConfig.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-stream-service-core/src/main/java/com/openframe/stream/config/KafkaStreamsConfig.java)

## Activation and Cluster Selection

The configuration is enabled by default. Set `kafka.stream.enabled=false` to disable it.

Bootstrap servers are resolved in this order:

1. `openframe.stream.kafka-streams.bootstrap-servers`
2. `spring.oss-tenant.kafka.bootstrap-servers`
3. `spring.saas.kafka.bootstrap-servers`
4. Empty fallback

The explicit Streams property supports deployments with separate tenant and shared Kafka clusters.

## Application Identity

The Streams `application.id` is based on `spring.application.name`. If `openframe.cluster-id` is non-blank after trimming, it is appended with a hyphen. For example, `stream-service` and `tenant-y0-1` produce `stream-service-tenant-y0-1`. This namespaces consumer groups, internal topics, and local state across deployments.

## Serdes

The class registers JSON serdes using the injected application `JsonMapper`:

- `activityMessageSerde()` serializes and deserializes `ActivityMessage`.
- `hostActivityMessageSerde()` serializes and deserializes `HostActivityMessage`.
- `outgoingActivityMessageSerde()` serializes `ActivityMessage` with Jackson type metadata disabled.

```mermaid
flowchart TD
    Mapper["Application JsonMapper"] --> Activity["ActivityMessage Serde"]
    Mapper --> Host["HostActivityMessage Serde"]
    Mapper --> Outgoing["Outgoing ActivityMessage Serde"]
    Activity --> Topology["Stream Processing Topology"]
    Host --> Topology
    Outgoing --> Kafka["Kafka Output Records"]
```

## Default Runtime Properties

| Area | Configuration |
| --- | --- |
| Processing | At-least-once guarantee, one stream thread |
| Keys | String default key serde |
| State | `/tmp/kafka-streams` |
| Consumer | `auto.offset.reset=earliest`, `max.poll.records=100` |
| Stream time | `max.task.idle.ms=5000` so left-join windows can close when a partition is idle |
| Producer | Batch size `16384`, linger `10` ms, buffer memory `33554432` |

The class creates the bean named by `KafkaStreamsDefaultConfiguration.DEFAULT_STREAMS_CONFIG_BEAN_NAME`. It does not define topics, joins, windows, processors, or business transformations; those belong to the surrounding topology components.

```mermaid
sequenceDiagram
    participant Spring as Spring Container
    participant Config as Kafka Streams Config
    participant Runtime as Kafka Streams Runtime
    participant Topology as Stream Topology
    Spring->>Config: Resolve properties and JsonMapper
    Config->>Runtime: Publish Streams configuration
    Config->>Topology: Publish typed serdes
    Runtime->>Topology: Start configured topology
```
