# Jetstream Message

The Jetstream Message module is the message-modeling and delivery-control layer of the `async_nats` JetStream client. It wraps core NATS messages with JetStream metadata, provides builders for publishing messages with stream expectations, and exposes acknowledgement operations for consumer deliveries.

The module is implemented in the NATS Rust client and consumed at runtime by OpenFrame clients through the `async_nats` artifact. Its source is available in [the NATS Rust client message implementation](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/message.rs).

## Module Role

Jetstream Message sits between the core NATS message transport and the higher-level JetStream context, stream, and consumer APIs. It has two complementary responsibilities:

- Represent inbound messages delivered by JetStream consumers or read directly from a stream.
- Construct outbound publish messages with payloads, headers, deduplication identifiers, optimistic-concurrency expectations, and optional time-to-live settings.
- Translate acknowledgement intent into the wire values understood by the JetStream server.
- Parse acknowledgement reply subjects into stream, consumer, sequence, delivery, and pending-message metadata.
- Preserve acknowledgement capability even when application code separates message data from its delivery handle.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> AsyncNats["async_nats JetStream API"]
    AsyncNats --> Context["JetStream Context"]
    Context --> Message["Jetstream Message"]
    Message --> Core["Core NATS Message"]
    Message --> Server["JetStream Server"]
    Consumer["Consumer APIs"] --> Message
    Stream["Stream APIs"] --> Message
```

## Architecture Overview

The module is centered on four message representations and two acknowledgement abstractions:

- `Message` owns a core NATS message and a JetStream context. It is the primary inbound consumer-delivery type.
- `StreamMessage` is a normalized representation for messages read directly from a stream without a consumer. It extracts stream headers into typed fields.
- `OutboundMessage` is the publish-ready representation that carries a subject, payload, and optional headers.
- `PublishMessage` is a fluent builder used to assemble an `OutboundMessage`.
- `Acker` retains the context and reply subject needed to acknowledge a message after the original `Message` has been split or dropped.
- `Info` describes delivery metadata parsed from a JetStream acknowledgement reply subject.

```mermaid
classDiagram
    class Message {
        +crate::Message message
        +Context context
        +ack() Result
        +ack_with(kind) Result
        +double_ack() Result
        +double_ack_with(kind) Result
        +info() Result
        +split() (crate::Message, Acker)
    }
    class StreamMessage {
        +Subject subject
        +u64 sequence
        +HeaderMap headers
        +Bytes payload
        +DateTime time
    }
    class PublishMessage {
        +Bytes payload
        +HeaderMap headers
        +build()
        +payload(payload)
        +headers(headers)
        +header(name, value)
        +outbound_message(subject)
    }
    class OutboundMessage {
        +Subject subject
        +Bytes payload
        +HeaderMap headers
    }
    class Acker {
        -Context context
        -Option Subject reply
        +ack() Result
        +ack_with(kind) Result
        +double_ack() Result
        +double_ack_with(kind) Result
    }
    class Info {
        +Option domain
        +Option acc_hash
        +stream
        +consumer
        +i64 delivered
        +u64 stream_sequence
        +u64 consumer_sequence
        +u64 pending
        +DateTime published
        +Option token
    }
    class AckKind {
        <<enumeration>>
        Ack
        Nak(Duration)
        Progress
        Next
        Term
    }
    PublishMessage --> OutboundMessage : builds
    Message --> Acker : splits into
    Message --> Info : parses reply subject
    Message --> AckKind : accepts
    Acker --> AckKind : accepts
