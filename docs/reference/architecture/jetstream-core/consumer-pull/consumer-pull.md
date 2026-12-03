# Consumer Pull

Consumer Pull is the pull-consumer implementation used by the `async_nats` JetStream client. It lets an application request messages from a JetStream consumer on demand, then exposes those messages through asynchronous Rust streams. The module supports one-shot fetches, bounded batches, continuous pull streams, batch sequences, and ordered consumers that detect gaps and recreate themselves.

The implementation is supplied by the [NATS Rust client `pull.rs` module](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/consumer/pull.rs) and is consumed at runtime by OpenFrame clients through the `async_nats` artifact.

## Purpose and Scope

The module adapts the JetStream pull protocol to the Rust `Stream` abstraction. It is responsible for:

- Building and serializing pull requests.
- Creating reply inboxes and subscriptions for each pull operation.
- Receiving messages, timeout statuses, idle heartbeats, and server errors.
- Applying message-count and byte-count limits.
- Keeping long-lived pull streams supplied with work.
- Detecting missed heartbeats and connection recovery conditions.
- Recreating ordered ephemeral consumers when delivery sequences no longer match.
- Translating server and transport failures into typed error categories.

It does not publish application events or define the underlying JetStream stream. Those responsibilities belong to the surrounding JetStream context, stream, consumer, and message APIs.

## Position in JetStream

A pull consumer has no delivery subject. Instead, the client publishes a request to the consumer's `CONSUMER.MSG.NEXT` subject and includes a reply inbox. JetStream sends matching messages and status responses to that inbox.

```mermaid
flowchart LR
    App["OpenFrame Client"] --> Consumer["Pull Consumer"]
    Consumer --> Builder["Pull Builder"]
    Builder --> Request["Batch Config"]
    Request --> JetStream["JetStream Server"]
    JetStream --> Inbox["Reply Inbox"]
    Inbox --> Stream["Async Message Stream"]
    Stream --> Message["JetStream Message"]
    Message --> Ack["Application Acknowledgment"]
```

The implementation sits below higher-level OpenFrame services and data integrations. Those callers select a consumer configuration and then choose the pull mode appropriate to their workload.

## Public API Surface

The module's main public types are grouped by how messages are consumed.

| Type | Role |
| --- | --- |
| `Config` | Pull-consumer configuration, including durability, acknowledgment behavior, filtering, request limits, and priority settings. |
| `StreamBuilder` | Configures a continuously replenished pull stream. |
| `FetchBuilder` | Configures a one-shot pull that ends when the request expires or no more messages are available. |
| `BatchBuilder` | Configures a one-shot batch request that waits for the requested batch until expiry. |
| `BatchConfig` | Serialized representation of the next pull request sent to JetStream. |
| `Stream` | Asynchronous stream of messages backed by a background pull-request task. |
| `Batch` | Asynchronous stream for one pull request. |
| `Sequence` | Stream of `Batch` values, allowing batch-by-batch processing. |
| `OrderedConfig` | Configuration for an ordered, ephemeral, acknowledgment-free pull consumer. |
| `Ordered` | Ordered message stream that validates consumer and stream sequences and recreates the consumer when necessary. |

The module also exposes constructor and builder methods represented in the component tree by `new`, `stream`, `fetch`, `batch`, `messages`, `request_batch`, `sequence`, and the builder setters such as `max_messages`, `max_bytes`, `expires`, `heartbeat`, `group`, `min_pending`, `min_ack_pending`, and `priority`.

## Consumption Modes

### Continuous Pull Streams

`Consumer::stream()` returns a `StreamBuilder`. Calling `messages()` creates a `Stream` with a background task. The task sends another pull request when the locally tracked message or byte budget falls to approximately half of the configured batch budget. This keeps the consumer supplied without issuing a request for every individual message.

The default stream behavior is:

- Up to 200 messages per request.
- A 30-second request expiry.
- No idle heartbeat unless configured.
- Request values capped by the consumer's `max_batch` and `max_expires` limits.
- Optional client-side byte buffering through `max_bytes_per_batch`.

