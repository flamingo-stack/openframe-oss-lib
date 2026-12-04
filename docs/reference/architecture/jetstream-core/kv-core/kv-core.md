# Kv Core

The Kv Core module provides the asynchronous key-value API built on NATS JetStream. It is implemented by the `async_nats` artifact from the Flamingo Stack [NATS Rust Client](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/kv/mod.rs) and is used at runtime by OpenFrame clients that need durable, revisioned key-value data.

Kv Core presents a bucket-oriented interface over a JetStream stream. It supports conditional writes, historical revisions, deletion markers, destructive purges, per-entry expiration, key enumeration, and asynchronous change watching. The module does not maintain an independent database: every value and operation is represented by a message in the bucket's JetStream stream.

## Module Scope

Kv Core is the `jetstream::kv` module in the upstream NATS Rust Client. Its public surface is centered on:

- `Config`, which describes bucket limits and storage behavior.
- `Store`, which is the handle used to access a bucket.
- `Entry`, which represents a value or an operation marker at a JetStream revision.
- `Operation`, which distinguishes puts, deletes, and purges.
- `Watch`, `History`, and `Keys`, which expose asynchronous streams over bucket state.
- Error types that classify invalid keys, conflicts, timeouts, publish failures, and consumer failures.

The module tree places Kv Core beside the JetStream context, stream, message, consumer, and bucket components. Kv Core composes those components rather than duplicating their transport and stream-management logic.

## Architecture Overview

A key-value bucket is a JetStream stream with a subject prefix for the bucket. Normal values are published to subjects derived from the bucket prefix and key. Delete and purge operations are also published as messages, but carry operation headers that allow readers to interpret them as state transitions rather than ordinary values.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Store["Kv Store"]
    Store --> Stream["JetStream Stream"]
    Stream --> Broker["NATS JetStream Server"]
    Store --> Consumer["Ordered Consumer"]
    Consumer --> Watchers["Watch, History, and Keys"]
    Stream --> Entry["Entry and Operation"]
```

### Runtime Ownership

The upstream `async_nats` library supplies the implementation. OpenFrame OSS Library publishes and consumes NATS-related artifacts, while the OpenFrame client is the runtime integration point named by the component source header. Kv Core therefore owns the key-value semantics, but relies on shared JetStream infrastructure for:

- Publishing values and waiting for publish acknowledgements.
- Reading messages directly by stream revision or by subject.
- Creating ordered push consumers for watches and history.
- Parsing message metadata such as stream sequence, publish time, and pending count.
- Enforcing expected-last-sequence conditions on concurrent writes.

## Core Data Model

### Config

`Config` describes the bucket that is created or opened through the JetStream context. Its fields include:

| Field | Purpose |
| --- | --- |
| `bucket` | Bucket name. |
| `description` | Human-readable bucket description. |
| `max_value_size` | Maximum size of an individual value. |
| `history` | Number of revisions retained for each key. The implementation also defines a maximum history limit of 64. |
| `max_age` | Maximum age of entries. |
| `max_bytes` | Total bucket size before the stream discard policy applies. |
| `storage` | File or memory storage selection. |
| `num_replicas` | Number of replicas for clustered storage. |
| `republish` | Optional republish configuration for persisted values. |
| `mirror` and `sources` | Mirror and source stream configuration. |
| `mirror_direct` | Whether direct access is permitted for mirrors. |
| `compression` | Compression support when the `server_2_10` feature is enabled. |
| `placement` | Cluster and tag placement rules. |
| `limit_markers` | Optional delete-marker and per-message TTL support when the `server_2_11` feature is enabled. |

Bucket names must contain only letters, digits, underscores, and hyphens. Keys must be non-empty, must not begin or end with a period, and must contain only letters, digits, underscores, hyphens, slashes, equals signs, and periods.

### Store

`Store` is the bucket handle. It records the bucket name, associated stream name, subject prefixes, optional put prefix, whether the JetStream API prefix is included, and the underlying `Stream` handle.

The store delegates transport work to the JetStream context and stream APIs. It also chooses between direct-get APIs and ordinary stream reads based on whether direct access is enabled for the stream.

### Entry

`Entry` is the normalized representation returned by reads and asynchronous streams:

| Field | Meaning |
| --- | --- |
| `bucket` | Bucket containing the entry. |
| `key` | Logical key after removing the bucket subject prefix. |
| `value` | Message payload as `Bytes`. Delete and purge markers have an empty payload. |
| `revision` | Unique JetStream stream sequence for the message. |
| `delta` | Distance from the latest value according to consumer metadata. |
| `created` | Message publication time. |
| `operation` | `Put`, `Delete`, or `Purge`. |
| `seen_current` | Indicates that an initial historical replay has completed and subsequent entries are current changes. |

### Operation

`Operation` is encoded in the `KV-Operation` message header:

- `PUT` represents a stored value.
- `DEL` represents a non-destructive delete marker.
- `PURGE` represents a destructive purge marker.

The reader also maps JetStream marker reasons to operations. `MaxAge` and `Purge` become `Purge`, while `Remove` becomes `Delete`. Messages without an operation header are treated as puts when read through the ordinary message path.

```mermaid
flowchart TD
    Message["JetStream Message"] --> Header{{"Operation Header?"}}
    Header -->|"PUT"| Put["Entry: Put"]
    Header -->|"DEL"| Delete["Entry: Delete"]
    Header -->|"PURGE"| Purge["Entry: Purge"]
    Header -->|"No Header"| Default["Entry: Put"]
    Marker["JetStream Marker Reason"] --> Delete
    Marker --> Purge
