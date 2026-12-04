# Consumer Push

Consumer Push is the push-delivery implementation for the `async_nats` JetStream client. It turns a JetStream push consumer into an asynchronous Rust stream, manages delivery subjects and optional queue groups, filters protocol control messages, detects missed heartbeats, and provides an ordered variant that can recover after connection or consumer disruption.

The implementation is supplied by the `async_nats` artifact from [flamingo-stack/nats.rs](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/consumer/push.rs). In this repository it is runtime library code used by OpenFrame clients rather than an OpenFrame-specific service or endpoint.

## Responsibilities

Consumer Push has five primary responsibilities:

- Define push-consumer configuration, including the required delivery subject.
- Subscribe to the delivery subject, using a queue subscription when a delivery group is configured.
- Expose delivered JetStream messages through the `futures_util::Stream` interface.
- Handle idle-heartbeat and flow-control protocol messages without exposing them as application messages.
- Maintain ordered delivery by detecting sequence gaps and recreating ephemeral consumers when the connection or consumer becomes invalid.

## Position in JetStream

A JetStream stream stores messages. A consumer defines which messages are delivered and how they are acknowledged. Consumer Push supplies the client-side subscription and stream adapters for a consumer configured with a delivery subject.

```mermaid
flowchart LR
    Publisher["Publisher"] --> Stream["JetStream Stream"]
    Stream --> Consumer["Push Consumer"]
    Consumer --> Subject["Delivery Subject"]
    Subject --> Subscriber["NATS Subscriber"]
    Subscriber --> Messages["Messages Stream"]
    Messages --> Application["Application Handler"]
    Application --> Ack["Message Acknowledgment"]
    Ack --> Consumer
```

The consumer definition and stream lifecycle are owned by the broader JetStream client. Consumer Push consumes the resulting consumer information and uses the `Context` client to create subscriptions and respond to protocol messages.

## Component Model

The module contains two related delivery paths:

- `Config` and `Messages` implement ordinary push delivery. The consumer may be durable or ephemeral and may use acknowledgments, redelivery, flow control, and heartbeats.
- `OrderedConfig` and `Ordered` implement ordered push delivery. The client configures a memory-backed, ephemeral consumer with no acknowledgments, tracks stream and consumer sequences, and recreates the consumer after a detected interruption or sequence mismatch.

```mermaid
classDiagram
    class Consumer~Config~ {
        +messages() Result~Messages, StreamError~
    }
    class Messages {
        +poll_next() Poll~Option~Result~Message, MessagesError~~~~
    }
    class Config {
        +deliver_subject String
        +durable_name Option~String~
        +deliver_group Option~String~
        +ack_policy AckPolicy
        +ack_wait Duration
        +max_deliver i64
        +idle_heartbeat Duration
        +flow_control bool
    }
    class Consumer~OrderedConfig~ {
        +messages() Result~Ordered, StreamError~
    }
    class Ordered {
        +poll_next() Poll~Option~Result~Message, OrderedError~~~~
        -stream_sequence AtomicU64
        -consumer_sequence AtomicU64
        -subscriber Subscriber
    }
    class OrderedConfig {
        +deliver_subject String
        +name Option~String~
        +filter_subject String
        +replay_policy ReplayPolicy
        +headers_only bool
    }
    Consumer~Config~ --> Config
    Consumer~Config~ --> Messages
    Consumer~OrderedConfig~ --> OrderedConfig
    Consumer~OrderedConfig~ --> Ordered
    Ordered --> OrderedConfig
```

## Configuration

### Config

`Config` is the normal push-consumer configuration. It is serializable, deserializable, cloneable, and comparable. Its required operational field is `deliver_subject`; `FromConsumer` rejects a generic consumer configuration when that subject is absent.

The main configuration groups are:

| Group | Fields | Purpose |
| --- | --- | --- |
| Identity | `durable_name`, `name`, `description` | Choose durable recovery semantics, a consumer name, and operator-facing context. |
| Delivery | `deliver_subject`, `deliver_group`, `deliver_policy`, `replay_policy`, `rate_limit` | Select the destination, optional queue group, message position, replay behavior, and delivery rate. |
| Acknowledgment | `ack_policy`, `ack_wait`, `max_deliver`, `backoff`, `max_ack_pending` | Control acknowledgment requirements, redelivery timing, poison-message limits, and in-flight pressure. |
| Filtering | `filter_subject`, and `filter_subjects` on supported server features | Restrict delivery to one or more subjects. |
| Protocol | `headers_only`, `flow_control`, `idle_heartbeat` | Control payload delivery and liveness or flow-control signaling. |
| Storage and availability | `num_replicas`, `memory_storage`, `inactive_threshold`, and `pause_until` on supported server features | Configure consumer storage, replication, inactivity, and optional pause behavior. |
| Observability | `sample_frequency`, and `metadata` on supported server features | Configure acknowledgment sampling and consumer metadata. |

