# Jetstream Consumer Core

## Overview

The Jetstream Consumer Core module is the shared Rust API for configuring, creating, inspecting, and resetting NATS JetStream consumers. It is provided by the `async_nats` artifact from the NATS Rust Client and is consumed at runtime by OpenFrame clients through the repository's NATS integration libraries.

The module defines the common consumer model used by both pull and push delivery. It does not implement a separate message transport. Instead, it stores the JetStream context and consumer state, serializes consumer configuration for server requests, deserializes consumer information returned by the server, and exposes the shared operations that specialized pull and push consumers build upon.

Source implementation: [NATS Rust Client consumer module](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/consumer/mod.rs).

## Role in the JetStream Consumer Architecture

A JetStream consumer is a server-side delivery cursor over a stream. The Jetstream Consumer Core module provides the common contract for that cursor:

- `Config` describes how messages are selected, delivered, acknowledged, throttled, filtered, and retained in consumer state.
- `Consumer<T>` couples a typed delivery configuration with a JetStream `Context` and the latest `Info` returned by the server.
- `PullConsumer`, `PushConsumer`, `OrderedPullConsumer`, and `OrderedPushConsumer` are type aliases over the generic consumer wrapper.
- `Info` and `SequenceInfo` expose delivery progress, pending work, redelivery counts, and cluster details.
- `DeliverPolicy`, `AckPolicy`, `ReplayPolicy`, and, when enabled, `PriorityPolicy`, encode server-compatible behavior choices.
- `info`, `get_info`, `cached_info`, and `reset` provide lifecycle and operational state management.

```mermaid
flowchart TD
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> ConsumerCore["Jetstream Consumer Core"]
    ConsumerCore --> Pull["Pull Consumer APIs"]
    ConsumerCore --> Push["Push Consumer APIs"]
    Pull --> Server["NATS JetStream Server"]
    Push --> Server
    Server --> Stream["JetStream Stream"]
    Server --> ConsumerState["Consumer State"]
```

## Module Boundaries

The module is the common layer beneath delivery-specific APIs. The provided source declares `pull` and `push` as child modules, while the core types in `mod.rs` remain responsible for behavior that is independent of the delivery style.

| Area | Responsibility | Main Types |
| --- | --- | --- |
| Consumer identity and state | Hold the context, typed configuration, and cached server information | `Consumer<T>`, `Info` |
| Configuration | Define delivery, acknowledgement, replay, filtering, flow control, and storage behavior | `Config`, `DeliverPolicy`, `AckPolicy`, `ReplayPolicy` |
| Delivery specialization | Validate and adapt common configuration for pull or push operation | `IntoConsumerConfig`, `FromConsumer`, consumer type aliases |
| Server inspection | Request fresh information or return the local snapshot | `info`, `get_info`, `cached_info` |
| Delivery cursor control | Move the consumer's delivery state to an acknowledgement floor or stream sequence | `reset` |
| Delivery implementations | Fetch or receive messages using the shared configuration | Pull and push child APIs |

The surrounding JetStream modules provide complementary responsibilities:

- The JetStream context creates or retrieves consumers and supplies the request transport.
- The stream module owns stream configuration, stream state, and consumer creation at the stream boundary.
- The message module carries message metadata and acknowledgement operations.
- The pull and push consumer modules implement delivery-specific streams and builders.

These neighboring responsibilities are intentionally not duplicated here. Jetstream Consumer Core supplies the shared data model and lifecycle operations that they use.

## Core Type Model

### Consumer Wrapper

`Consumer<T>` is generic over a type implementing `IntoConsumerConfig`. Its fields are internal to the crate:

- `context: Context` is the JetStream request and transport context.
- `config: T` is the specialized configuration value.
- `info: Info` is the latest consumer snapshot held by the client.

`Consumer::new` constructs the wrapper from a configuration, an initial `Info` value, and a context. The generic parameter lets one wrapper represent different delivery modes while retaining compile-time distinctions between their configurations.

The public aliases are:

