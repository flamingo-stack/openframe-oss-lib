# Jetstream Consumer Push

The Jetstream Consumer Push module provides the push-consumer side of the `async_nats` JetStream client. It converts a JetStream consumer configuration into a push-specific configuration, subscribes to the configured delivery subject, filters protocol control messages, and exposes application messages through the Rust `Stream` trait.

The module also provides an ordered-consumer implementation. Ordered consumption detects gaps in consumer sequence numbers, monitors idle heartbeats and connection state, and recreates ephemeral consumers when a connection or server-side consumer state is lost.

The implementation is supplied by the `async_nats` artifact from the NATS Rust Client repository and is used at runtime by OpenFrame clients through the repository's NATS integration. The documented source is [push.rs in the NATS Rust Client](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/consumer/push.rs).

## Module Scope

Jetstream Consumer Push is a child of Jetstream Consumer Core within Jetstream Core. Its responsibilities are deliberately narrower than consumer lifecycle management:

- `Config` describes a normal push consumer and translates to the shared consumer configuration.
- `Messages` subscribes to a delivery subject and yields ordinary JetStream messages.
- `OrderedConfig` describes the constrained configuration required by an ordered consumer.
- `Ordered` validates message ordering and recovers from connection and consumer loss.
- `messages` creates either a normal or ordered message stream.

The module depends on shared consumer concepts such as acknowledgement policy, delivery policy, replay policy, consumer information and consumer creation. It also depends on the JetStream context and message layer for subscriptions, control-message responses and message metadata.

## Architecture Overview

A push consumer is configured on the server with a delivery subject. The client then subscribes to that subject using the core NATS client. JetStream publishes data and protocol control messages to the subject. The module consumes both kinds of messages, acknowledging control messages where required and exposing only data messages to the application.

```mermaid
flowchart LR
    Application["OpenFrame Application"] -->|"Stream next()"| PushStream["Push Consumer Stream"]
    PushStream --> Messages["Messages"]
    PushStream --> Ordered["Ordered"]
    Messages --> Subscriber["NATS Subscriber"]
    Ordered --> Subscriber
    Subscriber --> DeliverySubject["Consumer Delivery Subject"]
    DeliverySubject --> JetStream["JetStream Server"]
    JetStream --> Stream["JetStream Stream"]
    JetStream --> Consumer["Push Consumer"]
    Consumer --> DeliverySubject
    PushStream --> JetstreamMessage["JetStream Message"]
    JetstreamMessage --> Acknowledgement["Application Acknowledgement"]
```

## Component Relationships

The following relationships describe the public types and the shared abstractions they use.

```mermaid
classDiagram
    class ConsumerConfig {
        <<shared consumer>>
        deliver_subject
        ack_policy
        deliver_policy
        replay_policy
    }
    class Config {
        deliver_subject
        durable_name
        deliver_group
        ack_wait
        max_deliver
        idle_heartbeat
        flow_control
        max_ack_pending
    }
    class OrderedConfig {
        deliver_subject
        name
        filter_subject
        deliver_policy
        replay_policy
    }
    class Messages {
        subscriber
        config
        heartbeat_sleep
    }
    class Ordered {
        consumer_name
        serial
        subscriber
        stream_sequence
        consumer_sequence
        heartbeat_sleep
    }
    class JetStreamMessage {
        info()
        ack()
    }
    class Context {
        client
        create_consumer_on_stream()
        delete_consumer_from_stream()
    }

    Config ..|> ConsumerConfig : converts to
    OrderedConfig ..|> ConsumerConfig : converts to
    Messages --> Config : uses
    Ordered --> OrderedConfig : uses
    Messages --> JetStreamMessage : yields
    Ordered --> JetStreamMessage : yields
    Messages --> Context : publishes control replies
    Ordered --> Context : recreates consumers
```

## Normal Push Consumption

### Config

`Config` is the normal push-consumer configuration. Its required operational field is `deliver_subject`. The conversion from the shared consumer configuration rejects a configuration without a delivery subject because a push consumer cannot receive messages without one.

Important fields include:

| Field | Purpose |
| --- | --- |
| `deliver_subject` | Subject on which JetStream delivers messages and control frames. |
| `durable_name` | Makes the consumer durable so the server remembers acknowledged progress across restarts. `None` creates an ephemeral consumer. |
| `name` and `description` | Optional consumer identity and documentation metadata. |
| `deliver_group` | Optional queue group. When present, the client uses queue subscription semantics. |
| `deliver_policy` | Selects the initial position in the stream. |
| `ack_policy` | Controls whether and how delivered messages must be acknowledged. |
| `ack_wait` | Maximum time an unacknowledged message remains outstanding before redelivery is attempted. |
| `max_deliver` | Limits redelivery attempts for a message, which helps contain poison messages. |
| `filter_subject` and `filter_subjects` | Restrict delivery to selected stream subjects. Multiple filters require the corresponding server feature. |
| `replay_policy` | Controls whether historical messages are replayed as quickly as possible or at their original rate. |
| `rate_limit` | Limits delivery rate in bits per second. |
| `sample_frequency` | Selects the percentage of acknowledgements sampled for observability. |
| `max_waiting` | Limits waiting consumers. |
| `max_ack_pending` | Pauses delivery after too many messages are outstanding. |
| `headers_only` | Requests headers without payloads. |
| `flow_control` | Enables server flow-control messages. |
| `idle_heartbeat` | Requests periodic idle-heartbeat messages and enables missed-heartbeat detection. |
| `num_replicas` and `memory_storage` | Select consumer replica count and storage behavior. |
| `backoff` | Supplies custom acknowledgement-redelivery delays. |
| `inactive_threshold` | Controls inactivity expiration. |
| `metadata` and `pause_until` | Optional server-version-gated metadata and pause settings. |

When `Config` is converted back to the shared consumer configuration, pull-only fields such as batch size, maximum bytes and expiration are reset to their defaults. This prevents a push configuration from accidentally carrying pull-consumer behavior.

### Creating `Messages`

`Consumer<Config>::messages` clones the configured delivery subject and creates a NATS subscription:

- Without `deliver_group`, it uses a regular subscription.
- With `deliver_group`, it uses a queue subscription for load sharing.
- Subscription failures are wrapped as `MessagesErrorKind::Other`.

The returned `Messages` value implements `futures_util::Stream<Item = Result<Message, MessagesError>>`.

```rust
let consumer = stream
    .get_or_create_consumer(
        "events-consumer",
        async_nats::jetstream::consumer::push::Config {
            durable_name: Some("events-consumer".to_string()),
            deliver_subject: "events.delivery".to_string(),
            ..Default::default()
        },
    )
    .await?;

let mut messages = consumer.messages().await?;
while let Some(message) = messages.next().await {
    let message = message?;
    message.ack().await?;
}
```

### `Messages` Polling Behavior

`Messages::poll_next` drains the subscriber receiver before checking the heartbeat timer. This ordering ensures buffered application messages are delivered first. Each received frame resets the heartbeat sleep.

The polling rules are:

1. A data frame with no status is wrapped as a JetStream `Message` and returned.
2. An idle-heartbeat frame is consumed internally.
3. A heartbeat with a reply subject is treated as a flow-control request; the module publishes an empty response to that subject.
4. Other status frames are consumed internally rather than exposed as application messages.
5. If the configured heartbeat interval is missed, the stream returns `MessagesErrorKind::MissingHeartbeat`.
6. If the subscriber channel closes, the stream returns `None`.

```mermaid
flowchart TD
    Poll["Poll subscriber"] --> Frame{{"Frame available?"}}
    Frame -->|"No"| HeartbeatTimer["Check idle-heartbeat timer"]
    HeartbeatTimer -->|"Expired"| MissingHeartbeat["Return MissingHeartbeat"]
    HeartbeatTimer -->|"Not expired"| Pending["Return Pending"]
    Frame -->|"Yes"| Status{{"Status frame?"}}
    Status -->|"No status"| ReturnMessage["Return JetStream Message"]
    Status -->|"Idle heartbeat with reply"| Reply["Publish empty flow-control reply"]
    Status -->|"Idle heartbeat without reply"| Continue["Discard and continue"]
    Status -->|"Other status"| Continue
    Reply --> Continue
    Continue --> Poll
```

## Ordered Push Consumption

### OrderedConfig

`OrderedConfig` is intentionally more restrictive than `Config`. It is used to create an ephemeral, memory-backed, acknowledgement-free consumer whose delivery is checked by sequence number.

The conversion establishes these invariants:

- `durable_name` is `None`.
- `deliver_group` is disabled.
- `ack_policy` is `AckPolicy::None`.
- `max_deliver` is `1`.
- `max_ack_pending` is `0`.
- `flow_control` is enabled.
- The idle heartbeat is fixed at five seconds.
- The inactivity threshold is thirty seconds.
- The consumer uses one replica and memory storage.