```

## Inbound Message Handling

### Consumer Messages

`Message` dereferences to the underlying `crate::Message`, so existing NATS message access remains available while JetStream-specific behavior is added. The wrapper stores the `Context` required to publish acknowledgements back to the server.

A consumer-delivered message is acknowledged through the reply subject supplied by JetStream. If no reply subject exists, acknowledgement methods return an error indicating that the message is not a JetStream message.

The standard `ack` operation publishes an empty payload to the reply subject. `ack_with` publishes the byte representation of an `AckKind`, allowing callers to acknowledge, negatively acknowledge, extend the acknowledgement window, request the next pull message, or terminate redelivery.

### Separating Data From Acknowledgement

`Message::split` removes the reply subject from the wrapped core message and returns two values:

1. The core NATS message, which can be transformed, stored, or passed to another layer.
2. An `Acker`, which retains only the context and reply information necessary for later acknowledgement.

This reduces the retained object size when application code no longer needs the JetStream wrapper but must acknowledge asynchronously.

```mermaid
sequenceDiagram
    participant Consumer as Consumer API
    participant Message as Jetstream Message
    participant Worker as Application Worker
    participant Acker as Acker
    participant Server as JetStream Server
    Consumer->>Message: Deliver message with reply subject
    Message->>Worker: split()
    Message-->>Worker: Core message
    Message-->>Acker: Context and reply subject
    Worker->>Acker: Process or transform payload
    Acker->>Server: Publish acknowledgement
    Server-->>Acker: Acknowledgement accepted
```

## Acknowledgement Semantics

`AckKind` maps application intent to JetStream wire values:

| Variant | Wire value | Meaning |
| --- | --- | --- |
| `Ack` | `+ACK` | Processing completed successfully. |
| `Nak(None)` | `-NAK` | Processing should be retried. |
| `Nak(Some(duration))` | `-NAK {"delay":...}` | Retry after the specified nanosecond delay. |
| `Progress` | `+WPI` | Work is still in progress; extend the acknowledgement window. |
| `Next` | `+NXT` | Acknowledge and request the next message, for pull-mode consumers. |
| `Term` | `+TERM` | Stop redelivery without marking processing as successful. |

The ordinary `ack` and `double_ack` methods are shorthand for successful acknowledgement. The corresponding `ack_with` and `double_ack_with` methods accept any `AckKind`.

### Confirmed Acknowledgements

`double_ack` and `double_ack_with` use a request-reply exchange:

1. Create a fresh client inbox.
2. Subscribe to that inbox.
3. Publish the acknowledgement to the JetStream reply subject with the inbox as the reply subject.
4. Wait for a server response using the context's configured timeout.
5. Return success when a response arrives, or return a timeout/subscription error otherwise.

This confirms that the server received the acknowledgement. It does not make application processing inherently transactional, so callers should still design processing and retry behavior carefully.

```mermaid
flowchart TD
    Start["Start confirmed acknowledgement"] --> HasReply{"Reply subject available?"}
    HasReply -->|"No"| ReplyError["Return not a JetStream message error"]
    HasReply -->|"Yes"| Inbox["Create client inbox"]
    Inbox --> Subscribe["Subscribe to inbox"]
    Subscribe --> Publish["Publish acknowledgement with reply inbox"]
    Publish --> Wait["Wait with configured timeout"]
    Wait --> Response{"Server response received?"}
    Response -->|"Yes"| Success["Return success"]
    Response -->|"No, timeout"| Timeout["Return timeout error"]
    Response -->|"No, subscription dropped"| Dropped["Return subscription error"]