```

## Write Operations

### Create

`Store::create` inserts a value only when the key does not currently exist. It first attempts an update against revision zero. If the key already has a value, the expected-revision check fails and the method returns `CreateErrorKind::AlreadyExists`. If the latest entry is a delete or purge marker, the method can reuse the key by updating after that marker.

`create_with_ttl` follows the same flow but attaches a per-entry time-to-live value. TTL behavior depends on server and feature support exposed by the underlying JetStream implementation.

### Put

`Store::put` publishes a new value. A missing key is created, while an existing key receives a new revision. The method validates the key, constructs the subject from the store prefix and key, publishes the payload, waits for the publish acknowledgement, and returns the resulting stream sequence.

A successful put therefore returns the revision that can later be supplied to `update`, `delete_expect_revision`, or `purge_expect_revision`.

### Update

`Store::update` performs an optimistic concurrency check. The caller supplies the revision believed to be the current last revision for the key. Kv Core sends that value through the `NATS_EXPECTED_LAST_SUBJECT_SEQUENCE` header. The server accepts the write only when the expected revision matches.

This makes `update` suitable for compare-and-set workflows:

```rust
let revision = store.put("device-status", bytes::Bytes::from("online")).await?;
let next_revision = store
    .update("device-status", bytes::Bytes::from("offline"), revision)
    .await?;
```

A stale revision produces `UpdateErrorKind::WrongLastRevision`; callers can reread the entry and decide whether to retry or reject the change.

### Delete

`Store::delete` writes a `DEL` marker. It is non-destructive: historical messages remain available according to the bucket history policy. `delete_expect_revision` adds an optional expected-last-revision condition and is the safe form for concurrent writers.

A deleted key is treated as absent by `get`, although `entry`, `history`, and watch streams can still expose the delete marker as an `Entry` with `Operation::Delete`.

### Purge

`Store::purge` writes a `PURGE` marker with a subject rollup. It removes earlier revisions for the key from the effective bucket history while leaving a single purge marker in place. The revision-checked variants provide the same optimistic concurrency behavior as update and delete.

The TTL variants, `purge_with_ttl` and `purge_expect_revision_with_ttl`, apply a lifetime to the purge marker. This allows a marker to remain visible for a controlled period while still limiting its retention.

```mermaid
sequenceDiagram
    participant App as Client
    participant Store as Kv Store
    participant JS as JetStream
    participant Consumer as Ordered Consumer

    App->>Store: put(key, value)
    Store->>JS: Publish value subject
    JS-->>Store: Publish acknowledgement and revision
    Store-->>App: Revision
    App->>Store: update(key, value, revision)
    Store->>JS: Publish with expected last sequence
    JS-->>Store: Accept or reject revision
    Store-->>App: New revision or conflict
    App->>Store: watch(key)
    Store->>Consumer: Create filtered ordered consumer
    Consumer-->>App: Entry stream