`OrderedConfig` still permits delivery policy, filtering, replay policy, rate limiting, headers-only delivery, metadata and a consumer name. If the server configuration has no delivery subject, conversion fails with the same push-consumer validation error as `Config`.

### `Ordered` State

`Consumer<OrderedConfig>::messages` creates a subscription and initializes two atomic counters:

- `stream_sequence` stores the latest stream sequence observed.
- `consumer_sequence` stores the latest consumer sequence observed.

It also tracks the consumer name, recreation serial, current subscriber, connection state and heartbeat state. The stream yields `Result<Message, OrderedError>`.

### Sequence Validation

For each data message, `Ordered` parses JetStream message information and requires the incoming consumer sequence to equal the previous consumer sequence plus one. A mismatch invalidates the subscriber, resets the consumer sequence and starts recovery. The stream sequence is updated only after a message passes validation.

This protects ordered consumers from silently skipping or duplicating messages when a subscription, connection or server-side consumer has changed.

## Recovery and Consumer Recreation

Ordered consumption observes the NATS connection state and reacts to transitions:

- `Connected` to `Disconnected` or `Pending`: the current subscriber is discarded.
- `Disconnected` or `Pending` to `Connected`: the consumer sequence is reset and recreation begins.
- A sequence mismatch: the subscriber is discarded and recreation begins.
- A missed five-second heartbeat after the receiver has been drained: the subscriber is discarded and `MissingHeartbeat` is returned while recovery is prepared.

Recreation is retried indefinitely with the shared backoff policy. The recovery operation:

1. Creates a recovery context.
2. Attempts to delete the old ephemeral consumer, ignoring deletion failure.
3. Creates a new inbox delivery subject.
4. Subscribes to that subject.
5. Recreates an ephemeral consumer with the same ordered settings.
6. Starts at `All` when no sequence has been delivered, or at `ByStartSequence(sequence + 1)` when a stream sequence is known.
7. Installs the new subscriber and resets the consumer sequence.

The recreation name is suffixed with an incrementing serial, such as `name_1`, `name_2` and so on. If no explicit name was configured, the original server-assigned name is used as the base.

```mermaid
sequenceDiagram
    participant App as Application
    participant Ordered as Ordered Stream
    participant Nats as NATS Connection
    participant JS as JetStream Server

    App->>Ordered: poll_next()
    Ordered->>Nats: receive delivery or heartbeat
    Nats-->>Ordered: data message
    Ordered->>Ordered: validate consumer sequence
    Ordered-->>App: ordered JetStream Message
    Nats-->>Ordered: connection loss or heartbeat gap
    Ordered->>Ordered: invalidate subscriber
    Ordered->>JS: delete old ephemeral consumer
    Ordered->>Nats: subscribe to new inbox
    Ordered->>JS: create consumer from last stream sequence
    JS-->>Nats: replay from sequence plus one
    Nats-->>Ordered: new ordered delivery
    Ordered-->>App: continue stream
```

The recovery path intentionally resumes from the last delivered stream sequence rather than an acknowledgement position. This matches the acknowledgement-free ordered-consumer model. It also explains why the implementation drains buffered messages before declaring a heartbeat timeout: recreating too early could skip buffered messages, especially on capped or discarding streams.

## Control Messages and Heartbeats

Push delivery subjects carry more than application payloads. The module recognizes status frames using NATS status codes:

- Idle heartbeats indicate that the consumer is alive even when no data is available.
- Flow-control messages include a reply subject and require an empty publish response.
- Other status messages are logged or ignored and are not emitted as data.

For ordered consumers, idle heartbeats can include the last consumer sequence in the `NATS_LAST_CONSUMER` header. If that sequence differs from the local counter, the subscription is considered out of sync and is recreated. Heartbeats without a flow-control reply increment the internal idle-heartbeat counter.

## Error Model

The module exposes typed error aliases over the common error wrapper:

| Error type | Error kinds | Meaning |
| --- | --- | --- |
| `MessagesError` | `MissingHeartbeat`, `ConsumerDeleted`, `PullBasedConsumer`, `Other` | Failure while consuming a normal push stream. |
| `OrderedError` | `MissingHeartbeat`, `ConsumerDeleted`, `PullBasedConsumer`, `Recreate`, `Other` | Failure while consuming or recovering an ordered stream. |
| `ConsumerRecreateError` | `GetStream`, `Subscription`, `Recreate`, `TimedOut` | Failure during ordered-consumer recreation. |

