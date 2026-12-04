# Stream Core

The Stream Core module provides the stream-management layer of the `async_nats` JetStream client used by OpenFrame OSS clients. It models a JetStream stream, its configuration and runtime state, and the operations that coordinate message retrieval, retention, purging, and consumer lifecycle management.

The implementation is supplied by the `async_nats` artifact from the Flamingo Stack NATS Rust Client. In OpenFrame OSS Library, that artifact is consumed at version `0.53.1`. The source for this module is [`async-nats/src/jetstream/stream.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/stream.rs).

## Purpose And Scope

Stream Core is the stream-facing center of JetStream. It offers APIs to:

- Represent a stream through the generic `Stream<T>` handle.
- Define stream limits, subjects, retention, storage, replication, placement, mirroring, sourcing, and newer server capabilities through `Config`.
- Retrieve current stream metadata through `Info`, `State`, `ClusterInfo`, `PeerInfo`, and source metadata types.
- Read messages either through replica-aware direct get operations or leader-directed raw-message operations.
- Delete individual messages and purge all or selected messages.
- Create, update, retrieve, list, pause, resume, reset, unpin, and delete consumers attached to a stream.
- Page through subjects and consumers without requiring callers to load every result into memory at once.
- Translate protocol responses and malformed payloads into typed errors.

It does not implement the JetStream connection itself. Stream handles receive a `Context`, which owns the NATS client, API prefix, request behavior, timeout handling, and higher-level stream creation and lookup operations.

## Architectural Overview

Stream Core sits between the JetStream context and the NATS server API. The surrounding JetStream modules provide the context, message representation, response envelope, and consumer configuration types; Stream Core composes those pieces into stream-level workflows.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Stream["Stream Handle"]
    Stream --> Config["Stream Configuration"]
    Stream --> Metadata["Stream Metadata"]
    Stream --> Messages["Direct And Raw Message APIs"]
    Stream --> Consumers["Consumer Lifecycle APIs"]
    Stream --> Purge["Delete And Purge APIs"]
    Context --> Nats["NATS Request Transport"]
    Messages --> Nats
    Consumers --> Nats
    Purge --> Nats
    Metadata --> Nats
    Nats --> Server["JetStream Server"]
```

### Main Components

| Component | Responsibility |
| --- | --- |
| `Stream<T>` | Holds the stream name, a `Context`, and either cached or intentionally absent metadata. Provides the public stream operations. |
| `Config` | Describes how the server stores, retains, limits, replicates, transforms, mirrors, and sources messages. |
| `Info` | Combines stream configuration, creation time, current state, cluster information, mirrors, sources, and optional paging metadata. |
| `State` | Reports message counts, byte counts, sequence boundaries, timestamps, consumer count, subject count, and deletion information. |
| `StreamInfoBuilder` and `InfoWithSubjects` | Retrieve subject-level statistics, including deleted details and paged subject results. |
| `DirectGetBuilder` | Reads committed messages through the direct-get protocol, normally from a replica, with optional headers. |
| `RawMessageBuilder` | Reads the raw stored representation through the stream leader and decodes it into a message or payload. |
| `Purge` | Uses a typed builder to express unrestricted, filtered, sequence-bounded, or keep-count purges. |
| `ConsumerNames` and `Consumers` | Lazily page through consumer names or complete consumer information. |

## Stream Handle And Metadata

A `Stream<T>` is a cloneable handle containing a stream name and a JetStream `Context`. `Stream<Info>` additionally carries cached metadata, while a stream returned without metadata can still use operations that identify the stream by name.

The metadata methods have intentionally different cache semantics:

- `info()` requests `STREAM.INFO.<stream>`, replaces the cached `Info`, and returns a reference to the refreshed value.
- `cached_info()` returns the last cached value without a network request.
- `get_info()` requests current information but does not alter the cache.
- `info_with_subjects()` and `info_builder()` retrieve subject counts through the paged stream-info API.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Stream as "Stream Handle"
    participant Context as "JetStream Context"
    participant Server as "JetStream Server"
    App->>Stream: "info()"
    Stream->>Context: "Request STREAM.INFO"
    Context->>Server: "STREAM.INFO.<name>"
    Server-->>Context: "Response<Info>"
    Context-->>Stream: "Decoded Info"
    Stream-->>App: "Refresh cache and return Info"
    App->>Stream: "cached_info()"
    Stream-->>App: "Return cached Info without request"
```

### Configuration Model

`Config` is serialized into the JetStream stream configuration format. Its principal policy groups are:

- **Identity and subjects:** `name` and wildcard-capable `subjects`.
- **Capacity:** `max_bytes`, `max_messages`, `max_messages_per_subject`, `max_consumers`, `max_age`, and `max_message_size`.
- **Retention and storage:** `discard`, `retention`, `storage`, `num_replicas`, `persist_mode`, and `duplicate_window`.
- **Safety and mutability:** `sealed`, `deny_delete`, `deny_purge`, `no_ack`, `allow_rollup`, and `description`.
- **Replication and topology:** `placement`, `mirror`, `sources`, `External`, source start positions, filters, domains, and subject transforms.
- **Message routing:** `republish`, `allow_direct`, `mirror_direct`, and optional subject transformation.
- **Server-gated capabilities:** compression, consumer limits, first sequence, message TTL, delete markers, atomic publishing, message scheduling, message counters, and batched publishing.

The policy enums make important server behavior explicit:

| Type | Values | Meaning |
| --- | --- | --- |
| `DiscardPolicy` | `Old`, `New` | Remove older messages or reject new messages when limits are reached. |
| `RetentionPolicy` | `Limits`, `Interest`, `WorkQueue` | Retain by configured limits, acknowledgement interest, or first worker acknowledgement. |
| `StorageType` | `File`, `Memory` | Persist stream data on disk or retain it in memory. |
| `PersistenceMode` | `Default`, `Async` | Flush before acknowledgement or allow asynchronous flushing. |
| `Compression` | `S2`, `None` | Select or override stream compression where supported. |

`ConsumerLimits` constrains consumer inactivity thresholds and pending acknowledgements. `Source` and `External` describe cross-stream and cross-account sourcing. On servers supporting the relevant feature, `StreamConsumerSource` can identify a pre-created durable push consumer for sourcing or mirroring.

## Message Retrieval Paths

Stream Core exposes two retrieval paths with different consistency and load characteristics.

```mermaid
flowchart TD
    Start["Message Read Requested"] --> Choice{{"Which Read Path?"}}
    Choice -->|"Direct Get"| Direct["DirectGetBuilder"]
    Choice -->|"Raw Message"| Raw["RawMessageBuilder"]
    Direct --> Replica["Replica-Aware Direct API"]
    Replica --> DirectDecode["StreamMessage Or StreamValue"]
    Raw --> Leader["Stream Leader API"]
    Leader --> RawDecode["Decode Base64 Payload And Headers"]
    DirectDecode --> Result["Return Message Or Typed Error"]
    RawDecode --> Result
```

### Direct Reads

`direct_get_builder()` creates a `DirectGetBuilder<WithHeaders>`. The builder can select a stream sequence, the next message for a subject, or the last message for a subject. Its `send()` method returns a `StreamMessage`; the payload-only form returns `StreamValue` when the no-header marker type is used.

The convenience methods are:

- `direct_get(sequence)` retrieves a message by stream sequence.
- `direct_get_first_for_subject(subject)` retrieves the first matching message.
- `direct_get_next_for_subject(subject, sequence)` retrieves the next matching message, optionally starting at a sequence.
- `direct_get_last_for_subject(subject)` retrieves the latest matching message.

Direct reads require the stream configuration to enable direct access. They use the direct protocol subject and may be served by a replica, which can reduce leader load and support read-after-write behavior when the selected replica has caught up.

### Raw Reads

`raw_message_builder()` creates a `RawMessageBuilder<WithHeaders>`. The builder uses `STREAM.MSG.GET.<stream>` and always targets the stream leader. It supports the same sequence, next-by-subject, and last-by-subject selectors.

The raw response is represented by `RawMessage`, whose payload and optional headers are base64-encoded. Conversion to `StreamMessage`:

1. Decodes the payload.
2. Decodes headers when present.
3. Parses the NATS header version and status line.
4. Handles continuation lines and inserts header values into `HeaderMap`.
5. Preserves subject, sequence, timestamp, payload, and headers in the returned message.

Raw reads are lower-level and should be preferred only when leader-directed access or the raw protocol behavior is specifically required.

## Consumer Lifecycle

A stream owns the consumer relationship, while the consumer modules define delivery configuration and iteration behavior. Stream Core bridges the two through generic conversion traits such as `IntoConsumerConfig` and `FromConsumer`.

```mermaid
flowchart TD
    StreamHandle["Stream Handle"] --> Create["Create Or Get Consumer"]
    Create --> ConsumerConfig["Pull Or Push Consumer Configuration"]
    ConsumerConfig --> ServerCreate["CONSUMER.CREATE"]
    StreamHandle --> Inspect["Consumer Info And Listing"]
    Inspect --> ServerInfo["CONSUMER.INFO Or CONSUMER.LIST"]
    StreamHandle --> Manage["Update Pause Resume Reset Or Unpin"]
    Manage --> ServerManage["Consumer Management API"]
    StreamHandle --> Remove["Delete Consumer"]
    Remove --> ServerDelete["CONSUMER.DELETE"]
    ServerCreate --> ConsumerHandle["Typed Consumer Handle"]
    ServerInfo --> ConsumerHandle
    ServerManage --> ConsumerHandle
```

The lifecycle methods are:

- `create_consumer()` creates or updates a durable consumer, or creates an ephemeral consumer when no durable name is provided.
- `create_consumer_strict()` creates only when the existing configuration is exactly compatible; otherwise it reports an already-existing conflict.
- `update_consumer()` updates an existing consumer and fails if it does not exist.
- `get_consumer()` loads server information and converts it to a typed consumer handle.
- `get_or_create_consumer()` loads an existing consumer or creates it when the server reports that it is missing.
- `consumer_info()` retrieves one consumer's server state.
- `consumer_names()` lazily lists names using paged `CONSUMER.NAMES` requests.
- `consumers()` lazily lists full consumer information using paged `CONSUMER.LIST` requests.
- `delete_consumer()` removes a consumer and returns `DeleteStatus`.
- `pause_consumer()` and `resume_consumer()` control delivery on servers supporting the pause API.
- `unpin_consumer()` releases the pinned client for a priority consumer group.
- `reset_consumer()` resets delivery state to the acknowledgement floor or to a requested stream sequence where the consumer delivery policy allows it.

Server feature gates are part of the API contract. Pause and resume require `server_2_11`; consumer reset requires `server_2_14`; strict creation and updates require `server_2_10`.

## Purging And Deletion

`delete_message(sequence)` sends a stream message-delete request and returns whether the server completed the deletion. The operation maps transport timeouts, request failures, and JetStream errors into `DeleteMessageError`.

`purge()` returns a typed `Purge` builder. The builder supports:

- An unrestricted purge.
- `filter(subject)` to purge matching subjects.
- `sequence(value)` to purge messages before a sequence boundary.
- `keep(count)` to retain a specified number of messages.

The builder uses type-state markers (`Yes` and `No`) so `sequence` and `keep` are mutually exclusive at compile time. Awaiting the builder sends `STREAM.PURGE.<stream>` and returns `PurgeResponse`, including success and the number of purged messages.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Purge as "Purge Builder"
    participant Context as "JetStream Context"
    participant Server as "JetStream Server"
    App->>Purge: "purge().filter(subject)"
    App->>Purge: "await builder"
    Purge->>Context: "Serialize PurgeRequest"
    Context->>Server: "STREAM.PURGE.<stream>"
    Server-->>Context: "PurgeResponse"
    Context-->>Purge: "Decode response or error"
    Purge-->>App: "Result<PurgeResponse>"
```

## Paging And Asynchronous Iteration

Subject statistics and consumer listings implement `futures_util::Stream`. Each iterator keeps an offset, a current page, an optional in-flight request, and a completion flag.

The iterator behavior is deliberately lazy:

1. Return an item already present in the current page.
2. When the page is exhausted, issue the next request with the current offset.
3. Poll the request without blocking the executor.
4. Update the offset and completion state from the response.
5. Continue until the server reports that the total has been reached or no items remain.

This design lets callers use `TryStreamExt` and process large subject or consumer collections incrementally. Paging errors are surfaced as stream items rather than panics.

## Protocol And Error Handling

Stream Core uses request subjects and typed `Response` envelopes rather than exposing JSON parsing to callers. The principal protocol subjects include:

| Operation | Request subject pattern |
| --- | --- |
| Stream information | `STREAM.INFO.<stream>` |
| Direct message retrieval | `<api-prefix>.DIRECT.GET.<stream>` |
| Leader-directed message retrieval | `STREAM.MSG.GET.<stream>` |
| Message deletion | `STREAM.MSG.DELETE.<stream>` |
| Stream purge | `STREAM.PURGE.<stream>` |
| Consumer information | `CONSUMER.INFO.<stream>.<consumer>` |
| Consumer listing | `CONSUMER.LIST.<stream>` |
| Consumer names | `CONSUMER.NAMES.<stream>` |
| Consumer creation and deletion | Context-dependent JetStream consumer API subjects |

Errors preserve useful distinctions:

- `DirectGetErrorKind` distinguishes invalid subjects, missing messages, timeouts, request failures, and server status responses.
- Raw-message errors distinguish no message, invalid subject, JetStream failure, and other decoding failures.
- Consumer errors distinguish timeouts, invalid names or types, missing consumers, existing consumers, and server errors.
- Reset errors distinguish not-found responses from invalid reset sequences and generic JetStream failures.
- Purge and delete errors distinguish timeouts, transport failures, and JetStream responses.

Subject and consumer-name validation occurs before issuing requests where the API requires it. This avoids constructing invalid protocol subjects and provides deterministic client-side errors.

## Operational Considerations

### Consistency And Load

Use direct reads for normal message access when the stream has direct access enabled. Use raw reads only when leader consistency or low-level access is needed, because raw reads always reach the stream leader. Stream metadata can be stale when obtained from `cached_info()`, so use `info()` or `get_info()` when current state matters.

### Retention And Purge Safety

Retention policies can remove messages after acknowledgements or limits are reached. Purges are destructive and may be denied by `deny_purge`; individual deletion may likewise be denied by `deny_delete`. Sealed streams reject modifications. Callers should inspect the returned JetStream error rather than assuming a successful request was accepted.

### Cluster Health

`Info.cluster` exposes the leader and replica set. `PeerInfo.current`, `offline`, `active`, and `lag` help identify replicas that are behind or unavailable. `SourceInfo.lag` and `active` provide similar visibility for mirrored or sourced streams.

### Feature Compatibility

The Rust API conditionally exposes fields and methods according to server feature flags. Applications targeting multiple JetStream server versions should select features deliberately and avoid assuming that newer configuration fields are accepted by older servers.

## Typical End-To-End Flow

```mermaid
flowchart TD
    Connect["Connect NATS Client"] --> Init["Create JetStream Context"]
    Init --> Retrieve["Get Or Create Stream"]
    Retrieve --> Inspect["Inspect Config And State"]
    Inspect --> Publish["Publish Messages Through Context"]
    Publish --> Read["Read Through Direct Or Raw API"]
    Read --> Consume["Create Typed Consumer"]
    Consume --> Iterate["Fetch And Acknowledge Messages"]
    Iterate --> Observe["List Consumer Or Subject State"]
    Observe --> Maintain["Pause Reset Delete Or Purge As Needed"]
```

A typical client obtains a stream from the JetStream context, inspects its `Info`, publishes through the context, and then chooses either direct retrieval or a typed consumer for processing. Stream Core remains the coordination point for stream-local maintenance and lifecycle operations.

## Testing And Maintenance Notes

The source includes focused tests for serialization and raw-message decoding. They verify that:

- A default `Config` survives JSON serialization and deserialization.
- Default consumer limits are omitted from serialized configuration.
- Header values containing carriage returns are normalized correctly when raw headers are decoded.

When extending this module, preserve the distinction between cached and uncached metadata, keep request subjects aligned with the JetStream protocol, and add typed error mappings for new server responses. Changes to public stream configuration, consumer lifecycle methods, or message retrieval behavior can affect every OpenFrame component that consumes the `async_nats` library.

## Source Reference

The implementation documented here is maintained in the Flamingo Stack NATS Rust Client:

- [`stream.rs` source](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/stream.rs)
- [`async_nats` artifact context](https://github.com/flamingo-stack/nats.rs)