`IntoConsumerConfig` maps `Config` into the common JetStream consumer configuration. The mapping sets `deliver_subject` to `Some(...)` and preserves the consumer's delivery, acknowledgment, filtering, rate, storage, and server-specific options. The reference implementation also provides the conversion for `&Config` by cloning the configuration first.

### OrderedConfig

`OrderedConfig` exposes the subset of settings appropriate for ordered delivery. It includes the delivery subject, optional name and description, filtering, replay behavior, rate limiting, acknowledgment sampling, headers-only delivery, delivery policy, waiting consumers, and optional metadata.

Conversion to the common consumer configuration applies the invariants required by ordered delivery:

- The consumer is ephemeral because `durable_name` is `None`.
- Acknowledgment is disabled with `AckPolicy::None`.
- `max_deliver` is `1`.
- Flow control is enabled.
- The idle-heartbeat interval is fixed at five seconds.
- The consumer is configured for one replica and memory storage.
- Inactivity is set to thirty seconds.
- Delivery-group and redelivery-backoff settings are cleared.

The conversion from a generic consumer configuration requires a delivery subject and reconstructs an `OrderedConfig` from the compatible fields.

## Normal Push Delivery

Calling `Consumer<Config>::messages` obtains the configured delivery subject and creates a NATS subscription:

1. If `deliver_group` is present, the client creates a queue subscription for the delivery subject and group.
2. Otherwise, the client creates a regular subscription for the delivery subject.
3. The method returns `Messages`, retaining the JetStream context, consumer configuration, subscriber, and heartbeat timer.

```mermaid
sequenceDiagram
    participant App as Application
    participant Consumer as Push Consumer
    participant Client as NATS Client
    participant Server as JetStream Server
    App->>Consumer: messages()
    Consumer->>Client: subscribe(deliver_subject)
    Client->>Server: Create subscription
    Server-->>Client: Delivery and control messages
    Client-->>Consumer: Subscriber channel
    Consumer-->>App: Messages stream
    App->>Consumer: poll_next()
    Consumer-->>App: JetStream message or error
```

`Messages` implements `futures_util::Stream<Item = Result<Message, MessagesError>>`. Its polling behavior is deliberately protocol-aware:

- A normal NATS message is wrapped as a JetStream `Message` and returned.
- An idle-heartbeat status is consumed. If it has a reply subject, the client publishes an empty response to acknowledge the heartbeat or flow-control request.
- Other status messages are consumed and not returned to the application.
- If the heartbeat timer expires, polling returns `MessagesErrorKind::MissingHeartbeat`.
- If the subscriber channel closes, the stream ends with `None`.

Each received message clears the heartbeat sleep before protocol inspection. This means traffic or valid control messages keep the liveness timer from reporting a stale subscription.

## Ordered Delivery

`Consumer<OrderedConfig>::messages` creates an ordinary subscription to the configured delivery subject and initializes sequence state. `Ordered` tracks both the last stream sequence and the last consumer sequence using atomic counters.

For each delivered data message, `Ordered` reads JetStream message information and requires the next consumer sequence to equal the previous sequence plus one. It records the stream and consumer sequences only after the message passes this check. A gap causes the current subscriber to be discarded and the consumer sequence to reset so delivery can resume through recreation.

```mermaid
flowchart TD
    Start["Poll ordered stream"] --> State["Check connection state"]
    State -->|"Disconnected or pending"| Invalidate["Invalidate subscriber"]
    State -->|"Connected"| Subscriber["Poll subscriber"]
    Invalidate --> Recreate["Recreate consumer and subscription"]
    Subscriber -->|"Data message"| Sequence["Validate next consumer sequence"]
    Subscriber -->|"Heartbeat"| Heartbeat["Validate heartbeat and answer flow control"]
    Subscriber -->|"No message"| Timer["Check five-second heartbeat timer"]
    Sequence -->|"Consecutive"| Deliver["Update sequences and return message"]
    Sequence -->|"Gap"| Reset["Reset sequence and invalidate subscriber"]
    Heartbeat --> Subscriber
    Timer -->|"Live"| Wait["Return pending"]
    Timer -->|"Missing"| Reset
    Reset --> Recreate
    Recreate --> Subscriber
```

### Connection Recovery

The ordered stream watches the NATS connection state. When a connected client becomes disconnected or pending, it invalidates the subscriber and clears heartbeat state. When connectivity returns, it resets the consumer sequence and begins recreation.

Recreation is retried with an unbounded retry count and the module's backoff function. The recreation operation:

1. Creates a recovery context.
2. Deletes the old consumer if it still exists, ignoring a deletion error.
3. Creates a new inbox delivery subject.
4. Subscribes to that subject.
5. Recreates an ephemeral ordered consumer using the last delivered stream sequence.
6. Returns the replacement subscriber.

