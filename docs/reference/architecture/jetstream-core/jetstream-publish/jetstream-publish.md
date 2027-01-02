# Jetstream Publish

The Jetstream Publish module defines the acknowledgment returned after a message is successfully published to a NATS JetStream stream. It is a small, serialization-focused contract in the `async_nats` library used by OpenFrame clients and services that publish messages through JetStream.

The module does not perform publishing itself. Instead, it models the server acknowledgment so callers can determine where a message was stored, its stream sequence, whether it was deduplicated, and—when supported by the server or stream configuration—additional counter or atomic-batch information.

## Module Scope

Jetstream Publish contains one core component:

- `PublishAck`: a deserializable Rust structure representing a JetStream publish acknowledgment.

The implementation is supplied by the [NATS Rust client publish module](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/publish.rs). In this repository, the module is part of the `async_nats` dependency used by OpenFrame clients rather than an independently implemented OpenFrame service.

## Responsibilities

Jetstream Publish has four primary responsibilities:

1. **Represent publish results** — expose the stream name and persisted message sequence returned by JetStream.
2. **Preserve publish semantics** — report whether the server treated the message as a duplicate.
3. **Support optional server metadata** — carry the target domain, stream-counter value, and atomic-batch metadata when those values are present.
4. **Provide tolerant deserialization** — use Serde field mappings and defaults so acknowledgments with omitted optional fields can still be decoded.

Publishing, connection management, stream administration, message construction, and retry behavior belong to the surrounding JetStream and NATS client components. Jetstream Publish only describes the acknowledgment payload.

## Position in the JetStream Architecture

The publish acknowledgment sits at the boundary between the NATS server response and the application code that initiated a publish. A publishing context or client sends a message, JetStream persists or deduplicates it, and the response is deserialized into `PublishAck`.

```mermaid
flowchart LR
    Application["OpenFrame Client or Service"] -->|"Publish message"| JetStreamContext["JetStream Publishing Context"]
    JetStreamContext -->|"Request"| NatsServer["NATS JetStream Server"]
    NatsServer -->|"Publish acknowledgment"| ResponseDecoder["Serde Response Decoder"]
    ResponseDecoder -->|"Deserialize"| PublishAck["PublishAck"]
    PublishAck -->|"Inspect result"| Application
```

The module depends on the response shape emitted by JetStream and on Serde's `Deserialize` derive. It is conceptually adjacent to the JetStream context and message modules, but it does not own those components or duplicate their behavior.

## `PublishAck` Data Model

`PublishAck` is a public Rust structure with `Debug`, `Default`, `Deserialize`, `Clone`, `PartialEq`, and `Eq` implementations. Its fields are summarized below.

| Field | Rust Type | Wire Name | Default | Meaning |
|---|---|---|---|---|
| `stream` | `String` | `stream` | Required by the type | Name of the stream that accepted the message. |
| `sequence` | `u64` | `seq` | Required by the type | Sequence number assigned to the published message in the stream. |
| `domain` | `String` | `domain` | Empty string | JetStream domain associated with the acknowledgment. |
| `duplicate` | `bool` | `duplicate` | `false` | Indicates that JetStream identified the published message as a duplicate. |
| `value` | `Option<String>` | `val` | `None` | Counter value returned when the target stream has counters enabled. |
| `batch_id` | `Option<String>` | `batch` | `None` | Identifier of the committed atomic publish batch. Available with the `server_2_14` feature. |
| `batch_size` | `Option<u64>` | `count` | `None` | Number of messages persisted in the committed atomic batch, excluding an end-of-batch-only commit message. Available with the `server_2_14` feature. |

The `stream` and `sequence` fields are the core success result. The remaining fields are either defaultable or feature-gated so the same structure can represent acknowledgments from different JetStream configurations and server versions.

## Wire-Format Mapping

JetStream uses abbreviated response keys for some values. Serde attributes translate those keys into descriptive Rust field names:

```rust
#[derive(Debug, Default, Deserialize, Clone, PartialEq, Eq)]
pub struct PublishAck {
    pub stream: String,
    #[serde(rename = "seq")]
    pub sequence: u64,
    #[serde(default)]
    pub domain: String,
    #[serde(default)]
    pub duplicate: bool,
    #[serde(default, rename = "val")]
    pub value: Option<String>,
}
```

The complete implementation additionally includes the feature-gated `batch_id` and `batch_size` fields. The mapping keeps application-facing names explicit while remaining compatible with the server response format.

## Deserialization Behavior

`PublishAck` derives `serde::Deserialize`, which allows the NATS client to decode the server response into the structure without a hand-written parser.

The following rules govern decoding:

- `stream` and `seq` are the fundamental acknowledgment values and are represented by non-optional fields.
- The wire key `seq` is exposed as `sequence` in Rust.
- `domain` defaults to an empty string if omitted.
- `duplicate` defaults to `false` if omitted.
- `val` is exposed as `value` and defaults to `None`.
- `batch` is exposed as `batch_id` and defaults to `None` when the `server_2_14` feature is enabled.
- `count` is exposed as `batch_size` and defaults to `None` when the `server_2_14` feature is enabled.

A representative acknowledgment containing the core fields can be expressed as follows:

```json
{
  "stream": "events",
  "seq": 42,
  "domain": "production",
  "duplicate": false
}
```

After deserialization, the application can read `ack.stream`, `ack.sequence`, `ack.domain`, and `ack.duplicate` using the descriptive Rust names.

## Publish Result Flow

The normal result flow is a one-way transformation from a publish request into an acknowledgment value. The module does not decide whether a message is accepted, rejected, or retried; those decisions remain with the client and server layers.

```mermaid
sequenceDiagram
    participant App as OpenFrame Application
    participant Client as JetStream Client
    participant Server as NATS JetStream Server
    App->>Client: Publish message
    Client->>Server: Send publish request
    Server-->>Client: Return acknowledgment payload
    Client->>Client: Deserialize response as PublishAck
    Client-->>App: Expose stream and sequence result
    App->>App: Inspect duplicate or optional metadata
```

## Duplicate Detection

The `duplicate` field is a server-provided status indicator. When it is `true`, JetStream determined that the message was a duplicate, commonly as part of the server's message de-duplication behavior. The module reports that result but does not implement de-duplication and does not infer duplicates locally.

Applications should treat `duplicate` as part of the publish outcome rather than as a transport failure. The message can still have a valid stream and sequence associated with the acknowledgment.

## Stream Counters

The optional `value` field maps from the `val` response property. It is used only when the destination stream has counters enabled. Because the field is an `Option<String>`, callers can distinguish a counter-enabled acknowledgment from a normal acknowledgment without relying on a sentinel string.

```rust
if let Some(counter_value) = ack.value.as_deref() {
    println!("Stream counter value: {counter_value}");
}
```

The module does not parse the counter value into a numeric type. Its string representation is preserved exactly as returned by JetStream.

## Atomic Batch Publishing

When compiled with the `server_2_14` feature, `PublishAck` can represent the final acknowledgment for an atomic batch publish:

- `batch_id` identifies the committed batch.
- `batch_size` reports how many messages were persisted in the committed batch.

The documented count excludes an end-of-batch-only commit message. Both fields are optional because ordinary publishes and intermediate responses do not carry batch metadata.

```mermaid
flowchart TD
    BatchRequest["Atomic Batch Publish"] --> ServerCommit["JetStream Commits Batch"]
    ServerCommit --> FinalAck["Final PublishAck"]
    FinalAck --> BatchId["batch_id identifies batch"]
    FinalAck --> BatchSize["batch_size reports persisted messages"]
    FinalAck --> OrdinaryFields["stream and sequence remain available"]
```

Code that consumes these fields should account for feature availability at compile time and for `None` at runtime. A missing batch identifier does not indicate a malformed acknowledgment; it normally means the response was not the final acknowledgment of an atomic batch or the feature is not enabled.

