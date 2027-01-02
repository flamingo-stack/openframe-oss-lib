# Jetstream Kv Bucket

The Jetstream Kv Bucket module defines the status view for a NATS JetStream key-value bucket. It presents bucket identity and selected stream configuration through a small, read-only API built on the JetStream stream information model.

The module is implemented in `nats.rs/async-nats/src/jetstream/kv/bucket.rs` in the `async_nats` artifact supplied by the NATS Rust Client repository. OpenFrame clients use this library code when they interact with JetStream key-value storage.

## Purpose and Scope

Jetstream Kv Bucket does not implement key-value mutations, watches, or bucket creation. Instead, it adapts JetStream stream metadata into `Status`, allowing callers to inspect:

- The bucket name.
- The total number of stored messages, including historical values.
- The configured number of historical values retained per key.
- The configured maximum age for retained values.

The key-value operations themselves belong to the surrounding JetStream key-value core and context layers. Jetstream Kv Bucket supplies the status projection that those layers can return to callers.

## Architecture Overview

`Status` owns a JetStream stream `Info` value and the bucket name. Its accessor methods derive status values from those fields rather than maintaining a second copy of stream state.

```mermaid
flowchart TD
    Caller["JetStream Key-Value Caller"] --> Status["Status"]
    Status --> BucketName["Bucket Name"]
    Status --> StreamInfo["JetStream Stream Info"]
    StreamInfo --> StreamState["Stream State"]
    StreamInfo --> StreamConfig["Stream Configuration"]
    StreamState --> Values["values(): Message Count"]
    StreamConfig --> History["history(): Per-Key History"]
    StreamConfig --> MaxAge["max_age(): Retention Duration"]
```

### Component Relationships

- `Status` is the public status container in this module.
- `Info` comes from the JetStream stream module and contains stream state and configuration.
- `Status::bucket` reads the stored bucket name.
- `Status::values` reads `info.state.messages`.
- `Status::history` reads `info.config.max_messages_per_subject`.
- `Status::max_age` reads `info.config.max_age`.

The module therefore depends on the stream information model, but it does not directly depend on consumer delivery, message acknowledgement, or object-store behavior.

## `Status` Data Model

`Status` is a debug-printable structure with two public fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `info` | `Info` | JetStream stream metadata containing state and configuration. |
| `bucket` | `String` | The name of the key-value bucket represented by the status. |

The fields are public, so callers that need information beyond the convenience accessors can inspect the underlying stream metadata. The accessor methods provide the stable, bucket-oriented view used by ordinary status consumers.

## Status Accessors

### `bucket`

`Status::bucket(&self) -> &str` returns the bucket name as a borrowed string slice. It avoids allocating a new string and keeps the bucket identity tied to the `Status` value.

### `values`

`Status::values(&self) -> u64` returns the number of messages currently represented in the bucket stream state. The implementation reads `info.state.messages` and includes historical values, not only the latest value for each key.

This distinction matters when interpreting the count: a bucket with per-key history can contain multiple retained messages for one key.

### `history`

`Status::history(&self) -> i64` returns the configured history limit per key. It is derived from `info.config.max_messages_per_subject`, the JetStream stream setting used to limit retained messages for each key subject.

The result describes configuration, not a count of currently available historical entries for a particular key.

### `max_age`

`Status::max_age(&self) -> Duration` returns the configured retention duration for bucket values. It is derived from `info.config.max_age`.

A duration of zero or another special value may have semantics defined by the JetStream server and the enclosing key-value configuration layer. This module reports the configured duration without interpreting or modifying it.

## Data Flow

The status values are projections of an existing JetStream stream information response. No network request, mutation, or cache update occurs inside the accessors.

```mermaid
sequenceDiagram
    participant Client as "JetStream Client"
    participant Context as "JetStream Context"
    participant Status as "Status"
    participant Info as "Stream Info"

    Client->>Context: Request key-value bucket status
    Context->>Info: Obtain JetStream stream metadata
    Context->>Status: Construct status with Info and bucket name
    Client->>Status: Read bucket()
    Status-->>Client: Borrowed bucket name
    Client->>Status: Read values(), history(), or max_age()
    Status->>Info: Project state or configuration field
    Info-->>Status: Return stored metadata value
    Status-->>Client: Return status value
```

## Process Flow

The module's processing model is intentionally simple:

```mermaid
flowchart LR
    Input["Status with Info and Bucket"] --> Identity["Read Bucket Identity"]
    Input --> StateProjection["Read Stream Message State"]
    Input --> ConfigProjection["Read Stream Retention Configuration"]
    StateProjection --> ValueCount["Return Total Values"]
    ConfigProjection --> HistoryLimit["Return History Limit"]
    ConfigProjection --> RetentionAge["Return Maximum Age"]
```

1. A surrounding JetStream key-value operation obtains stream metadata.
2. The surrounding layer creates or receives a `Status` value with the bucket name and `Info`.
3. A caller invokes one of the accessors.
4. The accessor returns a borrowed name, a numeric projection, or a copied `Duration`.
5. The underlying `Status` and `Info` remain unchanged.

## Integration with JetStream Key-Value Storage

Jetstream Kv Bucket sits between the general JetStream stream model and key-value-specific callers:

- The JetStream stream layer defines `Info`, stream state, and stream configuration.
- The key-value core uses bucket-oriented operations such as reads, writes, deletes, purges, history retrieval, and watches.
- The JetStream context coordinates access to streams and key-value buckets.
- Jetstream Kv Bucket exposes concise status information for a bucket.

The module should be understood as a metadata boundary. It reports the state and retention settings of the stream backing a key-value bucket; it does not define the key encoding, revision rules, watch protocol, or mutation semantics.

## Consistency and Interpretation

Because the accessors read fields already held by `Status`, all values returned during an accessor call are internally consistent with that `Status` instance. They are not, however, a live query of the server. A caller that needs fresher information must obtain a new status value through the surrounding JetStream context or key-value API.

The following interpretation rules are important:

- `values()` counts messages in the stream state, including retained history.
- `history()` is the configured maximum history per key, not the number of keys.
- `max_age()` is the configured value-retention duration, not the age of the oldest value.
- `bucket()` identifies the bucket represented by this status instance.

## Ownership and Dependencies

The implementation is part of the `async_nats` library from the NATS Rust Client repository:

- Source file: [Jetstream Kv Bucket source](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/kv/bucket.rs)
- Direct model dependency: `crate::jetstream::stream::Info`
- Runtime role in OpenFrame: shared JetStream client-library functionality used by OpenFrame clients

The OpenFrame OSS Library ecosystem records `async_nats` as a Rust dependency supplied by the NATS Rust Client repository. The bucket status API is therefore library behavior consumed by applications rather than an OpenFrame service endpoint.

## Operational Considerations

When displaying or exporting bucket status, consumers should:

- Use `bucket()` for the canonical bucket name instead of reconstructing it from stream subjects.
- Label `values()` as a message or value-history count to avoid presenting it as a unique-key count.
- Present `history()` as a per-key retention setting.
- Present `max_age()` with an explicit duration unit or a human-readable duration.
- Treat the status as a snapshot and refresh it when current server state is required.

## Summary

Jetstream Kv Bucket is a focused status-projection module. `Status` combines a bucket name with JetStream `Info`, then exposes four read-only views: bucket identity, total retained message count, configured per-key history, and configured maximum age. Its design keeps bucket-specific reporting close to the key-value API while reusing the authoritative stream state and configuration types provided by JetStream.