A continuous stream is appropriate for workers that process messages over an extended period and want backpressure-aware replenishment.

### One-Shot Fetches

`Consumer::fetch()` returns a `FetchBuilder`. Its `messages()` method creates a `Batch` using `no_wait: true`. The server returns available messages immediately and reports `NO_MESSAGES` when the request has no more messages to deliver.

Fetch is useful when the caller wants to drain currently available work without waiting for a complete batch. The iterator ends when the server reports no messages or when the request expires.

### One-Shot Batches

`Consumer::batch()` returns a `BatchBuilder`. Its `messages()` method creates a `Batch` using a regular pull request. The request can wait until its expiry for messages to arrive, but it still ends when the requested count is satisfied or the server reports a terminal status.

Batch mode is useful when work should be processed in bounded groups while preserving a simple asynchronous iterator interface.

### Batch Sequences

`Consumer::sequence(batch)` returns a `Sequence` that yields successive `Batch` values. Each batch issues another pull request only after the previous batch has been polled. This gives callers a nested iteration model: iterate over batches, then iterate over messages in each batch.

Sequence mode is useful when batch boundaries matter for checkpointing, metrics, or transaction sizing.

### Ordered Pull Consumers

`Consumer<OrderedConfig>::messages()` creates an `Ordered` stream. Ordered consumers:

- Use a single-replica ephemeral consumer.
- Disable acknowledgments.
- Track consumer and stream sequence numbers from message metadata.
- Use a larger default pull batch of 500 messages.
- Use heartbeat monitoring to detect stalled delivery.
- Recreate the consumer after a sequence mismatch, consumer deletion, missing responders, or recoverable request-limit changes.

When recreating, the implementation deletes the previous consumer, creates a replacement with a suffixed name, and resumes from the next stream sequence. Recreated consumers retry with backoff and are given a five-second creation timeout.

## Request Lifecycle

Every pull operation follows the same protocol pattern: create or reuse a reply inbox, serialize a `BatchConfig`, publish to the consumer's request subject, and consume replies.

```mermaid
sequenceDiagram
    participant App as Application
    participant Builder as Pull Builder
    participant Client as NATS Client
    participant Server as JetStream Server
    participant Inbox as Reply Inbox

    App->>Builder: Configure batch, bytes, expiry, and heartbeat
    Builder->>Client: Subscribe to a new inbox
    Builder->>Client: Publish request with reply inbox
    Client->>Server: CONSUMER.MSG.NEXT request
    Server-->>Inbox: Message or status response
    Inbox-->>Client: Reply received
    Client-->>App: Stream item or typed error
    App->>Server: Acknowledge message when required
```

The request subject is formed from the JetStream API prefix, stream name, and consumer name. The serialized request contains the requested message count, optional expiry, byte limit, heartbeat interval, and optional priority-group controls.

## Continuous Stream Internals

`Stream` contains the subscriber, request-result channel, watch channel used to trigger requests, current pending message and byte estimates, heartbeat state, and a Tokio task handle. The background task waits for one of three events:

1. A request trigger from the stream poller.
2. A connection transition back to `Connected`.
3. Expiration of the previous request.

After a connection recovery, the task refreshes consumer information before deciding whether to reset its pending accounting. Dropped streams abort the background task through `Drop`, and explicit termination also aborts it.

```mermaid
flowchart TD
    Poll["Poll Stream"] --> Threshold{{"Buffer Below Threshold?"}}
    Threshold -->|"Yes"| Trigger["Trigger Pull Request"]
    Threshold -->|"No"| Reply["Poll Reply Inbox"]
    Trigger --> Task["Background Pull Task"]
    Task --> Publish["Publish Request With Reply"]
    Publish --> Reply
    Reply --> Status{{"Response Status"}}
    Status -->|"Message"| Deliver["Return Message"]
    Status -->|"Heartbeat"| Continue["Keep Stream Alive"]
    Status -->|"Timeout"| Recount["Update Pending Counts"]
    Status -->|"Server Error"| Error["Return Typed Error"]
    Deliver --> Poll
    Continue --> Poll
    Recount --> Poll
```

