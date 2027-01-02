# Chat Stream And Delta

The Chat Stream And Delta module is the framework-free state and transport layer for live chat threads in OpenFrame Frontend Core. It converts streamed UI chunks, historical messages, optimistic sends, and cross-side tool activity into stable chat state that can be consumed by React or by non-React hosts.

The module has three cooperating responsibilities:

- **Chat Stream Reducer** applies ordered stream entries, mutates message history, tracks streaming status, deduplicates participant echoes, and preserves approval state.
- **Chat Dialog Store** owns reducers by dialog and side, exposes stable snapshots, coordinates subscribers, and protects active conversations from unsafe LRU eviction.
- **Delta Batcher** coalesces high-frequency text and reasoning deltas while preserving ordering and routing them to the correct reducer.

The detailed component documentation is available in [Chat Dialog Store](chat_dialog_store.md), [Chat Stream Reducer](chat_stream_reducer.md), and [Delta Batcher](delta_batcher.md).

## Module Location

The implementation is located under `openframe-frontend-core/src/components/chat/stream/`:

- `chat-stream-reducer.ts` — the canonical stream accumulator.
- `chat-dialog-store.ts` — the dialog and side keyed reducer registry.
- `delta-batcher.ts` — frame-oriented batching for text and reasoning deltas.

The source files are part of the [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/chat/stream).

## Architecture Overview

The module separates transport concerns from state accumulation and presentation. A transport decoder produces `ChatStreamEntry` values, the Delta Batcher optionally reduces the number of delta applications, and the Chat Stream Reducer applies the resulting entries. The Chat Dialog Store provides the lifecycle boundary used by thread consumers.

```mermaid
flowchart LR
    Transport["SSE or NATS Transport"] --> Decoder["UI Chunk Decoder"]
    History["Historical Messages"] --> Hydration["Reducer Hydration"]
    Decoder --> Batcher["Delta Batcher"]
    Batcher --> Store["Chat Dialog Store"]
    Decoder --> Store
    Hydration --> Reducer["Chat Stream Reducer"]
    Store --> Reducer
    Reducer --> Snapshot["Immutable Chat Snapshot"]
    Snapshot --> Thread["Chat Thread Consumer"]
    Reducer --> Effects["Model Metadata Effects"]
```

A store key is the pair `(dialogId, side)`. Most updates stay on that side. Only approval resolutions and tool chunks are projected to other reducers for the same dialog, and those projections are merge-only rather than new stream events.

```mermaid
flowchart TD
    Dialog["Dialog"] --> ClientSide["Client Side Reducer"]
    Dialog --> AdminSide["Admin Side Reducer"]
    ClientSide --> ClientMessages["Client Messages"]
    AdminSide --> AdminMessages["Admin Messages"]
    ClientSide -->|"Approval resolution or tool projection"| AdminSide
    AdminSide -->|"Approval resolution or tool projection"| ClientSide
    ClientMessages --> Isolation["Text, thinking, and participant state stay side-local"]
    AdminMessages --> Isolation
```

## End-To-End Data Flow

A typical live turn follows this sequence:

1. A host creates or obtains a reducer for a dialog side.
2. A user send is inserted optimistically, with a user bubble and an empty assistant placeholder where appropriate.
3. The transport emits stream entries containing UI chunks and, when available, a monotonically increasing sequence number.
4. The Delta Batcher queues consecutive text or reasoning deltas. Non-delta entries flush pending work before being applied synchronously.
5. The reducer rejects entries whose sequence is not newer than its last applied sequence.
6. Chunks update message parts, stream phases, tool cards, approval state, token usage, model metadata, or participant rows.
7. The store notifies snapshot subscribers after state changes. Eviction notifications are deferred so reducer creation during render cannot synchronously update another component.
8. A completed or failed turn returns the reducer to an appropriate idle state, while parked state remains available if the reducer is later recreated.

