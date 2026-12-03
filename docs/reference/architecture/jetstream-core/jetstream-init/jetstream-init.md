# Jetstream Init

## Overview

The Jetstream Init module is the top-level construction layer for the Rust JetStream API exposed by the `async_nats` library. It turns an established NATS `Client` into a JetStream `Context`, which is the entry point for stream management, publishing, consumer management, key-value storage, and object storage.

This module is intentionally small. It does not implement stream persistence or message delivery itself. Instead, it assembles and exposes the JetStream subsystems and provides three context-construction strategies:

- `new` uses the default JetStream API prefix.
- `with_domain` targets a named JetStream domain.
- `with_prefix` targets an explicitly supplied API prefix.

The implementation is provided by the upstream [JetStream module source](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/mod.rs) from the NATS Rust client. In this repository, the corresponding upstream `async_nats` dependency is consumed through the NATS Rust Client integration.

## Role In The System

Jetstream Init sits between the general NATS client and the specialized JetStream APIs. Callers first establish a `Client`, then select an initialization function. The returned `Context` carries the client and API addressing configuration used by the rest of JetStream.

```mermaid
flowchart LR
    Client["NATS Client"] --> Init["Jetstream Init"]
    Init --> Context["JetStream Context"]
    Context --> Streams["Streams"]
    Context --> Consumers["Consumers"]
    Context --> Messages["Messages and Publishing"]
    Context --> KeyValue["Key Value Store"]
    Context --> ObjectStore["Object Store"]
```

The context exposes the following functional areas through the modules assembled by Jetstream Init:

- **Streams** retain messages and define subjects, retention, storage, replication, and stream operations.
- **Consumers** track delivery state and support push, pull, ordered, acknowledgement, and batch-oriented consumption patterns.
- **Messages and Publishing** provide message construction, publish acknowledgements, acknowledgement operations, and publish expectations.
- **Key Value Store** provides bucket creation, revisions, history, conditional updates, deletion, purging, and watches when the `kv` feature is enabled.
- **Object Store** provides object metadata, upload, download, listing, links, sealing, and watches when the `object-store` feature is enabled.

## Public API

### `new`

```rust
pub fn new(client: Client) -> Context
```

`new` constructs a `Context` with the default JetStream API prefix. It is the normal choice when the NATS server exposes JetStream through its standard API namespace.

The function delegates directly to `Context::new`, so context construction remains centralized in the context subsystem rather than duplicated in this module.

### `with_domain`

```rust
pub fn with_domain<T: AsRef<str>>(client: Client, domain: T) -> Context
```

`with_domain` constructs a context for a named JetStream domain. The generic `T: AsRef<str>` parameter allows callers to pass common string-like values without first converting them to an owned `String`.

Domain selection is useful when JetStream services are separated by domain. The domain is interpreted by the context implementation, which derives the appropriate API subject namespace.

### `with_prefix`

```rust
pub fn with_prefix(client: Client, prefix: &str) -> Context
```

`with_prefix` constructs a context using an explicit JetStream API prefix. This is the most direct addressing option and supports deployments whose API subjects do not use the default prefix.

The upstream documentation identifies `$JS.API` as the default prefix and demonstrates a custom prefix such as `JS.acc@hub.API`. The caller is responsible for supplying a prefix that matches the server-side JetStream configuration.

## Initialization Flow

All three public functions produce the same high-level result: a configured `Context`. They differ only in how the context determines the JetStream API namespace.

```mermaid
flowchart TD
    Start["Start With Connected NATS Client"] --> Choice{{"Select Context Addressing"}}
    Choice --> Default["Call new"]
    Choice --> Domain["Call with_domain"]
    Choice --> Prefix["Call with_prefix"]
    Default --> DefaultContext["Context With Default API Prefix"]
    Domain --> DomainContext["Context With JetStream Domain"]
    Prefix --> PrefixContext["Context With Explicit API Prefix"]
    DefaultContext --> Ready["Use JetStream Operations"]
    DomainContext --> Ready
    PrefixContext --> Ready
```

A context does not replace the underlying NATS connection. The caller must create or obtain a connected `Client` before invoking Jetstream Init. Subsequent operations use the returned context to send JetStream API requests and publish or consume messages.