```

## Read Operations

### Get and Entry

`Store::get` returns only the payload of the latest `Put` entry. It returns `None` when the key is missing or when its latest operation is delete or purge.

`Store::entry` returns the complete latest `Entry`, including operation, revision, timestamp, and stream metadata. This is the preferred method when callers need to distinguish an absent key from a deleted or purged key.

`Store::entry_for_revision` retrieves a particular historical revision. When direct access is enabled, the implementation uses the direct-get API; otherwise it reads the raw stream message. In both cases it verifies that the message subject matches the requested key subject.

### Status

`Store::status` returns bucket status containing the associated stream information and bucket name. The current implementation uses the stream information held by the store handle rather than polling for fresh stream information.

### Keys

`Store::keys` creates an ordered consumer over all bucket subjects with headers-only delivery and a `LastPerSubject` delivery policy. It returns a `Keys` stream that filters out delete and purge operations, yielding the logical keys that currently have values.

Because `Keys` is built on `History`, it inherits asynchronous completion behavior and can account for entries removed by expiration or purge before delivery completes.

## History and Watching

### History

`Store::history` creates an ordered consumer filtered to one key and replays its available operations. The resulting `History` stream yields entries in stream order, including puts, deletes, and purges.

History completion is not based only on the initial pending count. Pending metadata can become stale when entries expire or are purged before delivery. After idle heartbeats, `History` requests fresh consumer information and marks itself complete when the consumer has delivered everything available.

### Watch

`Store::watch` creates an ordered push consumer for one key with a `New` delivery policy. It yields new changes as they arrive. `watch_with_history` uses `LastPerSubject`, allowing the consumer to receive the latest existing value before continuing with new changes.

`Watch::seen_current` transitions after the initial pending messages have been consumed. Consumers can use the `Entry::seen_current` field to distinguish replayed state from live updates.

### Multiple Keys and All Keys

When server version support is enabled, `watch_many` and `watch_many_with_history` use multiple subject filters in one ordered consumer. `watch_all` uses the internal `>` subject wildcard to observe all keys, while `watch_all_from_revision` starts that all-key watch at a specified stream revision.

The watch variants are useful for cache invalidation, configuration propagation, device state synchronization, and event-driven updates where polling would add latency or load.

```mermaid
flowchart TD
    Start["Watch Request"] --> Policy{{"Delivery Policy"}}
    Policy -->|"New"| Live["Only New Changes"]
    Policy -->|"Last Per Subject"| Current["Latest Value Then Changes"]
    Policy -->|"By Start Sequence"| Resume["Changes From Revision"]
    Live --> Consumer["Ordered Push Consumer"]
    Current --> Consumer
    Resume --> Consumer
    Consumer --> EntryStream["Watch Stream of Entry"]
    EntryStream --> CurrentFlag["seen_current Marks Live Phase"]