| Alias | Configuration Type | Intended Use |
| --- | --- | --- |
| `PullConsumer` | `pull::Config` | Explicit pull-based message requests |
| `PushConsumer` | `push::Config` | Server-delivered messages on a delivery subject |
| `OrderedPullConsumer` | `pull::OrderedConfig` | Ordered pull consumption |
| `OrderedPushConsumer` | `push::OrderedConfig` | Ordered push consumption |

### Configuration Conversion Traits

`IntoConsumerConfig` converts a specialized configuration into the common `Config` representation. Both `Config` and `&Config` implement this trait, so callers can pass an owned configuration or a borrowed configuration that is cloned internally.

`FromConsumer` performs the reverse validation boundary. A delivery-specific configuration can reject a generic `Config` when the requested options are incompatible with that delivery mode. This keeps common configuration serialization separate from pull- and push-specific validation.

`Config` also supports convenient conversions:

- `Config::from(&Config)` clones an existing configuration.
- `Config::from(&str)` creates a durable consumer configuration using the supplied string as its durable name.
- `Config::default()` produces the server-compatible default configuration.

## Configuration Semantics

### Push And Pull Selection

The presence of `Config::deliver_subject` determines the primary delivery mode:

- `Some(subject)` configures push delivery. The server sends matching messages to the subject, and a `deliver_group` can coordinate queue-style delivery among subscribers.
- `None` configures pull delivery. Clients explicitly request messages, which is appropriate for work-queue processing and controlled concurrency.

The configuration model documents pull consumers as using explicit acknowledgement by default. Push consumers can use `AckPolicy::None` or `AckPolicy::All` when their processing model permits reduced acknowledgement traffic.

```mermaid
flowchart TD
    Start["Build Config"] --> Mode{{"Deliver Subject Set?"}}
    Mode -->|"Yes"| PushMode["Push Consumer"]
    Mode -->|"No"| PullMode["Pull Consumer"]
    PushMode --> PushConfig["Delivery Subject and Optional Group"]
    PullMode --> PullConfig["Explicit Pull Requests"]
    PushConfig --> Ack["Acknowledgement Policy"]
    PullConfig --> Ack
    Ack --> Consumer["Server Consumer State"]
```

### Starting Position

`DeliverPolicy` controls which message is selected first:

| Variant | Starting Position |
| --- | --- |
| `All` | The oldest message still present in the stream. This is the default. |
| `Last` | The most recently received message. |
| `New` | Messages received after consumer creation. |
| `ByStartSequence { start_sequence }` | The configured stream sequence or later. |
| `ByStartTime { start_time }` | The first message whose timestamp is at or after the specified time. |
| `LastPerSubject` | The latest message for each subject. |

### Acknowledgement Behavior

`AckPolicy` determines how the client confirms processing:

- `Explicit` acknowledges messages individually and is the default.
- `None` disables acknowledgements.
- `All` acknowledges earlier messages when a later message is acknowledged, enabling batched acknowledgement behavior.
- `FlowControl` is available with the `server_2_14` feature for server-managed durable sourcing and mirroring consumers. It behaves like acknowledgement-all with server-driven flow-control responses.

`ack_wait` sets the acknowledgement deadline. If a message remains unacknowledged, the server can redeliver it. `max_deliver` limits redelivery attempts and can prevent a poison message from cycling forever. `backoff` provides custom acknowledgement-miss delays.

At-least-once processing means a slow or failed consumer can receive a message again. Applications that update external state should therefore use idempotent processing when they need effectively exactly-once outcomes.

### Replay And Rate Control

`ReplayPolicy::Instant` delivers retained messages as quickly as possible. `ReplayPolicy::Original` replays messages at the rate at which they were originally received, which is useful for testing or staging with production-like timing.

Additional throughput controls include:

- `rate_limit`, serialized as `rate_limit_bps`, limits delivery bandwidth.
- `max_ack_pending` limits unacknowledged messages in flight.
- `max_waiting` limits waiting pull requests.
- `max_batch`, `max_bytes`, and `max_expires` constrain pull requests.
- `idle_heartbeat` and `flow_control` support liveness and backpressure signaling.

### Filtering And Payload Shape