```

Acknowledgements are especially important for consumers using explicit or all-message acknowledgement policies. If required messages are not acknowledged, the server can redeliver them and the consumer may not advance as expected.

## Publish Message Construction

`PublishMessage` is a `Default`-based builder. It starts with an empty `Bytes` payload and no headers, then progressively adds publishing information:

- `payload` replaces the message payload.
- `headers` installs a complete header map.
- `header` inserts one header and creates the header map when needed.
- `outbound_message` converts the builder into an `OutboundMessage` for the JetStream publisher.

Header values and names use the core NATS conversion traits. Header insertion sanitizes carriage returns and line feeds in string values by replacing them with spaces, preventing a value from injecting additional header lines.

### Stream Consistency Headers

The builder provides helpers for server-side publishing constraints:

- `message_id` sets `Nats-Msg-Id`, which supports stream deduplication within the configured deduplication window.
- `expected_last_message_id` sets the expected previous message identifier.
- `expected_last_sequence` sets the expected last sequence for the stream.
- `expected_last_subject_sequence` sets the expected last sequence for the target subject.
- `expected_stream` restricts publication to the named stream.
- `ttl` sets `Nats-TTL` for a single message when the `server_2_11` feature is enabled.

These helpers let publishers express optimistic-concurrency and routing assumptions without manually constructing protocol headers.

```mermaid
flowchart LR
    Build["PublishMessage::build"] --> Payload["Set payload"]
    Payload --> Headers["Add headers"]
    Headers --> Constraints["Add ID, sequence, stream, or TTL constraints"]
    Constraints --> Outbound["Create OutboundMessage"]
    Outbound --> Publish["JetStream publisher"]
    Publish --> Server["JetStream stream"]
```

## Direct Stream Messages

`StreamMessage` represents a message obtained directly from a stream rather than through a consumer. Its `TryFrom<crate::Message>` implementation requires and parses these headers:

- `Nats-Sequence` becomes the `u64` stream sequence.
- `Nats-Time-Stamp` becomes a parsed RFC 3339 `DateTime`.
- `Nats-Subject` becomes the message subject.

The original headers and payload are retained. Conversion fails with `StreamMessageError` when a required header is missing or when a sequence or timestamp cannot be parsed. Errors are classified as `MissingHeader` or `ParseError`.

```mermaid
flowchart TD
    CoreMessage["Core NATS message"] --> HeadersPresent{"Required headers present?"}
    HeadersPresent -->|"No"| Missing["StreamMessageError::MissingHeader"]
    HeadersPresent -->|"Yes"| ParseSequence["Parse sequence"]
    ParseSequence --> SequenceValid{"Sequence valid?"}
    SequenceValid -->|"No"| ParseFailure["StreamMessageError::ParseError"]
    SequenceValid -->|"Yes"| ParseTime["Parse RFC 3339 timestamp"]
    ParseTime --> TimeValid{"Timestamp valid?"}
    TimeValid -->|"No"| ParseFailure
    TimeValid -->|"Yes"| StreamResult["Construct StreamMessage"]
```

## Delivery Metadata Parsing

`Message::info` interprets the message reply subject when it follows the `$JS.ACK.` format. The parser accepts both the older format and the newer domain-aware format:

- The older form supplies stream, consumer, delivery count, stream sequence, consumer sequence, publish timestamp, and pending count.
- The newer form also carries an optional domain, account hash, and optional trailing token.

The parser avoids allocating while splitting the subject and ignores tokens beyond the fields understood by this client. Invalid prefixes, unsupported token counts, missing values, and numeric or timestamp parse failures return an error.

The resulting `Info` structure exposes:

- `domain`: optional JetStream domain.
- `acc_hash`: optional account hash used for server routing.
- `stream` and `consumer`: delivery owners.
- `delivered`: number of delivery attempts.
- `stream_sequence` and `consumer_sequence`: stream and consumer positions.
- `pending`: messages known to remain for the consumer.
- `published`: publisher-to-server timestamp.
- `token`: optional server-provided trailing token that the client does not interpret.

```mermaid
flowchart LR
    Reply["$JS.ACK reply subject"] --> Prefix["Validate prefix"]
    Prefix --> Tokens["Split subject tokens"]
    Tokens --> Format{"Recognized token count?"}
    Format -->|"Legacy"| Legacy["Parse stream and consumer fields"]
    Format -->|"Domain-aware"| Modern["Parse domain, account hash, and fields"]
    Format -->|"Other"| Invalid["Return parse error"]
    Legacy --> Info["Return Info"]
    Modern --> Info
