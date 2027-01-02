# Jetstream Consumer Pull

The Jetstream Consumer Pull module implements pull-based message consumption for the `async_nats` JetStream client. It converts pull requests into asynchronous Rust streams, supports bounded message and byte batches, handles server expiry and idle heartbeats, and provides ordered-consumer recovery when delivery sequences become inconsistent.

The module is implemented in `async-nats/src/jetstream/consumer/pull.rs` in the [Flamingo Stack NATS Rust client](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/consumer/pull.rs). OpenFrame clients consume this library through the `async_nats` artifact. The surrounding JetStream consumer, context, stream, and message modules provide the consumer metadata, connection context, stream-management operations, and delivered-message acknowledgments used here.

## Purpose and Scope

Jetstream Consumer Pull serves consumers that explicitly ask JetStream for messages instead of receiving messages through a configured delivery subject. It exposes three consumption styles:

- **Continuous pull streaming** through `Consumer<Config>::stream()` and `StreamBuilder`.
- **Single bounded pulls** through `Consumer<Config>::fetch()` and `FetchBuilder`.
- **Batch pulls** through `Consumer<Config>::batch()` and `BatchBuilder`.
- **Batch sequences** through `Consumer<Config>::sequence()`, which yields batches one after another.
- **Ordered consumption** through `Consumer<OrderedConfig>::messages()`, which recreates an ephemeral consumer after sequence or liveness failures.

The module does not publish messages or define JetStream streams. It assumes that a stream and a pull consumer have already been created, commonly through the JetStream context and consumer APIs.

## Position in the JetStream Stack

The module is part of the `async_nats` JetStream implementation consumed by OpenFrame. Its direct conceptual dependencies are the JetStream context, consumer core, stream, and message layers.

```mermaid
flowchart TD
    Client["OpenFrame Client"] --> AsyncNats["async_nats JetStream Client"]
    AsyncNats --> Context["JetStream Context"]
    Context --> ConsumerCore["Consumer Core"]
    ConsumerCore --> Pull["Jetstream Consumer Pull"]
    Pull --> StreamAPI["JetStream Stream"]
    Pull --> MessageAPI["JetStream Message"]
    Pull --> Nats["NATS Server"]
    Nats --> StreamAPI
```

The module is published as part of the NATS Rust client rather than as an OpenFrame-specific implementation. Its source-level dependency is the `async_nats` crate from the Flamingo Stack NATS Rust client repository.

## Core Types

### Pull Consumer Configuration

`Config` is the pull-consumer configuration accepted by the JetStream consumer APIs. It converts to and from the common consumer configuration while enforcing pull semantics: a pull consumer cannot have a delivery subject.

Important configuration groups include:

| Configuration | Role |
| --- | --- |
| `durable_name` and `name` | Select durable recovery behavior and consumer identity. |
| `deliver_policy` | Select the starting point in the stream. |
| `ack_policy`, `ack_wait`, and `max_deliver` | Control acknowledgment and redelivery behavior. |
| `filter_subject` and `filter_subjects` | Restrict messages delivered from multi-subject streams. |
| `max_ack_pending` | Limit unacknowledged messages in flight. |
| `max_batch`, `max_bytes`, and `max_expires` | Bound each pull request. Requests above these limits are rejected by the server. |
| `num_replicas` and `memory_storage` | Control consumer storage and replication. |
| `priority_policy`, `priority_groups`, and `priority_timeout` | Enable server versions that support priority and pinned-client behavior. |
| `pause_until` | Temporarily suspend delivery when supported by the server. |

`BatchConfig` is the serialized request sent to the server. It contains the requested message count, optional expiration, optional byte limit, no-wait behavior, heartbeat interval, priority-group selection, and pending-message thresholds.

### Streaming Types

