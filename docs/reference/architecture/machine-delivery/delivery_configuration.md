# Delivery Configuration

The Delivery Configuration module defines how machine deliveries are configured and wired into the OpenFrame delivery runtime. It provides Spring Boot configuration properties for sweep cadence, per-delivery-type enablement, retry and rerun policy, offline handling, agent-version routing, and Kafka hand-off.

The module is part of [Machine Delivery](machine-delivery.md). Its configuration layer does not perform scheduling or delivery execution itself. Instead, it supplies validated policy and creates a Kafka-backed `DeliverySink` when the host application has the tenant Kafka producer and the required delivery properties.

## Responsibilities

The Delivery Configuration module has two primary responsibilities:

1. **Bind and validate delivery settings** under the `openframe.delivery` configuration prefix.
2. **Auto-configure Kafka dispatch** for applications that include the tenant Kafka producer and have not already supplied another `DeliverySink`.

The module supports two delivery-dispatch strategies. A host application can provide its own sink, such as a local sink supplied by the client runtime, or the auto-configuration can create a `KafkaDeliverySink` that hands dispatches to the client service through Kafka.

## Architecture Overview

```mermaid
flowchart LR
    App["Spring Boot Application"] --> Auto["DeliveryAutoConfiguration"]
    App --> Props["DeliveryProperties"]
    Auto --> Scan["Component Scan: com.openframe.delivery"]
    Props --> Policy["Resolved Delivery Policy"]
    Auto --> Condition{{"Kafka Producer Available?"}}
    Condition -->|"Yes"| KafkaProps{{"Topic and Kafka Enabled?"}}
    KafkaProps -->|"Yes"| Existing{{"DeliverySink Already Exists?"}}
    Existing -->|"No"| Sink["KafkaDeliverySink"]
    Existing -->|"Yes"| Custom["Existing DeliverySink"]
    Sink --> Producer["OssTenantKafkaProducer or DualWriteKafkaProducer"]
    Sink --> Metrics["DeliveryMetrics"]
    Producer --> Kafka["Tenant Kafka"]
```

`DeliveryAutoConfiguration` is ordered after `OssTenantKafkaAutoConfiguration` by name. The nested `KafkaHandOff` configuration is active only when `OssTenantKafkaProducer` is present on the classpath. The bean itself additionally requires both `openframe.delivery.dispatch-topic` and `spring.oss-tenant.kafka.enabled` to be configured.

The `@ConditionalOnMissingBean(DeliverySink.class)` guard preserves an application-provided sink. This is important for applications that use a local delivery implementation instead of forwarding delivery requests to the client service.

## Configuration Components

### Delivery Auto-Configuration

`DeliveryAutoConfiguration` is a Spring Boot `@AutoConfiguration` that scans `com.openframe.delivery`. The scan makes delivery components available to applications that import the machine-delivery library without requiring each application to register the package manually.

Its nested `KafkaHandOff` configuration contributes one bean:

- `kafkaDeliverySink(...)` creates a `KafkaDeliverySink` with a message producer, Jackson `ObjectMapper`, `DeliveryMetrics`, and the configured dispatch topic.

The producer selection uses `DualWriteKafkaProducer` when one is available. Otherwise, it uses the required `OssTenantKafkaProducer`. This allows a dual-write deployment to take precedence without changing the delivery sink contract.

```mermaid
flowchart TD
    Start["Application Starts"] --> Classpath{{"OssTenantKafkaProducer on Classpath?"}}
    Classpath -->|"No"| NoKafka["No Kafka Delivery Sink from This Configuration"]
    Classpath -->|"Yes"| Properties{{"Dispatch Topic and Kafka Enabled?"}}
    Properties -->|"No"| NoBean["No Delivery Sink Bean Created"]
    Properties -->|"Yes"| SinkCheck{{"Application Already Defines DeliverySink?"}}
    SinkCheck -->|"Yes"| Preserve["Preserve Application Sink"]
    SinkCheck -->|"No"| ProducerCheck{{"Dual-Write Producer Available?"}}
    ProducerCheck -->|"Yes"| Dual["Use DualWriteKafkaProducer"]
    ProducerCheck -->|"No"| Tenant["Use OssTenantKafkaProducer"]
    Dual --> Create["Create KafkaDeliverySink"]
    Tenant --> Create
```

