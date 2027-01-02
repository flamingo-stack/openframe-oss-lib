# Jetstream Kv Core

## Introduction

The Jetstream Kv Core module provides the asynchronous Rust API for a key-value store built on NATS JetStream. It presents bucket-oriented operations such as create, read, update, delete, purge, revision lookup, key enumeration, history replay, and change watching while storing the underlying records as JetStream stream messages.

The module is implemented in the `async_nats` artifact from the `flamingo-stack/nats.rs` repository and is consumed at runtime by OpenFrame clients through the repository's NATS integration. The implementation documented here is based on the source file [`async-nats/src/jetstream/kv/mod.rs`](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/kv/mod.rs).

Jetstream Kv Core is deliberately layered over the broader JetStream APIs. A key-value bucket is represented by a JetStream stream, values are published to subjects derived from the bucket prefix and key, and reads or subscriptions are implemented with direct stream access and ordered push consumers.

## Responsibilities

Jetstream Kv Core is responsible for:

- Defining bucket configuration through `Config`.
- Representing a bucket handle through `Store`.
- Validating bucket and key names before publishing or querying.
- Encoding writes, deletes, and purges as JetStream messages and operation metadata.
- Enforcing optimistic concurrency with expected-last-subject revisions.
- Reading the latest value or a specific stream revision.
- Exposing historical entries and current key names as asynchronous streams.
- Creating watches for one key, multiple keys, all keys, or a specified starting revision.
- Translating JetStream, consumer, publish, timeout, and validation failures into key-value-specific error types.

The module does not provide a separate database engine. Persistence, replication, retention, message sequencing, and consumer delivery are delegated to JetStream.

## Architecture Overview

```mermaid
flowchart TD
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Store["Key Value Store"]
    Store --> Stream["JetStream Stream"]
    Store --> Publish["Publish And Acknowledge"]
    Store --> Direct["Direct Or Raw Stream Reads"]
    Store --> Consumers["Ordered Push Consumers"]
    Publish --> Stream
    Direct --> Stream
    Consumers --> Stream
    Stream --> Entries["Entry Values And Operation Markers"]
    Consumers --> Watches["Watch, History, And Keys Streams"]
```

### Component Boundaries

| Component | Role in Jetstream Kv Core |
| --- | --- |
| `Config` | Describes bucket name, history, retention, storage, replication, placement, mirroring, and optional TTL behavior. |
| `Store` | Holds the bucket identity, subject prefixes, associated JetStream stream, and the public operation methods. |
| `Operation` | Classifies a record as `Put`, `Delete`, or `Purge`. |
| `Entry` | Carries a bucket key, value bytes, stream revision, timestamp, operation, pending distance, and current-state marker. |
| `Watch` | Asynchronously yields entries as key changes arrive. |
| `History` | Replays past records for a key and terminates after the consumer has delivered the available history. |
| `Keys` | Adapts `History` to yield only currently represented keys, skipping delete and purge markers. |
| Error aliases | Preserve operation-specific error categories while reusing common update and watch behavior. |

## Relationship to JetStream Modules

Jetstream Kv Core relies on the surrounding JetStream modules shown in the module tree:

- The JetStream context creates, retrieves, updates, and deletes key-value buckets and supplies publishing facilities.
- The stream layer supplies stream metadata, direct reads, raw message reads, subject filtering, rollups, storage configuration, and stream errors.
- The consumer layer supplies ordered push consumers, delivery policies, consumer metadata, idle heartbeats, and message streams.
- The message layer supplies stream message metadata, payloads, headers, timestamps, and stream sequence numbers.
- The key-value bucket layer supplies server-facing bucket status information.

These modules are dependencies of the implementation, not duplicated abstractions. For example, `Store::watch` configures a consumer from the consumer module rather than implementing subscription delivery independently.

## Data Model

### Bucket Configuration

`Config` contains the values used when a bucket is created or updated:

- `bucket`: The bucket name.
- `description`: Human-readable description.
- `max_value_size`: Maximum size of an individual value.
- `history`: Maximum number of historical values retained per key.
- `max_age`: Maximum age for bucket entries.
- `max_bytes`: Total bucket size limit before the stream discard policy applies.
- `storage`: File or memory storage selection.
- `num_replicas`: Number of replicas for clustered storage.
- `republish`: Optional republishing configuration.
- `mirror` and `sources`: Mirror and source stream configuration.
- `mirror_direct`: Whether direct API access is allowed for mirrors.
- `compression`, when enabled: Stream compression support for compatible servers.
- `placement`: Cluster and tag placement constraints.
- `limit_markers`, when enabled: Per-message TTL support for values and delete markers.