```mermaid
sequenceDiagram
    participant Host as "Chat Host"
    participant Batch as "Delta Batcher"
    participant Store as "Dialog Store"
    participant Reducer as "Stream Reducer"
    participant View as "Thread View"

    Host->>Store: Get reducer for dialog and side
    Host->>Reducer: Push optimistic send
    Host->>Batch: Push text or reasoning delta
    Batch->>Store: Flush coalesced entry
    Store->>Reducer: Apply entry
    Reducer->>Reducer: Check sequence and deduplication
    Reducer->>View: Publish immutable snapshot
    Host->>Store: Apply completion or tool entry
    Store->>Reducer: Apply synchronously after delta flush
    Reducer->>View: Publish final turn state
```

## Core Responsibilities

### Stream Accumulation

The Chat Stream Reducer is the single accumulation path for live stream entries and hydrated history. It delegates chunk-to-message behavior to the shared chat protocol accumulator while adding thread-specific behavior:

- `streamingPhase` distinguishes idle, thinking, and streaming work.
- `writingMessageId` identifies the message currently receiving stream content.
- `dialogTokenUsage` and `liveModel` expose model-related runtime metadata.
- `approvalStatuses` prevents replayed approvals from becoming actionable again.
- Message metadata carries creation time and stream coverage so history merges do not discard active realtime content.

The reducer is pure with respect to framework and network dependencies. It uses no React hooks, performs no I/O, and exposes immutable state snapshots with stable references between mutations.

### Dialog And Side Lifecycle

The Chat Dialog Store keeps reducer instances in a module-local map and supplies the external-store operations needed by a thread consumer:

- `getReducer` creates or returns a reducer for a dialog and side.
- `getSnapshot` is a pure read and returns one shared empty snapshot for absent keys.
- `subscribe` registers change listeners.
- `retain` and `setRetained` protect live keys from eviction.
- `remove` explicitly drops one side or all sides of a dialog.
- `apply` applies an entry and performs the two supported cross-side projections.
- `mutate` exposes adapter commands while preserving store notifications.

The default LRU limit is ten reducers. The limit is a memory bound, not a promise that the map always has at most ten entries: retained reducers and reducers with an active stream are protected and may temporarily exceed the limit.

### Delta Throughput

The Delta Batcher exists so every host uses the same high-frequency update policy. It accepts only entries containing one `text-delta` or `reasoning-delta` chunk. Consecutive deltas with the same wire id and advancing sequence are concatenated into one entry.

A flush is scheduled with `requestAnimationFrame` when available and with a timer fallback that remains armed even when a background tab pauses animation frames. If the routing key changes, pending deltas are flushed against the previous key before the new key is accepted.

## State And Idempotency Model

### Sequence Gate

The reducer treats transports as at-least-once and in-order within a stream. When an entry has a sequence number, `apply` drops it if its sequence is less than or equal to `lastAppliedSeq`. This handles redelivery without buffering or reordering state.

The assumption is deliberate: a genuinely reordered transport would cause an older entry to be discarded permanently. If such a transport is introduced, the sequence gate must be redesigned rather than compensated for downstream.

### Participant Echo Deduplication

Optimistic sends arm a bounded list of pending echoes. Incoming participant rows are checked in this order:

1. Sequence identity and replay coverage.
2. A one-shot optimistic echo match.
3. Same-author content deduplication for transports without sequence numbers.

The reducer supports an optional `selfUserId` value or getter. A getter is preferred when authentication can change while a reducer remains retained. Author-matched echoes receive a longer expiry window, while unattributed echoes use a shorter timeout. The pending list is capped so a backend that never echoes cannot grow it without bound.

### Approval Monotonicity

Approval state is merged with a monotonic rule: a resolved status wins over `pending`, regardless of whether the source is the stream, persisted history, or parked eviction state. This prevents a stale history page from rearming an approval and prevents a second tab's persisted resolution from being lost.

### Parked Eviction State

When the store evicts a reducer, the optional `onEvict` callback receives the state that cannot safely be reconstructed from a history refetch:

- messages,
- approval statuses,
- the last applied sequence,
- pending optimistic echoes, and
- whether the trailing prompt replay was already matched.