The property condition is intentionally separate from the producer bean lookup. A component-scanned application may process this configuration before Kafka auto-configuration has registered the producer bean. Conditioning only on a bean could therefore prevent the sink from being created during startup. The classpath condition establishes that the producer integration is available, while method parameters resolve the producer when the bean is created.

### Delivery Properties

`DeliveryProperties` is a validated Spring component bound to the `openframe.delivery` prefix. It contains four top-level configuration areas:

| Property area | Purpose |
| --- | --- |
| `sweep` | Defines the sweep interval and batch size. |
| `defaults` | Defines the base policy inherited by delivery types. |
| `types` | Supplies sparse per-type policy overrides. |
| `enabled` | Selects the delivery types that are active. |
| `dispatch-topic` | Names the Kafka topic used for client-service dispatch hand-off. |

The `sweep` and `defaults` objects are required and validated. The `types` and `enabled` maps default to empty enum maps, so a delivery type is disabled unless it is explicitly enabled.

## Policy Resolution

A delivery type receives its effective policy through `DeliveryProperties.resolve(type)`:

1. Look up the type in `types`.
2. If no override exists, return `defaults`.
3. If an override exists, merge only its non-null fields over `defaults`.
4. For nested backoff settings, merge each non-null backoff field over the default backoff object.

This makes type-specific configuration intentionally sparse. An override can change one property without copying the complete default policy.

```mermaid
flowchart TD
    Request["Resolve Delivery Type"] --> Lookup["Look Up Type Override"]
    Lookup --> Missing{{"Override Present?"}}
    Missing -->|"No"| Defaults["Return Default Policy"]
    Missing -->|"Yes"| Scalar["Merge Non-Null Scalar Fields"]
    Scalar --> Backoff{{"Backoff Override Present?"}}
    Backoff -->|"No"| BaseBackoff["Keep Default Backoff"]
    Backoff -->|"Yes"| MergeBackoff["Merge Non-Null Backoff Fields"]
    BaseBackoff --> Result["Return Effective Policy"]
    MergeBackoff --> Result
```

The `enabled` map is independent of policy resolution. `isEnabled(type)` returns `false` for an unlisted type, even when a policy override exists. `fastTypes()` therefore includes only types that are both enabled and configured with `fastSweep: true` in their effective policy.

## Policy Fields

### Sweep Settings

The `sweep` object controls the regular sweep mechanism:

- `interval` is a required positive `Long` representing the sweep interval.
- `batchSize` is a required positive `Integer` limiting the number of records handled in one sweep batch.

The units are supplied by the surrounding delivery scheduler configuration and should be kept consistent with the scheduler’s contract.

### Delivery Retry Settings

The `Policy` object defines the behavior for an individual delivery type:

- `ackThresholdSeconds` is the acknowledgement wait threshold before a delivery is eligible for republishing.
- `maxAttempts` limits delivery attempts within the retry process.
- `backoff` controls the delay between republished attempts.
- `offlineBehavior` determines how an offline agent is handled.
- `reconnectWindowSeconds` defines the window associated with reconnect handling.
- `resultTimeoutSeconds` limits how long the system waits for a delivery result.
- `ttlSeconds` defines the delivery time-to-live.

The required numeric fields are constrained to positive values. `offlineBehavior` is required and must be a `DeliveryOfflineBehavior` value.

### Backoff Settings

`Backoff` computes the wait before a republish using the acknowledgement threshold, multiplier, maximum interval, and jitter. The class documents the intended model as:

`ack-threshold × multiplier^attempt`, capped at `maxIntervalSeconds`, then spread by the configured jitter.

Its validation rules are:

- `multiplier` is required and must be at least `1.0`.
- `maxIntervalSeconds` is required and positive.
- `jitter` is required and must be between `0.0` and `1.0`, inclusive.

A multiplier of `1.0` keeps the delay constant. Higher values allow the delay to grow until the maximum interval is reached.

### Fast Sweep and Reruns

The remaining policy fields control expedited processing and complete-run retries:

- `fastSweep` is disabled by default. When enabled, an active type is returned by `fastTypes()` for handling by the fast sweep pass.
- `maxRuns` must be at least `1`. A value of `1` permits one run; larger values permit reruns when the delivery outcome is eligible.
- `rerunAfterSeconds` is the delay between the end of one run and publication of the next run.
- `minAgentVersion` is an optional dotted client-version threshold. An empty value applies to every agent; an older or unknown agent is expected to use the legacy subject retained by the router.

