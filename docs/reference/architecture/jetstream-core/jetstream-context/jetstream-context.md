# Jetstream Context

The Jetstream Context module is the operational gateway for JetStream in the `async_nats` Rust client. It binds a NATS client to a JetStream API prefix, applies request and acknowledgment policies, and exposes asynchronous operations for publishing, streams, consumers, account inspection, key-value buckets, and object-store buckets.

In OpenFrame, this functionality is supplied by the `async_nats` artifact from the Flamingo Stack NATS Rust Client and is consumed by clients such as OpenFrame client code. The repository ecosystem records `async_nats` version `0.53.1` as the pinned Cargo dependency. The implementation documented here is maintained in the [upstream context source](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/context.rs).

## Purpose and Scope

Jetstream Context centralizes the common mechanics required by higher-level JetStream APIs:

- Builds and stores the API subject prefix, including custom prefixes and domains.
- Sends JSON requests to the JetStream management API and deserializes typed responses.
- Publishes messages and manages asynchronous publish acknowledgments.
- Applies validation before sending stream, consumer, and bucket operations.
- Provides handles and paginated asynchronous streams for JetStream resources.
- Adapts JetStream streams into key-value and object-store abstractions when the corresponding Cargo features are enabled.
- Translates transport, timeout, server, and validation failures into typed error categories.

The module is a context and orchestration layer rather than a storage implementation. Stream, consumer, message, key-value, and object-store models remain defined by their respective JetStream modules; the context connects those models to the NATS server API.

## Position in the JetStream Architecture

The context sits between the base NATS client and resource-specific JetStream modules. The initialization layer creates a context, then resource APIs use the context to issue management requests or publish data.

```mermaid
flowchart TD
    Client["NATS Client"] --> Init["JetStream Initialization"]
    Init --> Context["Jetstream Context"]
    Context --> Api["JetStream JSON API"]
    Context --> Publish["Publish Acknowledgment Path"]
    Context --> Stream["Stream Handles"]
    Context --> Consumer["Consumer Handles"]
    Context --> KeyValue["Key-Value Store"]
    Context --> ObjectStore["Object Store"]
    Stream --> Consumer
    KeyValue --> Stream
    ObjectStore --> Stream
```

The context source belongs to the Flamingo Stack NATS Rust Client rather than to an OpenFrame service module. OpenFrame modules that use JetStream receive the behavior through the client library and should treat the context's public methods and error types as library contracts.

## Core Types

### Context

`Context` is a cloneable handle containing:

- The underlying NATS `Client`.
- The JetStream API prefix, normally `$JS.API`.
- An optional context timeout.
- A semaphore limiting pending publish acknowledgments.
- A channel used by dropped acknowledgment futures and the background acknowledgment handler.
- Backpressure and semaphore-capacity settings.

Cloning a context copies the handle and configuration references; it does not establish a separate NATS connection or a separate JetStream namespace.

### Context Builder

`ContextBuilder` provides a typed construction path for `Context`. Its type-state parameter distinguishes a builder that still has the default prefix from one with an explicitly assigned prefix or domain. The builder supports:

- `api_prefix`: use an explicit API subject prefix.
- `domain`: derive `$JS.<domain>.API` for a JetStream domain.
- `timeout`: bound JetStream API requests, publish acknowledgment waits, and double acknowledgments.
- `ack_timeout`: bound background waiting for an acknowledgment future that was dropped.
- `max_ack_inflight`: set the maximum number of publish acknowledgments held concurrently.
- `backpressure_on_inflight`: choose whether publishing waits for a permit or fails when the limit is reached.
- `concurrency_limit`: limit concurrent work in the background acknowledgment task.
- `build`: create the context and start the acknowledgment handler.

The default builder configuration uses `$JS.API`, a 5,000-permit acknowledgment semaphore, a 30-second background acknowledgment timeout, enabled backpressure according to the implementation defaults, and no explicit acknowledgment-handler concurrency limit. Consumers should configure these values for their workload rather than relying on defaults when publishing at high volume.

### Publish Ack Future

`PublishAckFuture` represents the server acknowledgment for a publish. Publishing sends the request without waiting for the final JetStream acknowledgment, allowing callers to pipeline messages. Awaiting the future parses the server response into `PublishAck` and maps server conditions such as a missing stream or optimistic-concurrency conflict into `PublishError` variants.

If the future is dropped, its subscription and semaphore permit are transferred to the background acker. This prevents abandoned futures from permanently consuming acknowledgment capacity. The background task waits up to `ack_timeout`, then releases the permit.

### Stream Names and Streams

`StreamNames` and `Streams` implement `futures_util::Stream` and page through server responses:

