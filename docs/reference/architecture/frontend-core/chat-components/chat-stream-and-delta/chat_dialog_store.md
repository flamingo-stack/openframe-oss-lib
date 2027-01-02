# Chat Dialog Store

The Chat Dialog Store is a framework-free registry for chat stream reducers. It owns reducer instances by `(dialogId, side)`, exposes immutable snapshots for `useSyncExternalStore`, coordinates the limited state that must be visible across sides of one dialog, and bounds memory with LRU eviction.

The module is part of the frontend chat streaming stack. It sits between chat hosts, such as thread hooks and multi-panel views, and the [ChatStreamReducer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-stream-reducer.ts), which owns message reconstruction and stream semantics. The implementation is in [`chat-dialog-store.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-dialog-store.ts).

## Responsibilities

The Chat Dialog Store provides five related responsibilities:

- **Reducer registry:** Create and retrieve one `ChatStreamReducer` for each dialog-and-side key.
- **External-store integration:** Expose subscriptions and referentially stable snapshots for React's `useSyncExternalStore`.
- **Cross-side projections:** Propagate approval resolutions and tool activity to other sides of the same dialog without replaying those events into their sequence streams.
- **Lifecycle management:** Retain active keys, remove keys explicitly, and evict idle least-recently-used reducers.
- **Lossless eviction handoff:** Return parked state to the host when an LRU eviction drops a reducer, allowing the host to restore sequence, approval, optimistic-echo, and replay bookkeeping.

It does not own the reducer's message parsing rules. Those remain in the ChatStreamReducer. The store is an orchestration and lifecycle boundary around those reducers.

## Architecture Overview

```mermaid
flowchart LR
    Host["Chat host or thread hook"] -->|"getReducer, apply, mutate"| Store["Chat Dialog Store"]
    Host -->|"subscribe and getSnapshot"| Store
    Store -->|"one reducer per dialog and side"| Registry["LRU reducer registry"]
    Registry --> Reducer["ChatStreamReducer"]
    Reducer -->|"immutable state"| Snapshot["ChatReducerState"]
    Store -->|"approval and tool projections"| Other["Other sides of same dialog"]
    Store -->|"parked state on eviction"| Eviction["onEvict callback"]
```

A key is the combination of a dialog identifier and a side. The default side is `main`, but hosts may use any string side identifier. A side generally represents an independent stream or panel view; ordinary text, thinking, and participant rows remain isolated to that side.

## Public API

### `createChatDialogStore`

`createChatDialogStore(options)` creates an independent store instance. The returned store has no framework dependency and exposes the following operations:

| Operation | Purpose |
| --- | --- |
| `getReducer(dialogId, side?, createOptions?)` | Create or retrieve a reducer. Creation options are consulted only on first creation. |
| `apply(dialogId, side, entry)` | Apply a wire entry to one side and project the supported cross-side effects. |
| `mutate(dialogId, side, fn)` | Run adapter commands against a reducer and notify subscribers through reducer changes. |
| `subscribe(listener)` | Register an external-store listener and receive an unsubscribe function. |
| `getSnapshot(dialogId, side?)` | Read the current state without creating a reducer. |
| `getServerSnapshot()` | Return the shared empty state for server rendering. |
| `remove(dialogId, side?)` | Drop one side or every side of a dialog. |
| `retain(dialogId, side?)` | Pin a key against LRU eviction and return an idempotent release function. |
| `setRetained(keys)` | Replace the store-level policy-retained key set. |

`getReducer` defaults `side` to `main`. The store's `DEFAULT_DIALOG_SIDE` constant makes that default explicit, while `DEFAULT_MAX_REDUCERS` sets the default LRU capacity to ten reducers.

### `CreateChatDialogStoreOptions`

The factory accepts three options:

- **`maxReducers`:** The LRU cap. Values below one are clamped to one. The effective map may temporarily exceed this value when keys are retained, streaming, or waiting for their first retain.
- **`defaultCreateOptions`:** A callback used when `apply` or `mutate` creates a reducer before a host calls `getReducer`. This is important for reducer semantics such as `selfUserId` and `ownEchoIncludesAdmin` because reducer creation options are not retroactive.
- **`onEvict`:** A callback invoked only for actual LRU eviction. It receives the dropped dialog, side, and an `EvictedReducerState` payload.

### `CreateReducerOptionsFn`

A `CreateReducerOptionsFn` receives `(dialogId, side)` and returns the options used to construct the corresponding ChatStreamReducer. The callback is called once for a reducer's lifetime. Calling `getReducer` later with different options does not reconfigure an existing reducer.

## State and Snapshot Semantics

The store delegates render state to `ChatReducerState`, whose important fields are:

- `messages`: The reconstructed chat messages.
- `streamingPhase`: The current stream lifecycle phase.
- `writingMessageId`: The message currently targeted by the wire stream, if any.
- `dialogTokenUsage`: Token accounting for the dialog.
- `liveModel`: Provider, model label, and context-window metadata.
- `approvalStatuses`: The store of approval status by request identifier.

`getSnapshot` is deliberately a pure map read. If a key is absent, it returns one shared, frozen `EMPTY_STATE` object rather than creating a reducer. This provides two guarantees:

1. Repeated reads of an absent key are referentially stable, which is required for efficient external-store comparison.
2. Server-side reads cannot grow the module-scoped reducer map merely because a render inspected a key.

`getServerSnapshot` always returns the same empty snapshot. A live thread is not rendered from a server-side reducer; the client hydrates and reads the real reducer after creation.

```mermaid
flowchart TD
    Read["getSnapshot(dialogId, side)"] --> Lookup["Look up registry key"]
    Lookup --> Found{{"Reducer exists?"}}
    Found -->|"Yes"| Live["Return reducer.state"]
    Found -->|"No"| Empty["Return shared frozen EMPTY_STATE"]
    Server["getServerSnapshot()"] --> Empty
```

Reducer state is immutable from the store consumer's perspective and remains stable between mutations. Reducer changes invoke the store's notification wrapper, which first runs a reducer-specific `onChange` callback when present and then notifies all store subscribers.

## Applying Stream Entries

`apply` is the wire-event path. It first obtains the target reducer through an event-phase internal lookup, applies the complete `ChatStreamEntry` to that reducer, and then inspects its chunks for cross-side projections.

Only the following operations cross from one side to the other:

1. **Approval resolution:** A `tool-approval-response` chunk updates the matching approval status on every other side of the dialog.
2. **Tool activity:** Tool input and output chunks are merged into matching rows on every other side. A tool's own-row grant is projected as tool activity rather than as an approval status.

The projections are pure and idempotent. They are recomputed against the other side's current state and are not injected into that side's sequence stream. Consequently, each side keeps its own sequence cursor and ordinary side-local message ordering.

```mermaid
sequenceDiagram
    participant Stream as Stream transport
    participant Store as Chat Dialog Store
    participant Source as Source reducer
    participant Peer as Other side reducers
    Stream->>Store: apply(dialogId, side, entry)
    Store->>Source: apply(entry)
    Source-->>Store: Updated source state
    alt Approval response
        Store->>Peer: projectApprovalResolution(requestId, status)
    else Tool input or output
        Store->>Peer: projectToolChunk(chunk)
    else Ordinary message chunk
        Store-->>Peer: No projection
    end
```

The store intentionally does not fan out text, thinking, or participant rows. Those are side-local concerns and must not be duplicated in another panel.

## Adapter Mutations

`mutate` is the command path for host-side operations that are not wire entries. It passes a reducer to a caller-provided function and returns the function's result. Typical reducer commands include:

- Hydrating or replacing messages with `initializeWithState` or `setMessages`.
- Prepending historical messages.
- Adding or retracting an optimistic send.
- Clearing a thread while preserving approval knowledge.
- Resetting for a dialog switch.
- Starting or ending an SSE turn.
- Setting phase, direct mode, token usage, or approval status.
- Configuring replay and agent-busy suppression.

The reducer's wrapped `onChange` ensures that command-driven changes notify subscribers in the same way as stream-driven changes. The function itself is responsible for choosing a safe reducer command; the store does not inspect or transform arbitrary mutations.

## Retention and Eviction

### LRU Registry

The registry is a `Map` whose insertion order represents recency. A successful lookup touches an existing reducer by deleting and reinserting it at the tail. The first key is therefore the least recently used key.

When the map exceeds `maxReducers`, the store scans from oldest to newest and drops only keys that are evictable. A key is not evictable when either condition holds:

- It has a positive retain count.
- Its reducer is not idle, meaning a stream turn is still in progress.

Protected keys may cause the registry to remain above its nominal cap. This is intentional: dropping a visible or active thread would be worse than temporarily exceeding the target.

### Consumer Retains

`retain` protects a key while a consumer is live. Retains are reference-counted and their release functions are idempotent, so nested consumers can safely retain the same key. Retaining an absent key does not create a reducer; it establishes a protection claim for when that key exists.

A host must release every retain it acquires. Non-React hosts must perform this lifecycle management explicitly. React integrations typically retain during an effect while obtaining the reducer during render.

### Pending Retains

There is a deliberate gap between render-time `getReducer` and effect-time `retain`. To prevent concurrent rendering from returning a reducer that is immediately evicted, newly created public `getReducer` keys are placed in a bounded pending-retain set. Pending keys are protected as a group until their first retain.

The set is capped by `MAX_PENDING_RETAIN_KEYS`, which is 256. If a caller creates keys and never retains them, the oldest pending keys eventually fall back to ordinary LRU behavior. This bounds the protection mechanism without imposing a false per-commit limit on legitimately mounted panels.

### Policy Retains

`setRetained` supports a host that owns a complete set of visible panels. It retains additions before releasing keys absent from the new set. This ordering prevents a key present in both sets from briefly reaching zero retains during a set swap.

Policy retains are tracked independently from per-consumer retain handles. A policy update therefore cannot accidentally release a component's separate retain.

## Eviction and Rehydration

An LRU eviction is different from an explicit `remove`. `remove` is caller-directed and does not invoke `onEvict`; the caller already knows which state it discarded. LRU eviction invokes `onEvict` after the key has been removed and provides an `EvictedReducerState` snapshot.

The parked payload contains:

| Field | Why it matters during recreation |
| --- | --- |
| `messages` | Avoids unnecessary loss of the current rendered thread. |
| `approvalStatuses` | Prevents resolved approvals from becoming actionable when a history page omits the resolution row. |
| `lastAppliedSeq` | Preserves the sequence cursor and prevents replaying already-consumed entries. |
| `pendingEchoes` | Prevents an in-flight own-message echo from rendering a duplicate user bubble. |
| `trailingReplayMatched` | Prevents a trailing prompt replay from being delivered again. |

A recreated reducer starts pristine. Re-seeding only its messages is therefore insufficient. A host should restore the parked values using the reducer's `initializeWithState(messages, extras)` command, including approval statuses, sequence position, pending echoes, and trailing replay state as supported by the reducer API.

```mermaid
flowchart TD
    Active["Active reducer"] -->|"Idle and over cap"| Candidate["LRU candidate"]
    Candidate --> Protected{{"Retained or streaming?"}}
    Protected -->|"Yes"| Skip["Skip candidate"]
    Protected -->|"No"| Park["Capture EvictedReducerState"]
    Park --> Drop["Delete registry entry"]
    Drop --> Notify["Call onEvict and defer subscriber notification"]
    Notify --> Recreate["Host recreates and restores parked state"]
    Skip --> Next["Continue scanning"]
```

The `onEvict` callback can run from `getReducer`, which may be called during a React render. It should therefore schedule rehydration or refetch work rather than synchronously update component state.

## Notification and Rendering Safety

Reducer changes notify subscribers synchronously through the reducer's change callback. Eviction is the exception: the store defers the notification to a microtask. Eviction can occur while `getReducer` is called during render, and synchronous notification at that point could update another component mid-render.

The implementation prefers `queueMicrotask`. Its promise fallback explicitly reports listener errors because a rejected promise would otherwise become an unhandled rejection rather than an ordinary uncaught callback error.

## Lifecycle Flows

### First Access and Subscription

```mermaid
flowchart TD
    Mount["Host begins rendering"] --> Get["getReducer(dialogId, side)"]
    Get --> Create{{"Existing reducer?"}}
    Create -->|"No"| Construct["Create reducer with per-call or default options"]
    Create -->|"Yes"| Touch["Touch key as most-recently used"]
    Construct --> Pending["Mark pending retain"]
    Pending --> Return["Return reducer"]
    Touch --> Return
    Return --> Snapshot["Read state through getSnapshot"]
    Snapshot --> Effect["Host retains key after commit"]
    Effect --> Pinned["Retain count protects key"]
```

### Dialog Removal

`remove(dialogId, side)` drops one side. `remove(dialogId)` drops every registered side with that dialog prefix. The operation notifies subscribers only when at least one reducer was actually removed. Retain counters are intentionally preserved across removal so a still-mounted consumer remains protected if a subsequent render recreates the key.

### Rehydration After Eviction

A host receiving `onEvict` should treat the callback as a signal to arrange restoration. On the next access, it can obtain the new reducer and restore the parked state before allowing stream replay or history updates to proceed. The restoration must preserve both render data and non-render bookkeeping; otherwise approvals, sequence gates, or optimistic echoes can regress.

## Integration Guidance

### Configure Defaults Up Front

If events can arrive before a component calls `getReducer`, supply `defaultCreateOptions`. Otherwise, `apply` or `mutate` may create a reducer with empty options, and a later call cannot repair those creation-time semantics.

### Retain Every Live Key

A visible but quiet panel is still live. Retain its key for the entire lifetime of the consumer, including non-React hosts. Do not rely on recent access alone because LRU recency is not a liveness guarantee.

### Treat `onEvict` as Deferred Work

Do not synchronously set component state, trigger rendering, or assume the callback runs outside render. Schedule rehydration, fetches, or host-level bookkeeping instead.

### Restore Parked Bookkeeping

When recreating an evicted reducer, restore the full `EvictedReducerState` payload. Messages alone do not restore approval truth, sequence idempotency, own-echo deduplication, or trailing replay state.

### Keep Cross-Side Semantics Narrow

Use `apply` for wire entries so the store can perform its two supported projections. Do not manually duplicate ordinary message chunks into peer sides; that would violate the side-local ownership model and can produce duplicate rows.

## Constants and Invariants

| Constant or invariant | Meaning |
| --- | --- |
| `DEFAULT_DIALOG_SIDE = 'main'` | Side used when callers omit `side`. |
| `DEFAULT_MAX_REDUCERS = 10` | Default target capacity for idle, unretained reducers. |
| `MAX_PENDING_RETAIN_KEYS = 256` | Bound for keys awaiting their first retain. |
| `EMPTY_STATE` | One frozen snapshot returned for unknown keys and server reads. |
| Key separator | A null character joins `dialogId` and `side` internally, avoiding ambiguity from ordinary visible characters. |
| Creation options are one-shot | Existing reducers are never reconfigured by later factory options. |
| Cross-side fan-out is limited | Only approval resolution and tool activity are projected. |
| Eviction is lossless when restored | The parked payload carries state that history refetch cannot reliably reconstruct. |

## Failure Modes to Avoid

- **Calling `getSnapshot` to create state:** It never creates a reducer. Call `getReducer` explicitly when materialization is required.
- **Evicting without retaining:** A mounted but quiet panel can disappear under pressure if its key is not retained.
- **Restoring only messages:** This can re-arm resolved approvals, reset the sequence gate, or duplicate an optimistic send echo.
- **Changing reducer options after creation:** The store will continue returning the original instance and its original semantics.
- **Using `remove` as an eviction notification:** Host-initiated removal has no `onEvict` callback by design.
- **Treating projected chunks as sequence events:** Projections update peer state without changing peer sequence cursors.
- **Performing synchronous UI work in `onEvict`:** Eviction can originate during render and its subscriber notification is intentionally deferred.

## Related Components

The Chat Dialog Store directly coordinates with the ChatStreamReducer in the chat stream layer. The reducer owns message reconstruction, stream phases, approval maps, optimistic sends, sequence gates, replay state, and projection methods. The surrounding chat stream components are responsible for batching or interpreting transport updates before they reach this store.

For source-level details, consult:

- [Chat Dialog Store source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-dialog-store.ts)
- [Chat Stream Reducer source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-stream-reducer.ts)

## Summary

The Chat Dialog Store is the lifecycle and coordination layer for chat reducers. It gives each dialog side an isolated reducer, projects only the state that must be shared, supplies React-compatible snapshots without mutating reads, and protects active conversations from memory-management decisions. Its eviction callback and parked-state contract are essential: together they make bounded reducer retention compatible with sequence-safe replay, approval correctness, and optimistic-message deduplication.
