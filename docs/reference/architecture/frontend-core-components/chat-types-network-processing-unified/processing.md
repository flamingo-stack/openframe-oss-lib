# Processing

The Processing module defines the contracts used to transform incoming chat-stream data into application messages and to manage the lifecycle of stream consumption. It is a TypeScript type-only module: it does not implement buffering, scheduling, parsing, or persistence itself. Instead, it gives stream-processing implementations a stable vocabulary for configuration, runtime state, and chunk buffering.

The module is located in the frontend chat type system and is designed to work with network-layer `ChunkData` values and chat-domain values such as `AssistantType` and `ChatApprovalStatus`.

## Responsibilities

The Processing module has four primary responsibilities:

- Describe optional message-enrichment and filtering settings through `MessageProcessingOptions`.
- Define the lifecycle contract for a stream processor through `StreamProcessor`.
- Expose observable processor state through `StreamState`.
- Define a bounded or unbounded chunk-buffer contract through `BufferManager` and `BufferOptions`.

The module intentionally separates policy from execution. A processor decides how to interpret chunks and update messages, while a buffer decides when chunks are retained, flushed, cleared, or discarded.

## Architecture Overview

```mermaid
flowchart LR
    Network["Network stream"] --> Chunk["ChunkData"]
    Chunk --> Buffer["BufferManager"]
    Buffer --> Processor["StreamProcessor"]
    Options["MessageProcessingOptions"] --> Processor
    Processor --> State["StreamState"]
    Processor --> Messages["Processed chat messages"]
    BufferOptions["BufferOptions"] --> Buffer
    Approval["Approval and escalation state"] --> Options
```

`ChunkData` is the transport-facing input. `BufferManager` handles temporary accumulation, and a `StreamProcessor` consumes buffered chunks using message-processing options. `StreamState` makes lifecycle and error information available to callers.

## Type Relationships

```mermaid
classDiagram
    class MessageProcessingOptions {
        +string assistantName
        +AssistantType assistantType
        +string assistantAvatar
        +string chatTypeFilter
        +Record approvalStatuses
        +Record escalationOfferStates
    }

    class StreamProcessor {
        +start()
        +stop()
        +pause()
        +resume()
        +reset()
        +getState() StreamState
    }

    class StreamState {
        +boolean isActive
        +boolean isPaused
        +number messagesProcessed
        +number chunksBuffered
        +Date lastProcessedAt
        +Array errors
    }

    class BufferManager {
        +add(chunk)
        +flush() ChunkData[]
        +clear()
        +size() number
        +isEmpty() boolean
        +isFull() boolean
    }

    class BufferOptions {
        +number maxSize
        +number flushInterval
        +Function onFlush
        +Function onOverflow
    }

    StreamProcessor --> StreamState : reports
    BufferManager --> BufferOptions : configured by
    StreamProcessor --> BufferManager : consumes
```

## Message Processing Options

`MessageProcessingOptions` configures how a consumer presents and filters processed chat messages. All fields are optional, allowing an implementation to use the documented defaults or to supply only the behavior that differs from those defaults.

| Field | Type | Purpose |
| --- | --- | --- |
| `assistantName` | `string` | Assistant name displayed for assistant messages. The documented default is `Fae`. |
| `assistantType` | `AssistantType` | Assistant classification used for styling. The documented default is `fae`. |
| `assistantAvatar` | `string` | Avatar URL associated with assistant messages. |
| `chatTypeFilter` | `string` | Optional chat-type filter, such as `CLIENT_CHAT`. |
| `approvalStatuses` | `Record<string, ChatApprovalStatus>` | Client-known approval statuses keyed by approval ID. These values take precedence when the corresponding row is not present on fetched pages. |
| `escalationOfferStates` | `Record<string, ChatApprovalStatus>` | Terminal escalation-offer states keyed by offer ID, including states learned from live chunks before persisted rows are fetched. |

### Approval State Precedence

The two status maps address a pagination and timing problem. A client may receive a live update before the related persisted row appears in a fetched page. The known client-side status therefore wins over an incomplete or stale page result.

```mermaid
flowchart TD
    Live["Live chunk or client-known status"] --> Known["Known status map"]
    Page["Fetched message or approval page"] --> Persisted["Persisted row status"]
    Known --> Decision{{"Known status available?"}}
    Decision -->|"Yes"| Effective["Use known status"]
    Decision -->|"No"| Persisted
    Effective --> Output["Effective message state"]
    Persisted --> Output
```

`escalationOfferStates` follows the same principle for escalation offers. An offer and its resolution can be stored as separate rows, so the live terminal state may be authoritative even when the resolution row is absent from the current page.

## Stream Processor Lifecycle

`StreamProcessor` is a control-plane interface. It does not prescribe whether processing is timer-driven, event-driven, promise-based, or connected to a WebSocket or another transport. Implementations must provide six operations:

- `start()` begins processing.
- `stop()` ends processing and should release or detach active processing resources.
- `pause()` temporarily suspends processing without necessarily discarding buffered data.
- `resume()` continues processing after a pause.
- `reset()` returns the processor to an initial logical state.
- `getState()` returns the current `StreamState` snapshot.