The module declares a maximum supported history of `64` entries. Bucket and key names are validated using regular expressions. Bucket names may contain letters, digits, underscores, and hyphens. Keys may contain letters, digits, hyphens, slashes, underscores, equals signs, and periods, but may not be empty or start or end with a period.

### Store Handle

`Store` is a cloneable handle containing:

- `name`: The bucket name.
- `stream_name`: The associated JetStream stream name.
- `prefix`: The subject prefix used for reads and watches.
- `put_prefix`: An optional subject prefix used for writes.
- `use_jetstream_prefix`: Whether the JetStream context prefix is included when publishing.
- `stream`: The associated JetStream `Stream` handle and context.

The distinction between `prefix` and `put_prefix` allows the store to read from the canonical bucket subject while applying a configured write prefix when publishing values.

### Entry and Operation

Each `Entry` contains the value and its stream metadata:

| Field | Meaning |
| --- | --- |
| `bucket` | Bucket containing the record. |
| `key` | Key derived from the message subject. |
| `value` | Raw value bytes, or an empty payload for delete and purge markers. |
| `revision` | JetStream stream sequence for the record. |
| `delta` | Number of messages pending behind the delivered message. |
| `created` | Publication timestamp. |
| `operation` | `Put`, `Delete`, or `Purge`. |
| `seen_current` | Whether a watch or history stream has passed its initial backlog. |

Operation metadata is read from the `KV-Operation` header. A missing operation header is interpreted as `Put` for ordinary messages. JetStream marker reasons are also recognized: `MaxAge` and `Purge` map to `Purge`, while `Remove` maps to `Delete`.

## Subject and Revision Model

A key is stored as a message on a subject formed from the bucket's key prefix and the key. The write path may additionally prepend the JetStream context prefix and use `put_prefix` when configured. Reads use the store's canonical `prefix`.

```mermaid
flowchart LR
    Key["Logical Key"] --> Prefix["Bucket Subject Prefix"]
    Prefix --> Subject["Key Subject"]
    Value["Value Bytes"] --> Message["JetStream Message"]
    Subject --> Message
    Message --> Sequence["Stream Sequence Revision"]
    Message --> Headers["Operation And Concurrency Headers"]
```

Every successful put, update, delete, and purge is represented by a stream sequence. An update or conditional delete or purge can include `NATS_EXPECTED_LAST_SUBJECT_SEQUENCE`; JetStream accepts the operation only when the supplied revision is still the latest revision for that subject. A mismatched revision becomes `UpdateErrorKind::WrongLastRevision`.

## Write Operations

### Put

`Store::put` validates the key, constructs the write subject, publishes the value, waits for the publish acknowledgement, and returns the resulting stream sequence. It always creates a new revision, whether the key is new or already exists.

### Create

`Store::create` is an insert-if-absent operation. Internally it first attempts an update with an expected revision of zero. If a previous delete or purge marker is found, the method may reuse that marker's revision to recreate the key. If a live value exists, it returns `CreateErrorKind::AlreadyExists`.

`Store::create_with_ttl` follows the same path and attaches a message TTL to the initial value when the server and bucket configuration support TTL markers.

### Update

`Store::update` requires the caller to provide the latest revision for the key. It publishes the new value with an expected-last-subject sequence header. This provides compare-and-set semantics suitable for concurrent clients:

```rust
let revision = store.put("device.status", bytes::Bytes::from("ready")).await?;
let next_revision = store
    .update("device.status", bytes::Bytes::from("busy"), revision)
    .await?;
```

The operation fails rather than overwriting a newer value when another writer has advanced the subject.

### Delete

`Store::delete` publishes an empty message with the `KV-Operation: DEL` header. Deletion is non-destructive: the delete marker remains in the stream and can appear in history or watches. `delete_expect_revision` adds an optional expected revision for conditional deletion.

### Purge

`Store::purge` publishes an empty message with `KV-Operation: PURGE` and the `NATS_ROLLUP: sub` header. The rollup instructs JetStream to remove prior revisions for that subject while leaving one purge marker in place. Revision-conditional and TTL variants are available through `purge_expect_revision`, `purge_with_ttl`, and `purge_expect_revision_with_ttl`.