```

## Subject and Revision Semantics

Kv Core derives a subject by concatenating the store's put prefix, the bucket prefix, and the validated key. When configured to use the JetStream prefix, the context prefix is added before the bucket subject. Reads use the store's read prefix and verify subject identity for revision-specific access.

A revision is a stream sequence, not a per-key counter. It is globally meaningful within the backing stream and can be used to resume an all-key watch or identify the exact message involved in a conditional write.

The module uses these headers and markers internally:

| Header or marker | Role |
| --- | --- |
| `KV-Operation` | Encodes `PUT`, `DEL`, or `PURGE`. |
| `NATS_EXPECTED_LAST_SUBJECT_SEQUENCE` | Enforces conditional update, delete, and purge operations. |
| `NATS_MESSAGE_TTL` | Applies a per-message lifetime where supported. |
| `NATS_ROLLUP: sub` | Makes a purge roll up earlier messages for the subject. |
| JetStream marker reason | Converts server-generated expiration and removal markers into operations. |

## Error Handling

Kv Core exposes typed error aliases so callers can handle failures by operation:

- `CreateError`: invalid key, already-existing key, publish failure, acknowledgement failure, or another creation failure.
- `PutError`: invalid key, publish failure, or acknowledgement failure.
- `EntryError`: invalid key, timeout, or read failure.
- `UpdateError`: invalid key, timeout, wrong last revision, or another publish failure.
- `DeleteError` and `PurgeError`: aliases of `UpdateError` and its error kinds.
- `WatchError` and `HistoryError`: consumer creation, timeout, invalid key, or other watch failures.
- `WatcherError`: failure while consuming or decoding an ordered message.
- `StatusError`: timeout or JetStream status failure.

Timeout and consumer errors are converted from the lower-level JetStream stream, consumer, direct-get, and publish error types. Callers should preserve the source error when logging because it contains the server or transport context behind the classified error.

## Typical Usage Flow

A normal lifecycle is:

1. Create or obtain a JetStream context.
2. Create or open a bucket using `Config`.
3. Use `put` for ordinary writes or `create` for insert-only behavior.
4. Use `get` for a value-only read and `entry` when operation metadata matters.
5. Use `update` with the returned revision for compare-and-set behavior.
6. Use `delete` for reversible logical removal or `purge` for destructive cleanup.
7. Use `history`, `watch`, `watch_with_history`, or `keys` for asynchronous consumption.

```rust
use async_nats::jetstream;
use bytes::Bytes;
use futures_util::StreamExt;

let client = async_nats::connect("demo.nats.io:4222").await?;
let context = jetstream::new(client);
let store = context
    .create_key_value(jetstream::kv::Config {
        bucket: "device-state".to_string(),
        history: 10,
        ..Default::default()
    })
    .await?;

let revision = store
    .put("device-1", Bytes::from("online"))
    .await?;

if let Some(value) = store.get("device-1").await? {
    println!("value: {:?}", value);
}

let mut changes = store.watch("device-1").await?;
while let Some(entry) = changes.next().await {
    println!("change: {:?}", entry?);
}

let _ = revision;
```

## Integration Boundaries

Kv Core depends directly on the following JetStream areas represented in the module tree:

- The JetStream context creates, retrieves, updates, and deletes key-value buckets.
- The stream core provides stream reads, direct reads, consumer creation, subject filtering, and stream metadata.
- The consumer core supplies ordered push consumers and delivery policies used by watches and history.
- The message core supplies payloads, headers, publish metadata, acknowledgements, and stream-message information.
- The bucket component supplies bucket status returned by `Store::status`.

These boundaries keep Kv Core focused on key-value semantics. Changes to consumer delivery, stream retention, direct-get behavior, or message metadata can affect Kv Core's runtime behavior even when the public key-value API remains unchanged.

## Operational Considerations

- Choose `history` according to the number of revisions required for recovery and audit behavior. Retention is bounded by the bucket configuration and the implementation's maximum history limit.
- Treat revisions as concurrency tokens. A revision obtained before another writer updates the key is expected to fail a subsequent conditional operation.
- Prefer `entry` over `get` when deletion and purge state must be distinguishable from a missing key.
- Consume watch and history streams continuously. They are asynchronous streams backed by ordered consumers and can report consumer or timeout errors.
- Use `watch_from_revision` or `watch_all_from_revision` to resume processing after a known stream position rather than replaying all available history.
- Use purge sparingly because it removes earlier revisions from effective history, while delete preserves a marker and is non-destructive.
- Confirm server feature compatibility before relying on multiple-key watches, compression, or per-message marker TTL behavior.

## Source Reference

The implementation documented here is maintained in the upstream NATS Rust Client:

- [Kv Core implementation in `async-nats`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/kv/mod.rs)
