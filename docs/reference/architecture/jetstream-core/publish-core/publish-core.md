# Publish Core

## Overview

The Publish Core module defines the JetStream publish acknowledgment returned after a message is successfully accepted by the NATS server. Its single public component, `PublishAck`, is a deserializable Rust data model that communicates the result of a publish operation to callers.

Publish Core is part of the `async_nats` JetStream client supplied by the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs). In this repository's runtime architecture, the library is used by OpenFrame clients to publish messages and interpret the server's acknowledgment payload.

The module does not open connections, send messages, or manage streams itself. Those responsibilities belong to the surrounding JetStream context, message, and stream components. Publish Core provides the typed result that connects a completed publish request to application-level handling.

## Module Scope

| Concern | Responsibility |
| --- | --- |
| Publish result modeling | Represents the server acknowledgment for a successful publish |
| Protocol decoding | Maps JSON acknowledgment fields to Rust fields with Serde |
| Delivery metadata | Exposes stream, sequence, domain, duplicate, and counter information |
| Atomic batch metadata | Optionally exposes committed batch identity and size |
| Transport and publishing | Not implemented in this module; handled by surrounding JetStream components |

## Architecture Overview

Publish Core sits at the result boundary of the JetStream publishing flow. A publisher creates or sends a message through the JetStream context. The server persists or evaluates the message and returns an acknowledgment. The client deserializes that acknowledgment into `PublishAck`, which the caller can then use for routing, deduplication decisions, auditing, or metrics.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Context["JetStream Context"]
    Context --> Message["Publish Message"]
    Message --> Server["NATS JetStream Server"]
    Server --> AckPayload["Publish Acknowledgment Payload"]
    AckPayload --> PublishAck["PublishAck"]
    PublishAck --> Consumer["Application Result Handling"]
```

The module is intentionally narrow. It depends on Serde's deserialization support and on the server's acknowledgment schema, while the rest of the JetStream client supplies the request lifecycle around it.

## Core Component: PublishAck

`PublishAck` is a public struct with default construction, debugging, cloning, equality comparison, and Serde deserialization support.

```rust
#[derive(Debug, Default, Deserialize, Clone, PartialEq, Eq)]
pub struct PublishAck {
    pub stream: String,
    pub sequence: u64,
    pub domain: String,
    pub duplicate: bool,
    pub value: Option<String>,
    pub batch_id: Option<String>,
    pub batch_size: Option<u64>,
}
```

The source declaration is available in [`async-nats/src/jetstream/publish.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/publish.rs).

### Acknowledgment Fields

| Rust field | Wire field | Type | Meaning |
| --- | --- | --- | --- |
| `stream` | `stream` | `String` | Name of the stream that accepted the message |
| `sequence` | `seq` | `u64` | Sequence assigned to the published message within the stream |
| `domain` | `domain` | `String` | JetStream domain where the publish occurred; defaults to an empty string when omitted |
| `duplicate` | `duplicate` | `bool` | Indicates that the server identified the publish as a duplicate |
| `value` | `val` | `Option<String>` | Counter value when the target stream has counters enabled |
| `batch_id` | `batch` | `Option<String>` | Identifier of the committed atomic batch on the final batch acknowledgment |
| `batch_size` | `count` | `Option<u64>` | Number of persisted messages in the committed atomic batch, excluding an end-of-batch-only commit message |

The `seq` and `val` protocol names are mapped to the more descriptive Rust fields `sequence` and `value`. Optional server fields are decoded safely when absent.

## Publish Acknowledgment Lifecycle

A successful publish acknowledgment is the final typed result of a request. The acknowledgment does not contain the original payload; it contains the server-assigned and server-derived metadata needed to confirm how the publish was handled.

```mermaid
sequenceDiagram
    participant App as OpenFrame Client
    participant JS as JetStream Context
    participant NS as NATS Server
    App->>JS: Submit publish request
    JS->>NS: Publish message
    NS-->>JS: Return acknowledgment payload
    JS->>JS: Deserialize payload as PublishAck
    JS-->>App: Resolve publish result
    App->>App: Inspect stream, sequence, and duplicate state
```

### Result Interpretation

1. The `stream` field identifies the persistence target.
2. The `sequence` field provides the stream-local position assigned by JetStream.
3. The `duplicate` field indicates whether server-side deduplication recognized the message as already published.
4. The `domain` field identifies the JetStream domain when a domain is configured.
5. The optional `value` field carries counter information only for counter-enabled streams.
6. The optional batch fields describe the committed batch when the server and client feature set support atomic batch publishing.

## Serialization Contract

`PublishAck` is annotated for deserialization rather than used as a general-purpose request model. Its Serde behavior is part of the compatibility contract with the JetStream acknowledgment response.

### Field Renaming

The server uses abbreviated protocol names for two fields:

- `seq` is decoded into `sequence`.
- `val` is decoded into `value`.

This lets application code use descriptive Rust names without changing the wire protocol.

### Defaults for Evolving Responses