The stream tracks `Nats-Pending-Messages` and `Nats-Pending-Bytes` headers from terminal responses. These values allow the client to adjust its local estimate after a request completes or times out.

## Batch Internals

`Batch::batch` creates a unique inbox, subscribes to it, and sends the request through `Consumer::request_batch`. The batch keeps a pending-message counter and terminates when one of these conditions occurs:

- The requested number of messages has been delivered.
- The server returns `TIMEOUT`.
- A fetch receives `NO_MESSAGES`.
- The local safety timer expires after the configured request expiry.
- The subscription closes.
- The server returns an error status.

Idle heartbeats do not produce application messages. They are consumed internally so the batch can continue waiting.

## Configuration Model

### Consumer Configuration

`Config` is converted to and from the shared JetStream consumer configuration. Important fields include:

- `durable_name` and `name` for durable or ephemeral lifecycle behavior.
- `deliver_policy` for selecting the initial message position.
- `ack_policy`, `ack_wait`, and `max_deliver` for redelivery behavior.
- `filter_subject` and, when supported, `filter_subjects` for subject selection.
- `max_ack_pending` for limiting unacknowledged work.
- `max_batch`, `max_bytes`, and `max_expires` for server-enforced pull limits.
- `backoff` for custom redelivery timing.
- `priority_policy`, `priority_groups`, `priority_timeout`, and `pause_until` when supported by the server feature level.

Conversion from a generic consumer configuration rejects a delivery subject. This protects the pull abstraction from being used with a push-based consumer.

### Pull Request Configuration

`BatchConfig` is the wire-level request configuration:

| Field | Meaning |
| --- | --- |
| `batch` | Maximum number of messages requested. |
| `expires` | How long the server retains the pending request. |
| `no_wait` | Whether the server should immediately report that no messages are available. |
| `max_bytes` | Maximum aggregate message size for the request. |
| `idle_heartbeat` | Interval for server heartbeat status messages when no messages arrive. |
| `min_pending` | Minimum pending-message threshold for overflow priority behavior. |
| `min_ack_pending` | Minimum pending-acknowledgment threshold for overflow behavior. |
| `group` | Priority group associated with the request. |
| `priority` | Request priority when supported by the server. |

Default values are deliberately different by mode. Continuous streams default to 200 messages and 30 seconds, ordinary `messages()` adds a 15-second heartbeat, and ordered consumers request 500 messages with a heartbeat derived from the expiry.

## Heartbeats, Expiry, and Limits

The server requires an idle heartbeat to be no greater than half of the request expiry when the client derives the values. The module therefore:

- Caps default batch size at `max_batch` when that limit is nonzero.
- Caps default expiry at `max_expires` when that limit is nonzero.
- Caps an automatically selected heartbeat at half the effective expiry.
- Treats explicit heartbeat and expiry values as a user-selected pair, allowing the server to validate them.

A request that exceeds `max_batch`, `max_bytes`, or `max_expires` is reported as `RequestLimitExceeded`. Continuous streams terminate with a typed `MessagesError`; fetch and batch operations expose the corresponding batch-level failure.

## Ordered Consumer Recovery

Ordered delivery is enforced in the client rather than through acknowledgments. Each received message contains consumer and stream sequence information. The `Ordered` stream compares the consumer sequence with the next expected value.

```mermaid
flowchart TD
    Receive["Receive Ordered Message"] --> Inspect["Read Message Sequences"]
    Inspect --> Match{{"Consumer Sequence Matches?"}}
    Match -->|"Yes"| Emit["Emit Message and Advance State"]
    Match -->|"No"| Recreate["Recreate Consumer"]
    Heartbeat["Miss Heartbeat"] --> Missed{{"Second Consecutive Miss?"}}
    Missed -->|"No"| Wait["Continue Waiting"]
    Missed -->|"Yes"| Recreate
    Deleted["Consumer Deleted"] --> Recreate
    Recreate --> Position["Resume at Next Stream Sequence"]
    Position --> Retry["Retry Creation With Backoff"]
    Retry --> Emit
```

