# Chat Engine And Transport

The Chat Engine And Transport module is the framework-facing runtime for OpenFrame chat. It turns either a live event tail or a request/response stream into one unified chat state, while keeping history, optimistic sends, approvals, model usage, dialog selection, and reconnect behavior consistent across chat surfaces.

The module lives in `openframe-frontend-core` and is designed around two host-provided ports:

- A transport that publishes turns to a live backend or opens a streamed turn.
- A history backend that reads and mutates dialogs and persisted messages.

The engine owns the protocol-independent behavior between those ports and the UI: decoding chunks, reducing them into stable message threads, hydrating history, coordinating reconnects, and exposing commands through `UnifiedChatState`.

## Architecture Overview

```mermaid
flowchart TD
    Host["Chat Host"] --> Engine["useChatEngine"]
    Engine --> Transport["Chat Transport"]
    Engine --> History["Chat History Backend"]
    Transport --> LiveTail["Live Tail or Stream"]
    LiveTail --> Processor["useChatChunkProcessor"]
    Processor --> Store["Chat Thread Store"]
    History --> Hydration["History Hydration"]
    Hydration --> Store
    Store --> State["Unified Chat State"]
    State --> Surfaces["Chat Surfaces"]
    Engine --> Dialogs["Dialog Management"]
    Dialogs --> State
```

The transport kind is fixed for the lifetime of an engine. A live-tail transport receives backend events through a subscription and publishes user actions separately. A stream transport sends a request whose asynchronous response contains the answer. Both paths converge on the thread store and reducer model.

## Core Responsibilities

### Transport Ports

[Chat Transport](chat_transport/chat_transport.md) defines the capability interfaces for live tails, streamed turns, NATS connections, and persisted dialog operations. It also provides the redelivery gate used by at-least-once tails and the NATS WebSocket and JetStream adapters.

### Thread State And Retention

[Thread Store](thread_store/thread_store.md) owns one stateful decoder and reducer sequence per key. It batches deltas, publishes reference-stable snapshots, hydrates historical messages, preserves approval and sequence state across LRU eviction, and supports dialogs with multiple sides.

### Engine Lifecycle

[Engine Lifecycle](engine_lifecycle/engine_lifecycle.md) documents `useChatEngine`, its managed and controlled dialog modes, capability-gated commands, connection state, refresh behavior, context integration, and dialog creation/new-dialog transitions.

### Chunk Processing And History

[Chunk Processing And History](chunk_processing_and_history/chunk_processing_and_history.md) covers raw chunk decoding, direct-message ownership, observers, approval projections, GraphQL history mapping, history pagination, and the merge rules that prevent live data from being lost during a read.

### Stream Turns

[Stream Turns](stream_turns/stream_turns.md) describes request/response turns, optimistic stream rows, server-minted dialogs, abort and stop semantics, approval continuation, refusal handling, and interrupted outcomes.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Surface as "Chat Surface"
    participant Engine as "Chat Engine"
    participant Backend as "Backend"
    participant Store as "Thread Store"

    Surface->>Engine: Send text or approval
    Engine->>Store: Add optimistic row and lock phase
    Engine->>Backend: Publish or open turn
    Backend-->>Engine: History page and live or streamed chunks
    Engine->>Store: Decode, deduplicate, reduce, and project
    Store-->>Engine: Stable thread snapshot
    Engine-->>Surface: Unified chat state
```

History is authoritative for persisted rows, but it is merged with rows produced while the page was in flight. A replaying tail resumes after the highest persisted stream sequence where possible. A non-replaying tail uses a catch-up read and buffers live events so ordering is preserved.

## Dialog Sides

A ticket can expose one dialog as separate client and administrator threads. `createChatDialogSidesStore` keys each thread by `(dialog, side)` and projects approvals and tool-run updates across sibling sides. The engine selects one side while the shared store keeps cross-side state synchronized.

## Consistency And Failure Handling

- **At-least-once delivery:** replaying tails pass events through `redeliveryGate`, keyed by dialog and stream sequence.
- **Optimistic sends:** the reducer records the expected echo so the backend echo does not draw a duplicate row.
- **Eviction safety:** non-displayed reducers are parked with their sequence cursor, approvals, pending echoes, and replay state before replacement.
- **Stale asynchronous work:** history reads and record reads are tagged to a dialog so a previous dialog cannot write into the newly selected one.
- **Capability gating:** list, archive, rename, approval, stop, escalation, and compaction affordances appear only when the host supplies the corresponding backend operation.
- **Refusals versus uncertain failures:** a known server refusal retracts optimistic content; an unknown failure leaves an explanatory failed turn because the backend may have accepted the request.

## Integration Guidance

Create one engine for the lifetime of the chat session, rather than one engine per panel. Provide a module-level `ChatThreadStore` when threads must survive panel unmounts. Wrap child surfaces with the engine provider when they should consume the same dialog list, live tail, and active thread.

Use a live-tail transport for NATS, JetStream, or bridge-driven conversations. Use a stream transport for SSE-like request/response chat. Pair either with a history backend when persisted dialogs and history hydration are available.

## Public Component Groups

The module's primary public contracts are `ChatTransport`, `ChatHistoryBackend`, `ChatThreadStore`, `ChatEngineProviderProps`, `UseChatEngineConfig`, `ChatChunkObservers`, and `UnifiedChatState` integration through `useChatEngine`. The linked child documents describe the implementation-level components and their interactions, including transport adapters, bounded thread retention, lifecycle orchestration, history and chunk normalization, and streamed approval turns.
