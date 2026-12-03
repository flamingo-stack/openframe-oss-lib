# Jetstream Context

The Jetstream Context module is the operational gateway for JetStream features in the `async_nats` Rust client. It binds a NATS client to a JetStream API prefix, applies request and acknowledgement policies, and exposes asynchronous APIs for publishing, streams, consumers, account inspection, key-value buckets, and object stores.

The module is supplied by the `async_nats` artifact from the [Flamingo Stack NATS Rust client](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/context.rs). In OpenFrame OSS Library, it is part of the JetStream integration consumed at runtime by OpenFrame clients. The repository ecosystem records `async_nats` 0.53.1 as the upstream Cargo dependency.

## Purpose and Scope

Jetstream Context centralizes the state required to communicate with a JetStream-enabled NATS server:

- The underlying NATS `Client` used for transport.
- The JetStream API prefix, normally `$JS.API` or a domain-specific equivalent.
- Optional request, publish acknowledgement, and recovery timeouts.
- A bounded semaphore for pending publish acknowledgements.
- A background acknowledgement task that releases permits after acknowledgements arrive or expire.
- Convenience operations for managing streams, consumers, key-value stores, and object stores.
- Low-level request methods for JetStream APIs not covered by higher-level handles.

The context does not implement storage itself. It translates typed Rust operations into JetStream request subjects and JSON payloads, then maps server responses into typed handles, acknowledgements, and error values.

## Position in the JetStream Client

The Jetstream Context module sits between the base NATS client and resource-specific JetStream modules. Stream and consumer handles retain a cloned context so subsequent operations reuse the same connection, API prefix, and timeout behavior.

```mermaid
flowchart TD
    App["OpenFrame Client or Rust Application"] --> Init["JetStream Initialization"]
    Init --> Context["Jetstream Context"]
    Context --> Client["NATS Client Transport"]
    Context --> Stream["Stream Management"]
    Context --> Consumer["Consumer Management"]
    Context --> Publish["Publish and Acknowledgement"]
    Context --> KV["Key-Value Store"]
    Context --> ObjectStore["Object Store"]
    Stream --> Server["JetStream Server API"]
    Consumer --> Server
    Publish --> Server
    KV --> Server
    ObjectStore --> Server
```

The initialization module creates a context with the standard prefix, a custom prefix, or a domain-aware prefix. Resource-specific modules then use the context for their requests and preserve it in returned handles.

## Core Types

### Context

`Context` is a cloneable handle containing the client and JetStream-scoped runtime configuration. Its public responsibilities include:

- Publishing payloads and structured messages.
- Sending typed or raw JetStream API requests.
- Creating, retrieving, updating, listing, and deleting streams.
- Looking up streams by subject.
- Creating, retrieving, updating, and deleting consumers without first obtaining a stream handle.
- Managing key-value and object-store buckets when their Cargo features are enabled.
- Exposing the underlying client and waiting for pending publish acknowledgements.

Because the context is cloneable, a stream, consumer, or storage handle can continue using the same configuration without owning a separate connection.

### ContextBuilder

`ContextBuilder` provides typed configuration before a context is built. Its type-state marker distinguishes a builder with an assigned API prefix from one that still uses the default prefix.

| Builder Option | Behavior | Default |
|---|---|---|
| `api_prefix` | Sets the complete JetStream API subject prefix | `$JS.API` |
| `domain` | Builds `$JS.<domain>.API` | Not set |
| `timeout` | Bounds JetStream API requests and awaited publish acknowledgements | Follows connection timeout for API requests |
| `ack_timeout` | Bounds background recovery of dropped acknowledgement futures | 30 seconds |
| `max_ack_inflight` | Limits pending publish acknowledgements | 5,000 |
| `backpressure_on_inflight` | Waits for a permit instead of failing when the acknowledgement limit is reached | Enabled by the default builder implementation |
| `concurrency_limit` | Limits concurrent background acknowledgement waits | Unbounded |

