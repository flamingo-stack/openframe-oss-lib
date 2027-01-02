# Jetstream Init

Jetstream Init is the public entry point for creating an asynchronous NATS JetStream context. It provides three constructor functions that turn an existing NATS client into a configured `Context`:

- `new` creates a context using the default JetStream API configuration.
- `with_domain` creates a context for a named JetStream domain.
- `with_prefix` creates a context using an explicit JetStream API subject prefix.

The module is intentionally small. It does not implement stream storage, message delivery, consumer behavior, or persistence itself. Instead, it selects the appropriate [`Context`](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/context.rs) constructor and returns the configured object used by the rest of the JetStream API.

## Module Scope

Jetstream Init lives in the `async_nats::jetstream` namespace of the NATS Rust client. Its source file declares the JetStream submodules, re-exports common public types, and exposes the context constructors documented here.

The module is consumed by clients such as OpenFrame through the `async_nats` library. In this repository, the relevant upstream artifact is `async_nats` from the NATS Rust Client, pinned at version `0.53.1` for the Cargo dependency edge recorded by the repository ecosystem metadata.

## Architecture Overview

Jetstream Init is a façade over `Context`. The NATS `Client` is supplied by the caller, while the selected constructor determines how JetStream management and publish requests are addressed.

```mermaid
flowchart LR
    Client["NATS Client"] --> Init["Jetstream Init"]
    Init --> DefaultContext["Default Context"]
    Init --> DomainContext["Domain Context"]
    Init --> PrefixContext["Prefixed Context"]
    DefaultContext --> JetStreamApi["JetStream Context API"]
    DomainContext --> JetStreamApi
    PrefixContext --> JetStreamApi
    JetStreamApi --> Streams["Streams and Consumers"]
    JetStreamApi --> Messages["Messages and Publishing"]
    JetStreamApi --> KeyValue["Key Value Store"]
    JetStreamApi --> ObjectStore["Object Store"]
```

The storage-oriented branches are exposed by the broader JetStream module when their corresponding crate features are enabled. Jetstream Init only establishes the context through which those capabilities are accessed.

## Public API

### `new`

```rust
pub fn new(client: Client) -> Context
```

`new` creates a JetStream `Context` from a connected NATS `Client` using the default context configuration. The function is the normal starting point when the application uses the server's default JetStream API subject namespace.

Use this constructor when:

- the client is already connected to the intended NATS server or cluster;
- the application does not need a custom JetStream domain; and
- the application does not need a custom API prefix.

Example:

```rust
let client = async_nats::connect("localhost:4222").await?;
let jetstream = async_nats::jetstream::new(client);

jetstream.publish("events", "payload".into()).await?;
```

The returned context can then be used for operations such as publishing messages, creating streams, and obtaining consumers. Those operations belong to the context and its child APIs rather than to Jetstream Init.

### `with_domain`

```rust
pub fn with_domain<T: AsRef<str>>(client: Client, domain: T) -> Context
```

`with_domain` creates a context associated with a named JetStream domain. The generic `T: AsRef<str>` parameter allows callers to provide any string-like value that can be viewed as a string slice.

Example:

```rust
let client = async_nats::connect("localhost:4222").await?;
let jetstream = async_nats::jetstream::with_domain(client, "hub");

jetstream.publish("events", "payload".into()).await?;
```

Domain selection is useful when the NATS deployment exposes JetStream through a domain-specific API namespace. The function delegates domain handling to `Context::with_domain`; callers do not need to assemble JetStream subjects manually.

### `with_prefix`

```rust
pub fn with_prefix(client: Client, prefix: &str) -> Context
```

`with_prefix` creates a context with an explicit JetStream API subject prefix. The module documentation identifies `$JS.API` as the default prefix and demonstrates a custom prefix for a domain-aware deployment.

Example:

```rust
let client = async_nats::connect("localhost:4222").await?;
let jetstream = async_nats::jetstream::with_prefix(client, "JS.acc@hub.API");

jetstream.publish("events", "payload".into()).await?;
```

Use this constructor when the deployment's API subjects do not use the default prefix or when the application must explicitly select the account and domain portion of the JetStream subject namespace.

## Constructor Selection

The constructors differ only in how the returned context is initialized. All three accept an existing NATS client and return the same `Context` type.

| Constructor | Configuration source | Typical use |
|---|---|---|
| `new(client)` | Default JetStream context settings | Standard JetStream deployment |
| `with_domain(client, domain)` | Named JetStream domain | Domain-routed JetStream deployment |
| `with_prefix(client, prefix)` | Explicit API subject prefix | Custom or account-qualified API namespace |

The choice is made once when the context is created. Subsequent stream, consumer, publish, key-value, or object-store operations use the returned context.

## Initialization Flow