Recreation starts from `All` when no stream sequence has been observed. Otherwise, it uses `ByStartSequence` with the next sequence. The replacement name is formed by appending an incrementing serial to the original name. A second unchanged request-limit rejection is surfaced instead of retrying indefinitely under the assumption that recreation might refresh server limits.

## Error Handling

The module uses typed error kinds so callers can distinguish transport, protocol, and recovery failures.

### Batch Errors

`BatchErrorKind` covers subscription failures, pull failures, flush and serialization failures, and the invalid use of pinned-client consumers with batch APIs.

### Message Stream Errors

`MessagesErrorKind` covers:

- `MissingHeartbeat` when the server stops sending expected idle heartbeats.
- `ConsumerDeleted` when the server reports that the consumer no longer exists.
- `Pull` for request publication or transport failures.
- `PushBasedConsumer` when a push consumer is used with pull APIs.
- `NoResponders` when no server responds to the pull subject.
- `RequestLimitExceeded` when a request violates consumer limits.
- `Other` for unclassified status or parsing failures.

`OrderedErrorKind` adds `Recreate` for failed recovery and maps the message-stream error categories into ordered-stream semantics.

## Typical Usage Pattern

The normal flow is to create a pull consumer through the JetStream stream API, choose a builder, poll the resulting stream, and acknowledge messages when the configured acknowledgment policy requires it.

```rust
use futures_util::StreamExt;

let consumer = stream
    .get_or_create_consumer(
        "worker",
        async_nats::jetstream::consumer::pull::Config {
            durable_name: Some("worker".to_string()),
            ..Default::default()
        },
    )
    .await?;

let mut messages = consumer
    .stream()
    .max_messages_per_batch(100)
    .max_bytes_per_batch(1024 * 1024)
    .heartbeat(std::time::Duration::from_secs(10))
    .messages()
    .await?;

while let Some(message) = messages.next().await {
    let message = message?;
    process(message.payload.clone()).await?;
    message.ack().await?;
}
```

Use `fetch()` when the caller should drain available messages and stop, `batch()` when a bounded request should wait for its expiry, and `sequence()` when the application needs explicit batch boundaries.

## Operational Considerations

- Choose a durable consumer when JetStream should preserve acknowledged progress across process restarts.
- Keep batch and byte limits aligned with the consumer's server-side limits to avoid `RequestLimitExceeded` termination.
- Increase client-side buffering only when processing can keep up with the resulting memory usage.
- Configure heartbeats for long-lived streams when detecting stalled connections matters.
- Treat `MissingHeartbeat` as a liveness signal and decide whether the application should retry or recreate its consumer.
- Do not use batch APIs with pinned-client priority consumers; use a pull `Stream` instead.
- Acknowledge ordinary pull messages according to the configured `AckPolicy`. Ordered consumers intentionally do not use acknowledgments.

## Component Relationships

The module depends on the surrounding `async_nats` JetStream layers for connection state, subjects, consumer metadata, stream context, message construction, status codes, and acknowledgment behavior. Its most direct relationships are:

- The consumer core supplies `Consumer`, `AckPolicy`, `DeliverPolicy`, replay behavior, and conversion traits.
- The JetStream context supplies the NATS client, API prefix, stream operations, and consumer recreation calls.
- The message core supplies the `jetstream::Message` returned to callers.
- The stream core supplies the server-side stream and consumer lifecycle represented by the pull consumer.
- Tokio and `futures_util` provide asynchronous tasks, timers, channels, and stream polling.

This separation keeps Consumer Pull focused on request scheduling and delivery semantics while reusing shared JetStream models and transport facilities.

## Source Reference

The documented implementation is the `async-nats/src/jetstream/consumer/pull.rs` file at the pinned NATS Rust client revision [6945aea2c52311ab0049bb83a5b07e79924ec94e](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/consumer/pull.rs).
