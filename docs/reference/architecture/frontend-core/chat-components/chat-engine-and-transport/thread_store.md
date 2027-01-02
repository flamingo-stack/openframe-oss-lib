# Thread Store

The Thread Store is the framework-independent state boundary for OpenFrame chat threads. It coordinates one stateful wire decoder, one stream reducer, history hydration, delta batching, optimistic sends, approval state, snapshots, and bounded retention for each logical thread.

It sits below React bindings such as `useChatThread` and above the dialog store and stream reducer. A host can either subscribe to snapshots or integrate the store with its own state library. The implementation is in [`chat-thread-store.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-thread-store.ts), with dialog-side keying in [`chat-dialog-sides.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-dialog-sides.ts).

## Purpose And Responsibilities

The Thread Store keeps chat state alive independently of the component that displays it. This is important for a panel that unmounts while a response is streaming: when the panel is opened again, it can observe the existing turn rather than starting with an empty thread.

Its responsibilities are:

- Decode raw transport chunks through one stateful decoder per key.
- Batch consecutive delta entries while preserving ordering around non-delta entries.
- Delegate message accumulation and stream semantics to the dialog store and stream reducer.
- Hydrate fetched history, including unfinished-tail state and replay adoption.
- Publish reference-stable snapshots for efficient rendering.
- Keep reducers bounded with active-key retention, LRU eviction, and parked reducer state.
- Apply cross-key projections, such as approval resolutions and tool-run updates between dialog sides.
- Expose controlled mutations for message editing, typing indicators, approval state, and optimistic sends.

The Thread Store does not own the reducer's message-accumulation algorithm. The `ChatDialogStore` and `ChatStreamReducer` remain authoritative for reducer state, sequence cursors, approvals, pending echoes, and stream phases.

## Architectural Position

The module belongs to the frontend chat engine and is used by transport, lifecycle, history, and UI layers. The surrounding chat engine supplies raw entries and history; the Thread Store converts those inputs into snapshots that views consume.

```mermaid
flowchart LR
    Transport["Chat Transport"] -->|"raw chunks"| ThreadStore["Thread Store"]
    History["History Backend"] -->|"ChatMessage[]"| ThreadStore
    Lifecycle["Chat Engine Lifecycle"] -->|"active keys and commands"| ThreadStore
    ThreadStore -->|"decode, apply, hydrate"| DialogStore["Dialog Store"]
    DialogStore -->|"reducer state"| StreamReducer["Chat Stream Reducer"]
    StreamReducer -->|"ChatThreadSnapshot"| View["Chat View or Host Store"]
    ThreadStore -->|"subscribe and onSnapshot"| View
```

The store is generic over a string key. A key identifies the thread from the host's perspective; `identityFor` maps that key to the dialog identifier and side used by the dialog store.

## Core Types

### ChatThreadSnapshot

`ChatThreadSnapshot` is the render-facing representation of a reducer state:

- `messages`: the reducer's `ChatMessage[]`. It is reference-stable while the thread is unchanged.
- `phase`: the current `StreamingPhase`.
- `streamingId`: the assistant message receiving the open stream, or `null` when no assistant bubble is currently streaming.
- `state`: the complete `ChatReducerState`, including data that a host may need beside the messages, such as token usage, approvals, model information, and reducer metadata.

The snapshot is cached by reducer-state identity. If the reducer returns the same state object, the store returns the same snapshot object and does not notify listeners.

### ChatThreadStoreConfig

The configuration controls how keys become reducers and how hosts receive updates:

| Option | Purpose |
| --- | --- |
| `createStore` | Supplies the underlying `ChatDialogStore`. The Thread Store injects its eviction callback, so this is a factory rather than an already-created store. |
| `identityFor` | Maps a key to `{ dialogId, side }`. The mapping must remain stable for the store lifetime. |
| `options` | Supplies reducer options when a key is first created. |
| `onSnapshot` | Receives each changed snapshot for hosts maintaining a separate state container. |
| `siblingKeys` | Names keys that may receive cross-key projections and must be synchronized together. |

The default identity treats the key as the dialog identifier and uses the default side.

### BoundChatThread

`bind(key)` returns a memoized, identity-stable handle for a key. It contains the key's decoder and convenient operations for `apply`, `hydrate`, `mutate`, and approval-status merging.

