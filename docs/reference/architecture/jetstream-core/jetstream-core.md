# Jetstream Core

Jetstream Core is the Rust-based JetStream client layer located at `nats.rs/async-nats/src/jetstream`. It provides the typed APIs and supporting models required to connect OpenFrame clients to NATS JetStream for stream management, message publishing, consumer delivery, account inspection, key-value storage, and object storage.

The module contains 264 components and is consumed through the `async_nats` library. It coordinates JetStream requests and responses but delegates transport to the underlying NATS client and persistence, replication, retention, and delivery behavior to the JetStream server.

## Purpose

Jetstream Core provides:

- JetStream context initialization and API request orchestration.
- Stream configuration, inspection, retention, reads, purges, and consumer management.
- Pull-based and push-based consumer delivery.
- Message publishing, metadata handling, and acknowledgments.
- Account limits, usage, request statistics, and storage-tier models.
- Key-value bucket operations and status reporting.
- Object-store operations for chunked binary content.
- Shared response envelopes and publish acknowledgment models.

## Architecture Overview

```mermaid
flowchart TD
    Client["OpenFrame Client"] --> Init["Jetstream Init"]
    Init --> Context["Jetstream Context"]
    Context --> Stream["Jetstream Stream"]
    Context --> Consumer["Jetstream Consumer Core"]
    Context --> Account["Jetstream Account"]
    Context --> Kv["Jetstream Kv Core"]
    Context --> ObjectStore["Jetstream Object Store"]
    Context --> Publish["Jetstream Publish"]
    Context --> Response["Jetstream Response"]
    Stream --> Message["Jetstream Message"]
    Consumer --> Pull["Jetstream Consumer Pull"]
    Consumer --> Push["Jetstream Consumer Push"]
    Pull --> Message
    Push --> Message
    Kv --> KvBucket["Jetstream Kv Bucket"]
    Context --> Server["NATS JetStream Server"]
```

`Jetstream Context` is the central gateway. It routes requests to the JetStream API and exposes handles for streams, consumers, account information, key-value buckets, and object-store buckets. `Jetstream Stream` and `Jetstream Consumer Core` provide the primary resource-management APIs, while the pull and push modules implement delivery-specific behavior.

## Data and Delivery Flow

```mermaid
sequenceDiagram
    participant App as OpenFrame Client
    participant Ctx as Jetstream Context
    participant Stream as Jetstream Stream
    participant Consumer as Consumer Core
    participant Delivery as Pull or Push Consumer
    participant Server as JetStream Server
    App->>Ctx: Create or access JetStream resource
    Ctx->>Server: Send typed API request
    Server-->>Ctx: Return response envelope
    Ctx-->>App: Return resource handle or metadata
    App->>Consumer: Configure consumer delivery
    Consumer->>Delivery: Select pull or push behavior
    Delivery->>Server: Request or receive messages
    Server-->>Delivery: Deliver JetStream messages
    Delivery-->>App: Expose message and acknowledgment operations
```

## Core Components

### Jetstream Init

Creates a configured JetStream context from an existing NATS client. It supports the default API prefix, named domains, and explicit API prefixes.

### Jetstream Context

Acts as the operational gateway for JetStream. It manages API subjects, request serialization, response decoding, publishing, validation, timeouts, and access to streams, consumers, account data, key-value buckets, and object stores.

### Jetstream Stream

Models named JetStream streams and their configuration and state. It supports stream lifecycle operations, direct message reads, purges, deletions, replication-related metadata, and consumer management.

### Jetstream Consumer Core

Defines the shared consumer model, configuration, lifecycle operations, delivery policies, acknowledgment policies, replay policies, consumer information, and sequence metadata used by both pull and push consumers.

### Jetstream Consumer Pull

Implements explicit pull-based consumption. It supports streaming pulls, bounded fetches, batches, batch sequences, expiration handling, idle heartbeats, and ordered-consumer recovery.

### Jetstream Consumer Push

Implements delivery-subject-based consumption. It subscribes to push delivery subjects, filters protocol control messages, exposes application messages, and recovers ordered consumers after delivery gaps or connection loss.

### Jetstream Message

Wraps core NATS messages with JetStream metadata and delivery controls. It provides publish-message builders, stream expectations, deduplication identifiers, delivery acknowledgments, and acknowledgment reply parsing.

### Jetstream Publish

Defines the publish acknowledgment returned after a message is stored by JetStream, including stream identity, sequence information, duplicate status, and optional server metadata.

### Jetstream Response

Provides the generic response envelope used to represent either a successfully decoded JetStream payload or a structured JetStream error.

### Jetstream Account

Models account-level limits, usage, request statistics, and named storage tiers returned by the JetStream API.

### Jetstream Kv Core

Provides bucket-oriented key-value operations implemented on top of JetStream streams, including reads, writes, deletes, purges, revision checks, history, key enumeration, and watches.

### Jetstream Kv Bucket

Provides a read-only status projection for a key-value bucket, including its name, stored-value count, history configuration, and retention age.

### Jetstream Object Store

Provides asynchronous object storage backed by JetStream. It handles chunked publishing, metadata, digest verification, listing, watching, linking, updating, deletion, and bucket sealing.

## Component Documentation References

Refer to the core component documentation for detailed APIs and behavior:

- **Jetstream Init**
- **Jetstream Context**
- **Jetstream Stream**
- **Jetstream Consumer Core**
- **Jetstream Consumer Pull**
- **Jetstream Consumer Push**
- **Jetstream Message**
- **Jetstream Publish**
- **Jetstream Response**
- **Jetstream Account**
- **Jetstream Kv Core**
- **Jetstream Kv Bucket**
- **Jetstream Object Store**

These components collectively form the JetStream integration surface used by OpenFrame clients through the `async_nats` dependency.