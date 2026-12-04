# Kv Bucket

The Kv Bucket module provides the status view for a NATS JetStream key-value store bucket. It is implemented in the upstream `async_nats` library and is consumed at runtime by OpenFrame clients through the NATS client integration.

The module does not perform bucket mutations or data retrieval itself. Instead, it wraps JetStream stream metadata in [`Status`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/kv/bucket.rs), giving callers a bucket name and concise operational metrics such as retained values, per-key history, and value expiration.

## Module Scope

Kv Bucket contains one public status type and four accessors:

| Component | Responsibility |
| --- | --- |
| `Status` | Stores bucket identity and the JetStream stream information associated with it. |
| `bucket` | Returns the bucket name. |
| `values` | Returns the total number of retained messages, including historical values. |
| `history` | Returns the configured number of historical messages retained per key. |
| `max_age` | Returns the configured retention duration for values. |

The implementation is located in the upstream `async_nats` artifact rather than in OpenFrame application code. The source file is [bucket.rs in `flamingo-stack/nats.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/kv/bucket.rs).

## Architecture Overview

Kv Bucket is a small adapter at the boundary between JetStream stream metadata and key-value bucket consumers. The `Status` type owns the original `Info` value and the bucket name, while its accessors expose selected configuration and state values without requiring callers to navigate the underlying stream model.

```mermaid
flowchart LR
    Client["OpenFrame NATS Client"] --> AsyncNats["async_nats Library"]
    AsyncNats --> BucketStatus["Kv Bucket Status"]
    BucketStatus --> StreamInfo["JetStream Stream Info"]
    StreamInfo --> StreamState["Stream State"]
    StreamInfo --> StreamConfig["Stream Configuration"]
    BucketStatus --> BucketName["Bucket Name"]
```

### Component Relationships

`Status` imports `Info` from the JetStream stream module. Its fields establish two sources of information:

- `bucket: String` identifies the key-value bucket.
- `info: Info` carries the JetStream stream state and configuration used to calculate bucket metrics.

The accessors map those sources as follows:

```mermaid
flowchart TD
    Status["Status"] --> BucketAccessor["bucket()"]
    Status --> ValuesAccessor["values()"]
    Status --> HistoryAccessor["history()"]
    Status --> AgeAccessor["max_age()"]
    BucketAccessor --> Name["bucket field"]
    ValuesAccessor --> Messages["info.state.messages"]
    HistoryAccessor --> MaxMessages["info.config.max_messages_per_subject"]
    AgeAccessor --> MaxAge["info.config.max_age"]
```

## Data Model

### Status

`Status` is a debug-printable structure with two public fields:

- `info: Info` is the JetStream stream information associated with the bucket.
- `bucket: String` is the bucket's name.

The type deliberately retains the complete `Info` object. The accessors provide the common bucket-specific values while preserving access to the underlying stream metadata for callers that need more detail.

### Derived Values

The module derives all reported metrics directly from `Info`:

| Accessor | Return type | Source | Meaning |
| --- | --- | --- | --- |
| `bucket()` | `&str` | `self.bucket` | Borrowed bucket name, without allocating a new string. |
| `values()` | `u64` | `self.info.state.messages` | Number of messages in the bucket, including historical values. |
| `history()` | `i64` | `self.info.config.max_messages_per_subject` | Configured history retained for each key. |
| `max_age()` | `Duration` | `self.info.config.max_age` | Maximum duration for which values are retained. |

`max_age()` returns a `Duration` by value. `Duration` is inexpensive to copy and represents the configured retention period without exposing the internal stream configuration object.

## Data Flow

Status data originates in JetStream stream metadata and is projected into bucket-oriented values. No transformation, I/O, caching, or mutation occurs in this module.

```mermaid
flowchart TD
    JetStream["JetStream Server"] --> Info["Stream Info"]
    Info --> Status["Status"]
    Status --> NameResult["Bucket Name"]
    Status --> ValueResult["Retained Value Count"]
    Status --> HistoryResult["Per-Key History"]
    Status --> AgeResult["Retention Duration"]
    NameResult --> Consumer["Status Consumer"]
    ValueResult --> Consumer
    HistoryResult --> Consumer
    AgeResult --> Consumer
```

The value count includes historical messages. Consequently, `values()` should be interpreted as total retained stream messages rather than the number of distinct keys or only the latest value for each key.

## Accessor Behavior

### Reading the Bucket Name

`bucket()` returns a borrowed string slice. This allows status reporting and comparison without transferring ownership or allocating a second string.

### Reading the Value Count

`values()` reads `info.state.messages`. The result includes current and historical values retained by the bucket. It is therefore useful for observing total stored message volume, but it is not a distinct-key count.

### Reading History Configuration

`history()` reads `info.config.max_messages_per_subject`. In JetStream key-value storage, each key is represented by a subject, so this configuration describes how many revisions may be retained for an individual key.

The returned type is `i64`, matching the stream configuration field. Consumers should preserve that signed type when displaying or comparing the configured value.

### Reading Maximum Age

`max_age()` reads `info.config.max_age` and returns it as a `Duration`. This expresses the configured time-based retention limit for values. It reports configuration; it does not calculate the remaining lifetime of any particular entry.

## Processing Flow

The following sequence describes the module's read-only interaction with its caller:

```mermaid
sequenceDiagram
    participant Caller as Status Consumer
    participant Status as Kv Bucket Status
    participant Info as JetStream Info
    Caller->>Status: Request bucket name or metric
    Status->>Info: Read state or configuration field
    Info-->>Status: Return stored metadata value
    Status-->>Caller: Return borrowed or copied result
```

There is no server request in any accessor. Server communication and construction of the underlying `Info` value occur outside this file, in the broader JetStream and key-value-store implementation.

## Integration Boundaries

Kv Bucket sits beside the broader JetStream key-value functionality:

- The key-value store layer is responsible for operations such as creating, reading, updating, deleting, purging, and watching entries.
- The JetStream context layer is responsible for obtaining or managing key-value buckets.
- The stream layer defines `Info`, stream state, and stream configuration.
- Kv Bucket presents selected stream metadata as a bucket status object.

These responsibilities are intentionally separate. Kv Bucket should be used when a caller needs status or retention information, not when it needs to modify entries or configure a bucket.

## Operational Considerations

- **Historical values:** The `values()` result includes historical values, so it can exceed the number of logical keys.
- **Retention interpretation:** `max_age()` describes the configured maximum age, not the age of the newest or oldest stored value.
- **History interpretation:** `history()` reports the configured per-key retention limit, not the current revision count for a particular key.
- **Ownership:** `bucket()` borrows the stored name, while the numeric and duration accessors return values.
- **Read-only behavior:** All four accessors are observational and do not alter bucket state or issue network requests.
- **Underlying metadata:** Consumers requiring additional stream details can use the public `info` field, subject to the API exposed by the associated JetStream stream information type.

## Source and Runtime Provenance

The implementation documented here comes from the `async_nats` library in the `flamingo-stack/nats.rs` repository. In this repository's runtime context, that library is used by OpenFrame client code. The module's behavior is therefore governed by the upstream source and by the JetStream metadata supplied to `Status`.

For the exact implementation, see [the upstream Kv Bucket source](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/kv/bucket.rs).

## Summary

Kv Bucket is a focused status adapter for JetStream key-value stores. `Status` combines a bucket name with `Info`, and its accessors expose the bucket identity, total retained message count, configured per-key history, and maximum retention age. Because the module performs no mutation or network I/O, it is safe to use as a read-only projection of bucket metadata.