- `StreamBuilder` collects configuration for a long-lived `Stream`.
- `Stream` implements `futures_util::Stream<Item = Result<jetstream::Message, MessagesError>>`.
- `FetchBuilder` creates a single `Batch` with no-wait semantics.
- `BatchBuilder` creates a single `Batch` that can wait for the requested batch to complete or expire.
- `Batch` implements `futures_util::Stream<Item = Result<jetstream::Message, crate::Error>>`.
- `Sequence` implements a stream of `Batch` values.

### Ordered Types

- `OrderedConfig` is a constrained configuration for an ordered, ephemeral consumer. It disables acknowledgments, uses one replica, and retains delivery and filtering settings relevant to ordered reads.
- `Ordered` exposes messages while tracking both consumer and stream sequence values.
- `OrderedError` reports liveness, pull, server, and recreation failures.

## Consumption Modes

### Continuous Streaming

`Consumer<Config>::messages()` is the convenience API for a continuous pull stream. It uses a default request batch of 200 messages, a 30-second request expiry, and a 15-second idle heartbeat. The request batch and expiry are capped by the consumer's `max_batch` and `max_expires` values.

For explicit control, call `consumer.stream()` and configure the returned `StreamBuilder`:

```rust
use futures_util::StreamExt;
use std::time::Duration;

let mut messages = consumer
    .stream()
    .max_messages_per_batch(100)
    .max_bytes_per_batch(1024)
    .expires(Duration::from_secs(30))
    .heartbeat(Duration::from_secs(10))
    .messages()
    .await?;

while let Some(message) = messages.next().await {
    let message = message?;
    message.ack().await?;
}
```

`Stream` maintains a background Tokio task that issues pull requests. It replenishes the client-side allowance when the number of pending messages, or pending bytes, falls to roughly half of the configured batch limit. This keeps consumption flowing while avoiding an unbounded number of outstanding requests.

### Fetching a Single Batch

`fetch()` creates a `FetchBuilder`. Its `messages()` method sends one pull request with `no_wait` enabled. The resulting `Batch` ends when the requested count is reached, when the server reports that no messages are available, or when the request expires.

```rust
let mut messages = consumer
    .fetch()
    .max_messages(100)
    .max_bytes(1024)
    .messages()
    .await?;

while let Some(message) = messages.next().await {
    let message = message?;
    process(message).await?;
}
```

Fetch is appropriate for polling or bounded work units. It does not keep a background replenishment task running after the batch finishes.

### Waiting for a Batch

`batch()` creates a `BatchBuilder`. Unlike fetch, a batch request may remain pending until its expiration, allowing the server to fill the requested batch over time. The default batch size is 200 and the default expiration is zero, which means the caller can explicitly choose the desired wait behavior.

```rust
let mut messages = consumer
    .batch()
    .max_messages(200)
    .expires(Duration::from_secs(30))
    .messages()
    .await?;

while let Some(message) = messages.next().await {
    let message = message?;
    process(message).await?;
}
```

### Iterating Through Batch Sequences

`sequence(batch)` produces a `Sequence` that requests the next batch as the previous batch is consumed. Each item is a `Batch`, so applications can distinguish batch boundaries while still using asynchronous iteration for individual messages.

The method uses a 60-second expiry for each request. It rejects pinned-client consumers because that mode is supported by pull streams, not by the sequence implementation.

### Ordered Consumption

`Consumer<OrderedConfig>::messages()` creates an `Ordered` stream. Ordered consumers use a single-replica ephemeral consumer, do not acknowledge messages, and verify the consumer sequence in every received message.

When the module detects a sequence gap, two missed heartbeats, a deleted consumer, a missing responder, or a request-limit rejection that may be fixed by re-reading server limits, it recreates the consumer. Recreation uses a generated name with an incrementing suffix and resumes from the last known stream sequence. If the stream sequence is zero, recreation starts with `DeliverPolicy::All`; otherwise it uses `DeliverPolicy::ByStartSequence` at the next sequence.

