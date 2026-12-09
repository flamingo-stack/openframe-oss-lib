# Thread Store And Sides

The Thread Store And Sides module is the framework-free state layer for OpenFrame chat conversations. It keeps one stateful decoder, stream reducer, snapshot cache, and retention policy for each logical thread while allowing a dialog to expose multiple coordinated sides, such as a client conversation and an administrator conversation.

The module sits in the chat engine and stream layers. It does not render messages or own a React lifecycle. A host can bind it to a React subscription through `subscribe`, publish snapshots through `onSnapshot`, or use the returned handles directly. The implementation is designed to survive panel unmounts, continue an active stream, hydrate history, and safely recreate reducers after eviction.

## Module Scope

The module contains five public core components:

| Component | Responsibility |
| --- | --- |
| `ChatThreadStore` | Coordinates reducers, decoders, batching, snapshots, hydration, mutations, retention, and eviction recovery. |
| `ChatThreadSnapshot` | Provides the reference-stable view model for one thread. |
| `BoundChatThread` | Provides a memoized, key-specific handle for decoding, applying entries, hydrating, and mutating a thread. |
| `ChatDialogSidesStoreConfig` | Configures a dialog store whose keys represent `(dialog, side)` pairs and whose non-delta events project to sibling sides. |
| `ChatThreadReducerOptionsConfig` | Adapts application identity and model metadata callbacks into reducer creation options. |

The module delegates message accumulation and stream semantics to the chat stream reducer and dialog store. Its distinctive role is lifecycle orchestration around those reducers.

## Architectural Position

Thread Store And Sides is part of the `chat-engine-and-transport` area under the frontend component library. It connects transport-facing decoded entries to reducer-owned message state and exposes stable snapshots to UI hosts.

```mermaid
flowchart LR
    Transport["Chat Stream Transport"] --> Decoder["Per-Key Stateful Decoder"]
    Decoder --> ThreadStore["Chat Thread Store"]
    ThreadStore --> DialogStore["Chat Dialog Store"]
    DialogStore --> Reducer["Chat Stream Reducer"]
    Reducer --> Snapshot["Chat Thread Snapshot"]
    Snapshot --> ReactHost["React Or Host Store"]
    ThreadStore --> History["History Hydration"]
    ThreadStore --> Retention["Active-Key Retention"]
    ThreadStore --> Projection["Cross-Side Projection"]
```

The surrounding chat engine supplies transport and stream processing. The Thread Store And Sides module supplies durable client-side coordination. The chat protocol supplies `ChatMessage`, `ChatStreamEntry`, the Mingo decoder, and attachment types. The reducer owns the authoritative message array, streaming phase, approvals, sequence cursor, pending echoes, and other stream state.

## Dialog And Side Identity

A normal `ChatThreadStore` uses the key itself as the dialog identifier and assigns the default side. Applications that need multiple views of one dialog can provide `identityFor`, or use `createChatDialogSidesStore`.

A side-aware key is constructed as:

```text
<dialog id><unit separator><side>
```

The separator is the control character `U+001F`, chosen because dialog identifiers are not expected to contain it. `chatDialogSideKey` creates the key, while `chatDialogSideOf` reverses it. A key without the separator is interpreted as a dialog on `DEFAULT_DIALOG_SIDE`.

This identity is intentionally stable. Retention handles, snapshot caches, parked eviction state, and decoder lifetime all use the key. A host must encode every identity-changing value into the key instead of changing what an existing key resolves to.

## Side Projection Model

A side-aware store receives a list of all sides in `ChatDialogSidesStoreConfig.sides`. For any key, `siblingKeys` returns every `(dialog, side)` key for that dialog. The store creates sibling reducers before a non-delta entry is applied, applies the entry to the source side, and then re-synchronizes all siblings.

This supports a single dialog with distinct client and administrator threads. An approval resolution or tool-run update can therefore appear on the appropriate representations even when the event arrives through only one side. Delta entries remain associated with their source key and are batched there, preserving stream ordering and avoiding accidental text duplication.

```mermaid
flowchart TD
    Dialog["One Dialog"] --> Client["Client Side Thread"]
    Dialog --> Admin["Admin Side Thread"]
    Client -->|"Non-delta projection"| Admin
    Admin -->|"Non-delta projection"| Client
    Client --> ClientReducer["Client Reducer"]
    Admin --> AdminReducer["Admin Reducer"]
    ClientReducer --> ClientSnapshot["Client Snapshot"]
    AdminReducer --> AdminSnapshot["Admin Snapshot"]
```

Each engine instance displays one side by passing a side to its chat-engine integration. Two engines can read from the same side-aware store without creating independent message histories.

## State Ownership And Snapshot Stability

`ChatThreadSnapshot` contains four fields:

- `messages`: the reducer-owned `ChatMessage[]` reference.
- `phase`: the current `StreamingPhase`.
- `streamingId`: the identifier of the assistant message receiving an open stream, or `null` when no assistant bubble is streaming.
- `state`: the complete `ChatReducerState` for consumers that need token usage, approvals, model data, cursors, or other reducer state.