- `StreamNames` yields stream names, optionally filtered by a subject.
- `Streams` yields full stream information records.

Both retain an offset, fetch another page only when the current page is exhausted, and finish when the server-reported total has been reached or the response contains no further entries.

## Context Construction and Configuration

A typical construction sequence connects to NATS, creates a JetStream context, and optionally overrides policies.

```rust
use async_nats::jetstream::context::ContextBuilder;
use std::time::Duration;

let client = async_nats::connect("localhost:4222").await?;
let jetstream = ContextBuilder::new()
    .domain("OPENFRAME")
    .timeout(Duration::from_secs(30))
    .max_ack_inflight(1_000)
    .backpressure_on_inflight(true)
    .build(client);
```

The standard initialization helpers in the parent JetStream module create equivalent contexts with the default prefix, an explicit prefix, or a domain. The context itself also exposes `set_timeout` for changing the timeout applied to the context and handles created from it afterward.

### API Prefix Resolution

All high-level context requests receive a relative JetStream subject such as `STREAM.INFO.events`. `request` and `send_request` prepend the configured prefix:

```text
Configured prefix: $JS.API
Relative subject:  STREAM.INFO.events
Published subject: $JS.API.STREAM.INFO.events
```

A domain changes the prefix to `$JS.<domain>.API`. A custom prefix is used verbatim and is appropriate for deployments with a nonstandard JetStream API subject layout.

### Timeout Resolution

Timeout selection follows this precedence:

1. A timeout explicitly attached to a raw request.
2. The context timeout configured with `ContextBuilder::timeout` or `set_timeout`.
3. The underlying connection request timeout for API requests.
4. The library default for publish acknowledgment waits when no context timeout is configured.

The source defines a five-second default for publish and double acknowledgment waits. Background recovery operations use a ten-second fallback when neither the context nor the connection has a timeout, preventing recovery requests from waiting indefinitely. Pull requests are governed by their own expiration settings rather than the context timeout.

## Publishing Workflow

The `publish`, `publish_with_headers`, and `send_publish` methods implement the publish path. The first two construct a `PublishMessage`; `send_publish` handles validation, capacity control, transport, and acknowledgment creation.

```mermaid
sequenceDiagram
    participant App as Application
    participant Ctx as Jetstream Context
    participant Nats as NATS Client
    participant Js as JetStream Server
    participant Ack as Publish Ack Future

    App->>Ctx: publish subject and payload
    Ctx->>Ctx: Validate subject and payload size
    Ctx->>Ctx: Acquire acknowledgment permit
    Ctx->>Nats: Send request with reply inbox
    Nats->>Js: Publish to stream subject
    Nats-->>Ctx: Return acknowledgment receiver
    Ctx-->>App: Return Publish Ack Future
    Js-->>Nats: Publish acknowledgment
    Nats-->>Ack: Deliver acknowledgment message
    App->>Ack: Await future
    Ack->>Ack: Parse response and release permit
```

### Validation and Capacity Control

Before acquiring a permit, `send_publish` validates the subject and checks the payload plus headers against the client's maximum payload size. This ordering avoids sending a message that cannot receive a valid acknowledgment and avoids consuming capacity for a request that is rejected locally.

The acknowledgment semaphore then enforces `max_ack_inflight`:

- With backpressure enabled, publishing waits asynchronously for a permit.
- With backpressure disabled, publishing immediately returns `PublishErrorKind::MaxAckPending` when no permit is available.

The send operation itself is bounded by the context's acknowledgment timeout. The returned future is independently bounded when awaited.

### Publish Errors

Important `PublishErrorKind` values include:

- `StreamNotFound`: no stream handles the subject or the server reports no responders.
- `WrongLastMessageId` and `WrongLastSequence`: a publish expectation failed.
- `TimedOut`: the send or acknowledgment exceeded its timeout.
- `MaxAckPending`: the non-backpressured inflight limit was exhausted.
- `MaxPayloadExceeded`: the payload and headers exceed the client's server limit.
- `BrokenPipe`: the acknowledgment receiver closed unexpectedly.
- `Other`: an unclassified transport or response failure.

## JetStream Management Operations

### Request and Send Request

`request` is the typed management primitive. It serializes a payload as JSON, applies timeout policy, publishes to the prefixed API subject, waits for a reply, and deserializes the reply into the requested type. It is suitable for ordinary request-response APIs.

`send_request` is the lower-level non-waiting variant. It prefixes the subject and publishes using the request's reply inbox, but leaves response subscription and response processing to the caller. This supports extension APIs and streaming responses that cannot be represented as one JSON reply.