A typical lifecycle is shown below.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Active: start
    Active --> Paused: pause
    Paused --> Active: resume
    Active --> Idle: stop
    Paused --> Idle: stop
    Active --> Idle: reset
    Paused --> Idle: reset
    Idle --> [*]
```

The interface does not define whether repeated operations are no-ops or errors. Implementations should document their idempotency behavior and keep `getState()` consistent with the chosen policy.

## Stream State

`StreamState` is the processor's operational snapshot:

- `isActive` indicates whether processing is currently running.
- `isPaused` indicates whether processing is temporarily suspended.
- `messagesProcessed` counts messages processed by the implementation.
- `chunksBuffered` reports the number of chunks currently waiting in the buffer or otherwise pending processing, depending on the implementation's accounting policy.
- `lastProcessedAt` optionally records the time of the most recent successful processing activity.
- `errors` stores timestamped error descriptions as `{ timestamp: Date; error: string }` entries.

Because `lastProcessedAt` and `errors` are optional or historical fields, consumers should handle an uninitialized processor and an empty error history. The type does not impose a maximum error-history length; implementations may need an eviction policy for long-lived streams.

## Buffer Management

`BufferManager` abstracts temporary storage of network chunks. Its operations are deliberately small so that an implementation can use an array, queue, ring buffer, or another data structure without exposing that choice to the processor.

| Operation | Contract |
| --- | --- |
| `add(chunk)` | Adds one `ChunkData` value to the buffer. Overflow behavior is configured by the implementation. |
| `flush()` | Returns buffered chunks and represents a flush boundary. Implementations should define whether the buffer is empty afterward; the natural contract is to remove returned chunks. |
| `clear()` | Removes buffered chunks without processing them. |
| `size()` | Returns the current number of buffered chunks. |
| `isEmpty()` | Reports whether no chunks are buffered. |
| `isFull()` | Reports whether the configured capacity has been reached. |

### Buffer Options

`BufferOptions` configures optional capacity and flush behavior:

- `maxSize` provides a capacity limit.
- `flushInterval` provides a time-based flush interval, typically expressed in milliseconds by the implementation convention.
- `onFlush` receives the chunks released by a flush.
- `onOverflow` receives chunks dropped or otherwise rejected because the buffer exceeded capacity.

The type does not specify whether `maxSize` is mandatory, whether an overflow drops the oldest or newest chunks, or whether `flushInterval` is enabled when set to zero. Those choices belong to the concrete buffer implementation and should be made explicit in its documentation.

## Processing Flow

```mermaid
sequenceDiagram
    participant Source as Network source
    participant Buffer as Buffer manager
    participant Processor as Stream processor
    participant UI as Chat consumer

    Source->>Buffer: add ChunkData
    Buffer-->>Processor: flush buffered chunks
    Processor->>Processor: transform and filter messages
    Processor->>Processor: update approval and escalation state
    Processor-->>UI: expose processed messages
    Processor-->>UI: expose StreamState
```

The flow supports both interval-based and event-based processing. A source can add chunks continuously, while the processor consumes them at flush boundaries. Message options are applied during transformation, and status maps preserve terminal client-known state when fetched data is incomplete.

## Operational Invariants

Implementations built on these contracts should preserve the following invariants:

1. A paused processor does not process new chunks until resumed, unless its documented behavior explicitly allows drain-on-pause.
2. `isActive` and `isPaused` describe compatible states. A paused processor is normally active but suspended; an implementation should not expose contradictory combinations without documenting them.
3. `messagesProcessed` and `chunksBuffered` are monotonic only within a processing session; `reset()` may establish new counters.
4. A flush callback receives the same logical chunks returned by the flush operation.
5. Overflow handling is observable through `onOverflow` when chunks are dropped.
6. Client-known approval and escalation states take precedence over absent or stale fetched rows.
7. Error entries include the time and a human-readable string so monitoring and UI layers do not need to depend on an exception class.

## Integration Guidance

When implementing a processor:

1. Construct a `BufferManager` with an explicit capacity and flush policy when stream volume is unpredictable.
2. Add incoming `ChunkData` values without mutating them unless the transport contract permits mutation.
3. On flush, transform chunks into domain messages and apply `MessageProcessingOptions`.
4. Update approval and escalation state from live events before reconciling fetched pages.
5. Update `StreamState` after each processing boundary, including the buffered count and processing timestamp.
6. Record recoverable failures in `errors` and decide whether processing continues, pauses, or stops.
7. Make `stop()` and `reset()` clear timers, subscriptions, and other resources owned by the implementation.

## Source Components

The module is defined by the following interfaces in `openframe-frontend-core/src/components/chat/types/processing.types.ts`:

- `MessageProcessingOptions`
- `StreamProcessor`
- `StreamState`
- `BufferManager`
- `BufferOptions`

The module imports `AssistantType` and `ChatApprovalStatus` from the chat type definitions and `ChunkData` from the network type definitions. These imports establish the module's boundary: processing owns orchestration contracts, while chat and network type modules own the domain and transport shapes.