```mermaid
flowchart TD
    OrderedStart["Create Ordered Consumer"] --> PullOrdered["Pull Ordered Batch"]
    PullOrdered --> MessageCheck{"Sequence Valid?"}
    MessageCheck -->|"Yes"| DeliverOrdered["Deliver Message"]
    DeliverOrdered --> PullOrdered
    MessageCheck -->|"No"| Recreate["Delete and Recreate Consumer"]
    PullOrdered --> HeartbeatCheck{"Heartbeat Healthy?"}
    HeartbeatCheck -->|"Yes"| PullOrdered
    HeartbeatCheck -->|"No"| Recreate
    Recreate --> Resume["Resume at Last Stream Sequence"]
    Resume --> PullOrdered
```

## Request and Response Flow

All pull variants create a NATS inbox subscription and publish a request with a reply subject to the consumer's `CONSUMER.MSG.NEXT` endpoint. The server replies on that inbox with messages or status messages.

```mermaid
sequenceDiagram
    participant App as Application
    participant Pull as Pull Module
    participant Nats as NATS Server
    participant Store as JetStream Stream
    App->>Pull: Configure builder and call messages
    Pull->>Nats: Subscribe to inbox
    Pull->>Nats: Publish pull request with reply subject
    Nats->>Store: Select available messages
    Store-->>Nats: Deliver messages or status
    Nats-->>Pull: Reply on inbox
    Pull-->>App: Yield Message or error
    App->>Nats: Acknowledge message when required
```

The request subject is built from the JetStream API prefix, stream name, and consumer name. The request payload is JSON encoded from `BatchConfig`. For supported pinned-client consumers, pull requests can also carry the current pin identifier.

## Stream State Management

`Stream` coordinates four kinds of state:

1. **Delivery allowance**: `pending_messages` and `pending_bytes` track how much data the current requests can still deliver.
2. **Request lifecycle**: `pending_request` prevents duplicate replenishment requests while a request is in flight.
3. **Background request task**: a Tokio task responds to replenishment notifications, request expiry, and reconnection events.
4. **Heartbeat monitoring**: `heartbeat_timeout` detects a missing idle heartbeat when heartbeats were requested.

When a timeout or request-terminated status arrives, the implementation reads `Nats-Pending-Messages` and `Nats-Pending-Bytes` headers when present and adjusts its local allowance. This prevents stale accounting after the server terminates or completes a pull request.

Dropping `Stream` aborts its background task. Explicit termination also marks the stream complete and aborts that task, ensuring that no further pull requests are issued.

## Status Handling

The module interprets NATS status codes rather than exposing every status as a message:

| Status | Meaning in the module |
| --- | --- |
| `OK` | A JetStream message is available and is yielded to the caller. |
| `IDLE_HEARTBEAT` | The consumer is healthy but currently has no message; the iterator continues. |
| `TIMEOUT` | The current batch or pull request is complete. |
| `REQUEST_TERMINATED` | The server ended the request; pending headers are used for accounting. |
| `NO_MESSAGES` or `NOT_FOUND` | A no-wait fetch has no more messages; the batch ends. |
| `NO_RESPONDERS` | No server endpoint answered the request; an error is yielded. |
| `PIN_ID_MISMATCH` | A pinned stream clears its stored pin and can recover through its normal request flow. |
| `409` request-limit descriptions | The request exceeded `max_batch`, `max_bytes`, or `max_expires`; the stream reports `RequestLimitExceeded`. |

A response describing a deleted consumer or a push-based consumer is converted into a specific error and terminates the affected stream. Pull APIs reject push consumers because push delivery is incompatible with explicit pull requests.

## Defaults and Limits

The module applies these defaults for ordinary pull streams:

| Setting | Default |
| --- | --- |
| Pull batch | 200 messages |
| Pull expiry | 30 seconds |
| Idle heartbeat for `Consumer::messages` | 15 seconds |
| Ordered-consumer batch | 500 messages |
| Ordered-consumer heartbeat | 15 seconds, capped to half the expiry |

Default values are clamped to consumer limits. Explicit values are generally passed through, so callers should keep `max_messages`, `max_bytes`, and `expires` within the consumer's configured limits. A heartbeat is kept at or below half of a defaulted expiry because the server requires that relationship.