The context also implements request, request-sender, publisher, client-provider, and timeout-provider traits so generic extension code can work with a context without depending on its concrete type.

### Account Inspection

`query_account` sends the `INFO` API request and returns JetStream account limits and usage information. It distinguishes a JetStream-unavailable condition from timeout and other failures through `AccountError`.

### Stream Lifecycle

The context manages stream creation, lookup, update, deletion, and enumeration:

| Operation | Behavior |
|---|---|
| `create_stream` | Validates and creates a stream, returning a stream handle with server information. |
| `get_stream` | Validates the name, fetches `STREAM.INFO`, and returns a populated handle. |
| `get_stream_no_info` | Validates the name and returns a lightweight handle without an info request. |
| `get_or_create_stream` | Reads existing stream information and creates only when the server reports not found. |
| `update_stream` | Updates an existing stream and returns its new information. |
| `create_or_update_stream` | Attempts an update first, then creates when the stream is absent. |
| `delete_stream` | Deletes a named stream and returns the server delete status. |
| `stream_by_subject` | Uses paged `STREAM.NAMES` results to find the first stream matching a subject. |
| `stream_names` | Returns a paged asynchronous stream of names. |
| `streams` | Returns a paged asynchronous stream of full stream information. |

Stream names are validated before API requests. Creation also normalizes mirror and source domains into external API prefixes and rejects configurations that specify both a domain and an external reference.

```mermaid
flowchart LR
    Config["Stream Configuration"] --> Validate["Validate Name and Relationships"]
    Validate --> Existing["Query Stream Information"]
    Existing -->|"Not Found"| Create["STREAM.CREATE"]
    Existing -->|"Found"| Update["STREAM.UPDATE or Return Handle"]
    Create --> Handle["Stream Handle"]
    Update --> Handle
    Handle --> Manage["Consumers and Stream Operations"]
```

`get_or_create_stream` is intentionally existence-oriented: when a stream already exists, it returns the existing server configuration and does not compare it with the requested configuration. Use `create_or_update_stream` when the configuration should be applied.

### Consumer Lifecycle

The context can operate directly on a stream and consumer name, avoiding an intermediate stream lookup when only one consumer is needed:

- `get_consumer_from_stream` fetches consumer information and converts it into the requested consumer type.
- `create_consumer_on_stream` creates or updates a consumer.
- `update_consumer_on_stream` updates an existing consumer when the server-version feature is enabled.
- `create_consumer_strict_on_stream` creates only when absent or exactly compatible when the server-version feature is enabled.
- `delete_consumer_from_stream` removes a named consumer.

Consumer configuration types are converted through `IntoConsumerConfig`, and returned server configurations are converted through `FromConsumer`. Invalid stream or consumer names are rejected before requests are sent. Pull and push behavior is implemented by the consumer modules that consume these handles; the context supplies the common management transport.

## Key-Value and Object-Store Integration

These operations are conditionally compiled and are available only with their respective Cargo features.

### Key-Value Store

With the `kv` feature, the context provides:

- `get_key_value`
- `create_key_value`
- `update_key_value`
- `create_or_update_key_value`
- `delete_key_value`

A key-value bucket is represented internally by a JetStream stream named `KV_<bucket>`. The conversion helper maps key-value configuration to stream configuration, including history, replicas, retention, storage, mirroring, sources, compression, and optional message TTL settings. The normal subject layout is `$KV.<bucket>.>`.

Creation and update query account information first so account capability checks can be applied. History is constrained by the library's maximum supported history, and invalid bucket names or unsupported limit-marker settings become typed key-value errors. Mirrored buckets can retain a source domain and use an external API prefix when required.

```mermaid
flowchart TD
    KvConfig["Key-Value Configuration"] --> Map["Map to Stream Configuration"]
    Map --> KvStream["KV_<bucket> Stream"]
    KvStream --> Store["Key-Value Store Handle"]
    Store --> Put["Put, Update, Delete, Watch"]
    Store --> History["History and Revision Reads"]
```

Deleting a bucket deletes its backing stream. Applications should therefore treat bucket deletion as a destructive operation for the entire key-value namespace.

### Object Store

With the `object-store` feature, the context provides:

- `create_object_store`
- `get_object_store`
- `delete_object_store`

An object-store bucket is represented by a stream named `OBJ_<bucket>`. The context creates chunk and metadata subjects under `$O.<bucket>.C.>` and `$O.<bucket>.M.>`, enables direct access and rollups, applies storage and retention configuration, and optionally enables server-supported compression.