`hasRunsLeft(reruns)` reports whether another run is allowed by evaluating `reruns + 1 < maxRuns`. The method treats `reruns` as the number of reruns already performed, not the total number of runs.

## Configuration Lifecycle

```mermaid
sequenceDiagram
    participant App as Spring Boot Application
    participant Binder as Configuration Binder
    participant Props as DeliveryProperties
    participant Auto as DeliveryAutoConfiguration
    participant Sink as KafkaDeliverySink
    participant Kafka as Tenant Kafka

    App->>Binder: Bind openframe.delivery properties
    Binder->>Props: Populate sweep, defaults, types, enabled, topic
    Binder->>Props: Validate required and numeric constraints
    App->>Auto: Process auto-configuration
    Auto->>Auto: Scan com.openframe.delivery
    Auto->>Auto: Check Kafka classpath and properties
    Auto->>Sink: Create sink when no sink already exists
    Sink->>Kafka: Publish delivery dispatches
```

Validation occurs while configuration is bound. Missing required `sweep`, `defaults`, or nested required policy values should prevent a valid configuration from being created. Because policy override classes are sparse, they intentionally do not carry the full policy constraints; their values are merged with the validated default policy before being used as an effective policy.

## Kafka Dispatch Flow

When Kafka hand-off is enabled, the sink receives the producer chosen by the auto-configuration and serializes delivery dispatches using the supplied `ObjectMapper`. It also receives `DeliveryMetrics` for instrumentation and the configured dispatch topic for routing.

```mermaid
flowchart LR
    Delivery["Delivery Runtime"] --> Sink["DeliverySink"]
    Sink --> Serialize["Serialize Dispatch"]
    Serialize --> Metrics["Record Delivery Metrics"]
    Serialize --> Topic["Configured Dispatch Topic"]
    Topic --> Producer["Selected MessageProducer"]
    Producer --> Kafka["Tenant Kafka"]
    Kafka --> Client["Client-Service Consumer"]
```

The configuration module does not define the downstream consumer behavior. It establishes the producer-side hand-off contract: a configured topic, a message producer, serialization, and metrics. The client-service consumer and scheduling behavior belong to the corresponding machine-delivery runtime components.

## Configuration Example

The following example illustrates the shape of the configuration. Delivery type names and enum values must match the `DeliveryType` and `DeliveryOfflineBehavior` definitions used by the application.

```yaml
openframe:
  delivery:
    sweep:
      interval: 30
      batch-size: 100
    defaults:
      ack-threshold-seconds: 60
      max-attempts: 3
      backoff:
        multiplier: 2.0
        max-interval-seconds: 900
        jitter: 0.1
      offline-behavior: REQUEUE
      reconnect-window-seconds: 300
      result-timeout-seconds: 600
      ttl-seconds: 3600
      fast-sweep: false
      max-runs: 1
      rerun-after-seconds: 60
      min-agent-version: ""
    enabled:
      SCRIPT: true
    types:
      SCRIPT:
        ack-threshold-seconds: 30
        fast-sweep: true
        max-runs: 2
    dispatch-topic: openframe.delivery.dispatch

spring:
  oss-tenant:
    kafka:
      enabled: true
```

The example is illustrative rather than a complete application profile. In particular, the valid delivery-type and offline-behavior names depend on the shared data-model enums present in the consuming application.

## Operational Considerations

### Choosing a Sink

Use an application-provided `DeliverySink` when delivery is handled locally. The auto-configuration will not replace it. For services that should hand delivery work to client-service, ensure that the tenant Kafka producer is available, Kafka is enabled, and `openframe.delivery.dispatch-topic` is set.

### Enabling Delivery Types

Adding a policy under `types` does not enable that type. Add the corresponding entry to `enabled` as well. This separation allows a policy to be prepared without activating delivery.

### Fast-Pass Selection

A type appears in `fastTypes()` only when both conditions are true:

1. The type is explicitly enabled.
2. Its resolved policy has `fastSweep` set to `true`.

Because overrides are merged over defaults, a type can enable fast processing without repeating the rest of the default policy.

### Dual-Write Deployments

When both `DualWriteKafkaProducer` and `OssTenantKafkaProducer` are available, the dual-write producer is selected. This behavior is automatic and preserves the same `DeliverySink` contract while allowing the producer implementation to control the additional write path.

## Source References

- [DeliveryAutoConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/config/DeliveryAutoConfiguration.java)
- [DeliveryProperties.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/config/DeliveryProperties.java)
- [Machine Delivery](machine-delivery.md)