The handle also exposes `evictionEpoch`. The epoch increases when the key's reducer is evicted and replaced. A consumer can use the changed epoch to repeat one-shot initialization that was tied to the previous reducer, such as restoring persisted approval status or unfinished-turn state.

### ChatThreadHydrateOptions

History hydration has three replay controls:

- `expectingReplay`, defaulting to `true`, arms adoption of a replayed `start` entry into an unfinished assistant bubble.
- `tailReplaysHistory`, defaulting to `true`, tells the reducer that the live tail may repeat history.
- `replayingBacklog`, defaulting to `false`, opens the reducer's backlog window for a first subscription that will receive entries after the history sequence.

These flags distinguish a fresh subscription from a normal page fetch, idle refetch, or re-seed after eviction.

## Component Relationships

```mermaid
flowchart TD
    Key["Thread Key"] --> Identity["identityFor"]
    Identity --> Dialog["ChatDialogStore"]
    Dialog --> Reducer["ChatStreamReducer"]
    ThreadStore["ChatThreadStore"] --> Decoder["One Mingo Decoder Per Key"]
    ThreadStore --> Batcher["Delta Batcher"]
    ThreadStore --> Dialog
    Decoder --> Entry["ChatStreamEntry"]
    Entry --> Batcher
    Batcher --> Dialog
    Reducer --> Snapshot["Cached ChatThreadSnapshot"]
    Snapshot --> Consumer["React Binding or Host Store"]
```

### Decoder

`decoderOf` lazily creates one `MingoDecoder` for each key. The decoder persists for the same sequence as the reducer, allowing stateful decoding and sequence interpretation across chunks. `restart` and `drop` remove the decoder so a later use begins a new sequence.

### Delta Batcher

The Thread Store uses the shared `createDeltaBatcher` implementation. Consecutive same-type delta entries are coalesced and applied approximately once per frame. Non-delta entries are not queued behind a delta batch: the pending batch is flushed first, then the non-delta entry is applied immediately.

This ordering is essential. A key change can trigger reducer resolution and eviction; flushing the old key before resolving the new key prevents buffered text from being applied to a newly created reducer.

### Dialog Store And Reducer

The dialog store owns reducers indexed by `(dialogId, side)`. The reducer owns the actual stream state and message accumulation. The Thread Store calls the dialog store through a narrow set of operations:

- `apply` for wire entries.
- `mutate` for commands and controlled state changes.
- `getSnapshot` for reads.
- `setRetained` for active-key retention.
- `remove` for explicit key deletion.

The Thread Store adds lifecycle and host-facing behavior around these primitives without duplicating reducer semantics.

## Data Flow

### Live Entry Flow

```mermaid
sequenceDiagram
    participant Source as Chat Transport
    participant Store as Thread Store
    participant Batch as Delta Batcher
    participant Dialog as Dialog Store
    participant Reducer as Stream Reducer
    participant View as Chat View
    Source->>Store: raw chunk for key
    Store->>Store: decode with key decoder
    Store->>Batch: push decoded entry
    alt delta entry
        Batch->>Batch: coalesce and schedule flush
        Batch->>Dialog: apply queued delta
    else non-delta entry
        Store->>Batch: flush pending deltas
        Store->>Dialog: apply non-delta entry
    end
    Dialog->>Reducer: update reducer state
    Store->>Store: compare reducer-state identity
    Store-->>View: changed snapshot notification
```

The `apply` path also handles siblings. For a non-delta entry, sibling reducers are created before the entry lands and synchronized afterward, allowing cross-side projections to be visible on every affected thread.

### History Hydration Flow

```mermaid
flowchart TD
    History["Fetched ChatMessage[]"] --> Tail["extractIncompleteTailState"]
    Tail --> Mutate["mutate reducer"]
    Mutate --> Initialize["initializeWithState messages"]
    Initialize --> ReplayFlags["Set tail and backlog replay flags"]
    ReplayFlags --> OpenTail{{"Unfinished tail and replay expected?"}}
    OpenTail -->|"Yes"| Arm["Arm adopt-once assistant tail"]
    OpenTail -->|"No"| Ready["Reducer ready"]
    Arm --> Ready
    Ready --> Replay["Optional catch-up start entry"]
    Replay --> Adopt["Reuse unfinished assistant bubble once"]
```

