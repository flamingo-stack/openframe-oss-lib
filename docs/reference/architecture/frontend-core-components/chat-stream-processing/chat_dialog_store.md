# Chat Dialog Store

The Chat Dialog Store is a framework-free registry of chat stream reducers keyed by a dialog and a side. It keeps reducer state alive beyond component mounts, exposes stable snapshots for `useSyncExternalStore`, coordinates the small set of cross-side tool projections, and bounds memory with an LRU eviction policy.

The module is implemented in [`chat-dialog-store.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-dialog-store.ts). It builds on the [Chat Stream Reducer](chat_stream_reducer.md), which owns message assembly, stream sequencing, optimistic sends, approvals, and rendering state.

## Purpose And Scope

A chat dialog can have multiple views, or sides, consuming related stream data. The Chat Dialog Store provides the lifecycle and coordination layer around one `ChatStreamReducer` per `(dialogId, side)` pair.

Its responsibilities are to:

- Create reducers lazily and reuse them for the same key.
- Keep reducer instances and their state outside React component lifetimes.
- Apply wire entries to one side and project only approved cross-side events.
- Expose immutable, referentially stable snapshots to external-store consumers.
- Preserve live and retained threads during LRU cleanup.
- Park non-refetchable reducer state when an instance is evicted.
- Notify subscribers after state changes without notifying synchronously from render-phase eviction.

The store does not interpret ordinary text, thinking, participant, or message-stream content across sides. Those concerns remain in the [Chat Stream Reducer](chat_stream_reducer.md). Cross-side behavior is intentionally limited to approval resolution and tool-row projections.

## Architecture Overview

```mermaid
flowchart LR
    Host["Chat Thread Host"] --> Store["Chat Dialog Store"]
    Store --> Registry["Reducer Registry"]
    Registry --> ReducerA["Reducer: Dialog A, Main"]
    Registry --> ReducerB["Reducer: Dialog A, Alternate"]
    Registry --> ReducerC["Reducer: Dialog B, Main"]
    ReducerA --> StateA["Immutable Chat Snapshot"]
    ReducerB --> StateB["Immutable Chat Snapshot"]
    ReducerC --> StateC["Immutable Chat Snapshot"]
    Store --> Lru["LRU And Retention Policy"]
    Store --> Subscribers["External Store Subscribers"]
    ReducerA -.->|"Approval And Tool Projection"| ReducerB
    ReducerB -.->|"Approval And Tool Projection"| ReducerA
```

The registry is a `Map` whose insertion order represents recency. Touching an existing reducer removes and re-inserts its key, making the first key the least recently used. The map can temporarily exceed `maxReducers` when keys are retained, actively streaming, or waiting for their first retain call.

## Key Concepts

### Dialog And Side Keys

A reducer key is the pair `(dialogId, side)`. The default side is `main`, but `ChatDialogSide` is a string so a host can represent any view partition it needs. Internally, the pair is serialized using a NUL separator:

```text
key = dialogId + NUL + side
```

The separator keeps dialog and side boundaries unambiguous for the store's internal map. Callers should use the public methods rather than constructing keys themselves.

### Reducer Ownership

The store owns reducer instances. A call to `getReducer` creates a reducer only when the key is absent. Creation options are consulted once, at creation time. This has two consequences:

1. Hosts must provide `defaultCreateOptions` when reducers can first be materialized by `apply` or `mutate`.
2. Passing different options to a later `getReducer` call does not reconfigure an existing reducer.

### Snapshot Ownership

`getSnapshot` reads the registry without creating a reducer. An unknown key returns one shared frozen `EMPTY_STATE` object. This makes missing-key reads pure and referentially stable, which is important for React external-store comparison and for server-side rendering.

`getServerSnapshot` always returns the same empty snapshot. A live thread is hydrated on the client rather than rendered from a module-scoped server registry.

## Public API

### `createChatDialogStore`

```typescript
createChatDialogStore(options?: CreateChatDialogStoreOptions): ChatDialogStore
```

Creates an isolated store instance. Important options are:

- `maxReducers`: LRU capacity, clamped to at least `1`. The default is `10`.
- `defaultCreateOptions`: reducer option factory used when `apply` or `mutate` creates a missing key.
- `onEvict`: callback receiving the dropped key and its parked state after LRU eviction.

A separate store should generally be used for an independent host lifecycle. The factory itself does not create reducers.

### `getReducer`

```typescript
getReducer(
  dialogId: string,
  side?: ChatDialogSide,
  createOptions?: CreateReducerOptionsFn,
): ChatStreamReducer
```

Creates or returns the reducer for a key and marks an existing key as recently used. A public `getReducer` call marks a newly created, unretained key as pending retention. This protects render-created reducers until the consuming host's effect can call `retain`.

### `apply`

```typescript
apply(dialogId: string, side: ChatDialogSide, entry: ChatStreamEntry): void
```

Applies an entry to the specified reducer. The store then scans the entry's chunks and projects the permitted cross-side operations to every other reducer for the same dialog.

`apply` may create a reducer through `defaultCreateOptions`. It does not use render-phase pending-retain protection because the reducer is needed only for the duration of the event operation.

### `mutate`

```typescript
mutate<T>(
  dialogId: string,
  side: ChatDialogSide,
  fn: (reducer: ChatStreamReducer) => T,
): T
```

Runs an adapter command against a reducer and returns the callback's result. It is intended for commands such as history initialization, optimistic sends, dialog resets, phase changes, and other reducer operations that are not wire entries.

The callback is executed against the store-owned reducer. Subscriber notification is produced by the reducer's `onChange` integration.

### `subscribe`

```typescript
subscribe(listener: () => void): () => void
```

Adds a listener and returns an idempotent-style removal function based on `Set.delete`. Reducer changes, actual removals, and deferred eviction notifications can wake subscribers.

### `getSnapshot` And `getServerSnapshot`

```typescript
getSnapshot(dialogId: string, side?: ChatDialogSide): ChatReducerState
getServerSnapshot(): ChatReducerState
```

`getSnapshot` is a pure lookup. It returns the live reducer state when present, otherwise `EMPTY_STATE`. `getServerSnapshot` always returns `EMPTY_STATE`.

### `remove`

```typescript
remove(dialogId: string, side?: ChatDialogSide): void
```

Removes one side when `side` is supplied, or every side belonging to the dialog when it is omitted. It notifies only when at least one map entry was actually removed.

Removal intentionally does not clear retain counts. Retention is a claim on the key, not on the current reducer instance. This allows a still-mounted consumer to survive a remove-and-recreate cycle without its outstanding release functions becoming inconsistent.

### `retain`

```typescript
retain(dialogId: string, side?: ChatDialogSide): () => void
```

Pins a key against LRU eviction and returns a release function. Retains are reference-counted, so multiple consumers can retain the same key safely. Calling the returned release more than once has no additional effect.

Calling `retain` does not create a reducer. A host may retain a key before its reducer exists so that a later creation is protected.

### `setRetained`

```typescript
setRetained(keys: Array<{ dialogId: string; side?: ChatDialogSide }>): void
```

Maintains a store-level policy set of pinned keys. New keys are retained before old keys are released, so a key present in both sets never becomes temporarily evictable during a swap. These policy retains are independent of component-level `retain` handles.

## Entry Application And Cross-Side Projection

The store first sends the complete entry to the source side. It then considers each chunk for projection. The source reducer remains responsible for normal sequence gating and interpretation.

```mermaid
flowchart TD
    Entry["Incoming Chat Stream Entry"] --> Source["Apply To Source Side"]
    Source --> Scan["Scan Entry Chunks"]
    Scan --> Approval["Tool Approval Response"]
    Scan --> Tool["Tool Input Or Output"]
    Scan --> Other["Text, Thinking, Participant, Or Other"]
    Approval --> OwnGrant{{"Own Row Grant?"}}
    OwnGrant -->|"Yes"| Grant["Project Tool Chunk To Other Sides"]
    OwnGrant -->|"No"| Resolution["Compute Approval Resolution"]
    Resolution --> OtherSides["Project Approval Status To Other Sides"]
    Tool --> ToolSides["Project Tool Chunk To Other Sides"]
    Other --> NoProjection["No Cross-Side Projection"]
```

### Approval Resolution

For a `tool-approval-response` chunk, `approvalStatusOfResponse` maps the wire response to `approved`, `rejected`, or `cancelled`. Each other side receives `projectApprovalResolution` with the request ID and optional resolver name.

An approval response that is an own-row grant is treated differently. `isOwnRowGrant` identifies an approved response whose approval ID matches a tool call in the same entry. That tool chunk is projected like other tool content, while an approval status is not projected for the grant itself.

### Tool Input And Output

The following chunk types are projected to other sides:

- `tool-input-available`
- `tool-input-error`
- `tool-output-available`
- `tool-output-error`

The reducer's `projectToolChunk` operation is merge-only. It updates an existing message that already holds the relevant tool content, but it does not create a new tool card on a side where the tool does not belong. Projected chunks also do not enter the other side's sequence stream, so each side's sequence cursor remains independent.

### Strictly Per-Side Content

Text deltas, thinking state, participant rows, stream phases, token usage, and ordinary message assembly remain local to the side that receives them. This prevents one view from accidentally rendering another view's complete conversational stream.

## Lifecycle And Memory Management

### LRU Capacity

`DEFAULT_MAX_REDUCERS` is `10`. The cap limits idle, unretained reducer instances. The store evicts from the least-recently-used end until the map is within capacity, skipping protected keys.

A reducer is evictable only when both conditions hold:

- Its retain count is zero.
- Its `streamingPhase` is `idle`.

Active streams are never discarded because recreating them would produce an empty reducer while the host's sequence cursor believes it is caught up.

### Pending Retain Protection

React consumers commonly call `getReducer` during render and `retain` in an effect. Between those operations, a newly created key is placed in `pendingRetain`. All pending keys are protected as a group, not only the newest key, because concurrent rendering can create several panels before any effects run.

The pending set is bounded by `MAX_PENDING_RETAIN_KEYS`, which is `256`. If it overflows, the oldest pending key falls back to ordinary LRU eligibility. This protects normal concurrent renders while bounding callers that read a reducer and never retain it.

### Deferred Notifications

Eviction can happen inside `getReducer`, including during React render. The store therefore defers the notification with `queueMicrotask`, with a Promise fallback for older environments. The eviction itself is synchronous, but listeners are not called until the current task has completed.

This avoids updating another component during a render phase. The `onEvict` callback still runs after the key is removed, so hosts should use it to schedule rehydration rather than synchronously set component state.

## Eviction And State Parking

An evicted reducer is not merely an idle message list. Some state cannot be recovered reliably from a history page or from replaying the host's cursor. When `onEvict` is configured, the store captures an `EvictedReducerState` before dropping the instance.

The parked payload contains:

- `messages`: the reducer's current messages.
- `approvalStatuses`: known approval outcomes, including outcomes missing from a refetched history page.
- `lastAppliedSeq`: the sequence cursor, or negative infinity if no sequence-bearing entry was applied.
- `pendingEchoes`: optimistic sends still waiting for their server echo.
- `trailingReplayMatched`: whether the trailing prompt's replay has already been consumed.

A host can restore this payload with the reducer's `initializeWithState` command:

```typescript
reducer.initializeWithState(parked.messages, {
  approvalStatuses: parked.approvalStatuses,
  lastAppliedSeq: parked.lastAppliedSeq,
  pendingEchoes: parked.pendingEchoes,
  trailingReplayMatched: parked.trailingReplayMatched,
});
```

Restoring only messages is unsafe. It can re-arm a resolved approval, reset the sequence gate and replay already-consumed entries, or lose an optimistic echo and render a duplicate user bubble.

```mermaid
flowchart LR
    Live["Live Reducer"] --> Capture["Capture State Before Drop"]
    Capture --> Parked["Evicted Reducer State"]
    Parked --> Callback["onEvict Callback"]
    Callback --> Recreate["Create Fresh Reducer"]
    Recreate --> Restore["initializeWithState"]
    Restore --> Resumed["Reducer Resumes With Cursor And Dedupe State"]
```

## React External-Store Integration

The intended integration pattern is:

1. Obtain the reducer with `getReducer` during render.
2. Read state through `getSnapshot(dialogId, side)`.
3. Subscribe through `subscribe`.
4. Retain the key for the lifetime of the mounted consumer.
5. Release the retain in cleanup.
6. Hydrate or command the reducer with `mutate`.

The store separates reducer acquisition from snapshot reads. A snapshot read never creates a reducer, which prevents server renders and speculative reads from growing a module-lived registry.

```mermaid
sequenceDiagram
    participant Host as Chat Thread Host
    participant Store as Chat Dialog Store
    participant Reducer as Chat Stream Reducer
    Host->>Store: getReducer(dialogId, side)
    Store-->>Host: reducer instance
    Host->>Store: getSnapshot(dialogId, side)
    Store-->>Host: stable ChatReducerState
    Host->>Store: subscribe(listener)
    Host->>Store: retain(dialogId, side)
    Store-->>Host: release function
    Host->>Store: mutate(dialogId, side, command)
    Store->>Reducer: execute command
    Reducer-->>Store: onChange
    Store-->>Host: notify subscribers
    Host->>Store: release()
```

A host that is not React-based must implement the same retain and release discipline. Retention is a lifecycle contract, not an implementation detail of the React hook.

## Configuration Guidance

### Set Default Reducer Options

If a host relies on reducer-specific semantics such as `ownEchoIncludesAdmin`, `selfUserId`, approval state, or direct mode, configure `defaultCreateOptions`. Otherwise an event can create a reducer before the UI calls `getReducer` with its per-key options, and the existing instance will retain its initial defaults.

```typescript
const store = createChatDialogStore({
  defaultCreateOptions: (dialogId, side) => ({
    selfUserId: () => currentUserId,
    ownEchoIncludesAdmin: side === 'technician',
  }),
});
```

### Choose A Capacity

Use the default capacity for ordinary dialog switching. Increase it when a host intentionally keeps many idle panels alive, and pair that choice with `retain` or `setRetained` for visible panels. Capacity is not a substitute for retention: a quiet visible panel can otherwise be evicted after enough unrelated keys are touched.

### Handle Eviction

Provide `onEvict` when the host can rehydrate a recreated reducer. Treat the callback as a signal to schedule restoration. The callback can run from a render-triggered `getReducer` call, so synchronous component state updates are inappropriate.

## State And Notification Invariants

The implementation preserves these invariants:

- Unknown `getSnapshot` calls do not mutate the registry.
- All absent-key snapshots share the same frozen `EMPTY_STATE` reference.
- Reducer changes invoke the store listener set through the reducer's wrapped `onChange` callback.
- A no-op `remove` does not notify.
- Retain release functions are idempotent and refcounted.
- Policy retains do not overwrite component retains.
- Cross-side projections do not alter the receiving side's sequence cursor.
- Eviction skips retained and non-idle reducers.
- Eviction captures parked state before deleting the reducer.
- Eviction notifications are deferred, never synchronous.

## Failure Modes And Diagnostics

### A Thread Reappears Empty

Check whether the reducer was evicted without an `onEvict` rehydration path, or whether a live consumer failed to call `retain`. Also verify that a reducer created during render was not allowed to fall out of the pending-retain window.

### A Resolved Approval Becomes Actionable

Restore `approvalStatuses` from `EvictedReducerState`. Refetching messages alone is insufficient when the approval result is not included in the fetched history page.

### A Stream Replays Old Events

Restore `lastAppliedSeq` when recreating an evicted reducer. The sequence cursor is reducer bookkeeping and is intentionally not part of `ChatReducerState`.

### A User Bubble Appears Twice

Restore `pendingEchoes` when an optimistic send can span eviction. Without those entries, the server's `MESSAGE_REQUEST` echo is no longer recognized as the local optimistic send.

### A Cross-Side Card Is Missing

Cross-side tool projection is merge-only. The receiving side must already contain the relevant tool row. The store deliberately does not create a new card for a tool that belongs to another side.

## Relationship To Adjacent Modules

The Chat Dialog Store is part of the frontend chat stream-processing area. The [Chat Stream Reducer](chat_stream_reducer.md) performs the detailed wire-to-message transformation and exposes the reducer commands used through `mutate`. The store adds registry scope, cross-side coordination, retention, snapshots, and eviction recovery around that reducer.

For transport, protocol, and UI concerns, refer to the corresponding platform documentation and the module implementations in the repository. This document links only to the reducer documentation that is present alongside this module.
