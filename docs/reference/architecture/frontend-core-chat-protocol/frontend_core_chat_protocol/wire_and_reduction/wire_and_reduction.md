# Wire, Decoding, and Reduction

## Purpose

The Wire, Decoding, and Reduction sub-module converts transport bytes and backend events into validated `UiChunk` values, then applies those chunks to immutable `ChatMessage` state.

## Components

- `UiChunk`, `ChatStreamEntry`, and `UiChunkDecoder` define the SSE protocol and its terminal behavior.
- `createUiChunkDecoder` handles fragmented UTF-8, SSE `data:` events, `[DONE]`, malformed JSON, and incomplete connections.
- `MingoDecoder` maps NATS and persisted GraphQL events into one or more chunks while enforcing stream-sequence idempotency.
- `WireState` tracks text offsets, the current message id, transient callbacks, and message-id creation.
- `applyChunk` reduces one chunk into one part list; `applyChunkToMessages` locates a referenced tool or escalation part across messages before reducing.
- `UiMessageWriter` writes encoded chunks and reduces the same chunks for persistence.

## Data Flow

```mermaid
flowchart TD
    Bytes["SSE Bytes"] --> Framer["SSE Framer"]
    Framer --> Validator["Chunk Validation"]
    Events["NATS or GraphQL Event"] --> Mingo["Mingo Decoder"]
    Mingo --> Validator
    Validator --> Entry["Chat Stream Entry"]
    Entry --> Reducer["applyChunkToMessages"]
    Reducer --> State["Immutable Chat Messages"]
    State --> UI["Renderer"]
```

## Reduction Rules

Text deltas continue the most recent text part and record offsets by wire text id. Text-end rebases citations and inserts unique source parts. Reasoning is kept in stream order and is removed when rows are stored. Tool chunks are monotonic: late or duplicated output cannot move a final tool back to an earlier state. Data chunks with ids replace matching parts, while transient chunks are reported to the host and do not become parts.

The reducer is copy-on-write. An unchanged redelivery returns the original array or message reference, which preserves memoization. `WireState` itself is mutable and must be advanced once per chunk outside a React state updater.

## Failure Handling

A finish or abort closes streaming text and reasoning. A transport ending without a terminal chunk produces an interrupted finish. Unknown chunk types are ignored by the decoder so a newer backend can add protocol values without breaking older clients.
