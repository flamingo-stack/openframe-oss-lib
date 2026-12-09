# Message Core

Message Core is the JetStream message model and acknowledgement layer used by the `async_nats` client. It wraps ordinary NATS messages with JetStream delivery context, exposes publishing builders, represents direct stream reads, and provides acknowledgement operations for consumer-delivered messages.

The implementation is provided by the `async_nats` artifact from the Flamingo Stack NATS Rust client. The source file is [`async-nats/src/jetstream/message.rs`](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/message.rs).

## Purpose And Scope

Message Core sits between JetStream consumers or streams and application code. Its responsibilities are:

- Representing inbound consumer messages with the original NATS message and JetStream context.
- Sending acknowledgement commands such as `+ACK`, `-NAK`, `+WPI`, `+NXT`, and `+TERM`.
- Supporting confirmation-based acknowledgements through a temporary inbox and timeout.
- Parsing JetStream acknowledgement reply subjects into stream, consumer, sequence, delivery, and pending-message metadata.
- Building outbound publish messages with payloads, headers, deduplication constraints, optimistic concurrency constraints, and optional message TTL.
- Converting direct stream messages into a typed representation containing subject, sequence, timestamp, headers, and payload.
- Separating message ownership from acknowledgement capability when processing pipelines need to retain an acknowledgement after dropping the message body.

Message Core does not create streams or consumers, fetch messages, or manage storage. Those responsibilities belong to the surrounding JetStream context, stream, and consumer components.

## Architectural Position

Message Core is part of the JetStream layer of `async_nats`, which is consumed at runtime by OpenFrame clients through the repository's NATS-related libraries. Consumer implementations produce `Message` values, while stream operations can produce `StreamMessage` values for direct reads. Publishing APIs use `PublishMessage` and `OutboundMessage` to pass application data back into JetStream.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Nats["async_nats Client"]
    Nats --> Jetstream["JetStream Context"]
    Jetstream --> Consumer["Consumer Core"]
    Jetstream --> Stream["Stream Core"]
    Consumer --> MessageCore["Message Core"]
    Stream --> MessageCore
    MessageCore --> Application["Application Processing"]
    MessageCore --> Publish["JetStream Publish"]
    MessageCore --> Ack["Acknowledgement Commands"]
    Ack --> Server["NATS JetStream Server"]
    Publish --> Server
```

The source implementation is in the `flamingo-stack/nats.rs` repository rather than this repository. This module documentation describes the library code as assembled and used by OpenFrame clients.

## Core Data Model

### Message

`Message` is the primary inbound JetStream wrapper:

- `message`: the underlying `crate::Message`, including subject, payload, headers, reply subject, and other NATS-level data.
- `context`: the JetStream `Context` used to publish acknowledgements and obtain the configured acknowledgement timeout.

The type dereferences to `crate::Message`, so callers can access ordinary NATS message fields without manually extracting the inner value. It also converts back into `crate::Message` through `From<Message>`.

A `Message` can be consumed by `split`, which removes the reply subject from the underlying message and returns it together with an `Acker`. This makes it possible to transform or drop the message body while retaining the ability to acknowledge the delivery.

### Acker

`Acker` is a lightweight acknowledgement handle containing:

- The JetStream `Context`.
- The optional reply subject used by the server to receive acknowledgement commands.

It exposes the same four acknowledgement methods as `Message`: `ack`, `ack_with`, `double_ack`, and `double_ack_with`. If no reply subject is available, all acknowledgement operations fail with an error indicating that the value is not a JetStream message.

### StreamMessage

`StreamMessage` represents a message read directly from a stream without using a consumer. It contains:

| Field | Meaning |
| --- | --- |
| `subject` | The subject associated with the stored message. |
| `sequence` | The stream sequence parsed from the NATS sequence header. |
| `headers` | The complete message header map. |
| `payload` | The message body as `Bytes`. |
| `time` | The publication timestamp parsed as an RFC 3339 date-time. |

`StreamMessage` is created through `TryFrom<crate::Message>`. Direct stream messages must contain valid `Nats-Sequence`, `Nats-Time-Stamp`, and `Nats-Subject` headers. Missing headers produce `StreamMessageErrorKind::MissingHeader`; invalid sequence or timestamp values produce `StreamMessageErrorKind::ParseError`.

### OutboundMessage

`OutboundMessage` is the publish-ready representation used by JetStream publishing operations. It contains a subject, payload, and optional headers. Conversion into the base NATS outbound message sets the reply subject to `None`, because publish messages do not represent inbound delivery acknowledgements.

### PublishMessage

`PublishMessage` is a fluent builder for customized publishes. It stores a payload and optional headers and can produce an `OutboundMessage` for a specified subject.

```mermaid
classDiagram
    class Message {
        +crate::Message message
        +Context context
        +split() (crate::Message, Acker)
        +ack()
        +ack_with(AckKind)
        +double_ack()
        +double_ack_with(AckKind)
        +info() Info
    }
    class Acker {
        -Context context
        -Option~Subject~ reply
        +ack()
        +ack_with(AckKind)
        +double_ack()
        +double_ack_with(AckKind)
    }
    class StreamMessage {
        +Subject subject
        +u64 sequence
        +HeaderMap headers
        +Bytes payload
        +DateTime time
    }
    class PublishMessage {
        -Bytes payload
        -Option~HeaderMap~ headers
        +build()
        +payload(Bytes)
        +headers(HeaderMap)
        +header(name, value)
        +message_id(id)
        +expected_stream(stream)
        +outbound_message(subject)
    }
    class OutboundMessage {
        +Subject subject
        +Bytes payload
        +Option~HeaderMap~ headers
    }
    Message --> Acker : split produces
    PublishMessage --> OutboundMessage : builds