## API Characteristics

`PublishAck` is intentionally a passive data type:

- It has no methods defined in the module.
- It has public fields for direct inspection.
- It can be cloned and compared for equality, which supports testing and result forwarding.
- It implements `Default`, allowing callers and tests to construct an empty value before populating or transforming it.
- It is deserializable but does not derive serialization for the complete structure. The batch fields explicitly use `skip_serializing_if` when present, but the module's primary role is decoding server acknowledgments.

The absence of methods keeps publishing policy outside the data contract. Callers should use the surrounding JetStream client APIs to initiate a publish and receive the resulting `PublishAck`.

## Error and Edge Considerations

Jetstream Publish does not define an error type or error-handling policy. A caller should distinguish the following cases at the surrounding client layer:

1. **A decoded acknowledgment** — the response was received and represented as `PublishAck`.
2. **A duplicate acknowledgment** — the response decoded successfully and `duplicate` is `true`.
3. **A publish or transport error** — no usable `PublishAck` was produced; the client API reports the error separately.
4. **Optional metadata absent** — `domain` may be empty, while `value`, `batch_id`, and `batch_size` may be `None` by design.

The structure should therefore be treated as evidence of a server acknowledgment, not as a replacement for the publishing API's result type or error channel.

## Testing and Usage Guidance

Tests for code that consumes Jetstream Publish should focus on the interpretation of acknowledgment fields rather than on reimplementing the NATS protocol. Useful cases include:

- Core acknowledgment decoding with `stream` and `seq`.
- The `seq` to `sequence` field mapping.
- Omitted optional fields receiving their documented defaults.
- `duplicate: true` being preserved.
- Counter responses populating `value` from `val`.
- Atomic batch metadata being present when the server feature is enabled.
- Ordinary acknowledgments leaving optional batch fields unset.

A compact consumer example is:

```rust
fn describe_publish(ack: &PublishAck) -> String {
    let duplicate = if ack.duplicate { "duplicate" } else { "new" };
    format!(
        "{duplicate} message stored in {} at sequence {}",
        ack.stream, ack.sequence
    )
}
```

The example illustrates the intended use of the structure: inspect the acknowledgment after the surrounding JetStream client has completed publishing.

## Dependencies and Integration Boundaries

| Dependency or Neighbor | Relationship to Jetstream Publish |
|---|---|
| `serde` | Supplies the `Deserialize` derive and field-level wire-name/default behavior. |
| NATS JetStream server | Produces the acknowledgment payload represented by `PublishAck`. |
| JetStream publishing context | Sends the publish request and exposes the decoded acknowledgment to callers. |
| JetStream message model | Supplies the message being published; it is not represented by `PublishAck`. |
| JetStream stream model | Defines the stream configuration and storage behavior that give meaning to stream names, sequences, counters, and batches. |
| OpenFrame clients and services | Consume the `async_nats` library and use the acknowledgment as the publish result. |

These boundaries are important: changing the acknowledgment schema can affect every client that reads these public fields, while changes to publishing mechanics belong in the surrounding client or context implementation.

## Compatibility Considerations

The core fields are stable across the normal publish path. Optional fields are designed for compatibility with responses that omit newer or configuration-specific metadata. In particular:

- Keep `#[serde(default)]` behavior when adding or evolving optional acknowledgment fields.
- Preserve the `seq` and `val` wire-name mappings because they are part of the JetStream response protocol.
- Treat `server_2_14`-gated batch fields as conditional API surface.
- Avoid assuming that a non-empty domain or counter value is present for every successful publish.
- Preserve the distinction between a duplicate acknowledgment and a failed publish.

## Summary

Jetstream Publish provides the `PublishAck` contract for successful JetStream message publication. It converts the server acknowledgment into a strongly typed Rust value with stream identity, message sequence, duplicate status, optional domain and counter information, and feature-gated atomic-batch metadata. Its deliberately narrow scope makes it a stable integration point between the NATS JetStream response protocol and OpenFrame code that needs to inspect publish outcomes.