When no sequence has been delivered, the replacement uses `DeliverPolicy::All`. Otherwise, it uses `DeliverPolicy::ByStartSequence` with the next stream sequence. The recreated consumer receives a suffixed name based on the original name and recreation serial.

### Ordered Heartbeats And Flow Control

Ordered delivery uses a fixed five-second idle-heartbeat interval. Heartbeats may contain the `NATS_LAST_CONSUMER` header. If that sequence differs from the locally tracked consumer sequence, the stream invalidates the subscriber and starts recovery. Flow-control messages are identified by their reply subject and receive an empty publish response.

The timer is checked only after the subscriber channel has been drained. This preserves buffered messages before treating an idle period as a lost consumer and avoids discarding messages that are already available to the application.

## Error Model

The module distinguishes ordinary stream failures from ordered-recovery failures.

### MessagesErrorKind

`MessagesErrorKind` includes:

- `MissingHeartbeat`: the configured ordinary push heartbeat was not received in time.
- `ConsumerDeleted`: the consumer no longer exists.
- `PullBasedConsumer`: the operation was attempted with a pull consumer.
- `Other`: an underlying subscription or client error.

`MessagesError` is the error type returned by the normal `Messages` stream.

### OrderedErrorKind

`OrderedErrorKind` includes the ordinary stream conditions plus ordered-specific recovery states:

- `MissingHeartbeat`: the ordered stream missed its liveness heartbeat.
- `ConsumerDeleted`: the consumer was deleted.
- `PullBasedConsumer`: the operation is incompatible with a pull-based consumer.
- `Recreate`: consumer or subscription recreation failed.
- `Other`: another client or protocol error.

`OrderedError` is the error type returned by the `Ordered` stream. A conversion from `MessagesError` preserves the high-level error category where possible.

### ConsumerRecreateErrorKind

Internal recreation operations classify failures as:

- `GetStream`: the stream could not be obtained.
- `Subscription`: resubscription failed.
- `Recreate`: creation of the replacement consumer failed.
- `TimedOut`: an operation timed out.

## Application Flow

A typical normal push consumer creates or obtains a stream, publishes data, obtains a push consumer, and consumes the returned stream. The application is responsible for acknowledging messages when the configured acknowledgment policy requires it.

```rust
use futures_util::{StreamExt, TryStreamExt};

let consumer = stream
    .get_or_create_consumer(
        "consumer",
        async_nats::jetstream::consumer::push::Config {
            durable_name: Some("consumer".to_string()),
            deliver_subject: "deliver".to_string(),
            ..Default::default()
        },
    )
    .await?;

let mut messages = consumer.messages().await?.take(100);
while let Some(message) = messages.try_next().await? {
    println!("got message {:?}", message);
    message.ack().await?;
}
```

The delivery subject must be reachable by the subscription created by the client. For queue-style fan-out, configure the same `deliver_group` for consumers that should share deliveries. For ordered processing, use `OrderedConfig` and preserve the stream's error handling so recovery and sequence failures are visible to the application.

## Operational Considerations

- Choose a durable name when server-side acknowledgment progress should survive a client restart. Use an ephemeral consumer for high-churn or intentionally non-persistent workloads.
- Configure `ack_wait`, `max_deliver`, and `backoff` together for workloads that can encounter poison messages.
- Set `max_ack_pending` to bound unacknowledged in-flight work and prevent uncontrolled delivery pressure.
- Enable `idle_heartbeat` for normal push consumers when liveness detection is required. A missed heartbeat is surfaced as a stream error rather than silently ignored.
- Ordered delivery is intentionally constrained: it disables acknowledgments, uses memory storage, and recreates consumers to preserve sequence continuity.
- Treat `MissingHeartbeat`, sequence mismatch, and recreation errors as operational signals. They may indicate a disconnected client, a restarted server, a deleted consumer, or a subscription that must be rebuilt.
- The implementation is tied to the server capabilities represented by its conditional `server_2_10` and `server_2_11` fields. Multi-subject filters, metadata, pause deadlines, and priority-related settings therefore depend on the enabled client features and server version.

## Dependency And Ownership Boundaries

Consumer Push directly uses the following `async_nats` concepts:

- `Context` and the NATS client for subscriptions, inboxes, requests, and recovery contexts.
- The common consumer configuration and conversion traits for translating push-specific configuration.
- JetStream `Message` for application-visible messages and message metadata.
- Consumer delivery and replay policies for selecting and pacing messages.
- NATS connection state for ordered recovery.

The implementation does not define stream storage, publishing, pull-based fetching, key-value storage, object storage, or application-level message handlers. Those concerns remain outside Consumer Push and are composed by clients through the wider JetStream API.

## Source Reference

The implementation documented here is the `push.rs` module in [flamingo-stack/nats.rs](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/consumer/push.rs).