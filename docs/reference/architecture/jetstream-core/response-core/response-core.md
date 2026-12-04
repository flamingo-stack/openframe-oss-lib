# Response Core

The Response Core module defines the low-level result envelope used by NATS JetStream request APIs. Its single generic enum, `Response<T>`, converts a JSON response into either a successful application value or a structured JetStream error.

The implementation belongs to the `async_nats` library consumed by OpenFrame clients. It is sourced from the [NATS Rust client response implementation](https://github.com/flamingo-stack/nats.rs/blob/6945aea2c52311ab0049bb83a5b07e79924ec94e/async-nats/src/jetstream/response.rs).

## Purpose and Scope

Response Core provides a deliberately small boundary between JetStream protocol responses and Rust application code:

- It models the two response shapes returned by a JetStream request.
- It preserves successful response bodies as the caller-selected type `T`.
- It deserializes protocol errors into the shared JetStream error type.
- It uses Serde's untagged representation, so no explicit discriminator field is required in the wire payload.
- It exposes no transport, retry, publishing, acknowledgement, or persistence behavior.

The module is therefore a response-decoding primitive rather than a service layer. Request orchestration is performed by the surrounding JetStream context and operation-specific modules.

## Architectural Position

Response Core sits below the JetStream request APIs and above the wire-format decoder. A request operation supplies the expected success type, while the response decoder selects `Ok(T)` or `Err` based on the fields present in the payload.

```mermaid
flowchart LR
    Client["OpenFrame Client"] --> JetStream["JetStream Request API"]
    JetStream --> Decoder["Serde Deserializer"]
    Decoder --> Response["Response<T>"]
    Response --> Success["Ok(T)"]
    Response --> Failure["Err { error: Error }"]
    Success --> Consumer["Operation Consumer"]
    Failure --> Consumer
```

The surrounding `async_nats` JetStream implementation supplies the request and transport context. Response Core only represents the decoded outcome.

## Core Component

### `Response<T>`

`Response<T>` is a public, generic, untagged enum with two variants:

| Variant | Payload | Meaning |
| --- | --- | --- |
| `Ok(T)` | Any value that can be deserialized as `T` | The JetStream request completed successfully. |
| `Err { error: super::errors::Error }` | An object containing an `error` field | JetStream returned a protocol-level error. |

The enum derives `Debug` and `Deserialize`. `Debug` supports diagnostics and logging, while `Deserialize` enables direct conversion from the serialized JetStream response.

## Response Decoding

Because the enum uses `#[serde(untagged)]`, Serde attempts to match the response against the variant shapes rather than looking for a tag such as `type` or `status`. The success branch carries the generic response body directly. The error branch requires an object whose `error` member can be decoded as the parent JetStream error type.

```mermaid
flowchart TD
    Start["JetStream Response Payload"] --> Shape{"Matches Error Object?"}
    Shape -->|"Yes"| Error["Deserialize error as Error"]
    Shape -->|"No"| Value["Deserialize payload as T"]
    Error --> ErrVariant["Return Err { error } "]
    Value --> OkVariant["Return Ok(T)"]
    ErrVariant --> Caller["Return Result to Caller"]
    OkVariant --> Caller
```

The enum does not itself validate business semantics. A payload that is syntactically valid for `T` is accepted as `Ok(T)`; operation-specific validation remains the responsibility of the caller or the surrounding API.

## Data Flow

A typical request follows this sequence:

1. A JetStream operation sends a request through the NATS client.
2. JetStream returns a serialized success or error response.
3. Serde examines the response shape while deserializing `Response<T>`.
4. A successful body becomes `Response::Ok(value)`.
5. A protocol error becomes `Response::Err { error }`.
6. The operation-specific caller handles the selected variant.

```mermaid
sequenceDiagram
    participant Caller as "JetStream Caller"
    participant Transport as "NATS Transport"
    participant Server as "JetStream Server"
    participant Decoder as "Serde Decoder"
    Caller->>Transport: Send request
    Transport->>Server: Publish request
    Server-->>Transport: Return response payload
    Transport-->>Decoder: Provide serialized payload
    Decoder-->>Caller: Return Response<T>
    alt successful response
        Caller->>Caller: Handle Ok(T)
    else protocol error
        Caller->>Caller: Handle Err { error }
    end
```

## Type and Dependency Relationships

The component has two type-level dependencies:

- `serde::Deserialize` supplies the derive macro used to decode the enum.
- `super::errors::Error` supplies the structured JetStream error type for the `Err` variant.

The generic parameter `T` is supplied by the operation that knows the expected success payload. This keeps Response Core independent of individual JetStream resources such as streams, consumers, key-value buckets, or object stores.

```mermaid
classDiagram
    class Response~T~ {
        <<enum>>
        Ok(T)
        Err(Error)
    }
    class Error {
        <<JetStream protocol error>>
    }
    class Deserialize {
        <<Serde trait>>
    }
    Response~T~ ..> Error : stores in Err
    Response~T~ ..> Deserialize : derives
```

At the repository ecosystem level, the implementation is part of the `async_nats` Rust client dependency. The repository graph records `async_nats` version `0.53.1` as an upstream Cargo dependency for OpenFrame OSS Library. The source file is maintained in the separate NATS Rust client repository linked above.

## Usage Model

A caller chooses a concrete success type when decoding a response. The following illustrative example shows the handling pattern without depending on a particular JetStream operation:

```rust
use async_nats::jetstream::response::Response;

fn handle_response<T>(response: Response<T>) {
    match response {
        Response::Ok(value) => {
            // Continue with the operation-specific success value.
            let _ = value;
        }
        Response::Err { error } => {
            // Convert, log, or propagate the JetStream protocol error.
            eprintln!("JetStream request failed: {error:?}");
        }
    }
}
```

The exact construction of `Response<T>` is normally performed by Serde through an enclosing JetStream API. Callers generally consume the enum rather than instantiate it manually.

## Error Handling Semantics

`Response::Err` represents a JetStream-level failure returned in the response body. It is distinct from transport or deserialization failures:

- A transport failure occurs before a response payload can be decoded and is handled by the request API's transport result.
- A deserialization failure occurs when the payload cannot be interpreted as the expected response shape or `T`.
- A `Response::Err` value means the payload was decoded as the protocol's structured error response.
- A `Response::Ok(T)` value means the response was decoded as the expected success value, not necessarily that every application-level invariant has been checked.

This separation allows callers to distinguish communication failures from server-reported JetStream failures and successful operation results.

## Design Characteristics

### Generic Success Payloads

Using `T` allows one response envelope to support many JetStream operations without coupling the response module to resource-specific data structures.

### Untagged Wire Representation

The untagged representation matches JetStream's response shapes directly and avoids an artificial wrapper field. It also keeps the module compatible with response types defined elsewhere in the JetStream implementation.

### Minimal Responsibility

Response Core has no mutable state, asynchronous methods, retry policy, timeout handling, or logging side effects. Its responsibility ends after response-shape modeling and deserialization.

### Debug Visibility

The derived `Debug` implementation makes both successful and failed decoded values inspectable during diagnostics, tests, and caller-side logging.

## Boundaries and Non-Responsibilities

The following concerns belong to surrounding modules rather than Response Core:

- Establishing or configuring a NATS connection.
- Selecting a JetStream domain or API prefix.
- Publishing requests and waiting for acknowledgements.
- Managing streams, consumers, key-value stores, or object stores.
- Applying retries, backpressure, deadlines, or concurrency limits.
- Translating protocol errors into product-specific errors.
- Validating operation-specific business rules.

Keeping these concerns outside the enum preserves a stable, reusable response boundary for all JetStream operations.

## Testing and Maintenance Guidance

Changes to `Response<T>` should preserve the wire compatibility expected by JetStream callers. Maintainers should verify at least the following cases when modifying the component:

1. A representative success payload deserializes into `Response::Ok(T)`.
2. A structured JetStream error payload deserializes into `Response::Err`.
3. Invalid success and error payloads produce a deserialization failure rather than a misleading successful value.
4. The generic success type remains usable for the operation-specific response models.
5. Debug output remains sufficient to identify the selected variant during diagnostics.

Because this is a public library type, changes to its variants or serialization behavior can affect downstream OpenFrame clients and any other consumer of the `async_nats` JetStream API.

## Summary

Response Core is the low-level response envelope for JetStream requests. `Response<T>` offers a compact, generic representation of either a decoded success value or a structured JetStream error. Its Serde-based, untagged decoding keeps protocol handling centralized while leaving transport, operation orchestration, and application semantics to the surrounding layers.