The current push implementation primarily produces `Other` for subscription and message-processing failures and `MissingHeartbeat` for liveness failures. The additional variants allow the shared consumer API to represent incompatible consumer types, deleted consumers and recovery failures consistently.

A caller should distinguish between a normal end-of-stream (`None`), a transient or recoverable ordered error, and a terminal application error. In particular, an application that uses `Ordered` should continue polling according to its retry policy when recovery errors are surfaced, while recording the error for observability.

## Data and Dependency Flow

Jetstream Consumer Push is not a standalone broker implementation. It assembles shared client primitives supplied by the NATS Rust Client:

```mermaid
flowchart TD
    SharedConsumer["Jetstream Consumer Core"] --> PushConfig["Push Config and OrderedConfig"]
    SharedContext["Jetstream Context"] --> Subscription["NATS Subscription"]
    NatsClient["NATS Client"] --> Subscription
    SharedMessage["Jetstream Message"] --> DataFrame["Application Data Frame"]
    Subscription --> DataFrame
    Subscription --> ControlFrame["Heartbeat and Flow Control"]
    ControlFrame --> PushStream["Messages or Ordered"]
    PushStream --> SharedMessage
    PushStream --> SharedContext
    SharedContext --> Recovery["Consumer Recreation"]
    Recovery --> SharedConsumer
```

At the repository level, the implementation is part of the `async_nats` dependency pinned by OpenFrame OSS Library at version `0.53.1`. OpenFrame publishes several artifacts, including `com.openframe.oss:openframe-client-core`, that can assemble NATS-backed client behavior. The module itself is Rust code from the NATS Rust Client repository rather than a Java, frontend or service module in this repository.

## Operational Guidance

### Choosing Normal or Ordered Consumption

Use `Config` when the application needs normal acknowledgement behavior, durable progress, queue-group delivery or server-managed redelivery. Use `OrderedConfig` when the application needs a gap-detecting, acknowledgement-free sequence and can tolerate ephemeral consumer recreation.

Ordered consumption is a poor fit when:

- Messages must be acknowledged for durable processing progress.
- Queue-group load balancing is required.
- Redelivery attempts are part of the application contract.
- The stream may discard messages before a reconnect can replay them.

### Delivery Subject Requirements

A push consumer must have a non-empty delivery subject. The subject must be subscribed before messages are expected. For ordered recovery, the module creates a new inbox subject internally so that each recreated ephemeral consumer has a fresh subscription target.

### Heartbeat Configuration

Normal consumers use `Config::idle_heartbeat`. A zero duration disables the configured heartbeat timeout behavior. Ordered consumers always use the module's five-second heartbeat interval. Applications should treat `MissingHeartbeat` as a liveness signal and include it in connection and consumer recovery telemetry.

### Acknowledgements

Normal push messages are returned as JetStream messages and can be acknowledged through the message API. Acknowledgement policy, acknowledgement wait, maximum delivery and backoff are server-side consumer settings represented by `Config`.

Ordered messages are configured with `AckPolicy::None`. The ordered implementation therefore tracks delivery sequence rather than acknowledgement state. Calling acknowledgement methods on ordered messages is not part of the intended ordered-consumer contract.

### Backpressure and Flow Control

`max_ack_pending` limits outstanding normal-consumer messages at the server. `flow_control` enables protocol-level liveness and delivery coordination. The module answers flow-control requests asynchronously by publishing an empty payload to the supplied reply subject. Applications should avoid blocking the stream task while processing messages; instead, move expensive work to an application-controlled worker or bounded queue.

## Source Components

The module's indexed core components are:

- `nats.rs.async-nats.src.jetstream.consumer.push::Config`
- `nats.rs.async-nats.src.jetstream.consumer.push::Messages`
- `nats.rs.async-nats.src.jetstream.consumer.push::Ordered`
- `nats.rs.async-nats.src.jetstream.consumer.push::OrderedConfig`
- `nats.rs.async-nats.src.jetstream.consumer.push::messages`

The implementation file also contains the stream polling logic, error kinds, conversion implementations and private recreation helpers that support those public components.

## Summary

Jetstream Consumer Push is the adapter between server-side JetStream push delivery and asynchronous Rust streams. Normal push consumers subscribe to a configured subject, answer control frames and return data messages. Ordered consumers add sequence validation, heartbeat monitoring and automatic ephemeral-consumer recreation. Together, these components provide both conventional server-managed push delivery and a stricter, recovery-aware ordered delivery mode for OpenFrame's NATS-based runtime.
