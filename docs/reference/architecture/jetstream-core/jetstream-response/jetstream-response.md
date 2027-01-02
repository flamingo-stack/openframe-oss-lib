# Jetstream Response

The Jetstream Response module provides the low-level response envelope used when the Rust NATS client receives a reply from JetStream. It models the two protocol outcomes that can result from a request: a structured JetStream error or a successfully decoded payload.

The module contains one public type, `Response<T>`. It is intentionally small and generic so higher-level JetStream features can reuse the same envelope for stream operations, consumer operations, publishing, key-value storage, and object storage without duplicating response parsing logic.

## Module Scope

Jetstream Response is part of the `async_nats` JetStream implementation supplied by the Flamingo Stack NATS Rust Client. In OpenFrame, the library code is assembled through the OpenFrame client dependency rather than implemented as an OpenFrame service endpoint.

The source is maintained in the upstream library file [JetStream response source](https://github.com/flamingo-stack/nats.rs/blob/54d884cad95605a101fd094c89fdea6916a12f28/async-nats/src/jetstream/response.rs).

## Responsibilities

Jetstream Response has four focused responsibilities:

- Represent a successful JetStream reply with an arbitrary decoded Rust value.
- Represent a JetStream failure with the library's structured error type.
- Give deserialization a single untagged envelope for both protocol outcomes.
- Preserve the response distinction for callers that need to branch between success and failure.

It does not send requests, perform retries, interpret operation-specific payloads, or expose a public HTTP or GraphQL endpoint. Those concerns belong to the JetStream context, stream, consumer, message, and publishing modules that consume the envelope.

## Architecture Overview

The response type sits at the boundary between a serialized JetStream reply and typed library behavior. A request-specific operation supplies the type parameter `T`, while the response module selects the success or error variant during deserialization.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> Nats["async_nats JetStream Client"]
    Nats --> Request["JetStream Request"]
    Request --> Wire["Serialized JetStream Reply"]
    Wire --> Decoder["Serde Deserializer"]
    Decoder --> Envelope["Response<T>"]
    Envelope --> Success["Ok(T)"]
    Envelope --> Failure["Err(Error)"]
    Success --> Operation["Higher-Level JetStream Operation"]
    Failure --> Operation
```

The `Response<T>` type is therefore a protocol adapter, not a domain model. The success payload remains operation-specific, and the error payload remains centralized in the JetStream error implementation.

## Core Type

### `Response<T>`

`Response<T>` is a public enum with two variants:

```rust
enum Response<T> {
    Err { error: super::errors::Error },
    Ok(T),
}
```

The type derives `Debug` and `Deserialize`:

- `Debug` supports diagnostics, logging, and test assertions.
- `Deserialize` allows a serialized JetStream reply to become a typed response.
- `T` represents the successful operation-specific payload.
- `super::errors::Error` represents a structured JetStream failure.

The error variant uses a named field, `error`, because JetStream error replies carry an error object. The success variant stores the decoded value directly, which keeps successful call sites concise and avoids an additional wrapper around the operation result.

## Response Variants

| Variant | Contents | Meaning |
|---|---|---|
| `Ok(T)` | The operation-specific payload | JetStream accepted the request and returned a successful result. |
| `Err { error }` | A JetStream error | JetStream returned an application or protocol-level failure. |

The distinction is important because a reply can be successfully deserialized while still describing a failed JetStream operation. Transport-level receipt and application-level success are separate outcomes.

## Deserialization Model

The enum uses Serde's `untagged` representation. This means the serialized reply is matched against the shape of the variants rather than requiring an explicit discriminator such as `kind: "ok"` or `kind: "error"`.

```rust
#[derive(Debug, Deserialize)]
#[serde(untagged)]
pub enum Response<T> {
    Err { error: super::errors::Error },
    Ok(T),
}
```

At a high level, decoding follows this process:

```mermaid
flowchart TD
    Start["JetStream Reply Arrives"] --> Decode["Attempt Serde Deserialization"]
    Decode --> ErrorShape{"Matches Error Shape?"}
    ErrorShape -->|"Yes"| ErrorVariant["Create Err { error }"]
    ErrorShape -->|"No"| PayloadShape{"Matches T Payload?"}
    PayloadShape -->|"Yes"| SuccessVariant["Create Ok(T)"]
    PayloadShape -->|"No"| DecodeFailure["Return Deserialization Failure"]
    ErrorVariant --> Caller["Operation Handles Response"]
    SuccessVariant --> Caller
    DecodeFailure --> Caller
```

Because the representation is untagged, the concrete error shape and the success payload shape must be sufficiently distinguishable for the operation being decoded. The operation's response type determines what `T` accepts; this module does not validate operation-specific fields itself.

## Request And Response Flow

JetStream operations generally construct a request through a higher-level context or resource object, send it through the NATS client, and decode the reply into an operation-specific `Response<T>`.

```mermaid
sequenceDiagram
    participant Operation as JetStream Operation
    participant Client as NATS Client
    participant Server as JetStream Server
    participant Decoder as Response Decoder
    Operation->>Client: Send request
    Client->>Server: Publish request over NATS
    Server-->>Client: Return success or error reply
    Client->>Decoder: Deserialize as Response<T>
    Decoder-->>Operation: Return Ok(T) or Err(error)
    Operation->>Operation: Apply operation-specific handling
```

The module's contribution is the final normalization step. Every caller receives a common result shape even though the successful payload can vary by operation.

## Integration With JetStream Modules

Jetstream Response is a shared low-level building block for the surrounding JetStream hierarchy:

- Jetstream Context coordinates requests and resource management.
- Jetstream Stream performs stream administration and stream data operations.
- Jetstream Consumer manages consumer configuration, information, and delivery behavior.
- Jetstream Message represents delivered and published messages, acknowledgements, and message metadata.
- Jetstream Publish represents publish acknowledgements.
- Jetstream Key-Value and Jetstream Object Store expose storage operations built on JetStream streams.

These modules own the meaning of their success payloads. Jetstream Response owns only the common success-or-error boundary, so it avoids coupling the response envelope to stream, consumer, message, or storage schemas.

```mermaid
flowchart TD
    Context["JetStream Context"] --> Stream["Stream Operations"]
    Context --> Consumer["Consumer Operations"]
    Context --> Publish["Publish Operations"]
    Context --> KeyValue["Key-Value Operations"]
    Context --> ObjectStore["Object Store Operations"]
    Stream --> Response["Response<T>"]
    Consumer --> Response
    Publish --> Response
    KeyValue --> Response
    ObjectStore --> Response
    Response --> Ok["Operation Payload"]
    Response --> Error["JetStream Error"]
```

## Error Handling

Consumers should treat `Err { error }` as a JetStream-level failure rather than as an absent or malformed success value. The structured error can be logged, converted into a higher-level library error, or used to decide whether an operation is retryable. The response module itself does not classify errors or choose retry behavior.

A conceptual handling pattern is:

```rust
match response {
    Response::Ok(value) => {
        // Continue with the operation-specific result.
    }
    Response::Err { error } => {
        // Inspect, log, convert, or propagate the JetStream error.
    }
}
```

The exact handling policy belongs to the caller because retryability and user-facing behavior depend on the operation. For example, a publish failure may be handled differently from a consumer configuration failure.

## Generic Payload Contract

The generic parameter provides the module's extensibility:

- `Response<PublishAck>` can represent a publish acknowledgement or a JetStream error.
- `Response<StreamInfo>` can represent stream information or a JetStream error.
- `Response<ConsumerInfo>` can represent consumer information or a JetStream error.
- A storage-specific response can use its own decoded payload without changing the envelope.

These examples describe the type contract rather than claiming that every operation exposes the exact Rust type shown at its public boundary. The important property is that each caller selects a payload type appropriate to its operation.

## Invariants And Design Considerations

### One Of Two Outcomes

A value of `Response<T>` is either a success payload or a structured error. It cannot contain both variants at the same time, and there is no third state for an operation-specific result.

### Error Shape Is Shared

All error responses use the same `super::errors::Error` type. This keeps error decoding consistent across JetStream operations and gives callers a common structure for diagnostics.

### Payload Shape Is Caller-Defined

The response module does not impose fields on `T`. The operation that invokes deserialization must provide a compatible type, and changes to an operation's response schema should be made in that operation's module.

### Transport Success Is Not Operation Success

Receiving a reply from the server does not imply that the requested operation succeeded. Callers must inspect the enum variant before using the payload.

### Untagged Decoding Requires Shape Compatibility

Because Serde identifies variants by their serialized shape, adding ambiguous fields or changing the error representation can affect deserialization. Changes to the shared error schema should therefore be evaluated against all JetStream operations that use this envelope.

## Testing And Diagnostics Guidance

When testing a consumer of Jetstream Response, cover both branches:

1. Decode a representative successful reply into `Response<T>` and verify the payload.
2. Decode a representative JetStream error reply and verify the `Err` variant and its structured error.
3. Verify that the caller does not treat an error reply as a successful empty payload.
4. Exercise operation-specific conversion or propagation of the error.

The derived `Debug` implementation makes the value suitable for failure messages and diagnostic logs. Avoid logging sensitive request or payload data solely because the response can be formatted with `Debug`; apply the consuming application's redaction policy.

## Operational Boundaries

Jetstream Response does not own configuration, authentication, connection management, delivery scheduling, acknowledgement timing, or persistence. Those concerns remain in the NATS client and the surrounding JetStream modules. As a result, changing this module normally affects response decoding and type contracts, not server configuration or network topology.

## Extension Guidance

When extending this module:

- Preserve the distinction between `Ok(T)` and `Err { error }`.
- Keep the success payload generic rather than introducing operation-specific fields here.
- Confirm that any error-shape change remains compatible with untagged Serde decoding.
- Update callers and tests that pattern-match the enum.
- Review the upstream NATS Rust Client source because this module is supplied by that library.

The module is deliberately minimal. Most new JetStream behavior should be implemented in the operation-specific context, stream, consumer, message, publishing, key-value, or object-store code rather than by adding behavior to the response envelope.

## Summary

Jetstream Response is the common deserialization boundary for JetStream replies in `async_nats`. Its generic `Response<T>` enum normalizes every request into one of two outcomes: `Ok(T)` for a decoded operation result or `Err { error }` for a structured JetStream failure. By keeping the envelope generic and behavior-free, the module provides consistent error handling across the JetStream subsystem while leaving operation-specific semantics to the modules that initiate each request.
