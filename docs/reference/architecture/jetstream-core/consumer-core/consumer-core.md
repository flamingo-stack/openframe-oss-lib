# Consumer Core

Consumer Core is the shared JetStream consumer model and lifecycle layer for the Rust `async_nats` client. It represents a server-side consumer, defines the configuration that controls message selection and delivery, exposes delivery and acknowledgement policies, and provides the metadata needed to observe consumer progress.

The module is implemented in the upstream `async_nats` artifact used by OpenFrame clients. Its source is [the `consumer` module in `nats.rs](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94/async-nats/src/jetstream/consumer/mod.rs)`.

## Purpose and Scope

Consumer Core sits between JetStream stream management and the concrete push or pull consumption APIs. It does not itself implement the complete message iteration interface. Instead, it supplies the common contract used by both consumer styles:

- A typed `Consumer<T>` handle containing the JetStream context, requested configuration, and cached server information.
- `Config`, which serializes the consumer definition sent to the JetStream server.
- `Info` and `SequenceInfo`, which describe current server-side state and progress.
- Policies for selecting the initial message, acknowledging messages, replaying messages, and, on supported server versions, assigning priority groups.
- Server request operations for retrieving, refreshing, and resetting consumer state.
- Conversion traits that allow generic consumer configuration to become a concrete push or pull configuration.

The module exposes the following concrete aliases:

- `PullConsumer` for a standard pull consumer.
- `PushConsumer` for a standard push consumer.
- `OrderedPullConsumer` for an ordered pull consumer.
- `OrderedPushConsumer` for an ordered push consumer.

The actual message-fetching and subscription behavior is supplied by the sibling `pull` and `push` modules declared by the same source file.

## Position in JetStream

A stream stores messages and provides the durable history from which a consumer selects messages. Consumer Core describes how a client reads that history and how JetStream tracks delivery state. The surrounding JetStream context creates or retrieves consumers and supplies the request transport; Consumer Core then uses that context for consumer-specific operations.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Stream["JetStream Stream"]
    Stream --> ConsumerCore["Consumer Core"]
    ConsumerCore --> Push["Push Consumer API"]
    ConsumerCore --> Pull["Pull Consumer API"]
    ConsumerCore --> Server["JetStream Server"]
    Server --> State["Consumer State and Statistics"]
    State --> ConsumerCore
```

## Architecture Overview

`Consumer<T>` is generic over a type implementing `IntoConsumerConfig`. This keeps the shared lifecycle and metadata behavior independent of the delivery interface. The generic type can be a normal push or pull configuration, or an ordered configuration with additional invariants enforced by the concrete API.

```mermaid
classDiagram
    class IntoConsumerConfig {
        <<trait>>
        +into_consumer_config() Config
    }
    class FromConsumer {
        <<trait>>
        +try_from_consumer_config(Config) Result
    }
    class Consumer~T~ {
        -Context context
        -T config
        -Info info
        +new(T, Info, Context) Consumer
        +info() Result
        +get_info() Result
        +cached_info() Info
        +reset(Option~u64~) Result
    }
    class Config {
        +Option~String~ deliver_subject
        +Option~String~ durable_name
        +DeliverPolicy deliver_policy
        +AckPolicy ack_policy
        +ReplayPolicy replay_policy
        +Duration ack_wait
        +String filter_subject
    }
    class Info {
        +String stream_name
        +String name
        +Config config
        +SequenceInfo delivered
        +SequenceInfo ack_floor
        +usize num_ack_pending
        +usize num_redelivered
        +u64 num_pending
    }
    Consumer~T~ --> IntoConsumerConfig
    Consumer~T~ --> Config
    Consumer~T~ --> Info
    Config ..|> IntoConsumerConfig
    Config ..|> FromConsumer
```

## Consumer Handle

### Construction

`Consumer::new` combines a consumer configuration, server-provided `Info`, and a JetStream `Context`. The fields are crate-private, so consumers are normally obtained through higher-level stream and context operations rather than assembled directly by application code.

The cached `Info` represents the state known at creation or retrieval time. It is not an independent source of truth: server state can change as messages are delivered, acknowledged, redelivered, paused, or reset.

### Information Operations

The handle provides three information access patterns:

- `cached_info()` returns the locally cached `Info` without network activity.
- `get_info()` sends a `CONSUMER.INFO.<stream>.<consumer>` request and returns fresh information without changing the cache.
- `info()` sends the same request, updates the cached value, and returns a reference to the refreshed information.

When message metadata already contains the required sequence information, the upstream implementation recommends using message-level metadata instead of issuing a separate server request.

### Reset Operation

When the `server_2_14` feature is enabled, `reset()` sends a `CONSUMER.RESET.<stream>.<consumer>` request. Its sequence argument has the following semantics:

- `None` or `Some(0)` starts delivery again from the consumer acknowledgement floor.
- `Some(n)` where `n` is greater than zero requests that the next delivered message have a stream sequence of at least `n`.

A successful reset replaces the cached `Info` with the information returned by the server. Reset errors are converted from the JetStream response into `ConsumerResetError`.

## Configuration Model

`Config` is serializable and deserializable with Serde. Default-valued fields are generally omitted from serialized requests, while duration fields use the format expected by the JetStream protocol. The most important configuration decisions are delivery mode, durability, starting position, acknowledgement behavior, and redelivery limits.

### Push and Pull Selection

The presence of `deliver_subject` determines the delivery model:

- `Some(subject)` creates a push-oriented consumer. JetStream publishes matching messages to the subject, and the client receives them through a subscription.
- `None` creates a pull-oriented consumer. The client explicitly requests messages, which is suitable for work queues and controlled concurrency.

Pull consumers use explicit acknowledgement semantics. Push consumers can use explicit, all-at-once, or no acknowledgement depending on the workload and server constraints.

```mermaid
flowchart TD
    Start["Consumer Configuration"] --> Delivery{"deliver_subject set?"}
    Delivery -->|"yes"| PushMode["Push Delivery"]
    Delivery -->|"no"| PullMode["Pull Delivery"]
    PushMode --> PushAck["Push Acknowledgement Policy"]
    PullMode --> PullAck["Explicit Acknowledgement"]
    PushAck --> Redelivery["Ack Wait and Redelivery Rules"]
    PullAck --> Redelivery
    Redelivery --> Info["Updated Consumer Info"]
```

### Durable and Ephemeral Consumers

`durable_name` controls whether JetStream remembers consumer progress across client failures:

- A durable name lets a consumer resume from its acknowledged position after recovery.
- Without a durable name, the consumer is ephemeral. This can be appropriate for short-lived or high-churn workloads where recovery of the previous position is not required.

`name` can identify either durable or ephemeral consumers, while `description` documents the consumer's purpose.

### Selecting the Starting Position

`DeliverPolicy` determines which message is eligible first:

| Policy | Starting position |
| --- | --- |
| `All` | The oldest message still retained by the stream. This is the default. |
| `Last` | The most recently received message. |
| `New` | Messages arriving after the consumer is created. |
| `ByStartSequence` | A configured stream sequence. |
| `ByStartTime` | The first message at or after a configured timestamp. |
| `LastPerSubject` | The latest retained message for each subject. |

The policy is flattened into the serialized consumer configuration, so its selected variant controls the corresponding JetStream protocol fields.

### Acknowledgement Policies

`AckPolicy` expresses how the client confirms processing:

- `Explicit` acknowledges each message individually and is the default.
- `None` disables message acknowledgements.
- `All` acknowledges the acknowledged message and all earlier messages, enabling batching.
- `FlowControl`, available with `server_2_14`, is intended for server-managed durable sourcing or mirroring consumers and is driven by flow-control responses.

Acknowledgement policy works together with `ack_wait`, `max_deliver`, `backoff`, and `max_ack_pending`:

- `ack_wait` sets the time before an unacknowledged message can be redelivered.
- `max_deliver` limits attempts for poison messages.
- `backoff` provides custom delays for missed acknowledgements.
- `max_ack_pending` limits the number of in-flight unacknowledged messages.

JetStream delivery is at least once when acknowledgements are required. Applications that update external state should use idempotent processing if duplicate delivery would be harmful.

### Replay Behavior

`ReplayPolicy::Instant` delivers retained messages as quickly as possible. `ReplayPolicy::Original` replays them at the approximate rate at which they originally arrived, which is useful for testing or staging traffic with production-like timing.

### Filtering and Throughput Controls

A consumer can narrow a stream with `filter_subject`, including subject wildcards. With `server_2_10`, `filter_subjects` supports multiple filters. Additional controls include:

- `rate_limit` to limit push delivery in bits per second.
- `max_waiting` to limit waiting pull requests.
- `max_batch`, `max_bytes`, and `max_expires` to constrain pull requests.
- `headers_only` to omit message payloads.
- `flow_control` and `idle_heartbeat` to support push-consumer liveness and flow management.
- `sample_frequency` to control acknowledgement sampling for observability. The wire format accepts a numeric value with or without a trailing percent sign.

### Storage, Replication, and Lifecycle

`num_replicas` requests the number of consumer replicas. `memory_storage` requests memory-backed consumer state. `inactive_threshold` controls inactivity expiration for ephemeral consumers. These settings affect availability, resource usage, and how long an unused consumer remains present.

With `server_2_11`, `pause_until` can suspend delivery until a deadline, and `priority_policy`, `priority_groups`, and `priority_timeout` control prioritized pull-client behavior. `PriorityPolicy::PinnedClient` pins one client per group and moves the pin when the client stops pulling or the server explicitly unpins it.

## Runtime Data and Observability

`Info` is the server response model for a consumer. It includes identity, configuration, delivery counters, cluster details, and optional feature-gated state.

### Sequence Tracking

`SequenceInfo` contains two related positions:

- `consumer_sequence` is the sequence as observed by the consumer.
- `stream_sequence` is the corresponding aggregate stream sequence.
- `last_active` records the most recent activity when available.

`Info.delivered` describes delivery progress, while `Info.ack_floor` describes the highest acknowledged progress. Comparing them helps identify messages that have been delivered but are not yet acknowledged.

### Operational Counters

The main counters are:

- `num_ack_pending`: delivered messages awaiting acknowledgement.
- `num_redelivered`: messages sent again after acknowledgement was not received in time.
- `num_waiting`: pull requests currently waiting for messages.
- `num_pending`: messages still eligible for delivery.
- `push_bound`: whether a push consumer currently has a connected receiver.

For `server_2_11` and later feature configurations, `Info` also includes pause state, remaining pause duration, and the state of each priority group.

```mermaid
flowchart LR
    Stream["Stream Sequence"] --> Delivered["Delivered Sequence"]
    Delivered --> Pending["Pending and In-Flight Counters"]
    Delivered --> AckFloor["Acknowledgement Floor"]
    AckFloor --> Redelivered["Redelivery Detection"]
    Pending --> Health["Consumer Health and Backpressure"]
    Redelivered --> Health
```

## Server Request Flow

Consumer information is retrieved through the `Context` request method. The consumer constructs a protocol subject from the stream and consumer names, sends an empty JSON request, and maps either a successful response or a server error into the appropriate Rust result.

```mermaid
sequenceDiagram
    participant App as Application
    participant Consumer as Consumer Core
    participant Context as JetStream Context
    participant Server as JetStream Server
    App->>Consumer: info or get_info
    Consumer->>Context: Request CONSUMER.INFO.stream.consumer
    Context->>Server: JetStream request
    Server-->>Context: Consumer Info or error
    Context-->>Consumer: Response
    Consumer-->>App: Refreshed or uncached Info
```

The reset path follows the same transport pattern but uses `CONSUMER.RESET` and includes a sequence payload. A successful reset updates the handle cache; an error leaves the existing cached information unchanged.

## Conversion Traits and Type Safety

`IntoConsumerConfig` converts a concrete configuration into the common `Config` representation. `Config` implements this trait for both owned and borrowed values, making it possible to pass either form into generic consumer construction code.

`FromConsumer` performs the reverse validation step for a target consumer configuration. Concrete push and pull configuration types use this boundary to reject configurations that are incompatible with their delivery model. This is important because not every generic JetStream consumer configuration is valid for every concrete API.

The string conversion `Config::from(&str)` treats a string as a durable consumer name and uses defaults for the remaining options. This provides a compact way to identify a durable consumer while preserving the full configuration model for explicit setup.

## Feature-Gated Server Compatibility

Several fields and operations are compiled only when the corresponding server feature is enabled:

| Feature | Capabilities |
| --- | --- |
| `server_2_10` | Multiple filter subjects and consumer metadata. |
| `server_2_11` | Pause state, priority policies, priority groups, and pinned-client state. |
| `server_2_12` | The `Prioritized` priority policy variant. |
| `server_2_14` | Consumer reset support and flow-control acknowledgement policy. |

Consumers should be configured with feature flags compatible with the JetStream server version they target. Feature-gated fields are also reflected in Serde behavior, so clients should avoid assuming that a field exists in every build.

## Process Flow for Message Consumption

Consumer Core coordinates configuration and state, while the push and pull APIs perform actual message reception. A typical lifecycle is:

```mermaid
flowchart TD
    Configure["Build Config"] --> Select["Select Push or Pull"]
    Select --> Create["Create or Retrieve Consumer"]
    Create --> Cache["Store Initial Info"]
    Cache --> Receive["Receive or Fetch Messages"]
    Receive --> Process["Process Message"]
    Process --> Acknowledge["Acknowledge According to Policy"]
    Acknowledge --> Refresh["Refresh Info When Needed"]
    Refresh --> Receive
    Process --> Failure{"Acknowledgement Missed?"}
    Failure -->|"yes"| Redelivery["Redeliver or Apply Backoff"]
    Failure -->|"no"| Acknowledge
    Redelivery --> Receive
```

## Design Considerations

### At-Least-Once Delivery

Explicit acknowledgement and redelivery make failure recovery possible, but they also allow duplicate processing. Consumers that write to databases, invoke external services, or emit secondary events should make those operations idempotent or maintain a deduplication key based on message identity.

### Cache Freshness

`cached_info()` is efficient but can become stale immediately after another client receives or acknowledges messages. Use `get_info()` when a point-in-time server response is needed without mutating the handle, and use `info()` when the local cache should become current.

### Backpressure

Use `max_ack_pending`, pull batch limits, expiration limits, and rate controls to keep memory and processing demand bounded. For push consumers, idle heartbeats and flow control provide liveness and delivery coordination; for pull consumers, waiting-request limits and explicit fetch bounds provide application-controlled pressure.

### Ordered and Priority Consumption

Ordered aliases and priority policies add behavioral constraints beyond the common `Config` fields. A pinned priority client must continue pulling often enough to retain its pin. One-shot operations that acquire a pin without renewing it can prevent standby clients from receiving work until the pin expires, so long-lived grouped pull streams are the safer pattern for pinned-client workloads.

## Reference Summary

| Component | Responsibility |
| --- | --- |
| `Consumer<T>` | Shared consumer handle, cached state, server information, and reset lifecycle. |
| `Config` | Serializable consumer definition and delivery controls. |
| `Info` | Server-reported identity, configuration, progress, counters, and feature-gated state. |
| `SequenceInfo` | Consumer and stream sequence positions with last activity. |
| `DeliverPolicy` | Initial message selection. |
| `AckPolicy` | Acknowledgement semantics. |
| `ReplayPolicy` | Retained-message replay timing. |
| `PriorityPolicy` | Optional priority-client behavior on supported servers. |
| `IntoConsumerConfig` | Conversion into the common configuration model. |
| `FromConsumer` | Validation from generic configuration into a concrete consumer type. |
| `info`, `get_info`, `cached_info`, `reset` | State retrieval, cache management, and delivery-state reset operations. |

Consumer Core therefore provides the stable shared vocabulary for JetStream consumption, while the concrete push and pull APIs determine how messages are transported to application code.