Snapshots are cached by reducer-state identity. If the reducer state has not changed, `snapshotOf` returns the same snapshot object. The message array and unchanged message objects are also preserved by reference. This allows view layers and inline cards to avoid remounting for every incoming chunk.

The store publishes only changed snapshots. `onSnapshot` is suitable for a host-owned store such as Zustand, while `subscribe` provides a framework-neutral notification mechanism for a React binding. `snapshotOf` is a pure read: it does not create a reducer, consume parked state, or notify listeners.

## Decoder And Reducer Lifetime

Every key has one `MingoDecoder`, created lazily by `bind(key).decode`. The decoder remains associated with the key until `restart` or `drop`. Keeping the decoder with the sequence prevents a raw stream from being decoded with a reset cursor or partial-message state.

The dialog store owns the reducer for each `(dialogId, side)`. The thread store obtains reducers through its private `getReducer` function so it can restore parked state before any caller reads or writes the replacement. That ordering is essential because a reducer replacement must restore more than visible messages:

- approval statuses already learned from the stream
- the last applied sequence number
- pending optimistic-send echoes
- trailing replay matching state
- any other `EvictedReducerState` data supplied by the dialog store

The `BoundChatThread.evictionEpoch` increments when the underlying reducer is evicted and replaced. A UI consumer can use the changed epoch to repeat one-shot initialization, such as restoring persisted approvals or unfinished-turn indicators.

## Delta Batching And Ordering

Delta entries are passed to `createDeltaBatcher`, the shared framework-free batcher. Consecutive compatible deltas are coalesced and normally applied approximately once per animation frame. This reduces notification pressure while retaining stream order.

A non-delta entry is not queued behind an unresolved delta batch. The store first flushes pending deltas, then applies the non-delta entry. When the active key changes, the batcher flushes the previous key before resolving the next key. This prevents a pending buffer from being applied to a newly created or replacement reducer.

```mermaid
sequenceDiagram
    participant Stream as Stream
    participant Store as Thread Store
    participant Batch as Delta Batcher
    participant Reducer as Reducer
    Stream->>Store: Receive delta entry
    Store->>Batch: Queue compatible delta
    Stream->>Store: Receive non-delta entry
    Store->>Batch: Flush pending delta
    Batch->>Reducer: Apply batched delta
    Store->>Reducer: Apply non-delta entry
    Store->>Store: Synchronize snapshot and siblings
```

## History Hydration And Replay

`hydrate` is the only supported door for fetched history. Hydration coordinates three pieces of state that must be restored together:

1. the historical message array
2. the busy phase implied by an incomplete assistant tail
3. the adopt-once flag that allows a replayed `start` event to continue an existing assistant bubble instead of opening a duplicate bubble

`extractIncompleteTailState` identifies unfinished work such as a pending approval, a running tool, or an open compaction. The reducer is initialized with history and then receives the appropriate tail state. If a live turn is already streaming, the existing reducer-owned bubble remains authoritative and adoption is disarmed.

The hydration options describe the relationship between history and the incoming tail:

| Option | Default | Meaning |
| --- | --- | --- |
| `expectingReplay` | `true` | Arms adoption when history ends in an incomplete assistant tail and a catch-up replay is expected. |
| `tailReplaysHistory` | `true` | Indicates that the live tail may deliver entries already represented by history. |
| `replayingBacklog` | `false` | Opens the reducer backlog window for a first subscription resuming after a history sequence. |

The adoption flag has a one-entry lifetime. If the next genuine entry is not a `start`, the store disarms it. This prevents a later, unrelated turn from overwriting a completed historical assistant message.

## Optimistic Sends And Approvals

`pushOptimisticSend` records a local send through the reducer so the expected backend echo can be consumed once. It supports three host behaviors:

- a visible host-provided `ChatMessage`, including custom name, avatar, and context chips
- a hidden send that does not draw a user bubble
- OpenFrame file attachments rendered under the reducer-owned bubble

The reducer matches the eventual message echo using its configured identity checks. `ChatThreadReducerOptionsConfig` can set `ownEchoIncludesAdmin` for operator views where the signed-in administrator's message is returned with owner type `ADMIN`. The `selfUserId` callback is intentionally lazy, so sign-in and sign-out changes are reflected without recreating reducer options.

Approval updates use `updateApprovalStatus`. They mutate the reducer, project the resolution by request ID, and cancel any pending adopt-once behavior because the backend will begin a new turn. Persisted approval records can be reconciled with `mergeApprovalStatuses`; stream-learned values take precedence.

## Mutation APIs

The store exposes focused mutation methods so hosts do not need to manipulate reducer internals for common view operations:

| Method | Behavior |
| --- | --- |
| `mutate` | Flushes pending deltas, runs a reducer mutation, and synchronizes the key. |
| `mutateThread` | Applies a read-modify-write operation to the message array. Returning the same array is a no-op. |
| `upsertMessage` | Replaces a message with the same ID or appends it. |
| `patchMessage` | Shallow-patches an existing message by ID. |
| `removeMessage` | Removes a message by ID when present. |
| `prependWithBoundaryMerge` | Prepends an older history page and optionally patches the message crossing the page boundary. |
| `setTyping` | Changes `idle` to `thinking` when typing begins and returns the phase to `idle` when typing ends. |
| `mutate` on a bound handle | Provides the same reducer command path for one key. |

All mutation paths flush the delta batch first. Consequently, a read-modify-write operation observes the complete thread rather than a partially queued thread.

## Retention, Eviction, And Recovery

The dialog store applies an LRU policy. `setActiveKeys` declares exactly which keys are displayed and therefore must be retained. Other keys may be evicted when the store reaches its capacity, except that a live stream is protected by the dialog store's own guard.

Eviction does not discard state. The dialog store calls the thread store's injected `onEvict` callback with an `EvictedReducerState`. The thread store parks that state by key, increments the key's eviction epoch, invalidates the bound handle, and clears the last synchronization marker. The next `getReducer` call creates a replacement and initializes it from the parked state before applying new data.

This approach keeps memory bounded without losing sequence cursors, approval decisions, or pending echo state. Pinning every key would defeat the cap, so hosts should retain only keys currently displayed.

```mermaid
flowchart TD
    Active["Displayed Keys"] --> Retained["Retained Reducers"]
    Inactive["Inactive Keys"] --> Lru["LRU Candidate"]
    Lru --> Decision{{"Live Stream"}}
    Decision -->|"Yes"| Keep["Keep Reducer"]
    Decision -->|"No"| Park["Park Evicted State"]
    Park --> Replace["Create Replacement Reducer"]
    Replace --> Restore["Restore Messages And Stream State"]
    Restore --> Continue["Continue With New Epoch"]
```

## Restart And Drop

`restart` begins a new sequence for a dialog while preserving approval statuses learned by the reducer. It removes the decoder, clears replay adoption, and calls `resetForDialogSwitch`.

`drop` is stronger. It flushes pending deltas, releases active-key retention, removes the reducer from the dialog store, clears snapshots and synchronization state, deletes the decoder, removes parked eviction state, and forgets the key from `knownKeys`. The next use starts from a clean sequence and must be seeded by the host.

## Reducer Option Adapter

`chatThreadReducerOptions` creates a key-based options function. It forwards:

- `ownEchoIncludesAdmin` for administrator echo handling
- `selfUserId` as a thunk for current-user ownership checks
- `onMetadata` as a normalized model metadata callback

Metadata effects are normalized with safe fallbacks. `modelDisplayName` falls back to `modelName`, while missing model, provider, and context-window values become an empty string or zero. The callback is invoked only for the reducer's `onMetadata` effect and receives the key alongside the normalized metadata.

## Typical Lifecycle

A host generally uses the module in this order:

```typescript
const threads = createChatDialogSidesStore({
  sides: ['client', 'admin'],
  options: chatThreadReducerOptions({
    ownEchoIncludesAdmin: true,
    selfUserId: () => currentUserId,
    onMetadata: (key, metadata) => updateModelBadge(key, metadata),
  }),
});

threads.setActiveKeys([chatDialogSideKey(dialogId, 'admin')]);
threads.hydrate(chatDialogSideKey(dialogId, 'admin'), history, {
  expectingReplay: true,
  replayingBacklog: true,
});

const thread = threads.bind(chatDialogSideKey(dialogId, 'admin'));
const entry = thread.decode(rawChunk);
thread.apply(entry);
```

The host should flush before code that requires an immediately complete read, although the public mutation and hydration paths already do so. When the displayed side changes, update `setActiveKeys`. When a dialog is permanently abandoned, call `drop`; when entering a dialog should reset stream sequencing but retain learned approvals, call `restart`.

## Operational Invariants

Maintainers changing this module should preserve these invariants:

1. A key must resolve to the same dialog and side for the key's lifetime.
2. A decoder must not be shared across keys or recreated during an active sequence.
3. Pending deltas must land before a non-delta event or a key change is processed.
4. Parked eviction state must be restored before the replacement reducer is read.
5. Non-delta sibling projections must create siblings before applying the source event and synchronize them afterward.
6. Snapshot and message references should remain stable when their underlying state is unchanged.
7. Only displayed keys should be pinned, or LRU retention loses its memory bound.
8. History hydration must coordinate the message tail, busy phase, replay settings, and adopt-once state.
9. A host must use `drop` when a key's identity and sequence are no longer valid.

## Source Files

- [`chat-dialog-sides.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-dialog-sides.ts) defines side-key encoding, side identity parsing, and the side-aware store factory.
- [`chat-thread-store.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-thread-store.ts) defines thread snapshots, bound handles, lifecycle management, batching, hydration, retention, and recovery.
- [`chat-thread-reducer-options.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-thread-reducer-options.ts) defines application-facing reducer option adaptation and model metadata normalization.