```mermaid
flowchart TD
    ObjectConfig["Object-Store Configuration"] --> ObjectStream["OBJ_<bucket> Stream"]
    ObjectStream --> Chunk["Chunk Subjects"]
    ObjectStream --> Metadata["Metadata Subjects"]
    Chunk --> ObjectHandle["Object Store Handle"]
    Metadata --> ObjectHandle
```

As with key-value buckets, deleting an object-store bucket deletes the backing stream. Bucket names are validated before management requests are issued.

## Error Model

The module uses typed aliases over a common error type. Error kinds preserve the distinction between local validation, transport, timeout, missing resources, and server-side JetStream errors.

Common categories include:

- Request failures: invalid subjects, no responders, timeouts, serialization, and deserialization problems.
- Stream failures: empty or invalid names, unavailable JetStream, not found, invalid domain/external combinations, and server errors.
- Consumer failures: invalid names, missing streams or consumers, offline consumers, and conversion failures.
- Bucket failures: invalid names, unsupported history or marker settings, and backing-stream failures.
- Publish failures: acknowledgment timeout, stream routing failure, optimistic-concurrency conflicts, payload-size rejection, and inflight-capacity exhaustion.

The conversion implementations map low-level NATS and JetStream error codes into these categories. Callers should match on the specific error kind when recovery differs—for example, creating a missing stream is appropriate for `NotFound`, but not for an invalid name or a timeout.

## Operational Considerations

### Backpressure and Throughput

A publish acknowledgment permit remains occupied until its acknowledgment is awaited or the background acker's timeout expires. High-throughput callers should either await acknowledgment futures in bounded batches or configure sufficient inflight capacity. `wait_for_acks` is primarily useful for tests and batching barriers; it waits for all permits to become available and can include acknowledgments created after the call begins.

### Timeouts and Recovery

Use a context timeout when JetStream operations need a policy independent of the connection's general request timeout. Keep recovery operations bounded, especially for ordered consumer recreation and deployments where connection request timeouts may be disabled.

### Resource Naming

Validate and normalize names at application boundaries. Stream names cannot be empty and must satisfy the library's JetStream name rules. Subject filters must satisfy NATS subject validation. Key-value and object-store bucket names have their own validators.

### Feature Flags and Server Compatibility

Key-value and object-store methods are compiled only when enabled. Strict consumer creation and consumer update methods additionally depend on server-version feature flags. Configuration fields such as compression and message TTL are emitted only when the corresponding server support is enabled. Applications should align Cargo features with the minimum JetStream server version deployed in each environment.

## End-to-End Request Flow

The following summarizes a management operation from application code to the server and back:

```mermaid
sequenceDiagram
    participant App as Application
    participant Context as Jetstream Context
    participant Client as NATS Client
    participant Server as JetStream Server
    participant Model as Resource Model

    App->>Context: Call resource operation
    Context->>Context: Validate names and configuration
    Context->>Context: Serialize JSON and apply timeout
    Context->>Client: Publish prefixed API request
    Client->>Server: Request
    Server-->>Client: JSON response
    Client-->>Context: Reply message
    Context->>Context: Deserialize and map errors
    Context-->>Model: Build handle or return typed result
    Model-->>App: Resource handle or error
```

## Public API Summary

The module's principal public surface is grouped as follows:

- Construction and configuration: `ContextBuilder`, `Context`, `set_timeout`, `client`, and `wait_for_acks`.
- Publishing: `publish`, `publish_with_headers`, `send_publish`, and `PublishAckFuture`.
- Low-level API access: `request` and `send_request`.
- Account access: `query_account`.
- Streams: create, get, get-or-create, update, create-or-update, delete, subject lookup, names, and paged information.
- Consumers: get, create-or-update, strict create, update, and delete directly against a stream.
- Key-value stores: get, create, update, create-or-update, and delete when `kv` is enabled.
- Object stores: create, get, and delete when `object-store` is enabled.
- Generic integration traits: requester, request sender, publisher, client provider, and timeout provider implementations.

## Maintenance Notes

Changes to this module can affect every JetStream feature because stream, consumer, key-value, object-store, and publish paths share its request and timeout behavior. In particular:

1. Preserve API-prefix construction for default, custom, and domain-based deployments.
2. Keep local validation before network calls and before acquiring publish permits where possible.
3. Preserve acknowledgment permit release when futures are awaited, dropped, timed out, or the connection closes.
4. Maintain typed error mappings so callers can distinguish retryable transport failures from invalid configuration.
5. Treat changes to public context methods, traits, and error kinds as cross-library compatibility changes.

The implementation source and its documentation comments remain the authoritative reference for signatures and feature-gated details: [Jetstream Context source](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/context.rs).