The builder creates the acknowledgement channel and starts the background acker during `build`.

### PublishAckFuture

`PublishAckFuture` represents the server acknowledgement for a publish. Sending a message and awaiting its acknowledgement are separate operations:

1. `publish`, `publish_with_headers`, or `send_publish` validates the subject and payload.
2. The context reserves an acknowledgement permit.
3. The NATS command is sent with a reply inbox.
4. The method returns `PublishAckFuture`.
5. Awaiting the future parses the JetStream response and releases the permit.
6. Dropping the future transfers the subscription and permit to the background acker.

This design permits batching publishes while retaining bounded resource usage.

### StreamNames and Streams

`StreamNames` and `Streams` implement `futures_util::Stream` for paginated server results:

- `StreamNames` yields stream names and optionally filters by subject.
- `Streams` yields complete stream information records.

Both types request successive pages using an offset and stop when the server-reported total is reached.

## Context Construction

The JetStream initialization layer exposes constructors equivalent to `new`, `with_prefix`, and `with_domain`. The standard path uses the default builder configuration.

```rust
use async_nats::jetstream::context::ContextBuilder;
use std::time::Duration;

let context = ContextBuilder::new()
    .domain("tenant")
    .timeout(Duration::from_secs(20))
    .max_ack_inflight(1_000)
    .backpressure_on_inflight(true)
    .build(client);
```

The resulting context addresses the domain-specific API at `$JS.tenant.API`. A complete custom prefix can be supplied with `api_prefix` when the server topology requires a nonstandard subject layout.

## Request and Timeout Model

`request` is the main typed request path. It serializes a payload as JSON, prefixes the subject, sends the request through the NATS client, deserializes the reply, and maps transport or server errors into `RequestError`.

`send_request` is the lower-level, non-waiting path. It prefixes a subject and publishes a request with a reply inbox, allowing extension code to manage streaming or custom response handling itself.

```mermaid
sequenceDiagram
    participant Caller
    participant Context
    participant Client
    participant JetStream
    Caller->>Context: request(subject, payload)
    Context->>Context: Serialize payload as JSON
    Context->>Client: Apply context timeout
    Client->>JetStream: Publish prefixed API request
    JetStream-->>Client: Reply message
    Client-->>Context: Reply payload
    Context->>Context: Deserialize Response<T>
    Context-->>Caller: Typed result or RequestError
```

Timeout precedence is:

1. A timeout explicitly placed on a raw request.
2. The context timeout configured through `ContextBuilder::timeout` or `set_timeout`.
3. The connection request timeout for API requests.
4. The default connection behavior when no connection timeout is configured.

Awaited publish acknowledgements use the context timeout when configured, otherwise a five-second default. Background recovery requests use a ten-second fallback when neither the context nor connection has a timeout, preventing recovery operations from waiting indefinitely.

Pull consumer fetches have their own `expires` behavior and are not generally bounded by the context timeout.

## Publish Flow and Backpressure

Publishing validates the subject and checks the payload plus headers against the NATS maximum payload before reserving a permit. This ordering prevents a publish that cannot be accepted from consuming an acknowledgement slot.

```mermaid
flowchart TD
    Start["Publish Request"] --> Validate["Validate Subject"]
    Validate --> Size["Check Payload and Header Size"]
    Size --> Permit{"Ack Permit Available?"}
    Permit -->|"No, backpressure enabled"| Wait["Wait for Permit"]
    Permit -->|"No, backpressure disabled"| Reject["Return MaxAckPending"]
    Permit -->|"Yes"| Send["Send Request with Reply Inbox"]
    Wait --> Send
    Send --> Future["Return PublishAckFuture"]
    Future --> Await{"Future Awaited?"}
    Await -->|"Yes"| Parse["Parse PublishAck"]
    Await -->|"No, Future Dropped"| Background["Background Acker Waits"]
    Parse --> Release["Release Permit"]
    Background --> Release
```

Important publish error categories include:

- `StreamNotFound` when the server reports no responder for the target subject.
- `WrongLastMessageId` and `WrongLastSequence` for optimistic-concurrency publish constraints.
- `TimedOut` when an acknowledgement is not received in time.
- `MaxAckPending` when the inflight limit is reached and backpressure is disabled.
- `MaxPayloadExceeded` when the message is larger than the server accepts.
- `BrokenPipe` or `Other` for transport and response parsing failures.

`wait_for_acks` acquires all acknowledgement permits and therefore waits until the currently pending acknowledgement set has drained. It is mainly useful for tests and controlled batching; it can also include publishes started after the call begins.

## Stream Management

The context provides the lifecycle operations needed to manage a JetStream stream:

| Operation | Context Method | Server API Pattern |
|---|---|---|
| Create | `create_stream` | `STREAM.CREATE.<name>` |
| Get with metadata | `get_stream` | `STREAM.INFO.<name>` |
| Get a handle without metadata | `get_stream_no_info` | No immediate server request |
| Get or create | `get_or_create_stream` | Information lookup, then create on 404 |
| Update | `update_stream` | `STREAM.UPDATE.<name>` |
| Create or update | `create_or_update_stream` | Update, then create when not found |
| Delete | `delete_stream` | `STREAM.DELETE.<name>` |
| Find by subject | `stream_by_subject` | Paginated `STREAM.NAMES` request |
| List names | `stream_names` | Paginated `STREAM.NAMES` requests |
| List metadata | `streams` | Paginated `STREAM.LIST` requests |

Stream names are validated before requests are sent. Creation also translates mirror and source domains into external API configuration and rejects configurations that specify both a domain and an explicit external definition.

`get_stream_no_info` is optimized for workflows that already know a valid stream name and will perform only one operation. `get_stream` is preferable when multiple operations will use the stream because it obtains metadata once and returns a populated stream handle.

## Consumer Management

The context supports direct consumer operations without first binding to a `Stream` handle. This saves an interaction when a caller needs only one consumer operation:

- `get_consumer_from_stream` retrieves consumer information and converts the server configuration into the requested consumer type.
- `create_consumer_on_stream` creates or updates a consumer.
- `create_consumer_strict_on_stream` creates only when absent or exactly compatible, with strict behavior available under `server_2_10`.
- `update_consumer_on_stream` updates an existing consumer under `server_2_10`.
- `delete_consumer_from_stream` removes a consumer directly.

The consumer configuration determines the request subject. Durable names, explicit names, and filter subjects are incorporated into the `CONSUMER.CREATE` subject where applicable. Returned consumer handles retain the context for subsequent pull or push operations.

```mermaid
flowchart LR
    Context["Jetstream Context"] --> Lookup["Consumer Lookup"]
    Context --> Create["Create or Update Consumer"]
    Context --> Strict["Strict Create"]
    Context --> Update["Strict Update"]
    Context --> Delete["Delete Consumer"]
    Lookup --> ConsumerHandle["Typed Consumer Handle"]
    Create --> ConsumerHandle
    Strict --> ConsumerHandle
    Update --> ConsumerHandle
    ConsumerHandle --> Pull["Pull Consumer Operations"]
    ConsumerHandle --> Push["Push Consumer Operations"]
```

## Key-Value Store Integration

When the `kv` feature is enabled, the context maps a key-value configuration onto a JetStream stream:

- A bucket named `bucket` uses the stream name `KV_bucket`.
- Ordinary bucket subjects use `$KV.bucket.>`.
- History becomes `max_messages_per_subject`.
- Replication, storage, age, byte, value-size, compression, mirroring, and sourcing settings are transferred to the stream configuration.
- Key-value streams use rollup and direct access settings required by the KV implementation.

The context exposes `get_key_value`, `create_key_value`, `update_key_value`, `create_or_update_key_value`, and `delete_key_value`. Bucket names are validated, account information is queried when a configuration must be translated, and unsupported history or limit-marker settings become typed errors.