## Typical Usage

The following example uses the default API namespace, creates or retrieves a stream, publishes a message, creates a pull consumer, and acknowledges received messages. The stream and consumer operations belong to the adjacent JetStream subsystems; Jetstream Init is responsible for producing the context used to reach them.

```rust
use futures_util::StreamExt;
use futures_util::TryStreamExt;

#[tokio::main]
async fn main() -> Result<(), async_nats::Error> {
    let client = async_nats::connect("localhost:4222").await?;
    let jetstream = async_nats::jetstream::new(client);

    let stream = jetstream
        .get_or_create_stream(async_nats::jetstream::stream::Config {
            name: "events".to_string(),
            max_messages: 10_000,
            ..Default::default()
        })
        .await?;

    jetstream.publish("events", "data".into()).await?;

    let consumer = stream
        .get_or_create_consumer(
            "consumer",
            async_nats::jetstream::consumer::pull::Config {
                durable_name: Some("consumer".to_string()),
                ..Default::default()
            },
        )
        .await?;

    let mut messages = consumer.messages().await?.take(100);
    while let Ok(Some(message)) = messages.try_next().await {
        message.ack().await?;
    }

    Ok(())
}
```

For a domain-specific deployment, replace the initialization call with the domain variant:

```rust
let jetstream = async_nats::jetstream::with_domain(client, "hub");
```

For a deployment with a custom API subject prefix, use the explicit prefix variant:

```rust
let jetstream = async_nats::jetstream::with_prefix(client, "JS.acc@hub.API");
```

## Component Relationships

The module re-exports `Context` and `ContextBuilder`, along with the JetStream `Error`, `ErrorCode`, `AckKind`, and `Message` types. It also declares the subsystem modules that make up the public JetStream surface.

```mermaid
classDiagram
    class Client {
        NATS connection
    }
    class JetstreamInit {
        new(client) Context
        with_domain(client, domain) Context
        with_prefix(client, prefix) Context
    }
    class Context {
        API addressing
        stream operations
        consumer operations
        publish operations
    }
    class ContextBuilder {
        configure context
    }
    class Stream {
        configure retention and storage
    }
    class Consumer {
        receive and acknowledge messages
    }
    class Message {
        payload and acknowledgement
    }
    Client --> JetstreamInit : supplies
    JetstreamInit --> Context : creates
    JetstreamInit --> ContextBuilder : re-exports
    Context --> Stream : manages
    Context --> Consumer : manages
    Consumer --> Message : delivers
```

The principal relationship is one-way: Jetstream Init creates the context, while the context coordinates the operational modules. Consumers and streams should not be initialized independently when a caller needs JetStream API addressing, because their operations are scoped by the context.

## API Addressing Modes

### Default Prefix

`new` delegates to `Context::new`. The upstream module documents `$JS.API` as the default JetStream API prefix. This mode is appropriate for a standard, single-domain JetStream deployment.

### Named Domain

`with_domain` delegates to `Context::with_domain`. A domain allows the same NATS connection to address a particular JetStream service boundary. The domain-aware context is responsible for composing the corresponding API subjects.

### Explicit Prefix

`with_prefix` delegates to `Context::with_prefix`. This mode gives the caller direct control over the API prefix and is useful for account, hub, or deployment layouts that require a non-default subject namespace.

```mermaid
flowchart TD
    Addressing["Context Addressing"] --> Standard["Standard Server"]
    Addressing --> Named["Named JetStream Domain"]
    Addressing --> Custom["Custom API Prefix"]
    Standard --> StandardApi["Default JetStream API Subjects"]
    Named --> DomainApi["Domain-Resolved API Subjects"]
    Custom --> CustomApi["Caller-Supplied API Subjects"]
    StandardApi --> Operations["Stream, Consumer, Publish, KV, and Object Operations"]
    DomainApi --> Operations
    CustomApi --> Operations
```

## Module Assembly And Feature Gates

Jetstream Init declares the core JetStream modules and conditionally exposes optional storage APIs:

- `account`, `consumer`, `context`, `message`, `publish`, `response`, and `stream` are part of the core module surface.
- `kv` is compiled only when the `kv` feature is enabled.
- `object_store` is compiled only when the `object-store` feature is enabled.

The feature gates are applied at the module boundary. This keeps optional storage functionality out of builds that do not request it while preserving the same context-construction functions for core JetStream usage.

```mermaid
flowchart LR
    Jetstream["JetStream Module"] --> Core["Core APIs"]
    Jetstream --> KvGate{{"kv Feature Enabled?"}}
    Jetstream --> ObjectGate{{"object-store Feature Enabled?"}}
    Core --> CoreModules["Context, Streams, Consumers, Messages, Publish, Response"]
    KvGate -->|"Yes"| Kv["Key Value API"]
    KvGate -->|"No"| NoKv["Key Value API Omitted"]
    ObjectGate -->|"Yes"| Objects["Object Store API"]
    ObjectGate -->|"No"| NoObjects["Object Store API Omitted"]
```

## Name Validation

The module contains a crate-private `is_valid_name` helper used to validate names that can become part of JetStream API subjects. A valid name must:

- Be non-empty.
- Contain no ASCII whitespace.
- Contain no period (`.`).
- Contain no single-token wildcard (`*`).
- Contain no multi-token wildcard (`>`).

This restriction protects subject construction for values such as stream and consumer names. The helper is not part of the public API, so callers generally encounter its effects through validation performed by higher-level JetStream operations.

The source tests confirm that ordinary names are accepted and that empty names, whitespace, periods, and wildcard characters are rejected.

```mermaid
flowchart TD
    Name["Candidate JetStream Name"] --> NonEmpty{{"Non-Empty?"}}
    NonEmpty -->|"No"| Invalid["Reject Name"]
    NonEmpty -->|"Yes"| SafeChars{{"No Whitespace, Period, or Wildcard?"}}
    SafeChars -->|"No"| Invalid
    SafeChars -->|"Yes"| Valid["Accept Name"]
```

## Error And Ownership Behavior

The initialization functions return a `Context` directly rather than a `Result`. Creating the context only stores the supplied client and addressing configuration; network failures occur later when the context performs an operation such as stream discovery, publishing, or consumer creation.

The `Client` is passed by value into each constructor, matching the ownership model used by the Rust NATS client. The resulting context retains the client needed for subsequent asynchronous requests. Callers should therefore create or clone the client according to the ownership and sharing pattern required by their application.

Operational failures are surfaced by the asynchronous JetStream methods and use the JetStream error types re-exported from this module. Initialization itself does not verify that a domain or prefix is reachable.

## Data And Control Flow

```mermaid
sequenceDiagram
    participant App as Application
    participant Client as NATS Client
    participant Init as Jetstream Init
    participant Context as JetStream Context
    participant Server as NATS JetStream Server
    App->>Client: Connect to NATS
    Client-->>App: Connected Client
    App->>Init: Call new, with_domain, or with_prefix
    Init->>Context: Construct configured context
    Context-->>App: Return Context
    App->>Context: Request stream or publish message
    Context->>Server: Send JetStream API request
    Server-->>Context: Return response or message status
    Context-->>App: Return result
```

## Operational Guidance

- Use `new` unless the server deployment explicitly requires a domain or custom prefix.
- Use `with_domain` when the application must target a named JetStream domain rather than the default service.
- Use `with_prefix` when the complete API subject prefix is already known and must be preserved exactly.
- Keep one appropriately configured context with the application components that share the same JetStream namespace.
- Treat the context as an addressing and coordination object, not as a replacement for the NATS client connection.
- Enable `kv` or `object-store` only when the application needs those optional APIs.
- Allow asynchronous operational calls to report server, authorization, timeout, and protocol errors rather than assuming context creation validates connectivity.

## Scope And Source Boundaries

Jetstream Init documents the construction and assembly boundary only. Detailed stream configuration, consumer delivery semantics, message acknowledgement behavior, key-value revision rules, and object-store operations are implemented by the sibling JetStream modules assembled here.

The implementation source and its runnable examples are available in the verified [upstream `async_nats::jetstream` source file](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/mod.rs).