Hydration deliberately enters through `hydrate`; callers should not directly replace reducer messages when they need replay-safe behavior. The method first extracts incomplete-tail metadata, then initializes messages, configures replay behavior, and arms adoption only when the hydration represents a fresh replay subscription.

If the reducer already has an open streaming turn, hydration updates the thread but does not arm adoption. The active stream owns its assistant bubble. An approval update also disarms adoption because the backend is expected to begin a new turn rather than replay the old unfinished one.

## Retention, Eviction, And Reseeding

Retention follows what is displayed. `setActiveKeys` replaces the active-key set and forwards those identities to the dialog store. Active keys are pinned; other keys are eligible for LRU eviction, subject to the dialog store's protection for live streams.

Eviction is safe because the Thread Store parks the complete `EvictedReducerState`, not only the visible messages. Parked state includes:

- Messages.
- Approval statuses.
- The last applied sequence.
- Pending optimistic echoes.
- Trailing replay-match state.

When the key is next resolved, `getReducer` initializes the replacement reducer from the parked state before any caller reads it. The bound handle is discarded and its epoch is incremented so consumers know that the reducer instance changed.

```mermaid
stateDiagram-v2
    [*] --> Active
    Active --> Retained: setActiveKeys includes key
    Active --> Eligible: key not active
    Retained --> Active: key remains visible
    Eligible --> Evicted: LRU capacity reached
    Evicted --> Parked: save EvictedReducerState
    Parked --> Recreated: key requested again
    Recreated --> Active: restore parked state before read
    Active --> Dropped: drop(key)
    Eligible --> Dropped: drop(key)
    Dropped --> [*]
```

`drop` is stronger than eviction. It removes the reducer, snapshot, decoder, parked state, epoch, adoption state, and known-key entry. The next use starts a new sequence and must be seeded by the host.

## Public Operations

### Applying Stream Data

`bind(key).decode(raw)` decodes one raw chunk with the key's persistent decoder. `bind(key).apply(entry)` or the internal `apply` path then batches and applies the decoded `ChatStreamEntry`.

Use one bound handle for repeated work on a key. It preserves decoder identity and provides an epoch that can be observed by consumers.

### Mutating Reducer State

`mutate(key, fn)` flushes pending deltas, ensures the reducer exists, runs the callback, synchronizes the snapshot, and returns the callback result. `bind(key).mutate` is the handle form for reducer commands.

`mutateThread` provides a message-array read-modify-write operation. It avoids a reducer update when the operation returns the same array reference.

The message helpers are built on `mutateThread`:

- `upsertMessage` replaces a message by ID or appends it.
- `patchMessage` shallow-merges updates into an existing message.
- `removeMessage` removes a message by ID.
- `prependWithBoundaryMerge` prepends an older page and optionally patches the message that crosses the page boundary.

### Typing And Approval State

`setTyping(key, true)` changes only an idle reducer to `thinking`; it does not overwrite an open streaming phase. `setTyping(key, false)` sets the phase to `idle`.

`mergeApprovalStatuses` merges persisted host state, while reducer-learned state takes precedence. `updateApprovalStatus` projects a user's decision into the reducer and cancels any pending adopt-once replay.

### Optimistic Sends

`pushOptimisticSend` routes the user's send through the reducer so the reducer can record the expected backend echo and consume the matching `MESSAGE_REQUEST` once. It supports:

- A host-supplied message bubble.
- Hidden sends with no visible user bubble.
- OpenFrame attachments.
- A playbook command.
- An email envelope marked as `SENDING`.

The returned message ID identifies the drawn optimistic bubble and can be used by the caller's retraction flow. A hidden send returns no visible bubble ID.

### Subscription And Reads

`snapshotOf(key)` is a pure read intended for render-time access. It does not create a reducer, publish an event, or notify listeners.

`subscribe(listener)` listens for any changed snapshot across all keys and returns an unsubscribe function. `onSnapshot` is the per-key callback for hosts that maintain another store. Both are invoked only after the reducer state identity changes.

`knownKeys()` returns keys that have been seen and not dropped. `identityOf(key)` exposes the dialog and side mapping used by the underlying store.

