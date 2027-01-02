# Nats Core

Nats Core documents the asynchronous Rust NATS client assembled from the `async_nats` artifact in `flamingo-stack/nats.rs`. In OpenFrame, this library is consumed by the client runtime and provides the transport, authentication, subject and header types, request/reply primitives, reconnection behavior, and optional Service and JetStream APIs.

The repository graph identifies `async_nats` 0.53.1 as an upstream Cargo dependency of OpenFrame OSS Library. OpenFrame OSS Library publishes related Rust artifacts, including `openframe_agent_lib` and `openframe_common`, which are consumed by other OpenFrame applications.

## Source And Ownership

The Nats Core implementation is maintained in the external NATS Rust client repository rather than this repository. The source links below point to the exact snapshot represented by the supplied components:

- [NATS client library](https://github.com/flamingo-stack/nats.rs/tree/54d884cad95605a101fd094c89fdea6916a12f28)
- [Client and request API](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/client.rs)
- [Connection framing](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/connection.rs)
- [Connection and reconnection setup](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/connector.rs)
- [Public crate API](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/lib.rs)

## Purpose And Scope

Nats Core has two layers:

1. **Core NATS messaging** — low-latency publish, subscribe, queue subscription, request/reply, headers, status codes, and connection lifecycle management.
2. **Higher-level NATS APIs** — JetStream persistence and the NATS Service API, exposed on top of the same `Client` connection.

The module tree contains the following logical areas:

| Area | Responsibility |
| --- | --- |
| Core client | Connection handles, publishing, subscriptions, requests, inboxes, flushing, draining, statistics, and server pools |
| JetStream Core | Streams, consumers, publishing, responses, key-value storage, object storage, and account metadata |
| Service API | Service registration, endpoint groups, request handling, health-style verbs, and endpoint statistics |
| Protocol support | NATS subjects, headers, status codes, messages, authentication, connection framing, and date/time conversion |

## Architecture Overview

The client is a cloneable handle. Application tasks send commands through an asynchronous channel; one connection handler owns the active transport and translates commands into NATS wire operations. The connector owns server selection, TLS, authentication, discovery, and reconnection.

```mermaid
flowchart LR
    App["OpenFrame client or service"] --> Client["Cloneable NATS Client"]
    Client --> Commands["Command channel"]
    Commands --> Handler["Connection Handler"]
    Handler --> Connector["Connector and server pool"]
    Connector --> Transport["TCP, TLS, or WebSocket transport"]
    Transport --> Server["NATS server"]
    Server --> Transport
    Transport --> Handler
    Handler --> Messages["Subscriptions and request replies"]
    Messages --> App
    Client --> JetStream["JetStream APIs"]
    Client --> Service["Service API"]
```

## Connection Lifecycle

`connect` uses default options, while `connect_with_options` accepts a `ConnectOptions` builder. The connector parses server addresses, validates TLS configuration, establishes a transport, reads `INFO`, performs authentication, sends `CONNECT` and `PING`, and waits for `PONG`. The handler then keeps the connection alive with periodic pings and restores subscriptions after reconnecting.

```mermaid
flowchart TD
    Start["Create connection options"] --> Parse["Parse server addresses"]
    Parse --> Validate["Validate TLS and transport configuration"]
    Validate --> Dial["Resolve and dial a server"]
    Dial --> Info["Read server INFO"]
    Info --> Auth["Build CONNECT authentication"]
    Auth --> Handshake["Send CONNECT and PING"]
    Handshake --> Ready["Receive PONG and mark connected"]
    Ready --> Run["Process commands and server operations"]
    Run --> Failure{{"Connection failure?"}}
    Failure -->|"No"| Run
    Failure -->|"Yes"| Reconnect["Select server and reconnect"]
    Reconnect --> Restore["Restore subscriptions and request multiplexer"]
    Restore --> Run
```

## Connecting And Authentication

`ServerAddr` accepts `nats://`, `tls://`, `ws://`, and `wss://` addresses. A missing scheme defaults to `nats://`, and a missing port defaults to the scheme's known port or 4222. `ToServerAddrs` allows a single address, a string, a vector, or a slice to be passed to connection functions.

`Auth` is a container for username and password, token, JWT, NKey, and signed nonce material. `ConnectOptions` supports direct credentials, credential files, asynchronous authentication callbacks, and JWT signing callbacks. `ConnectInfo` is serialized into the handshake and redacts password, token, JWT, and signature values in debug output.

TLS can be required globally or selected per server. `tls_first` performs TLS before the initial server `INFO`; `tls_optional` leaves the choice to each server. Discovered cluster servers retain transport and TLS information learned from the reporting connection. Certificate names can be controlled with `tls_server_name`; discovered IP verification is available through `verify_discovered_servers_by_ip` for appropriately isolated certificate authorities.

## Core Client Operations

### Publishing

`Client::publish` sends a payload to a subject. Header-aware and reply-aware variants are available through `publish_with_headers`, `publish_with_reply`, and `publish_with_reply_and_headers`. Before commands enter the handler, the client validates publish subjects and checks the negotiated server payload limit, including serialized header bytes.

Publish failures distinguish invalid subjects, payloads larger than `max_payload`, and command-channel send failures. The `Sink<OutboundMessage>` implementation provides a streaming publishing path with the same payload checks.

### Subscribing

`subscribe` creates a subscription backed by a bounded channel and returns a `Subscriber` stream. `queue_subscribe` adds a queue group so that one member of a group receives each message. Subscription subjects always undergo structural validation, including checks for empty tokens, leading or trailing dots, consecutive dots, and whitespace. A subscription can be explicitly unsubscribed, drained, or configured to stop after a message count.

Dropping a `Subscriber` attempts a best-effort unsubscribe. For deterministic cleanup, callers should use `unsubscribe` or `drain`.

### Request And Reply

`request` and `request_with_headers` implement request/reply using generated inbox subjects. `Request` supports an optional payload, headers, custom timeout, and custom inbox. `send_request` either uses a caller-provided inbox or a shared request multiplexer managed by the connection handler.

The request path reports invalid subjects, payload-limit violations, timeouts, no responders, and transport failures. The default request timeout is 10 seconds; setting it to `None` disables the timeout and can leave a request waiting indefinitely.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Client as "NATS Client"
    participant Server as "NATS Server"
    participant Worker as "Service Worker"

    App->>Client: request subject and payload
    Client->>Client: create inbox and pending reply entry
    Client->>Server: publish request with reply subject
    Server->>Worker: deliver request
    Worker->>Server: publish response to inbox
    Server->>Client: deliver response
    Client->>App: resolve request future
```

## Subjects, Headers, Messages, And Status

`Subject` is an immutable UTF-8 string wrapper. `Subject::validated` and `from_static_validated` enforce NATS subject structure, while `ToSubject` lets client methods accept common string-like inputs. Publish validation is intentionally less restrictive than subscribe validation when configured, but empty subjects remain invalid.

`Message` represents inbound data and includes subject, optional reply subject, payload, optional `HeaderMap`, optional status, description, and message length. `OutboundMessage` contains the fields valid for publishing.

`HeaderMap` supports single and multiple values, standard NATS header constants, JSON serialization, and wire serialization for `HPUB` and `HMSG`. String insertion replaces carriage returns and line feeds with spaces; fallible conversions reject them. This prevents header values from injecting additional protocol lines. Header wire size is included in client-side payload-limit checks.

`StatusCode` accepts values from 100 through 999 and classifies informational, success, redirection, client-error, and server-error ranges. Important NATS values include `OK`, `NO_RESPONDERS`, `NOT_FOUND`, `TIMEOUT`, `REQUEST_TERMINATED`, and `PIN_ID_MISMATCH`.

## Connection Framing And Handler Behavior

The framed `Connection` parses and emits NATS operations including `INFO`, `MSG`, `HMSG`, `PING`, `PONG`, `+OK`, and `-ERR`. It handles partial reads, validates declared payload lengths, parses header blocks and status metadata, and returns protocol errors for malformed or non-UTF-8 operations instead of panicking.

Writes are buffered. Small writes are flattened, larger buffers remain queued, and vectored writes are used when supported by the underlying stream. `ShouldFlush` indicates whether flushing is required, useful, or unnecessary. Connection statistics count bytes, messages, and successful connections using atomic counters.

The connection handler also:

- Answers server `PING` operations with `PONG`.
- Detects slow consumers when subscription channels are full.
- Tracks pending pings and treats excessive unanswered pings as a disconnect.
- Multiplexes request replies over a shared subscription.
- Prunes abandoned request senders periodically and after reconnects.
- Replays active subscriptions and their remaining limits after reconnecting.
- Coordinates flush observers and graceful draining.

## Reconnection And Server Pools

The connector maintains configured and discovered servers. It records failed attempts, whether a server has connected, discovery state, and the last error. Default selection shuffles servers and prefers entries with fewer failures; `retain_servers_order` disables that behavior. Reconnect delays use exponential backoff capped at four seconds by default, and callers can provide a custom delay callback or select a server with `reconnect_to_server_callback`.

`Client::server_pool` returns a snapshot of the pool. `set_server_pool` replaces it without immediately reconnecting; `force_reconnect` applies the new pool immediately. Pools cannot be empty, cannot mix WebSocket and non-WebSocket schemes, and must satisfy the same TLS configuration checks used during initial connection.

`drain` stops new publishing, unsubscribes, flushes remaining writes, and closes the connection. `flush` waits until buffered operations have reached the transport. `connection_state` reports `Pending`, `Connected`, or `Disconnected`; lifecycle events include connected, disconnected, draining, closed, lame-duck mode, slow-consumer, server-error, and client-error events.

## JetStream Core

JetStream Core is the persistence-oriented portion of Nats Core. The supplied module tree contains account and limit models, stream management, consumer configuration and state, pull and push consumers, publishing, API responses, key-value storage, object storage, initialization, and shared context functionality.

The high-level flow is:

```mermaid
flowchart LR
    Application["Application"] --> Context["JetStream Context"]
    Context --> Account["Account and limits"]
    Context --> Stream["Stream management"]
    Stream --> Consumer["Consumer configuration and state"]
    Consumer --> Delivery["Pull or push delivery"]
    Context --> Publish["JetStream publish"]
    Publish --> Response["API response and acknowledgement"]
    Context --> KeyValue["Key-value bucket"]
    Context --> ObjectStore["Object store"]
    Stream --> Nats["Core NATS request and reply"]
    Consumer --> Nats
    Publish --> Nats
```

The module tree further divides JetStream into account, consumer core, pull and push consumers, context, key-value core and bucket APIs, message handling, initialization, object storage, publishing, responses, and stream management. Their implementation details are part of the broader `async_nats::jetstream` API and use the same request, timeout, header, status, and reconnect primitives described above.

## NATS Service API

The Service API builds service instances on top of Core NATS queue subscriptions. A service validates a SemVer version and a restricted service name, subscribes to service verbs, and exposes endpoint subjects through `Service`, `Group`, and `EndpointBuilder`.

The built-in service verbs are `PING`, `INFO`, `STATS`, and `SCHEMA`. Endpoint requests arrive as `Request` values, which can respond with a payload or headers. Error responses set `Nats-Service-Error` and `Nats-Service-Error-Code`, while endpoint statistics track request count, errors, total processing time, average processing time, and the last error.

```mermaid
flowchart TD
    ServiceBuilder["Service Builder"] --> Service["Service instance"]
    Service --> Verbs["PING, INFO, STATS, SCHEMA"]
    Service --> Group["Endpoint groups"]
    Group --> Endpoint["Queue subscription endpoint"]
    Endpoint --> Request["Service request"]
    Request --> Response["Reply with payload or error headers"]
    Service --> Stats["Endpoint statistics"]
```

`Endpoint` is a stream of service requests and observes a broadcast shutdown signal. Stopping an endpoint unsubscribes it. Stopping a service signals its endpoint streams, stops the verb handler, and scales down that service instance without affecting other instances with the same service name.

## Date And Time Support

The datetime module provides the `DateTime` type used by JetStream and Service APIs. The default backend is `time::OffsetDateTime`; enabling the `chrono` feature changes it to `chrono::DateTime<chrono::Utc>` for the entire Cargo feature-unified build.

The module parses RFC 3339 timestamps, normalizes offsets to UTC, converts Unix nanoseconds, returns the current UTC time, adds standard durations with overflow checking, and provides Serde adapters. The chrono backend has a narrower nanosecond range than the `time` backend.

## Configuration Defaults And Operational Guidance

The default options are intentionally suited to long-running asynchronous clients:

| Setting | Default |
| --- | --- |
| Connection timeout | 5 seconds |
| Request timeout | 10 seconds |
| Ping interval | 60 seconds |
| Client command capacity | 2048 commands |
| Subscription capacity | 65,536 messages |
| Initial read buffer | 65,535 bytes |
| Inbox prefix | `_INBOX` |
| Reconnect limit | Unlimited |
| Server order | Randomized by failure count |

For OpenFrame integrations, use an explicit request timeout, configure TLS and certificate verification deliberately, provide an event callback for reconnect and authentication failures, and use `drain` during shutdown. Keep subject validation enabled unless a protocol-compatible subject source is guaranteed. Treat credentials, JWTs, NKeys, tokens, and WebSocket authorization headers as secrets; the library redacts several of these values in debug output, but application logging should still avoid them.

## Error Model

Connection failures are categorized as server parsing, DNS, authentication, authorization, timeout, TLS, I/O, maximum reconnects, or configuration errors. Publish, subscribe, request, flush, drain, and server-pool operations expose operation-specific error kinds so callers can distinguish invalid input from transport failure.

A `NO_RESPONDERS` status is converted into a request error rather than returned as a normal application response. A slow subscription produces an event and drops messages that cannot fit in the bounded subscriber channel. A malformed wire operation produces an input error and allows the connection lifecycle to apply its normal disconnect and reconnect handling.

## Testing And Compatibility Characteristics

The supplied components include focused tests for:

- NATS operation parsing and serialization.
- Header validation, legacy and current Serde formats, and wire-length accounting.
- Subject and server-address validation.
- TLS name selection and discovered-server behavior.
- Reconnect backoff and server-pool state preservation.
- Request multiplexer pruning and capacity reduction.
- RFC 3339 and nanosecond datetime compatibility across backends.
- Service error-header precedence and endpoint response behavior.

These tests show that Nats Core is designed for protocol safety, deterministic error classification, reconnect resilience, and compatibility with NATS server cluster discovery. JetStream and service consumers should therefore treat the shared `Client` lifecycle, payload limits, request timeout behavior, and graceful-drain semantics as foundational module contracts.
