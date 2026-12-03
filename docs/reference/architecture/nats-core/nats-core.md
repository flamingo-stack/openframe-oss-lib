# Nats Core

Nats Core documents the asynchronous NATS client surface assembled from the `async_nats` artifact supplied by [flamingo-stack/nats.rs](https://github.com/flamingo-stack/nats.rs). In OpenFrame, this library is used by the Rust client path, including the OpenFrame client, to establish authenticated connections, publish and consume messages, perform request-response calls, and expose NATS Service and JetStream capabilities.

The module is a transport and messaging foundation rather than an OpenFrame domain service. It owns the client lifecycle, NATS protocol framing, connection recovery, subjects, headers, message envelopes, status codes, and service endpoint primitives. JetStream functionality is compiled as an optional feature and builds on the same client and request machinery.

## Artifact And Ownership

- **Runtime artifact:** `async_nats`, published by the [NATS Rust Client repository](https://github.com/flamingo-stack/nats.rs).
- **Pinned upstream version:** `0.53.1`, as recorded in this repository's ecosystem facts.
- **Primary consumer in this system:** Rust clients, including the OpenFrame client.
- **Source snapshot:** the documented source files use commit `6945aea2c52311ab0049bb83a5b07e79924ec94e`.
- **Local integration:** OpenFrame's Java `data-nats` and gateway modules use NATS independently; this module documents the Rust `async_nats` implementation and its behavior.

The source implementation is maintained outside this repository. Code-level references below point to the verified upstream files rather than inventing local paths.

## Architecture Overview

Nats Core separates public client operations from a single asynchronous connection handler. Public methods enqueue commands; the handler serializes those commands into NATS wire operations, reads server operations, routes messages to subscriptions or pending requests, and delegates connection selection and recovery to the connector.

```mermaid
flowchart LR
    App["OpenFrame Rust Client"] --> API["async_nats Public API"]
    API --> Commands["Client Commands"]
    Commands --> Handler["Connection Handler"]
    Handler --> Connector["Connector and Server Pool"]
    Connector --> Transport["TCP, TLS, or WebSocket"]
    Transport --> Server["NATS Server"]
    Server --> Transport
    Transport --> Parser["Protocol Parser"]
    Parser --> Handler
    Handler --> Subscriptions["Subscribers"]
    Handler --> Requests["Request Multiplexer"]
    Handler --> Events["Lifecycle Events"]
    API --> Headers["Headers and Messages"]
    API --> Services["NATS Service API"]
    API -.-> JetStream["JetStream Feature"]
```

### Component Responsibilities

| Area | Responsibility | Main source |
|---|---|---|
| Public client | Connection entry points, `Client`, `Subscriber`, server information, events, and public errors | [`lib.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/lib.rs) |
| Client operations | Publish, subscribe, request, flush, drain, reconnect, pool management, and statistics | [`client.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/client.rs) |
| Connection engine | Incremental wire parsing, buffered writes, flushing, and connection state | [`connection.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/connection.rs) |
| Connector | DNS, transport selection, authentication, TLS, cluster discovery, and reconnect policy | [`connector.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/connector.rs) |
| Configuration | Authentication, TLS, buffering, timeouts, callbacks, and reconnect behavior | [`options.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/options.rs) |
| Message model | Inbound `Message` and outbound `OutboundMessage` envelopes | [`message.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/message.rs) |
| Subjects and headers | UTF-8 subject values, validation, NATS header maps, and wire-safe values | [`subject.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/subject.rs), [`header.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/header.rs) |
| Service API | Service discovery verbs, endpoint queue subscriptions, responses, and endpoint statistics | [`service/mod.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/service/mod.rs), [`service/endpoint.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/service/endpoint.rs) |
| Time and status | Feature-selected UTC datetime abstraction and NATS status classification | [`datetime.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/datetime.rs), [`status.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/status.rs) |

## Connection Lifecycle

`connect` uses default options, while `connect_with_options` constructs the connector, shared statistics, state watchers, payload limits, and the command channel. A background task then runs the connection handler. With `retry_on_initial_connect`, the client can be returned before a connection is established and the initial connection proceeds in the background.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Client as "Client API"
    participant Connector as "Connector"
    participant Server as "NATS Server"
    participant Handler as "Connection Handler"

    App->>Client: connect with server addresses and options
    Client->>Connector: parse pool and validate TLS configuration
    Connector->>Server: resolve and open transport
    Server-->>Connector: INFO
    Connector->>Server: CONNECT and PING
    Server-->>Connector: PONG
    Connector-->>Handler: connected connection and server info
    Handler-->>Client: publish client handle and state watchers
    App->>Client: publish, subscribe, or request
    Client->>Handler: enqueue command
    Handler->>Server: serialize PUB, SUB, or request
    Server-->>Handler: MSG or HMSG
    Handler-->>App: deliver message or request response
```

### Connection States And Events

The connection state is `Pending`, `Connected`, or `Disconnected`. Lifecycle events include `Connected`, `Disconnected`, `LameDuckMode`, `Draining`, `Closed`, `SlowConsumer`, `ServerError`, and `ClientError`. Applications can register an asynchronous event callback through `ConnectOptions::event_callback`.

The handler sends periodic `PING` operations and expects `PONG` responses. Too many outstanding pings are treated as a failed connection. On disconnect, the connector selects another server, reconnects, and restores active subscriptions and the request multiplexer subscription. The default reconnect delay starts without a delay and increases exponentially up to four seconds; applications can replace it with `reconnect_delay_callback`.

## Authentication And Transport Security

`Auth` is a clonable authentication container with fields for username and password, token, JWT, NKey, and a nonce signature. `ConnectOptions` supplies these directly or through asynchronous callbacks and credentials helpers. During the handshake, the connector receives the server nonce, signs it when required, constructs `ConnectInfo`, and sends credentials without exposing secrets in `Debug` output.

Supported authentication paths include:

- Username and password through `user_and_password`.
- Token authentication through `token`.
- NKey and JWT signing when the `nkeys` feature is enabled.
- Credentials strings or files containing a JWT and NKey seed.
- A custom `with_auth_callback` that returns an `Auth` value for the current nonce.
- An `auth_url_callback` that obtains a replacement server URL after an authorization failure.

TLS can be established over NATS TCP or WebSocket transports. `require_tls`, `tls_first`, TLS URL schemes, custom roots, client certificates, a custom Rustls configuration, a server name, or discovered-IP verification can request TLS. `tls_optional` instead evaluates each server independently. The connector preserves TLS knowledge for servers learned through cluster discovery, validates certificate names, rejects incompatible URL pools, and avoids logging credentials or query parameters.

## Publishing, Subscribing, And Requesting

### Publishing

`Client::publish` validates the subject, checks the negotiated payload limit, and enqueues an outbound message. Header-bearing variants calculate the serialized header size as part of the payload limit. Reply-bearing variants set a response subject but do not wait for a response.

Publishing errors distinguish invalid subjects, oversized payloads, and failures to send a command to the handler. The `Client` also implements the asynchronous `Sink<OutboundMessage>` interface for streaming publication.

### Subscriptions

`subscribe` validates complete subject structure, allocates a subscription ID and bounded message channel, then sends a `SUB` command. `queue_subscribe` additionally validates a non-empty queue group and emits a queue subscription. `Subscriber` implements `Stream<Item = Message>` and provides reliable asynchronous `unsubscribe`, bounded `unsubscribe_after`, and in-flight-preserving `drain` operations.

Subscription channels are bounded. If a consumer cannot keep up, the handler emits `SlowConsumer` and drops the message that cannot be queued. Dropping a subscriber attempts a best-effort unsubscribe; explicit unsubscribe or drain should be preferred when deterministic cleanup matters.

### Request-Response

A request creates an inbox reply subject, subscribes or uses the shared request multiplexer, publishes with the inbox as the reply subject, and waits for one response. `Request` allows callers to override payload, headers, timeout, and inbox. A request can fail with an invalid subject, oversized payload, timeout, no responders, or another client or transport error.

```mermaid
flowchart TD
    Start["Request"] --> Validate["Validate subject and payload"]
    Validate --> Inbox["Create or use reply inbox"]
    Inbox --> Publish["Publish request with reply subject"]
    Publish --> Wait["Wait for one response"]
    Wait --> Result{{"Response received?"}}
    Result -->|"yes"| Return["Return Message"]
    Result -->|"no or timeout"| Error["Return RequestError"]
```

The multiplexer uses one subscription for many outstanding requests and maps reply tokens to one-shot senders. It removes completed requests, periodically prunes abandoned request senders, and restores its subscription after reconnecting.

## NATS Protocol And Wire Framing

The connection layer incrementally parses server operations from a byte buffer. It handles `INFO`, `MSG`, `HMSG`, `PING`, `PONG`, `+OK`, and `-ERR`. `MSG` carries a subject, subscription ID, optional reply subject, and payload. `HMSG` additionally parses the `NATS/1.0` header block, status code, description, and payload.

Outbound operations are buffered and serialized as `CONNECT`, `PUB`, `HPUB`, `SUB`, `UNSUB`, `PING`, and `PONG`. Small writes are coalesced, larger writes remain separate chunks, and vectored writes are used when the underlying stream supports them. `flush` waits for buffered data to reach the transport; `drain` unsubscribes, flushes remaining work, and closes the client after in-flight messages are handled.

Unknown operations, malformed lengths, invalid UTF-8 in protocol fields, incomplete frames, and invalid headers result in input or I/O errors rather than panics. This is important for keeping the connection handler's reconnect behavior predictable.

## Subjects, Headers, Messages, And Status

`Subject` is an immutable UTF-8 value. Its validated form rejects empty values, leading or trailing dots, consecutive dots, and whitespace. Publish validation focuses on protocol framing and can be disabled through `skip_subject_validation`; subscribe and queue-group validation always remains enabled.

`HeaderMap` supports one or many values per field. `insert` replaces values and `append` preserves multiple values. Header names reject control characters, non-ASCII characters, and colons. Fallible header value conversions reject carriage returns and line feeds, while lossy insertion replaces them with spaces to prevent protocol injection. Header serialization supports the current direct map representation and deserializes the legacy `inner` wrapper for compatibility.

`Message` represents inbound traffic and includes subject, optional reply subject, bytes payload, optional headers, optional status, description, and wire length. `OutboundMessage` contains the publishable subset and is used by the publisher traits and sink implementation.

`StatusCode` supports values from 100 through 999 and includes NATS-specific constants such as `NO_RESPONDERS`, `TIMEOUT`, `NOT_FOUND`, and `PIN_ID_MISMATCH`. Classification methods distinguish informational, success, redirection, client-error, and server-error ranges.

## Server Discovery And Pool Management

`ServerAddr` accepts `nats`, `tls`, `ws`, and `wss` schemes. When omitted, the NATS scheme and port `4222` are assumed. The connector resolves addresses, tracks failed attempts and connection history, incorporates valid `connect_urls` advertised by the server, and can preserve the configured order or select servers by failure count and randomized tie-breaking.

`Client::server_pool` returns a snapshot of configured and discovered servers. `set_server_pool` replaces the pool after validating non-empty input, compatible WebSocket schemes, TLS constraints, and build capabilities. Per-server metadata is retained when the same listed address appears in the replacement pool. Changing the pool does not reconnect immediately; call `force_reconnect` when the new pool should be applied at once.

## NATS Service API

When the `service` feature is enabled, `ServiceExt` adds `service_builder` and `add_service` to `Client`. A service validates its name and SemVer version, subscribes to `$SRV` discovery verbs, and exposes endpoints through queue subscriptions.

A service can define:

- A name, description, version, and metadata.
- A default queue group, which is `q` unless overridden.
- Endpoint groups that prefix subjects such as `v1.products`.
- Endpoint-specific names, metadata, and queue groups.
- A statistics callback that contributes endpoint-specific JSON data.

`Endpoint` is a stream of service `Request` values. Each request retains its inbound `Message`, and `respond` or `respond_with_headers` publishes to the request's reply subject. Error responses always set `Nats-Service-Error` and `Nats-Service-Error-Code`, while preserving other user headers. Endpoint statistics track request count, errors, total processing time, average processing time, and the last error. `Service::info`, `Service::stats`, `reset`, and `stop` expose operational lifecycle controls.

```mermaid
flowchart LR
    Caller["Service Caller"] --> Verb["$SRV PING, INFO, or STATS"]
    Verb --> Service["Service Instance"]
    Service --> Endpoint["Queue Subscription Endpoint"]
    Endpoint --> Request["Request Stream"]
    Request --> Handler["Application Handler"]
    Handler --> Response["Reply with payload and headers"]
    Response --> Caller
    Service --> Metrics["Endpoint Statistics"]
```

## Datetime Abstraction

The `datetime` module provides the UTC `DateTime` alias used by service and optional JetStream APIs. The default backend is `time::OffsetDateTime`; enabling the `chrono` feature selects `chrono::DateTime<chrono::Utc>` for the entire Cargo build because feature unification applies transitively.

The module parses RFC 3339 values, normalizes offsets to UTC, converts Unix nanoseconds, returns the current UTC time, adds standard durations with overflow checks, and supplies Serde adapters. The chrono backend has a narrower nanosecond range than the default `time` backend.

## JetStream Relationship

The module tree contains a larger `jetstream-core` area with account, consumer, stream, key-value, object-store, publish, response, and context functionality. Those APIs are optional and are layered on top of the core `Client`, `Request`, `Message`, `HeaderMap`, `StatusCode`, timeout, and datetime primitives documented here. Core NATS provides transport and request routing; JetStream adds persistence, delivery policy, consumer state, and stream management.

## Configuration Defaults And Operational Guidance

The default `ConnectOptions` values include a five-second connection timeout, a ten-second request timeout, a 60-second ping interval, a 2048-command client channel, a 65,536-message subscription channel, `_INBOX` reply prefixes, automatic reconnection, and dynamic protocol mode.

Recommended practices:

1. Use `ConnectOptions` for authentication, TLS, timeouts, callbacks, and pool behavior rather than relying on defaults in production.
2. Keep request timeouts enabled. An explicit `None` can leave a request waiting indefinitely when its response is lost.
3. Size `subscription_capacity` for the consumer's processing rate and monitor `SlowConsumer` events.
4. Use explicit `unsubscribe` or `drain` during shutdown, then call client `drain` when the whole connection is being retired.
5. Treat discovered server addresses as part of the trust boundary. Configure certificate names and discovered-IP verification deliberately.
6. Inspect `Statistics` for lifecycle totals: incoming and outgoing bytes, incoming and outgoing messages, and successful connection count.
7. Use `server_pool` snapshots and reconnect callbacks for controlled failover, but ensure callback-selected servers belong to the current pool.

## Error Model

Connection failures are categorized as server parsing, DNS, authentication, authorization, timeout, TLS, I/O, maximum reconnects, or configuration errors. Publish, subscribe, request, flush, drain, and server-pool operations expose narrower error kinds so callers can distinguish validation failures from transport failures.

The implementation generally validates before enqueueing protocol commands. This prevents malformed subjects and oversized payloads from becoming remote timeouts. Configuration errors such as incompatible TLS options or mixed WebSocket and non-WebSocket pools are rejected before an attempted connection.

## Testing And Invariants

The upstream sources include focused tests for:

- NATS wire parsing and serialization for ordinary and header-bearing messages.
- Overflow-safe message length handling and malformed input rejection.
- Subject and header validation, lossy line-break handling, and legacy header deserialization.
- Server version comparison and post-PONG `INFO` behavior.
- TLS name selection and discovered-server trust behavior.
- Reconnect delay limits, server pool state retention, and discovered-server replacement.
- Request multiplexer pruning and capacity reduction.
- Service response headers, endpoint statistics, and group queue configuration.
- Datetime precision, negative timestamps, RFC 3339 normalization, and backend selection.

These tests define important compatibility boundaries: protocol framing must never be confused with payload data, authentication material must not leak through debug output, and reconnect must restore the logical client state after a transport failure.

## Source Reference

The documented implementation is assembled from these verified upstream files:

- [async-nats `lib.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/lib.rs)
- [async-nats `auth.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/auth.rs)
- [async-nats `client.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/client.rs)
- [async-nats `connection.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/connection.rs)
- [async-nats `connector.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/connector.rs)
- [async-nats `datetime.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/datetime.rs)
- [async-nats `header.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/header.rs)
- [async-nats `message.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/message.rs)
- [async-nats `options.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/options.rs)
- [async-nats `service/mod.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/service/mod.rs)
- [async-nats `service/endpoint.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/service/endpoint.rs)
- [async-nats `status.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/status.rs)
- [async-nats `subject.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/subject.rs)