```mermaid
flowchart TD
    Start["Connected NATS Client"] --> Choice{{"Select Initialization Mode"}}
    Choice -->|"Default"| New["Call new"]
    Choice -->|"Domain"| Domain["Call with_domain"]
    Choice -->|"Prefix"| Prefix["Call with_prefix"]
    New --> ContextNew["Context::new"]
    Domain --> ContextDomain["Context::with_domain"]
    Prefix --> ContextPrefix["Context::with_prefix"]
    ContextNew --> Ready["Configured JetStream Context"]
    ContextDomain --> Ready
    ContextPrefix --> Ready
    Ready --> Operations["JetStream Operations"]
```

At a high level, initialization follows these steps:

1. The caller establishes a NATS connection and obtains a `Client`.
2. The caller selects the constructor matching the deployment's API routing requirements.
3. Jetstream Init delegates construction to the corresponding `Context` implementation.
4. The caller uses the returned context for JetStream operations.

No asynchronous work is performed by the three constructor functions themselves. The examples connect asynchronously before invoking a constructor; operations that communicate with the server are performed afterward through the returned context.

## Component Interaction

The public functions are thin delegation points. Their relationships can be summarized as follows:

```mermaid
sequenceDiagram
    participant App as Application
    participant Client as NATS Client
    participant Init as Jetstream Init
    participant Context as JetStream Context
    participant Server as NATS Server

    App->>Client: Connect asynchronously
    Client-->>App: Connected Client
    App->>Init: Select constructor
    Init->>Context: Create configured context
    Context-->>Init: Return Context
    Init-->>App: Return JetStream Context
    App->>Context: Publish or manage resources
    Context->>Server: Send JetStream API request
    Server-->>Context: Return response
    Context-->>App: Return operation result
```

This separation keeps connection management, context initialization, and JetStream operations distinct:

- The application or connection layer owns creation of the NATS client.
- Jetstream Init selects the context configuration.
- `Context` owns the operational JetStream API.
- The NATS server executes the requested JetStream operation and returns its response.

## Relationship to JetStream Capabilities

The context returned by Jetstream Init is the common access point for the capabilities exposed by the surrounding JetStream module:

- **Streams** retain and organize messages.
- **Consumers** define delivery behavior for retained messages.
- **Publishing** sends messages to JetStream subjects and returns publish acknowledgements.
- **Messages** provide payload, metadata, and acknowledgement operations.
- **Key-value storage** provides bucket-oriented state operations when the `kv` feature is enabled.
- **Object storage** provides bucket-oriented object operations when the `object-store` feature is enabled.

Jetstream Init does not duplicate these APIs. It supplies the context needed to reach them, which keeps initialization concerns separate from stream, consumer, message, and storage behavior.

## Validation and Internal Support

The source module also contains the internal `is_valid_name` helper. It validates names used in JetStream API configuration by rejecting:

- empty names;
- ASCII whitespace;
- `.`;
- `*`; and
- `>`.

These restrictions protect names that may be incorporated into NATS subjects used for permission-sensitive JetStream API requests. The helper is crate-private, so it is an implementation safeguard rather than part of the public Jetstream Init API.

The source tests verify representative valid and invalid names, including names containing spaces, subject wildcards, dots, and empty strings.

## Error and Lifecycle Considerations

The constructors return `Context` directly rather than a `Result`. This reflects their role as local configuration wrappers: they store the client and context routing settings without performing a server request.

Errors arise later when the returned context communicates with NATS. For example, publishing, creating a stream, or obtaining a consumer is asynchronous and can fail because of connection, authorization, subject-routing, or server-side JetStream conditions. Callers should handle those operation results at the point where they invoke the context API.

The caller should also retain the NATS client or the returned context for as long as JetStream operations are needed. Dropping the underlying client ends the connection resources used by the context.

## Usage Pattern

A minimal application pattern is:

```rust
use async_nats::jetstream;

#[tokio::main]
async fn main() -> Result<(), async_nats::Error> {
    let client = async_nats::connect("localhost:4222").await?;
    let context = jetstream::new(client);

    context.publish("events", "payload".into()).await?;
    Ok(())
}
```

For a domain-specific deployment:

```rust
let client = async_nats::connect("localhost:4222").await?;
let context = async_nats::jetstream::with_domain(client, "hub");
```

For an explicitly routed API namespace:

```rust
let client = async_nats::connect("localhost:4222").await?;
let context = async_nats::jetstream::with_prefix(client, "JS.acc@hub.API");
```

The selected constructor should match the NATS and JetStream server configuration. A context created with the wrong domain or prefix may direct requests to an API subject namespace that is not served by the intended JetStream instance.

## Source Reference

The documented implementation is maintained in the NATS Rust Client repository:

- [JetStream module source](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/mod.rs)

The source file defines `new`, `with_domain`, and `with_prefix`, re-exports `Context`, `ContextBuilder`, `Error`, `ErrorCode`, `AckKind`, and `Message`, and declares the surrounding JetStream submodules.