`filter_subject` selects matching subjects, including wildcard patterns. With the `server_2_10` feature, `filter_subjects` supports multiple subject filters. `headers_only` requests message headers without payloads, reducing transfer cost for consumers that only need metadata.

### Durability And Storage

A `durable_name` makes the consumer persistent on the JetStream server or cluster. The server can remember acknowledged progress across client failures. Without a durable name, the consumer is ephemeral and can be suitable for short-lived or high-churn workloads. `name` can identify either durable or ephemeral consumers, while `description` documents their purpose.

`num_replicas` controls consumer state replication, and `memory_storage` requests memory-backed consumer storage. These options affect durability and resource use and should be selected alongside the stream's persistence strategy.

### Priority Consumers

With `server_2_11`, `PriorityPolicy` supports specialized pull-client coordination:

- `None` disables priority handling.
- `Overflow` uses overflow behavior.
- `PinnedClient` pins one pull client per priority group and moves the pin when the client stops pulling or is explicitly unpinned.
- `Prioritized`, when available with `server_2_12`, enables the newer prioritized server behavior.

`priority_groups` names the groups and `priority_timeout` controls how long a client remains pinned. `PriorityGroupState` reports the current pinned client and timestamp. One-shot pull operations such as `fetch`, `batch`, and `sequence` are not suitable for `PinnedClient`, because a one-shot request may acquire a pin without renewing it.

## Consumer Information And Caching

`Info` is the deserialized server representation of a consumer and includes:

- `stream_name`, `name`, and `created` for identity and lifecycle.
- `config` for the effective consumer configuration.
- `delivered` for the latest delivered consumer and stream sequence numbers.
- `ack_floor` for the latest acknowledged consumer and stream sequence numbers.
- `num_ack_pending` for delivered but unacknowledged messages.
- `num_redelivered` for messages sent again after acknowledgement deadlines.
- `num_waiting` for pull requests waiting for messages.
- `num_pending` for messages still pending delivery.
- `cluster` for cluster placement and state when supplied by the server.
- `push_bound` to indicate whether a push consumer has an active receiving client.
- Optional pause and priority-group state fields when the corresponding server feature is enabled.

`SequenceInfo` pairs a consumer sequence with an aggregate stream sequence and optionally records `last_active`. Comparing `delivered` with `ack_floor` helps identify acknowledgement lag; `num_pending` and `num_waiting` help identify backlog and demand.

```mermaid
flowchart LR
    Server["JetStream Server"] -->|"Consumer Info Response"| Request["get_info"]
    Request --> Fresh["Fresh Info"]
    Fresh --> InfoMethod["info Updates Cache"]
    InfoMethod --> Snapshot["Cached Info"]
    Consumer["Consumer"] -->|"cached_info"| Snapshot
    Consumer -->|"get_info"| Request
```

### `get_info`

`get_info` sends a request to `CONSUMER.INFO.<stream>.<consumer>` and returns a new `Info` value. It does not mutate the cached snapshot, so it is appropriate when a caller needs a point-in-time read without changing local state.

### `info`

`info` performs the same server request, replaces the consumer's cached `Info` on success, and returns a reference to the updated cache. Use it when subsequent operations should observe the refreshed state.

### `cached_info`

`cached_info` returns the local snapshot without a network request. The snapshot comes from consumer creation or retrieval, or from the last successful call to `info`. It can be stale and should not be treated as an authoritative server read.

## Resetting Delivery State

When compiled with `server_2_14`, `reset` sends a request to `CONSUMER.RESET.<stream>.<consumer>` using the ADR-60 reset protocol.

Its sequence argument has the following meaning:

- `None` or `Some(0)` resets delivery to the consumer's acknowledgement floor.
- `Some(n)` where `n > 0` causes the next delivered message to have a stream sequence of at least `n`.

On success, the response contains updated consumer information and the method replaces the local cache with the response's `Info`. A failed request returns `ConsumerResetError` and leaves the cached state unchanged.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Core as "Consumer Core"
    participant Server as "JetStream Server"
    App->>Core: "reset sequence"
    Core->>Server: "CONSUMER.RESET stream consumer"
    alt "Reset succeeds"
        Server-->>Core: "ConsumerResetResponse with Info"
        Core->>Core: "Replace cached Info"
        Core-->>App: "Reset response"
    else "Reset fails"
        Server-->>Core: "Error response"
        Core-->>App: "ConsumerResetError"
    end