```

## Component Interactions

The module does not create streams or consumers. Those lifecycle responsibilities belong to the surrounding JetStream context, stream, and consumer modules. Jetstream Message supplies the value types and protocol operations those modules use at their boundaries.

- Consumer APIs produce `Message` values and depend on its acknowledgement methods.
- Stream APIs can produce direct `StreamMessage` values and consume `OutboundMessage` values through publishing paths.
- The JetStream context supplies the client and acknowledgement timeout used by `Message` and `Acker`.
- Core NATS supplies subjects, headers, payload bytes, reply subjects, and the underlying publish/subscribe operations.

```mermaid
flowchart TD
    Context["JetStream Context"] --> Consumer["Consumer delivery"]
    Consumer --> Inbound["Message"]
    Inbound --> Ack["Ack or double ack"]
    Inbound --> Split["Split into core message and Acker"]
    Split --> Worker["Application processing"]
    Worker --> Acker["Acker acknowledgement"]
    StreamRead["Direct stream read"] --> Direct["StreamMessage conversion"]
    Publisher["Publisher"] --> Builder["PublishMessage"]
    Builder --> Outbound["OutboundMessage"]
    Outbound --> Stream["JetStream stream"]
    Ack --> Context
    Acker --> Context
```

## Operational Guidance

### Choose the Appropriate Acknowledgement

Use `ack` when successful delivery can be recorded by sending the acknowledgement. Use `ack_with(AckKind::Nak(...))` when work must be retried, `Progress` when processing may exceed the acknowledgement window, and `Term` when redelivery should stop without treating the work as successful.

Use `double_ack` or `double_ack_with` when the application needs confirmation that the server received the acknowledgement. Configure the surrounding JetStream context with an appropriate acknowledgement timeout so the confirmation wait reflects the deployment's network and server conditions.

### Preserve Acknowledgement Ownership

Use `Message::split` when payload processing is decoupled from acknowledgement timing. Keep the returned `Acker` alive until processing completes, and do not assume that dropping the core message acknowledges delivery.

### Handle Direct-Stream Conversion Errors

Treat missing or malformed stream headers as protocol or server-response errors rather than as empty messages. Callers should surface, log, or retry these failures according to their stream-read policy.

### Use Publish Constraints Deliberately

Message identifiers and expected sequence headers provide deduplication and optimistic concurrency controls. They should be generated and selected consistently by the publishing application; mismatched expectations are expected to cause the server to reject publication rather than silently overwrite stream state.

## Testing Coverage in the Source

The source tests exercise the protocol-sensitive portions of the module, including:

- Header-line sanitization for expected stream names.
- Parsing legacy acknowledgement subjects.
- Parsing domain-aware acknowledgement subjects with and without a domain.
- Preserving an optional trailing token.
- Ignoring future tokens beyond the fields currently understood.
- Rejecting too few or unsupported token counts.
- Rejecting incorrect prefixes and non-numeric sequence fields.

Together, these tests protect compatibility across JetStream acknowledgement-subject formats while keeping the parser forward-tolerant for additional trailing fields.

## API Surface Summary

| Area | Primary components | Responsibility |
| --- | --- | --- |
| Inbound delivery | `Message`, `StreamMessage` | Represent consumer and direct-stream messages. |
| Acknowledgement | `AckKind`, `Acker` | Encode and send delivery outcomes. |
| Delivery metadata | `Info`, `info` | Decode acknowledgement reply subjects. |
| Outbound publishing | `PublishMessage`, `OutboundMessage` | Build publish payloads and protocol headers. |
| Error handling | `StreamMessageError`, `StreamMessageErrorKind` | Report direct-stream conversion failures. |

## Source and Ownership

Jetstream Message is supplied by the `async_nats` library from the [flamingo-stack/nats.rs repository](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/message.rs). In OpenFrame OSS Library, the relevant runtime behavior is inherited from that artifact rather than reimplemented in this repository. Changes to public message types, acknowledgement wire values, or parsing behavior should therefore be evaluated as compatibility changes for consumers of the published OpenFrame libraries.