## Dialogs With Multiple Sides

`createChatDialogSidesStore` specializes the Thread Store for dialogs with multiple sides, such as a client and admin view of one ticket. Each side has its own reducer, but non-delta events can project between sides.

The side-specific key format is produced by `chatDialogSideKey(dialogId, side)`. It uses a control-character separator that is not expected in dialog IDs. `chatDialogSideOf` reverses the mapping and falls back to the default side when no separator is present.

```mermaid
flowchart LR
    ClientKey["Dialog + Client Side"] --> ClientReducer["Client Reducer"]
    AdminKey["Dialog + Admin Side"] --> AdminReducer["Admin Reducer"]
    ClientReducer --> Projection["Cross-Side Projection"]
    AdminReducer --> Projection
    Projection --> ClientReducer
    Projection --> AdminReducer
```

The sides factory configures:

- `sides`: all side identifiers in the dialog.
- `options`: reducer options by side.
- `onSnapshot`: host callback for changed side snapshots.

A projection can create a side before that side has been displayed, so the factory supplies side-specific reducer options both for direct creation and for reducers created by projection.

## Lifecycle Rules And Invariants

### Identity Stability

A key must always resolve to the same `(dialogId, side)` pair for the life of the store. If a varying identity component changes, encode it into the key instead of changing the result of `identityFor`.

### Flush Before Read Or Mutation

Operations that need current state flush the delta batch first. This ensures that a history merge, message mutation, or reducer command observes all preceding deltas.

### Preserve References

Reducer messages and unchanged message objects are intentionally reused. Consumers should avoid rebuilding the entire message array or cloning unchanged rows because reference changes can remount inline cards and defeat snapshot short-circuiting.

### Do Not Pin Every Key

Only displayed keys should be passed to `setActiveKeys`. Retaining every key ever visited defeats bounded memory and prevents useful LRU eviction.

### Use `hydrate` For History

History must be hydrated through `hydrate`, not by independently setting messages, when the host needs incomplete-tail detection, replay flags, or adopt-once behavior.

### Treat Eviction Epoch As Reducer Identity

A key's bound handle can change after eviction. Consumers that perform reducer-instance initialization should repeat it when `evictionEpoch` changes.

## Typical Integration Sequence

```mermaid
sequenceDiagram
    participant Engine as Chat Engine
    participant Store as Thread Store
    participant History as History Backend
    participant View as Chat View
    Engine->>Store: create store once for host lifetime
    View->>Store: setActiveKeys visible keys
    History->>Store: hydrate history for key
    Store-->>View: hydrated snapshot
    Engine->>Store: bind(key).decode(raw)
    Engine->>Store: bind(key).apply(entry)
    Store-->>View: streaming snapshot updates
    View->>Store: pushOptimisticSend or updateApprovalStatus
    Store-->>View: changed snapshot
    View->>Store: setActiveKeys next visible keys
    Store->>Store: evict eligible inactive reducers when needed
```

A host should create the store at a lifetime broader than the panel or component that displays a thread. The host should keep active keys synchronized with what is currently displayed, hydrate fetched history with the correct replay options, and release keys with `drop` when their identity is no longer needed.

## Failure-Avoidance Checklist

- Keep one Thread Store instance for the intended host lifetime.
- Use stable keys and a stable `identityFor` mapping.
- Decode each key through its bound handle rather than creating ad hoc decoders.
- Apply entries in arrival order and do not bypass the delta batcher.
- Flush before reading state after a stream update.
- Use `hydrate` for history and distinguish fresh replay from ordinary refetches.
- Mark only visible keys active.
- Handle `evictionEpoch` changes in one-shot consumer initialization.
- Preserve message and snapshot references when no semantic change occurred.
- Configure every side in `createChatDialogSidesStore` when cross-side projections are enabled.

## Summary

The Thread Store is the chat engine's durable, bounded, framework-neutral coordination layer. It combines transport decoding and batching with reducer-backed history, streaming, optimistic interaction, cross-side synchronization, and snapshot publication. Its central design choices are reference-stable snapshots, retention based on displayed keys, complete parked reducer state during eviction, and explicit replay-aware hydration. Together, these choices let a host unmount and remount chat views without losing an active turn while keeping memory and update cost bounded.