The `max_bytes` setting limits total bytes in a request in combination with the message count. Whichever limit is reached first completes the batch. `max_bytes_per_batch` on `StreamBuilder` additionally controls how many bytes the client buffers while application code processes already-received messages.

## Priority and Overflow Controls

Where supported by the selected server feature level, pull requests can include:

- `group`, which selects a configured priority group.
- `min_pending`, which delays this request until a minimum number of messages remain pending.
- `min_ack_pending`, which delays this request until a minimum number of acknowledgments remain pending.
- `priority`, which assigns request priority so lower-numbered priorities are served first.

These controls require matching consumer configuration. In particular, overflow thresholds are meaningful only when the consumer has priority groups and an overflow policy enabled. Pinned-client behavior is handled by `Stream`, while `Sequence` explicitly rejects pinned-client consumers.

## Error Model

The module uses typed error categories so callers can distinguish recoverable server conditions from configuration or transport failures.

- `BatchRequestError` covers request serialization and publishing failures.
- `BatchError` covers subscription, pull, serialization, flush, and unsupported pinned-client use.
- `MessagesError` covers missing heartbeats, deleted consumers, pull failures, push-consumer misuse, missing responders, request-limit violations, and other response errors.
- `OrderedError` maps message-stream failures into ordered-consumer failures and adds recreation errors.
- `ConsumerRecreateError` identifies stream lookup, consumer creation, and recreation timeout failures.

Applications should normally handle each yielded `Result` while consuming the stream. For durable acknowledged consumers, a successfully processed message should be acknowledged through the JetStream message API so the server can advance the consumer state.

## Operational Guidance

- Prefer `stream()` for sustained throughput and configure both message and byte limits when payload sizes vary.
- Prefer `fetch()` for bounded polling where an empty result should finish quickly.
- Prefer `batch()` when the application wants the server to wait for a fuller batch.
- Use `sequence()` when batch boundaries matter and ordered recovery is not required.
- Use `OrderedConfig` when the application needs gap detection and automatic consumer recreation rather than server-side acknowledgments.
- Keep pull expiry and heartbeat values compatible with the consumer limits and server heartbeat rules.
- Treat `MissingHeartbeat`, `NoResponders`, and recreation errors as signals to inspect connectivity and server health.
- Treat `RequestLimitExceeded` as a configuration mismatch; lower the request size or update the consumer limits before retrying.
- Bound client-side buffering when message processing or acknowledgment is slower than message arrival.

## Component Summary

| Component | Responsibility |
| --- | --- |
| `Config` | Pull-consumer configuration and conversion to the common consumer configuration. |
| `OrderedConfig` | Ordered ephemeral-consumer configuration with acknowledgment disabled. |
| `BatchConfig` | Wire-level pull request options. |
| `StreamBuilder` | Long-lived stream configuration. |
| `FetchBuilder` | One no-wait batch configuration. |
| `BatchBuilder` | One waitable batch configuration. |
| `Stream` | Background replenishment, buffering, heartbeats, and continuous delivery. |
| `Batch` | Finite asynchronous message stream for one pull request. |
| `Sequence` | Asynchronous sequence of finite batches. |
| `Ordered` | Sequence validation and automatic ordered-consumer recreation. |
| `batch`, `fetch`, `messages`, `sequence` | Public construction operations exposed through consumer implementations. |
| `request_batch` | Low-level request publisher for a supplied batch configuration and inbox. |
| `group`, `min_pending`, `min_ack_pending`, `priority` | Priority and overflow request controls. |
| `heartbeat`, `expires`, `max_messages`, `max_bytes` | Delivery timing and size controls. |

## Source Reference

The implementation documented here is the `pull.rs` source file in the Flamingo Stack NATS Rust client at the pinned commit supplied with this module. The source is the authoritative reference for feature-gated server behavior, exact serialization details, and error mappings.
