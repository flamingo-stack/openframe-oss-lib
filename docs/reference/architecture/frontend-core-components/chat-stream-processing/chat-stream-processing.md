# Chat Stream Processing

## Purpose

The Chat Stream Processing module is the framework-free runtime that turns chat-stream entries into stable, renderable conversation state. It is part of the `openframe-frontend-core` package and provides the shared accumulation path for live hub streams, NATS or JetStream deliveries, historical hydration, optimistic sends, approval updates, and cross-side projections.

The module is deliberately independent of React, timers, and network clients. Hosts provide transport decoding and subscribe to state changes; the module owns ordering, deduplication, message accumulation, stream phases, approval state, and recovery across dialog lifecycle changes.

## Package Context

The module is shipped as part of the `@flamingo-stack/openframe-frontend-core` npm artifact at version `0.0.108` in the OpenFrame OSS Library repository. It is consumed by the OpenFrame OSS Frontend through the frontend-core package. The module also interoperates with the repository's chat protocol, context, hook, and NATS integration layers, but those layers remain outside this module's state-accumulation boundary.

Source files:

- [`chat-stream-reducer.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-stream-reducer.ts)
- [`chat-dialog-store.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-dialog-store.ts)
- [`delta-batcher.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/delta-batcher.ts)

## Module At a Glance

| Component | Responsibility | Important Guarantees |
| --- | --- | --- |
| `ChatStreamReducer` | Accumulates `UiChunk` values into chat messages and status | Immutable snapshots, sequence idempotency, echo deduplication, approval monotonicity, direct-mode protection |
| `ChatDialogStore` | Owns reducers keyed by dialog and side | External-store subscriptions, LRU eviction, retention, cross-side approval and tool projections |
| `DeltaBatcher` | Coalesces adjacent text and reasoning deltas | Preserves routing and sequence order while reducing per-delta work |

## Architecture Overview

The processing pipeline has one accumulation path regardless of the source. A transport decoder produces a `ChatStreamEntry`; the dialog store routes it to the appropriate reducer; the reducer applies chunks through the shared chat-protocol accumulator. History is loaded through the reducer's initialization API rather than through a separate message-building implementation.

```mermaid
flowchart LR
    Hub["Hub stream"] --> Decode["Transport decoder"]
    Nats["NATS or JetStream"] --> Decode
    History["History hydration"] --> Init["initializeWithState"]
    Decode --> Batch["Delta batcher"]
    Batch --> Store["Chat dialog store"]
    Store --> Reducer["Chat stream reducer"]
    Init --> Reducer
    Reducer --> Protocol["Shared chat protocol accumulator"]
    Protocol --> Snapshot["Immutable reducer snapshot"]
    Snapshot --> UI["Chat thread or host UI"]
```

## Data and Control Flow

A normal live turn follows this sequence:

1. A host decodes a transport event into an entry containing optional `seq`, optional publish time, and one or more UI chunks.
2. Text and reasoning-only entries may be queued in `DeltaBatcher`. Adjacent deltas for the same wire message are concatenated.
3. The host calls `ChatDialogStore.apply` for a dialog and side.
4. The store obtains or creates the reducer, applies the entry, and projects only approval resolutions and tool chunks to other sides of the same dialog.
5. The reducer rejects entries at or below its last applied sequence, applies each chunk, updates stream phase and metadata, and emits a new snapshot only when state changes.
6. Subscribers read the snapshot and render messages, controls, activity indicators, approval states, and token or model metadata.

```mermaid
sequenceDiagram
    participant Transport
    participant Batcher
    participant Store
    participant Reducer
    participant UI

    Transport->>Batcher: ChatStreamEntry
    Batcher->>Store: Coalesced delta entry
    Store->>Reducer: apply(entry)
    Reducer->>Reducer: Sequence gate and chunk accumulation
    Reducer-->>Store: State mutation notification
    Store-->>UI: External-store notification
    UI->>Store: getSnapshot(dialog, side)
```

## Core State Model

`ChatReducerState` exposes the render-facing portion of a thread:

- `messages`: ordered `ChatMessage` rows, including assistant, user, and system rows.
- `streamingPhase`: the current activity state, including thinking, streaming, and idle behavior.
- `writingMessageId`: the assistant row currently receiving wire content.
- `dialogTokenUsage`: token accounting supplied by the stream.
- `liveModel`: provider, model label, and context-window metadata.
- `approvalStatuses`: the reducer's knowledge of pending or resolved approval requests.

Bookkeeping that must survive a reducer replacement is intentionally kept outside the render snapshot. The store parks and restores the last sequence, pending optimistic echoes, and trailing-replay state when LRU eviction occurs.

## Ordering, Idempotency, and Deduplication

The module assumes transports are at-least-once and in order within a stream. A sequence-bearing entry is discarded when its sequence is less than or equal to the reducer's last applied sequence. This handles JetStream redelivery without requiring a reorder buffer.

Participant messages have additional protections:

- Optimistic sends arm one-shot echo records.
- Echo records are bounded and expire. Author-aware matching uses a longer bounded lifetime than unattributed text matching.
- A configured local user id prevents a different declared author from consuming a local echo.
- Sequence-less transports use a short same-author content window.
- A persisted trailing prompt can be recognized as a replay before it consumes a new send's echo.

These layers favor rendering a possible duplicate over silently discarding another person's message.

## Stream Phases and Turn Ownership

The reducer separates stream ownership from message content. A `start` opens a turn and selects the target assistant row. Text and reasoning deltas write into that row. `finish`, `abort`, and `error` close or fail a turn, while tool approval and execution chunks can keep the agent in a working phase even when no ordinary assistant turn is open.

The reducer also supports:

- Optimistic user rows and empty assistant placeholders.
- Adoption of an incomplete trailing assistant message during catch-up.
- Backlog replay handling that steps around a pending-send placeholder.
- Busy suppression while a reconnect or catch-up replay is being consumed.
- Explicit failure handling without discarding content already received.

## Direct-Mode Barrier

Once direct mode is enabled or a direct participant message is observed, the reducer uses an allowlist. Direct participant messages and dialog-closed signals remain valid; later assistant chunks are dropped. The barrier closes any half-rendered assistant turn and releases the activity state exactly once. This prevents an AI continuation from appearing after a technician or other direct participant has taken over.

## Approval and Tool Behavior

Approval state is monotonic with respect to resolution. A persisted or parked resolved status can upgrade `pending`, but stale data cannot downgrade an already resolved request. This protects approval controls during history refreshes, cross-tab updates, and reducer recreation.

The store's cross-side projection rules are intentionally narrow:

- Approval resolutions are projected by approval id.
- Tool input and output chunks are projected by tool call ownership.
- A projected tool chunk is merge-only and cannot create a card on a side that does not already hold the related message.
- Ordinary text, reasoning, participant rows, and sequence cursors remain side-local.

## Lifecycle and Memory Management

`ChatDialogStore` is a framework-neutral registry keyed by `(dialogId, side)`. Its default LRU cap is 10 reducers, with a minimum effective cap of 1. The cap is a memory boundary, not a promise that the map never exceeds that size: retained reducers and active streams are protected.

Retention is separate from recency:

- `retain` is reference-counted and returns an idempotent release function.
- `setRetained` manages a store-level policy set without interfering with component-level retains.
- Active streams are never evicted.
- A reducer created during render remains temporarily protected until its first retain effect, with a bounded pending-retain set.
- `getSnapshot` is pure and returns a shared frozen empty state for unknown keys.
- `getServerSnapshot` always returns the shared empty state.
- Eviction notifications are deferred so a render-phase eviction does not synchronously notify React subscribers.

When eviction happens, `onEvict` receives a parked payload. Hosts should restore it with `initializeWithState` after rehydrating or recreating the reducer. Restoring messages alone is insufficient because it would lose the sequence cursor, resolved approval knowledge, pending echo records, or trailing-replay marker.

## Delta Batching

`DeltaBatcher` is the shared scheduling boundary for high-frequency `text-delta` and `reasoning-delta` entries. It is not a reducer and does not interpret message content.

Its behavior is:

- Non-delta entries are rejected so the caller can flush pending deltas and apply the control entry synchronously.
- Consecutive deltas with the same wire id and an advancing sequence are concatenated.
- A change of routing key flushes the previous key before accepting the new key.
- `requestAnimationFrame` is used when available, while a timer is always armed so hidden tabs still make progress.
- `dispose` flushes remaining deltas before releasing scheduled work.

The batcher must not coalesce a sequence-less delta with a sequence-bearing delta, or a delta whose sequence does not advance. This leaves duplicate handling to the reducer's authoritative sequence gate.

## Public API Summary

### `ChatStreamReducer`

Use `createChatStreamReducer` when a host needs a single framework-free thread accumulator. The primary methods are:

- `apply(entry)` for decoded stream entries.
- `initializeWithState(messages, extras)` for history and parked-state restoration.
- `pushOptimisticSend` and `retractOptimisticSend` for local sends.
- `beginSseSend`, `continueMessage`, and `endSseTurn` for adapter-driven turns.
- `setPhase`, `setDirectMode`, and `setApprovalStatus` for host control.
- `mergeApprovalStatuses` for persisted state reconciliation.
- `projectApprovalResolution` and `projectToolChunk` for store-managed cross-side updates.
- `getLastAppliedSeq`, `getPendingEchoes`, and `getTrailingReplayMatched` for lossless parking.

### `ChatDialogStore`

Use `createChatDialogStore` when several dialogs or sides share a host:

- `getReducer` creates or retrieves a keyed reducer.
- `apply` routes an entry and performs the supported cross-side projections.
- `mutate` executes adapter commands against a reducer.
- `subscribe`, `getSnapshot`, and `getServerSnapshot` provide an external-store interface.
- `retain`, `setRetained`, and `remove` control lifecycle.

Provide `defaultCreateOptions` when event-phase creation through `apply` or `mutate` must use non-default echo or identity semantics. Reducer creation options are read once per instance.

### `DeltaBatcher`

Use `createDeltaBatcher` with an `applyOne` callback keyed to the host's dialog and side. Call `push` for every decoded entry, call `flush` before applying a non-delta control entry when immediate ordering is required, and call `dispose` during teardown.

## Integration Boundaries

The module does not open NATS, JetStream, SSE, WebSocket, or HTTP connections. Those concerns belong to transport and chat-engine layers. It consumes their normalized entries and exposes state to thread stores and UI components.

The module relies on the surrounding chat protocol for:

- `UiChunk` and `ChatStreamEntry` definitions.
- Message and attachment models.
- The shared `applyChunkToMessages` accumulator.
- Approval status and participant conventions.
- History merge and synthetic realtime identifiers.

For UI composition, the reducer is consumed by the chat engine and thread-store layer, while chat message components render the resulting `ChatMessage` rows and controls. Keep transport decoding, persistence, and presentation outside this module so all live and historical sources continue to share the same accumulation semantics.

## Operational Guidance

1. Create one reducer per dialog-side key and keep it stable for the lifetime of the host's subscription.
2. Configure `defaultCreateOptions` and `selfUserId` consistently when optimistic echo ownership matters.
3. Retain every visible dialog-side key, including in non-React hosts.
4. On eviction, persist or immediately rehydrate the complete `EvictedReducerState` payload rather than only messages.
5. Flush the delta batcher before applying completion, approval, error, or other non-delta entries.
6. Mark reconnect and history replay windows explicitly so backlog boundaries do not purge live optimistic echoes.
7. Treat `getSnapshot` as a read only. Call `getReducer` or `mutate` when creation is intended.
8. Do not add a second message accumulator for a new transport; normalize the transport into `ChatStreamEntry` and use the reducer.

## Failure Modes and Diagnostics

| Symptom | Likely Cause | Corrective Action |
| --- | --- | --- |
| A thread becomes empty after switching dialogs | Reducer was evicted without parked-state restoration | Rehydrate using `EvictedReducerState`, including the sequence cursor and approval map |
| The same local message appears twice | Echo was not registered or a batch was disposed without flushing | Call `pushOptimisticSend` before sending and dispose the batcher during teardown |
| Another technician's identical message disappears | Shared admin side lacks a current `selfUserId` or author id | Supply a live user-id getter and ensure transport decoding preserves author identity |
| Assistant content appears after direct takeover | Direct-mode state was not set or the stream bypassed the reducer | Route all entries through the reducer and set direct mode when takeover is known |
| A completion appears before the final text | Control entry was applied while deltas were queued | Flush the `DeltaBatcher` before applying the control entry |
| Server rendering accumulates reducers | Snapshot reads create missing reducers | Use `getSnapshot` only for reads and create explicitly through `getReducer` |

## Related Generated Documentation

- [Chat Stream Reducer](chat_stream_reducer.md)
- [Chat Dialog Store](chat_dialog_store.md)
- [Delta Batcher](delta_batcher.md)
