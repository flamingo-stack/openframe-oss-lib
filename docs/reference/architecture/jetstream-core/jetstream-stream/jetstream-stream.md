# Jetstream Stream

The Jetstream Stream module provides the stream-level API used by the OpenFrame NATS client. It models a JetStream stream, its configuration and state, and the operations that manage retained messages and stream consumers. The implementation is supplied by the `async_nats` library from the Flamingo Stack `nats.rs` repository and is consumed at runtime by OpenFrame clients.

Source implementation: [`async-nats/src/jetstream/stream.rs`](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/stream.rs)

## Purpose and Scope

Jetstream Stream is the boundary between an application and a named JetStream stream. It provides:

- Declarative stream configuration for subjects, retention, storage, replication and limits.
- Retrieval and caching of stream metadata and runtime state.
- Direct reads from replicas and leader-based raw reads.
- Message deletion and constrained purge operations.
- Consumer creation, lookup, update, deletion, enumeration and lifecycle controls.
- Typed request and response models for clustering, mirroring, sourcing, pagination and errors.

The module does not establish a NATS connection or create the top-level JetStream context. Those responsibilities belong to the Jetstream initialization and context layers. A caller obtains a `Stream` handle from a JetStream context and then invokes the operations documented here.

## Architectural Position

The module is part of the Rust `async_nats` JetStream implementation consumed by OpenFrame. The `Context` supplies request routing, API prefixes, timeouts and the NATS client. Consumer types supply delivery-specific configuration and iteration behavior. Message types represent decoded stream messages and acknowledgements.

```mermaid
flowchart LR
    OpenFrameClient["OpenFrame Client"] --> AsyncNats["async_nats JetStream API"]
    AsyncNats --> Context["JetStream Context"]
    Context --> Stream["Jetstream Stream"]
    Stream --> Config["Stream Config and State"]
    Stream --> Consumers["Consumer Management"]
    Stream --> Reads["Direct and Raw Reads"]
    Stream --> NatsServer["NATS JetStream Server"]
    Consumers --> ConsumerApi["Consumer APIs"]
    Reads --> MessageApi["Stream Message APIs"]
```

## Core Abstractions

### Stream Handle

`Stream<T>` is a cloneable handle containing a stream name, a JetStream `Context`, and an information value. The default `Stream<Info>` keeps the latest retrieved stream information in memory. A stream obtained without initial information can still use operations that identify the stream by name and can retrieve metadata later with `get_info`.

The handle is not the stream data itself. It is a lightweight client-side capability for sending JetStream API requests to the server.

### Config

`Config` describes how the server stores and retains messages. Important groups of fields include:

| Configuration area | Representative fields | Behavior |
| --- | --- | --- |
| Identity and subjects | `name`, `subjects` | Names the stream and maps NATS subjects into it. If subjects are omitted, the stream name is used as the default subject. |
| Capacity | `max_bytes`, `max_messages`, `max_messages_per_subject`, `max_age`, `max_message_size` | Bounds stream size, message count, per-subject count, age and individual message size. |
| Retention | `retention`, `discard`, `discard_new_per_subject` | Selects limits, interest or work-queue retention and determines whether old or new messages are discarded at capacity. |
| Storage and durability | `storage`, `num_replicas`, `persist_mode`, `no_ack` | Selects file or memory storage and clustered replication behavior. |
| Deduplication | `duplicate_window` | Defines the period in which duplicate message IDs are recognized. |
| Topology | `placement`, `mirror`, `sources`, `republish` | Controls placement, mirroring, sourcing and post-commit republishing. |
| Protection | `sealed`, `deny_delete`, `deny_purge`, `allow_rollup` | Restricts stream mutations and rollup behavior. |
| Read path | `allow_direct`, `mirror_direct` | Enables direct reads from non-leader replicas and mirrors. |
| Newer server features | `compression`, `metadata`, `subject_transform`, `consumer_limits`, `allow_message_ttl`, `allow_atomic_publish`, `allow_batch_publish` | Exposes features gated by the corresponding `server_2_10` through `server_2_14` Cargo features. |

The principal policy enums are:

- `DiscardPolicy::Old` removes older messages when a limit is reached; `DiscardPolicy::New` rejects the new message.
- `RetentionPolicy::Limits` retains messages until a configured limit, `Interest` retains them until known consumers acknowledge them, and `WorkQueue` removes them after the first worker acknowledges them.
- `StorageType::File` persists stream data to files; `StorageType::Memory` keeps it in memory.
- `PersistenceMode::Default` waits for a flush before acknowledgement; `PersistenceMode::Async` may acknowledge before the write is flushed.