```mermaid
flowchart TD
    Start["Write Request"] --> Validate["Validate Key"]
    Validate --> Kind{{"Operation Type"}}
    Kind -->|"Put"| Put["Publish Value"]
    Kind -->|"Create"| Create["Compare With Revision Zero"]
    Kind -->|"Update"| Update["Compare With Expected Revision"]
    Kind -->|"Delete"| Delete["Publish Delete Marker"]
    Kind -->|"Purge"| Purge["Publish Rollup Purge Marker"]
    Put --> Ack["Await Publish Acknowledgement"]
    Create --> Ack
    Update --> Ack
    Delete --> Ack
    Purge --> Ack
    Ack --> Result["Return Revision Or Success"]
```

## Read Operations

### Status

`Store::status` returns a bucket `Status` containing the bucket name and the stream information held by the store. The current implementation uses the cached stream information rather than polling JetStream for a fresh stream description.

### Entry and Get

`Store::entry` returns the latest `Entry` for a key, including delete and purge markers. `Store::entry_for_revision` retrieves a particular stream revision and verifies that the message subject matches the requested key subject.

When the stream allows direct access, the implementation uses direct stream retrieval. Otherwise, it uses raw message retrieval. A missing message is represented as `Ok(None)`, while invalid keys and other JetStream failures become `EntryError` values.

`Store::get` is a value-oriented wrapper around `entry`: it returns the payload only for `Operation::Put` and returns `None` for missing, deleted, or purged keys.

### History

`Store::history` creates an ordered push consumer filtered to one key subject. It yields all available operations in stream order, including values, delete markers, and purge markers. The `History` stream uses consumer metadata and idle-heartbeat checks to determine when the available history has been fully delivered. This avoids waiting forever when retention or purge behavior removes a message before delivery.

### Keys

`Store::keys` creates a consumer over all bucket subjects with `LastPerSubject` delivery and headers-only messages. It wraps the result in `Keys`, which yields each currently represented key and skips entries whose operation is `Delete` or `Purge`.

## Watch Operations

Watches are asynchronous streams backed by ordered push consumers. The consumer uses an inbox delivery subject and an appropriate `DeliverPolicy`:

| Method | Scope | Delivery policy |
| --- | --- | --- |
| `watch` | One key | New entries only |
| `watch_from_revision` | One key from a stream revision | By start sequence |
| `watch_with_history` | One key and its latest value | Last per subject |
| `watch_many` | Multiple keys | New entries only |
| `watch_many_with_history` | Multiple keys and latest values | Last per subject |
| `watch_all` | All keys | New entries only |
| `watch_all_from_revision` | All keys from a stream revision | By start sequence |

The multi-key methods require the `server_2_10` feature because they use consumers with multiple subject filters. The watch stream tracks whether it has passed the initial backlog through `seen_current`. Each yielded entry also reports the pending count and stream revision.

```mermaid
sequenceDiagram
    participant App as Application
    participant Store as Key Value Store
    participant Consumer as Ordered Consumer
    participant Stream as JetStream Stream
    App->>Store: Create watch with key and delivery policy
    Store->>Consumer: Create inbox-backed consumer
    Consumer->>Stream: Subscribe to filtered subjects
    Stream-->>Consumer: Deliver backlog or new records
    Consumer-->>Store: Ordered message and metadata
    Store-->>App: Entry with operation, revision, and pending count
```

A watch is not a snapshot by itself. `watch` starts with new messages, while history-aware methods intentionally replay the latest state before continuing with subsequent changes. Consumers should inspect `seen_current` when they need to distinguish replayed entries from live updates.

## Error Handling

The module uses typed error aliases so callers can distinguish validation, concurrency, timeout, publish, acknowledgement, consumer, and generic failures.

| Error | Main categories |
| --- | --- |
| `StatusError` | JetStream failure, timeout |
| `CreateError` | Already exists, invalid key, publish, acknowledgement, other |
| `PutError` | Invalid key, publish, acknowledgement |
| `EntryError` | Invalid key, timeout, other |
| `WatchError` | Invalid key, timeout, consumer creation, other |
| `UpdateError` | Invalid key, timeout, wrong last revision, other |
| `WatcherError` | Consumer failure, other |
| `DeleteError` | Alias of `UpdateError` |
| `PurgeError` | Alias of `UpdateError` |
| `HistoryError` | Alias of `WatchError` |

Errors from direct reads, stream operations, publish acknowledgements, and ordered consumers are converted into the module's error categories. In particular, a failed optimistic-concurrency check is surfaced as `WrongLastRevision` rather than being mistaken for a transport failure.