```

## Server Request Flow

The shared inspection path uses the following sequence:

1. A caller invokes `get_info` or `info` on a typed consumer.
2. The core constructs a subject from the cached stream and consumer names.
3. The `Context` sends an empty JSON request to JetStream.
4. A successful `Response::Ok` is deserialized into `Info`.
5. A `Response::Err` is converted into `ConsumerInfoError`.
6. `info` updates the cache; `get_info` returns the value without updating it.

```mermaid
flowchart TD
    Caller["Caller"] --> Method{{"info or get_info?"}}
    Method -->|"info"| Refresh["Request Consumer Info"]
    Method -->|"get_info"| Refresh
    Refresh --> Subject["CONSUMER.INFO Stream Consumer"]
    Subject --> Context["Context Request"]
    Context --> Response{{"Server Response"}}
    Response -->|"Ok"| Deserialize["Deserialize Info"]
    Response -->|"Err"| ConvertError["Convert Consumer Info Error"]
    Deserialize --> Cache{{"Update Cache?"}}
    Cache -->|"Yes"| ReturnUpdated["Return Cached Info Reference"]
    Cache -->|"No"| ReturnFresh["Return Fresh Info Value"]
    ConvertError --> ReturnError["Return Error"]
```

## Feature Gating And Compatibility

Several fields and operations are compiled only for compatible JetStream server features:

| Feature | Capabilities |
| --- | --- |
| `server_2_10` | Multiple subject filters, metadata, and related server-2.10 configuration fields |
| `server_2_11` | Pause state, priority policy and groups, priority timeout, and priority-group information |
| `server_2_12` | The `Prioritized` priority policy variant |
| `server_2_14` | Consumer reset support and flow-control acknowledgement policy |

Serialization uses Serde defaults and omits default-valued fields where appropriate. Durations are serialized using the module's nanosecond representation, timestamps use RFC 3339, and sample frequencies accept values such as `50` or `50%` while normalizing them to a numeric value.

Applications should compile the client with feature flags that match the minimum JetStream server version they target. A configuration field gated behind a newer feature should not be assumed to be understood by an older server.

## Operational Guidance

### Choosing A Consumer Shape

- Use a durable pull consumer for recoverable work processing where one active worker should handle each message.
- Use a push consumer when the server should continuously deliver messages to a subject or queue group.
- Use an ephemeral consumer for intentionally transient processing where server-side recovery is not required.
- Use `OrderedPullConsumer` or `OrderedPushConsumer` when the delivery-specific ordered API is the desired abstraction.

### Monitoring Progress

Monitor `num_ack_pending`, `num_redelivered`, and `num_pending` together. A rising acknowledgement count can indicate slow processing, a rising redelivery count can indicate missed deadlines or failures, and a rising pending count can indicate that consumers are not keeping up with the stream.

Use `cached_info` for inexpensive local decisions and `info` or `get_info` when current server state is required. Avoid polling the server when message metadata already provides the sequence information needed by the application.

### Handling Redelivery

Set `ack_wait` to exceed the normal processing time, use `backoff` for controlled retry intervals, and use `max_deliver` to bound poison-message retries. Because delivery is at least once, message handlers should tolerate duplicate delivery and make external side effects idempotent where possible.

## Summary

Jetstream Consumer Core is the shared state and configuration layer for NATS JetStream consumers. Its generic `Consumer<T>` wrapper connects a typed pull or push configuration to a JetStream context and cached server state. `Config` expresses delivery semantics, acknowledgement behavior, replay timing, filtering, durability, flow control, and optional priority features. The inspection methods provide explicit control over fresh versus cached state, while `reset` provides feature-gated control over the delivery cursor.

The module is implemented in the NATS Rust Client rather than in OpenFrame application code. OpenFrame integrations use it as the stable consumer abstraction underneath specialized pull and push delivery APIs.