### Info and State

`Info` combines the stream configuration, creation timestamp, current `State`, optional cluster information, mirror information and source information. `State` exposes operational metrics such as message and byte counts, first and last sequence numbers, timestamps, consumer count, subject count and deleted-message details.

`ClusterInfo` and `PeerInfo` describe the RAFT group, leader, replicas, synchronization state, activity and lag. `SourceInfo` reports source lag, activity and subject filters for mirrored or sourced streams.

## Stream Lifecycle and Metadata Flow

A stream is normally created or retrieved through the JetStream context. After retrieval, `info` refreshes the cache, `cached_info` reads the local snapshot, and `get_info` performs a request without changing the cache. The paged APIs can additionally enumerate subject usage or deleted sequence details.

```mermaid
sequenceDiagram
    participant App as OpenFrame Client
    participant Ctx as JetStream Context
    participant Str as Jetstream Stream
    participant JS as JetStream Server
    App->>Ctx: Get or create stream
    Ctx->>JS: STREAM.INFO or STREAM.CREATE
    JS-->>Ctx: Stream Info
    Ctx-->>App: Stream handle
    App->>Str: info
    Str->>JS: STREAM.INFO
    JS-->>Str: Updated Info and State
    Str-->>App: Refreshed stream metadata
```

### Cached and Paged Information

- `cached_info` is synchronous and does not contact the server.
- `info` refreshes the cached `Info` value and returns a reference to it.
- `get_info` retrieves an `Info` value without modifying the handle's cache.
- `info_with_subjects` returns an asynchronous iterator over subject-to-message-count pairs.
- `info_builder` supports `with_deleted(true)` and a subject filter before fetching paged information.

`InfoWithSubjects` consumes the first page immediately and requests subsequent pages using an offset. It stops when the server-reported total is reached or a page contains no subjects.

## Message Retrieval

The module exposes two read paths with different consistency and load characteristics.

### Direct Reads

Direct reads require `Config::allow_direct` and use the server's direct-get endpoint. They may be served by any replica, which supports read-after-write behavior when a replica has the required message. The `DirectGetBuilder` supports:

- `sequence` for a stream sequence.
- `last_by_subject` for the latest message matching a subject.
- `next_by_subject` for the first matching message, optionally after a sequence.
- `send` returning either `StreamMessage` with headers or `StreamValue` containing only payload bytes, depending on the builder marker type.

Convenience methods include `direct_get`, `direct_get_first_for_subject`, `direct_get_next_for_subject` and `direct_get_last_for_subject`.

### Raw Reads

Raw reads use the `STREAM.MSG.GET` API and always target the stream leader. They expose the stored representation through `RawMessage`, then decode its base64 payload and optional base64 header block into a `StreamMessage`. This path is useful when leader consistency is required, but it can add load to the leader and is discouraged when a direct read is sufficient.

`RawMessageBuilder` supports the same sequence, first-by-subject, next-by-subject and last-by-subject selection patterns. Invalid subjects are rejected before a request is sent. The decoded header parser understands the `NATS/1.0` status line, ordinary headers and continuation lines.

```mermaid
flowchart TD
    ReadRequest["Read Request"] --> DirectChoice{{"Direct Read Enabled?"}}
    DirectChoice -->|"Yes"| DirectBuilder["DirectGetBuilder"]
    DirectBuilder --> Replica["Replica or Mirror"]
    Replica --> StreamMessage["StreamMessage"]
    DirectChoice -->|"No or Leader Required"| RawBuilder["RawMessageBuilder"]
    RawBuilder --> Leader["Stream Leader"]
    Leader --> RawMessage["Base64 RawMessage"]
    RawMessage --> Decode["Decode Payload and Headers"]
    Decode --> StreamMessage
```

### Read Errors

Direct reads distinguish invalid subjects, missing messages, timeouts, request failures and server status responses through `DirectGetError`. Raw reads use `RawMessageError`, including no-message-found and invalid-subject conditions. Applications should treat not-found as an expected result for sparse subjects and use timeout handling for unavailable or overloaded servers.

## Message Deletion and Purging

`delete_message` sends a sequence-based delete request and returns the server's success flag. It maps request timeouts, request failures and JetStream error responses into `DeleteMessageError`.

`purge` returns a typed builder. The builder can:

- Purge all messages.
- Filter messages by subject.
- Purge before a sequence with `sequence`.
- Keep only a specified number of messages with `keep`.

The type-state markers prevent `sequence` and `keep` from being selected together. Awaiting the builder sends `STREAM.PURGE` and returns `PurgeResponse`, which reports success and the number of purged messages. `purge_subject` remains as a deprecated convenience wrapper around `purge().filter(...)`.

```mermaid
flowchart LR
    Application["Application"] --> PurgeBuilder["Purge Builder"]
    PurgeBuilder --> Filter["Optional Subject Filter"]
    PurgeBuilder --> Limit["Sequence or Keep Constraint"]
    Filter --> PurgeRequest["PurgeRequest"]
    Limit --> PurgeRequest
    PurgeRequest --> Server["STREAM.PURGE"]
    Server --> PurgeResponse["PurgeResponse"]
```

## Consumer Management

A stream owns the consumer namespace used to read its messages. The module delegates consumer configuration conversion and consumer behavior to the consumer APIs while providing stream-scoped lifecycle operations.

### Creation and Updates

- `create_consumer` creates a durable consumer or an ephemeral consumer when no durable name is supplied. If the consumer already exists, server behavior may update or reuse it according to the request.
- `create_consumer_strict` creates only when absent or when the existing configuration exactly matches. A conflicting existing consumer produces `AlreadyExists`.
- `update_consumer` updates an existing consumer and fails with `DoesNotExist` when it is absent.
- `get_or_create_consumer` first requests consumer information and creates the consumer only on a not-found response. It validates that the returned configuration can be represented by the requested consumer type.
- `get_consumer` retrieves consumer information and constructs the requested typed consumer handle.
- `consumer_info` retrieves raw consumer information after validating the consumer name.
- `delete_consumer` removes a consumer and returns `DeleteStatus`.

Strict creation and update are gated by the `server_2_10` feature. The resulting `Consumer<T>` is parameterized by the selected consumer configuration, allowing pull and push consumers to expose the appropriate operations.

### Lifecycle Controls

For servers supporting the relevant features, the module also provides:

- `pause_consumer` to stop delivery until a specified timestamp.
- `resume_consumer` to clear a consumer pause.
- `unpin_consumer` to release the pinned client for a priority consumer group.
- `reset_consumer` to reset delivery state to the acknowledgement floor or to a requested stream sequence. Reset validation follows the consumer's delivery policy and returns `InvalidReset` when the requested sequence is not permitted.

Pause and resume require `server_2_11`; reset requires `server_2_14`.

### Consumer Enumeration

`consumer_names` returns a futures stream of consumer names. `consumers` returns a futures stream of complete consumer information. Both use `CONSUMER.NAMES` or `CONSUMER.LIST` requests with offsets, fetch pages lazily, and stop when the server-reported total is exhausted.

```mermaid
sequenceDiagram
    participant App as OpenFrame Client
    participant Stream as Jetstream Stream
    participant Server as JetStream Server
    App->>Stream: create_consumer(config)
    Stream->>Server: CONSUMER.DURABLE.CREATE or CONSUMER.CREATE
    Server-->>Stream: Consumer Info
    Stream-->>App: Typed Consumer handle
    App->>Stream: consumers()
    Stream->>Server: CONSUMER.LIST with offset
    Server-->>Stream: Consumer page
    Stream-->>App: Consumer Info items
    Stream->>Server: Next page when polled
    Server-->>Stream: Final page
```

## Sourcing, Mirroring and Republish Configuration

`Source` identifies another stream used as a source or mirror. It can select a start sequence or timestamp, filter subjects, specify an external API and delivery prefix, choose a domain, and apply subject transforms. On supported servers, it can reference a pre-created durable push consumer through `StreamConsumerSource`.

`Republish` describes a source subject, destination subject and whether only headers should be republished after a message is committed. `SubjectTransform` maps an incoming source subject to a destination pattern. Runtime source health is represented by `SourceInfo`, including lag and last activity.

These structures are configuration and status models; the server performs the actual replication and republishing work.

## Request Subjects and Protocol Mapping

The implementation maps high-level methods to JetStream API subjects:

| Operation | Request subject |
| --- | --- |
| Stream information | `STREAM.INFO.<stream>` |
| Direct message retrieval | `<prefix>.DIRECT.GET.<stream>` |
| Raw message retrieval | `STREAM.MSG.GET.<stream>` |
| Message deletion | `STREAM.MSG.DELETE.<stream>` |
| Stream purge | `STREAM.PURGE.<stream>` |
| Consumer information | `CONSUMER.INFO.<stream>.<consumer>` |
| Consumer creation and update | Delegated to the context's stream-scoped consumer API |
| Consumer deletion | `CONSUMER.DELETE.<stream>.<consumer>` |
| Consumer names | `CONSUMER.NAMES.<stream>` |
| Consumer listing | `CONSUMER.LIST.<stream>` |
| Consumer pause | `CONSUMER.PAUSE.<stream>.<consumer>` |
| Consumer unpin | `CONSUMER.UNPIN.<stream>.<consumer>` |
| Consumer reset | `CONSUMER.RESET.<stream>.<consumer>` |

Responses are decoded through the shared `Response<T>` envelope. Server-side errors are converted into operation-specific error kinds so callers can distinguish transport failures, timeouts, validation failures and JetStream domain errors.

## Error Handling Model

The module uses typed error aliases over the common library error type. The main families are:

- `InfoError` for stream metadata requests.
- `DirectGetError` for direct reads, including invalid subjects and missing messages.
- `RawMessageError` and `LastRawMessageError` for leader-based reads.
- `DeleteMessageError` and `PurgeError` for destructive stream operations.
- `ConsumerError` for general consumer lifecycle operations.
- `ConsumerCreateStrictError` for strict creation conflicts.
- `ConsumerUpdateError` for missing consumers during updates.
- `ConsumerResetError` for reset-specific not-found and delivery-policy validation failures.

The implementation validates names and subjects before making requests where possible. Server error codes are translated into semantic variants such as `AlreadyExists`, `DoesNotExist`, `NotFound` and `InvalidReset`; unrecognized server failures remain available as JetStream errors.

## Feature Compatibility

Several fields and methods are conditionally compiled to match server capabilities:

| Server feature | Exposed capabilities |
| --- | --- |
| `server_2_10` | Stream metadata, subject transforms, compression, consumer limits, first sequence, strict consumer creation and updates. |
| `server_2_11` | Consumer pause and resume, message TTL and delete-marker configuration. |
| `server_2_12` | Atomic publishing, message scheduling and message counters. |
| `server_2_14` | Batch publishing, consumer reset and durable source-consumer configuration. |

Applications should enable only the features supported by the JetStream server they target. Configuration sent to an older server may be unavailable at compile time or rejected by the server.

## Typical Usage Pattern

The following example shows the intended stream-level workflow. It uses a language-hinted Rust block and leaves connection, authentication and server provisioning to the application.

```rust
use async_nats::jetstream;
use async_nats::jetstream::stream::Config;

async fn use_stream(client: async_nats::Client) -> Result<(), async_nats::Error> {
    let jetstream = jetstream::new(client);
    let stream = jetstream
        .get_or_create_stream(Config {
            name: "events".to_string(),
            subjects: vec!["events.>".to_string()],
            allow_direct: true,
            ..Default::default()
        })
        .await?;

    let info = stream.get_info().await?;
    println!("{} messages in {}", info.state.messages, info.config.name);

    let _message = stream.direct_get_last_for_subject("events.created").await?;
    let _purge_result = stream.purge().filter("events.debug").await?;

    Ok(())
}
```

## Operational Guidance

- Prefer direct reads for ordinary point lookups when `allow_direct` is enabled; reserve raw reads for cases that require leader access.
- Use `cached_info` for local inspection and `info` or `get_info` when freshness matters.
- Treat purge and deletion as policy-sensitive operations. `sealed`, `deny_delete` and `deny_purge` can make otherwise valid requests fail.
- Use strict consumer creation when configuration drift must be detected rather than silently reused.
- Iterate consumers and subject details rather than assuming a single response contains every item; both APIs are paged.
- Monitor `State`, `ClusterInfo` and `SourceInfo` for retention pressure, replica lag and source health.
- Match server feature flags to deployment versions before using newer configuration fields or lifecycle controls.

## Summary

Jetstream Stream is the stream-scoped control plane and read API for OpenFrame's asynchronous NATS integration. It combines declarative stream policy, runtime metadata, replica-aware message retrieval, safe purge construction and complete consumer lifecycle management while preserving the protocol's typed errors and server-version boundaries. The implementation is backed by `async_nats` in `flamingo-stack/nats.rs`, so OpenFrame clients can use a consistent Rust abstraction instead of assembling JetStream subjects and response decoding themselves.