## End-to-End Data Flows

### Conditional Update Flow

```mermaid
flowchart TD
    Caller["Caller Has Revision"] --> Validate["Validate Key"]
    Validate --> Build["Build Subject And Headers"]
    Build --> Publish["Publish Value"]
    Publish --> Check{{"Expected Revision Matches?"}}
    Check -->|"Yes"| Ack["Receive Stream Acknowledgement"]
    Check -->|"No"| Conflict["Return Wrong Last Revision"]
    Ack --> NewRevision["Return New Revision"]
```

### Read and Decode Flow

```mermaid
flowchart TD
    Request["Entry Or Get Request"] --> Validate["Validate Key"]
    Validate --> Access{{"Direct Access Allowed?"}}
    Access -->|"Yes"| DirectRead["Direct Read Latest Or Specific Revision"]
    Access -->|"No"| RawRead["Read Raw Stream Message"]
    DirectRead --> Decode["Decode Operation Header Or Marker Reason"]
    RawRead --> Decode
    Decode --> Match{{"Message Found?"}}
    Match -->|"No"| None["Return None"]
    Match -->|"Yes"| Entry["Build Entry"]
    Entry --> Value{{"Operation Is Put?"}}
    Value -->|"Yes"| Bytes["Return Value Bytes"]
    Value -->|"No"| None
```

### Watch and History Completion

`Watch` remains open for future messages. `History` has a finite replay objective and uses two signals to complete: pending message metadata and consumer information requested after idle heartbeats. This matters when a message disappears because of maximum age or purge before the consumer can deliver it.

## Operational Considerations

- Configure `history` according to the number of revisions required for recovery or auditing; the module's documented maximum is `64`.
- Treat revisions as optimistic-concurrency tokens, not as portable identifiers across buckets.
- Use `get` when delete and purge markers should look like absent values; use `entry` or `history` when operation markers matter.
- Use `purge` only when prior revisions must be removed. Use `delete` when the delete event should remain part of ordinary history.
- Use history-aware watches for consumers that must establish current state before processing live changes.
- Keep keys within the supported subject-safe character set and avoid leading or trailing periods.
- Account for JetStream retention, maximum age, bucket size, replication, and storage settings because those policies determine which revisions remain available.
- Handle timeout and consumer errors in long-running watchers; a watch is backed by a server-side consumer and can fail independently of the original creation request.
- Use feature-gated TTL and multi-subject functionality only with compatible NATS server capabilities.

## Typical Usage Pattern

The following sequence illustrates the intended lifecycle without depending on a particular OpenFrame service:

```rust
let jetstream = async_nats::jetstream::new(client);
let store = jetstream
    .create_key_value(async_nats::jetstream::kv::Config {
        bucket: "device_state".to_string(),
        history: 10,
        ..Default::default()
    })
    .await?;

let revision = store
    .create("device-42.status", bytes::Bytes::from("online"))
    .await?;

let current = store.get("device-42.status").await?;
store
    .update("device-42.status", bytes::Bytes::from("offline"), revision)
    .await?;

let mut changes = store.watch("device-42.status").await?;
```

The JetStream context is responsible for creating or obtaining the bucket. Once a `Store` exists, Jetstream Kv Core handles subject construction, operation headers, revision checks, stream reads, and consumer-backed asynchronous delivery.

## Public API Summary

### Configuration and State

- `Config`
- `Store`
- `Operation`
- `Entry`
- `Status`

### Writes

- `create`
- `create_with_ttl`
- `put`
- `update`
- `delete`
- `delete_expect_revision`
- `purge`
- `purge_with_ttl`
- `purge_expect_revision`
- `purge_expect_revision_with_ttl`

### Reads and Enumeration

- `status`
- `get`
- `entry`
- `entry_for_revision`
- `history`
- `keys`

### Watches

- `watch`
- `watch_from_revision`
- `watch_with_history`
- `watch_many`
- `watch_many_with_history`
- `watch_all`
- `watch_all_from_revision`

## Summary

Jetstream Kv Core turns JetStream streams and consumers into a compact key-value abstraction for asynchronous Rust clients. Its central design is event-oriented: values and lifecycle changes are stream messages, revisions provide concurrency control, delete and purge operations are explicit markers, and watches and history are ordered consumer views. This lets OpenFrame components use durable state, conditional updates, replay, and live change propagation without bypassing the JetStream consistency and retention model.