```

## Acknowledgement Model

### AckKind Commands

`AckKind` maps application decisions to JetStream wire payloads:

| Variant | Wire payload | Meaning |
| --- | --- | --- |
| `Ack` | `+ACK` | The message was completely handled. |
| `Nak(None)` | `-NAK` | Processing should not continue now; the message can be redelivered. |
| `Nak(Some(duration))` | `-NAK {\"delay\":...}` | Request redelivery after the specified nanosecond delay. |
| `Progress` | `+WPI` | Work is still in progress; extend the acknowledgement wait period. |
| `Next` | `+NXT` | Acknowledge and request the next message, applicable to pull mode. |
| `Term` | `+TERM` | Stop redelivery without marking successful processing. |

The conversion from `AckKind` to `Bytes` centralizes wire-format generation. The rest of Message Core sends the resulting bytes to the message's reply subject.

### Standard Acknowledgement

`Message::ack` and `Acker::ack` publish an empty payload to the stored reply subject. `Message::ack_with` and `Acker::ack_with` publish the selected `AckKind` payload instead.

These methods complete when the client has published the acknowledgement command. They do not wait for a server response. With explicit or all acknowledgement policies, callers must acknowledge deliveries to let the consumer advance and prevent redelivery.

### Double Acknowledgement

`double_ack` is shorthand for `double_ack_with(AckKind::Ack)`. The confirmation flow is:

1. Create a new client inbox.
2. Subscribe to that inbox.
3. Publish the acknowledgement to the JetStream reply subject, using the inbox as the publish reply subject.
4. Wait for the server response using the JetStream context timeout.
5. Return success when a response arrives.

A timeout returns an I/O timeout error. A dropped subscription returns an error. This mode is intended for workflows that need confirmation that the server received the acknowledgement and want stronger delivery guarantees.

```mermaid
sequenceDiagram
    participant App as Application
    participant Msg as Message Core
    participant Client as NATS Client
    participant Server as JetStream Server
    App->>Msg: double_ack_with(AckKind)
    Msg->>Client: Create inbox and subscribe
    Msg->>Client: Publish ack with inbox as reply
    Client->>Server: Ack command
    Server-->>Client: Confirmation on inbox
    Client-->>Msg: Confirmation or timeout
    Msg-->>App: Result
```

### Missing Reply Subjects

Acknowledgements require a reply subject. If `Message` or `Acker` has no reply subject, the operation returns an error rather than attempting to publish. This protects callers from treating ordinary NATS messages or messages from an incompatible source as JetStream consumer deliveries.

## Message Metadata Parsing

`Message::info` parses the reply subject associated with a JetStream delivery. The parser expects the `$JS.ACK.` prefix and supports both the older v1 format and the newer v2 format described by ADR-15.

### Parsed Info Fields

`Info` borrows string fields directly from the reply subject to avoid unnecessary allocation. It exposes:

| Field | Description |
| --- | --- |
| `domain` | Optional JetStream domain in the v2 format. `_` is represented as `None`. |
| `acc_hash` | Optional account hash in the v2 format. |
| `stream` | Stream name. |
| `consumer` | Consumer name. |
| `delivered` | Number of delivery attempts. |
| `stream_sequence` | Sequence number in the stream. |
| `consumer_sequence` | Sequence number assigned to the consumer. |
| `published` | Publisher timestamp converted from nanoseconds. |
| `pending` | Messages known to remain pending for the consumer. |
| `token` | Optional trailing v2 token; later tokens are ignored. |

The parser accepts the seven-token payload used by the legacy format, or at least nine tokens for the v2 format after the prefix. It rejects wrong prefixes, unsupported token counts, missing fields, and values that cannot be parsed as numbers or timestamps.

```mermaid
flowchart TD
    Reply["JetStream Ack Reply Subject"] --> Prefix{"Has $JS.ACK. Prefix?"}
    Prefix -->|"No"| Error["Return Parse Error"]
    Prefix -->|"Yes"| Tokens["Split Subject Tokens"]
    Tokens --> Format{"Seven or At Least Nine Tokens?"}
    Format -->|"No"| Error
    Format -->|"Yes"| Fields["Parse Stream, Consumer, Sequences, Timestamp, Pending"]
    Fields --> Valid{"All Values Valid?"}
    Valid -->|"No"| Error
    Valid -->|"Yes"| Info["Return Info"]
```

## Publish Builder And Concurrency Controls

`PublishMessage` supports ordinary payload and header configuration, plus JetStream-specific publish constraints:

- `message_id` sets `Nats-Msg-Id`, allowing JetStream stream deduplication within the configured deduplication window.
- `expected_last_message_id` sets `Nats-Expected-Last-Msg-Id`, enforcing an expected previous message ID.
- `expected_last_sequence` sets `Nats-Expected-Last-Sequence`, enforcing an expected stream sequence.
- `expected_last_subject_sequence` sets `Nats-Expected-Last-Subject-Sequence`, enforcing an expected sequence for the target subject.
- `expected_stream` sets `Nats-Expected-Stream`, constraining the destination stream.
- `ttl` sets `Nats-TTL` when the `server_2_11` feature is enabled.

Header values supplied through the builder use the underlying header map's sanitization behavior: line breaks in string values are replaced with spaces. This applies to general headers and the string-based JetStream constraint headers, preventing injected header lines.

A typical construction flow is:

```rust
use async_nats::jetstream::message::PublishMessage;
use bytes::Bytes;

let outbound = PublishMessage::build()
    .payload(Bytes::from_static(b"event"))
    .message_id("event-123")
    .expected_stream("events")
    .outbound_message("events.created");
```

The resulting `OutboundMessage` is passed to the JetStream publisher. Message Core itself does not perform the publish operation; it only prepares the publish representation.

## Direct Stream Conversion Flow

Direct stream reads carry metadata in NATS headers. `StreamMessage::try_from` performs a strict conversion:

1. Require a header map.
2. Read and parse the last `Nats-Sequence` value as `u64`.
3. Read and parse the last `Nats-Time-Stamp` value as RFC 3339.
4. Read the last `Nats-Subject` value and convert it to a subject.
5. Move the original headers and payload into `StreamMessage`.

The conversion preserves the original payload as `Bytes` and retains all headers, while extracting the commonly needed stream metadata into typed fields.

## Processing Patterns

### Process And Acknowledge In Place

Use `Message::ack` when the message remains available for the duration of processing and the application only needs ordinary acknowledgement completion.

```rust
while let Some(message) = messages.next().await {
    let message = message?;
    process(&message).await?;
    message.ack().await?;
}
```

### Negative Acknowledgement

Use `ack_with(AckKind::Nak(...))` when processing should be retried or delayed. Use `Progress` for long-running work that must keep the acknowledgement window alive.

```rust
message
    .ack_with(async_nats::jetstream::AckKind::Nak(Some(delay)))
    .await?;
```

### Retain Acknowledgement After Transformation

Use `split` when the payload is transformed into another application type or ownership must move elsewhere. The returned `Acker` retains the delivery reply subject and JetStream context.

```rust
let (raw_message, acker) = message.split();
let event = decode(raw_message.payload).await?;
store(event).await?;
acker.double_ack().await?;
```

### Inspect Delivery Metadata

Use `info` when routing, logging, retry accounting, or observability requires stream and consumer sequence information. Parsing is based on the reply subject and therefore only works for messages with a JetStream acknowledgement subject.

## Error Behavior And Operational Considerations

Message Core returns errors for several classes of invalid or unavailable state:

- Acknowledging a message without a reply subject.
- Failing to create or subscribe to a confirmation inbox.
- Timing out while waiting for a double-ack confirmation.
- Losing the confirmation subscription before a response arrives.
- Parsing a reply subject with an invalid prefix or token count.
- Parsing non-numeric delivery or sequence fields.
- Parsing an invalid publication timestamp.
- Converting a direct stream message that lacks required headers.

Applications should select acknowledgement behavior based on delivery semantics. A normal acknowledgement confirms that the client published the command, while a double acknowledgement waits for a server response. Neither operation replaces application-level idempotency: consumers should still tolerate redelivery, especially after negative acknowledgements, timeouts, process termination, or network failures.

## Component Relationship Summary

| Component | Role | Main Collaborators |
| --- | --- | --- |
| `Message` | JetStream-aware inbound delivery wrapper | JetStream `Context`, consumer implementations, `Acker` |
| `Acker` | Detached acknowledgement capability | JetStream `Context`, NATS client |
| `AckKind` | Acknowledgement command vocabulary | `Message`, `Acker` |
| `Info` | Parsed delivery metadata | `Message::info`, JetStream reply subjects |
| `StreamMessage` | Typed direct stream read | Stream operations, NATS headers |
| `PublishMessage` | Fluent outbound publish builder | Header map, JetStream publisher |
| `OutboundMessage` | Publish-ready message value | JetStream publishing APIs |

## Testing Coverage In The Source

The source tests focus on protocol parsing and header safety. They verify:

- Header line breaks are sanitized in expected-stream values.
- Legacy seven-token acknowledgement subjects are parsed.
- v2 acknowledgement subjects with and without domains are parsed.
- Optional trailing tokens are retained while later unknown tokens are ignored.
- Invalid token counts are rejected.
- Incorrect prefixes are rejected.
- Non-numeric sequence values are rejected.

These tests protect compatibility across JetStream server acknowledgement subject formats and help prevent malformed metadata from being silently accepted.

## Dependency And Runtime Boundaries

Message Core depends on the base NATS message and header types, byte buffers, date-time parsing, asynchronous futures, and the JetStream `Context`. It uses the context's client for both ordinary acknowledgement publishes and confirmation subscriptions. Consumer pull and push modules determine how messages are delivered; Message Core determines how each delivered message is represented and acknowledged.

```mermaid
flowchart TD
    Consumer["Pull or Push Consumer"] --> Message["Message"]
    StreamRead["Direct Stream Read"] --> Convert["StreamMessage Conversion"]
    Convert --> StreamMessage["StreamMessage"]
    Message --> AckChoice{"Acknowledgement Choice"}
    AckChoice --> Ack["Ack or Ack With"]
    AckChoice --> DoubleAck["Double Ack"]
    AckChoice --> Split["Split Into Message And Acker"]
    Split --> Acker["Acker"]
    Ack --> ReplySubject["JetStream Reply Subject"]
    DoubleAck --> Inbox["Temporary Inbox"]
    Inbox --> ReplySubject
    Acker --> AckChoice
    ReplySubject --> Server["NATS JetStream Server"]
```

## Source And Ownership

Message Core is sourced from the `async_nats` implementation maintained in [`flamingo-stack/nats.rs`](https://github.com/flamingo-stack/nats.rs). In the OpenFrame ecosystem, the library artifact is consumed by OpenFrame client code; changes to public message, acknowledgement, or publish-builder behavior should therefore be evaluated as cross-component API changes.