The `domain`, `duplicate`, `value`, `batch_id`, and `batch_size` fields use defaulting behavior. Older servers or response variants that omit these fields can still be decoded:

- Missing `domain` becomes an empty string.
- Missing `duplicate` becomes `false`.
- Missing `value` becomes `None`.
- Missing batch metadata becomes `None`.

The required acknowledgment identity remains `stream` and `seq`, while optional metadata can evolve independently.

## Atomic Batch Support

The `batch_id` and `batch_size` fields are compiled only when the `server_2_14` feature is enabled. This makes support for the atomic batch acknowledgment extension explicit at compile time.

When present, the fields are set on the final acknowledgment for an atomic batch:

- `batch_id` identifies the committed batch.
- `batch_size` reports the number of persisted messages in that batch.
- The count excludes an end-of-batch-only commit message.

The fields are optional because ordinary publishes and servers without the corresponding capability do not return batch metadata.

```mermaid
flowchart TD
    Start["Publish request"] --> Mode{"Atomic batch?"}
    Mode -->|"No"| Single["Decode stream and sequence"]
    Mode -->|"Yes"| Batch["Decode final batch acknowledgment"]
    Batch --> BatchData["Read batch ID and persisted count"]
    Single --> Result["Return PublishAck"]
    BatchData --> Result
```

## Relationship to Surrounding JetStream Components

Publish Core is one focused part of the broader JetStream client represented in the module tree:

- **JetStream Context** coordinates the client connection, API prefix, domain, publishing operations, and acknowledgment handling.
- **Message Core** defines publish-message construction, payload and header handling, expected sequence constraints, and related message metadata.
- **Stream Core** models stream configuration and server-side stream state, including the stream that receives the published message.
- **Response Core** represents response-level protocol information used around JetStream operations.
- **Consumer Core** and the pull and push consumer modules consume messages after they have been persisted, but they are not involved in constructing `PublishAck`.

This separation keeps publication result decoding independent from stream administration and message consumption.

## Data Flow and State Boundaries

```mermaid
flowchart TD
    Request["Publish Request"] --> Transport["JetStream Transport"]
    Transport --> Persistence["Stream Persistence"]
    Persistence --> Metadata["Server Metadata"]
    Metadata --> Decode["Serde Decode"]
    Decode --> Ack["PublishAck"]
    Ack --> Decision["Caller Decision"]
    Decision --> Duplicate["Handle duplicate or accepted publish"]
    Decision --> Observability["Record stream sequence and domain"]
```

The state boundary is important: the server owns assignment of the stream sequence and determination of duplicate status. The client owns decoding and exposing those values. Callers should treat these fields as server results rather than values to calculate locally.

## Operational Usage Guidance

### Confirming Persistence

Use `stream` and `sequence` together when recording or tracing a successful publish. The sequence is meaningful within its stream, so a sequence value should not be treated as globally unique without the stream name.

### Handling Duplicates

A `duplicate` value of `true` means the server identified the publish as a duplicate. Callers should distinguish this from a transport failure: the acknowledgment still represents a successful server response, but the message may not have created a new persisted entry.

### Handling Optional Metadata

Treat `domain`, `value`, `batch_id`, and `batch_size` as optional protocol metadata. Do not assume that an empty domain, absent counter value, or absent batch fields indicates an error.

### Recording Batch Results

For an atomic batch, use the final acknowledgment's `batch_id` and `batch_size` as the commit summary. Do not interpret `batch_size` as the number of messages in every intermediate publish response.

## Error and Compatibility Considerations

`PublishAck` models a successful acknowledgment only. Publish failures, timeout behavior, and transport errors are handled by the surrounding JetStream request machinery and are not represented by fields in this struct.

Compatibility characteristics include:

- Protocol abbreviations are isolated behind Serde rename attributes.
- Optional response fields tolerate server responses that omit newer metadata.
- Atomic batch fields are gated by the `server_2_14` feature.
- The struct derives `Eq` and `PartialEq`, enabling exact result comparisons in tests and client logic.

## Testing Considerations

Tests for code consuming Publish Core should cover:

- Decoding a normal acknowledgment with `stream` and `seq`.
- Mapping `seq` to `sequence` correctly.
- Defaulting omitted `domain` and `duplicate` fields.
- Decoding a duplicate acknowledgment.
- Decoding a counter-enabled acknowledgment with `val`.
- Decoding batch metadata when the `server_2_14` feature is enabled.
- Preserving `None` for absent optional fields.
- Treating the stream name as part of the identity of a sequence value.

Because the component derives `Default`, `Clone`, `Debug`, `PartialEq`, and `Eq`, unit tests can construct expected acknowledgments directly and compare them with decoded values.

## Summary

Publish Core provides the typed JetStream publish result used by OpenFrame's NATS-based clients. `PublishAck` captures where a message was stored, which sequence was assigned, whether it was a duplicate, and any domain, counter, or atomic-batch metadata returned by the server. Its small scope and tolerant Serde contract allow the surrounding JetStream context to handle transport and publishing concerns while application code receives a stable, descriptive result model.
