# Jetstream Core

Jetstream Core is the shared Rust implementation layer for JetStream in the `async_nats` client. It provides typed APIs for streams, consumers, messages, publishing, key-value buckets, object storage, account usage, and request responses.

The module is located at:

```text
nats.rs/async-nats/src/jetstream
```

It contains 264 components across the JetStream context, stream, consumer, message, storage, and protocol-response layers. OpenFrame clients consume this functionality through the `async_nats` 0.53.1 dependency.

## Purpose

Jetstream Core translates high-level Rust operations into JetStream requests and converts server responses into typed models. It does not provide an independent database or messaging server. Persistence, replication, retention, delivery, and storage are delegated to the NATS JetStream server.

The module supports:

- Creating and configuring JetStream contexts.
- Managing streams, stream state, retention, storage, and consumers.
- Publishing messages and processing publish acknowledgements.
- Fetching messages through pull and push consumers.
- Acknowledging, rejecting, redelivering, and terminating messages.
- Managing JetStream key-value buckets.
- Storing and retrieving chunked objects.
- Inspecting account usage, quotas, requests, and tiers.
- Decoding successful and failed JetStream API responses.

## Architecture Overview

```mermaid
flowchart LR
    Client["NATS Client"] --> Init["Jetstream Init"]
    Init --> Context["JetStream Context"]
    Context --> Stream["Stream Core"]
    Context --> Consumer["Consumer Core"]
    Context --> Message["Message Core"]
    Context --> Kv["Kv Core"]
    Context --> ObjectStore["Object Store Core"]
    Context --> Account["Account Management"]
    Context --> Response["Response Core"]
    Stream --> Server["NATS JetStream Server"]
    Consumer --> Server
    Message --> Server
    Kv --> Server
    ObjectStore --> Server
```

Jetstream Init constructs the context and selects the JetStream API prefix. The context then coordinates resource-specific modules while preserving the configured NATS client, request behavior, acknowledgement policy, and timeout settings.

## Message and Consumer Flow

```mermaid
sequenceDiagram
    participant App as OpenFrame Client
    participant Ctx as JetStream Context
    participant Con as Consumer
    participant Server as JetStream Server
    participant Msg as Message Core

    App->>Ctx: Request or publish operation
    Ctx->>Con: Create or use consumer
    Con->>Server: Send pull request or subscribe to delivery subject
    Server-->>Con: Deliver JetStream message
    Con-->>Msg: Wrap message with delivery context
    Msg-->>App: Expose typed message
    App->>Msg: Acknowledge or reject message
    Msg->>Server: Send acknowledgement command
```

Pull consumers request messages on demand through reply inboxes. Push consumers receive messages on configured delivery subjects. Both use Consumer Core for shared configuration and state, while the pull and push components implement their respective delivery mechanisms.

## Core Components

| Component | Responsibility | Location |
| --- | --- | --- |
| Jetstream Init | Constructs a JetStream context using the default prefix, a domain, or an explicit prefix. | `nats.rs/async-nats/src/jetstream/mod.rs` |
| Jetstream Context | Coordinates JetStream requests, publishing, streams, consumers, key-value buckets, and object stores. | `nats.rs/async-nats/src/jetstream/context.rs` |
| Account Management | Models account usage, quotas, request telemetry, and resource tiers. | `nats.rs/async-nats/src/jetstream/account.rs` |
| Stream Core | Manages stream configuration, state, messages, purging, and attached consumers. | `nats.rs/async-nats/src/jetstream/stream.rs` |
| Consumer Core | Defines consumer configuration, policies, state, progress, and lifecycle operations. | `nats.rs/async-nats/src/jetstream/consumer/mod.rs` |
| Consumer Pull | Implements on-demand fetching, batch operations, asynchronous pull streams, and ordered pull consumers. | `nats.rs/async-nats/src/jetstream/consumer/pull.rs` |
| Consumer Push | Implements delivery-subject subscriptions, queue groups, heartbeats, and ordered push consumers. | `nats.rs/async-nats/src/jetstream/consumer/push.rs` |
| Message Core | Represents delivered messages, publish builders, direct stream reads, and acknowledgement operations. | `nats.rs/async-nats/src/jetstream/message.rs` |
| Publish Core | Represents the server acknowledgement returned after a successful publish. | JetStream publish acknowledgement implementation |
| Response Core | Decodes JetStream request results into successful values or structured errors. | `nats.rs/async-nats/src/jetstream/response.rs` |
| Kv Core | Provides revisioned key-value operations backed by a JetStream stream. | `nats.rs/async-nats/src/jetstream/kv/mod.rs` |
| Kv Bucket | Exposes bucket identity, retained values, history, and expiration metadata. | `nats.rs/async-nats/src/jetstream/kv/bucket.rs` |
| Object Store Core | Stores chunked objects with metadata, listing, watching, linking, and deletion operations. | `nats.rs/async-nats/src/jetstream/object_store/mod.rs` |

## Component Documentation References

Use the following component pages as the detailed documentation for each area:

- **Account Management** — account snapshots, limits, requests, and tiers.
- **Consumer Core** — shared consumer models, policies, aliases, and lifecycle operations.
- **Consumer Pull** — pull requests, asynchronous streams, batching, heartbeats, and ordered consumers.
- **Consumer Push** — delivery subjects, queue subscriptions, protocol control messages, and ordered delivery.
- **Jetstream Context** — context construction, request handling, publishing, and resource coordination.
- **Kv Bucket** — bucket status and stream-backed key-value metadata.
- **Kv Core** — bucket configuration, entries, revisions, watches, keys, deletes, and purges.
- **Message Core** — message delivery context, publish builders, direct reads, and acknowledgements.
- **Jetstream Init** — context construction strategies and top-level JetStream assembly.
- **Object Store Core** — chunked object storage, metadata, downloads, listings, links, and watches.
- **Publish Core** — typed publish acknowledgement data.
- **Response Core** — generic success and error response decoding.
- **Stream Core** — stream configuration, state, message access, purging, and consumer management.

Together, these components form the client-side JetStream layer used by OpenFrame integrations over NATS.