For mirrored buckets, the context adjusts prefixes and external API routing so reads and writes target the correct JetStream domain.

## Object Store Integration

When the `object-store` feature is enabled, object buckets are also represented by streams:

- A bucket named `bucket` uses the stream name `OBJ_bucket`.
- Chunk subjects use `$O.bucket.C.>`.
- Metadata subjects use `$O.bucket.M.>`.
- The stream is configured for new-message discard, rollup, direct access, and the requested storage and retention limits.

The context exposes `create_object_store`, `get_object_store`, and `delete_object_store`. The returned object-store handle uses the underlying stream for object metadata, chunks, links, watches, and lifecycle operations.

## Low-Level API Subject Construction

The context automatically prefixes all JetStream API subjects. For a default context, a request such as `STREAM.INFO.events` is sent to `$JS.API.STREAM.INFO.events`. For a domain context, the equivalent prefix is `$JS.<domain>.API`.

```text
Application operation     Context request subject       Default wire subject
get_stream("events")      STREAM.INFO.events            $JS.API.STREAM.INFO.events
create_stream("events")   STREAM.CREATE.events          $JS.API.STREAM.CREATE.events
list streams               STREAM.LIST                   $JS.API.STREAM.LIST
```

Callers using `request` should provide the subject without the API prefix. Callers using the raw client request traits must follow the trait contract: the context-specific JetStream requester adds the prefix, while the base client requester sends a subject as supplied.

## Error Model

Errors are strongly typed by operation. The module distinguishes invalid local input, transport failures, timeouts, missing responders, JetStream server errors, and response parsing problems.

| Area | Representative Error Kinds |
|---|---|
| Requests | `NoResponders`, `TimedOut`, `InvalidSubject`, `Other` |
| Publishing | `StreamNotFound`, `MaxAckPending`, `MaxPayloadExceeded`, `WrongLastSequence`, `TimedOut` |
| Streams | Empty or invalid names, unavailable JetStream, not found, invalid response, server error |
| Consumers | Invalid names, offline consumers, missing streams or consumers, request failures |
| Key-value | Invalid bucket, bucket creation or update failure, unsupported history, not found |
| Object store | Invalid bucket, inability to retrieve or create the store |
| Account query | JetStream unavailable, timeout, server error, other request failure |

The conversion implementations preserve the underlying error as a source where useful while exposing a stable operation-specific kind for matching and recovery.

## Feature Flags and Compatibility

Some functionality is conditionally compiled:

- `kv` enables key-value bucket operations and related configuration mapping.
- `object-store` enables object-store operations.
- `server_2_10` enables strict consumer creation and updates plus selected stream configuration fields.
- `server_2_11` enables message TTL and subject delete-marker support in key-value configuration mapping.

Consumers of the published `async_nats` library should select features that match the JetStream server capabilities they intend to use. Methods unavailable under a feature flag are not part of that build's API surface.

## Operational Guidance

- Prefer one shared, cloneable context per NATS client and pass clones to resource workflows.
- Set an explicit context timeout for services that need a predictable upper bound across API requests and awaited publish acknowledgements.
- Size `max_ack_inflight` for the expected publishing concurrency and memory budget.
- Enable backpressure when slowing producers is preferable to failing publishes at the acknowledgement limit.
- Use `get_stream_no_info` only when avoiding an initial lookup is more important than validating existence.
- Use `get_or_create_stream` when an existing stream should be reused without reconciling its configuration; use `create_or_update_stream` when the configuration should be applied.
- Treat `request` and `send_request` as extension points rather than replacing the higher-level stream, consumer, KV, or object-store APIs unnecessarily.
- Monitor timeout, no-responder, and acknowledgement-limit errors separately because they imply different remediation paths.

## Source Reference

The implementation documented here is the `context.rs` file from the Flamingo Stack NATS Rust client at commit `6945aea2c52311ab0049bb83a5b07e79924ec94e`:

[View the Jetstream Context source](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/context.rs)