A host can pass these values to `initializeWithState` on a recreated reducer. Restoring only messages is insufficient because it can reset the sequence gate, rearm approvals, or duplicate a user bubble whose server echo was in flight.

## Direct Mode And Cross-Side Behavior

Direct mode is an allowlist barrier. Once enabled, only participant rows, dialog-closed events, and ticket events pass through. Assistant stream chunks are discarded, the active assistant message is closed, and the phase returns to idle. This also releases an agent-busy lock when the barrier begins after a stream has already ended.

Cross-side behavior is intentionally narrow:

- An approval response projects its resolved status to the other side.
- Tool input and output chunks project to another side only when that side already holds the related tool content.
- A tool's own-row grant is projected as tool content rather than as an approval status.
- Text, reasoning, participant rows, and ordinary stream sequencing never fan out across sides.

This design prevents a tool operation shared by two views from diverging while preserving side-specific conversation content.

## Hydration, Replay, And Dialog Switching

Hosts can seed a reducer with history using `initializeWithState`. The reducer supports incomplete-tail replay by adopting an existing assistant message when the replay's first body-writing chunk arrives. It also distinguishes a replay of the trailing persisted prompt from a genuinely new send with identical text.

During catch-up, hosts can suppress agent-busy transitions and mark a replaying backlog. This prevents historical start and finish boundaries from interrupting a current optimistic send. If a backlog turn steps around an empty send placeholder, the placeholder is parked and restored as the target of the send's own turn.

`resetForDialogSwitch` clears dialog-scoped messages, stream wiring, model metadata, and token usage. Approval statuses survive because request identifiers are globally meaningful. Agent-busy suppression also survives because it represents an in-flight host operation rather than dialog content.

## Eviction And Memory Safety

The store uses insertion order as its LRU order. Reads and writes touch existing keys, and new keys are evicted only when they are idle and unretained. A key awaiting its first retain is temporarily protected to cover the gap between render-time reducer acquisition and effect-time retention.

Eviction safety rules are:

- Retained keys cannot be evicted.
- Reducers with a non-idle streaming phase cannot be evicted.
- Pending-retain keys are protected up to a bounded backstop.
- Eviction captures parked state before deleting the reducer.
- Eviction notifications are deferred to a microtask.
- `getSnapshot` never creates reducers, which avoids SSR growth and render-time mutation.

Hosts outside React must call `retain` while a panel is live. React hosts should pair the returned release function with the panel lifecycle and use `onEvict` to rehydrate a recreated key when necessary.

## Integration Contract

A host integrating this module should:

1. Create one store for the host's lifecycle boundary.
2. Supply `defaultCreateOptions` when reducer semantics such as `selfUserId` or admin echo behavior must apply to reducers first created by `apply` or `mutate`.
3. Call `getReducer` during render or setup, then retain the key for as long as the consumer is live.
4. Route non-delta entries through the store synchronously and route delta entries through one shared Delta Batcher.
5. Flush and dispose the batcher during teardown.
6. Hydrate history before or alongside tail consumption, restoring parked state when `onEvict` reports a dropped reducer.
7. Keep sequence numbers monotonic for each transport stream.
8. Treat `onMetadata` as an effect channel for model display and not as message content.

## Failure And Recovery Considerations

- A refused send can be removed with `retractOptimisticSend`, which also disarms its echo and removes an empty placeholder.
- A failed turn keeps content already received and appends an error representation while returning the phase to idle.
- A turn that ends without writing content removes its empty assistant placeholder unless an interruption notice must remain visible.
- A dropped reducer can be recreated without losing deduplication or replay position when its parked state is restored.
- A stale approval response cannot downgrade a resolved approval because all approval merges are monotonic.
- A background tab remains current because the Delta Batcher's timer fallback does not depend solely on animation frames.

## Related Module Boundaries

This module consumes chat protocol types and chunk application utilities from the surrounding Frontend Core package. It does not own transport decoding, history fetching, UI rendering, or thread-store subscription policy. Those hosts should adapt their transport and persistence systems to the contracts described here rather than duplicating reducer, batching, or eviction logic.
