# Delta Batcher

The Delta Batcher is a framework-free utility in the frontend chat stream. It collects high-frequency `text-delta` and `reasoning-delta` entries, coalesces compatible consecutive entries, and applies the resulting batch on the next animation frame or a timer fallback. This reduces reducer work while preserving stream ordering, dialog routing, and sequence-number safety.

The implementation is shared by hosts that drive the chat stream from a raw transport, including thread-store and non-React mirrors. Its source is [`delta-batcher.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/delta-batcher.ts).

## Purpose and Scope

A streaming response can produce many small delta entries per second. Applying every entry immediately creates unnecessary reducer and render work. The Delta Batcher provides a narrow boundary between transport dispatch and stream-state application:

- It accepts only entries containing exactly one `text-delta` or `reasoning-delta` chunk.
- It queues accepted entries and returns `true`.
- It returns `false` for every other entry so the caller can flush the pending deltas and apply the non-delta entry synchronously.
- It coalesces compatible consecutive deltas into one entry.
- It keeps entries associated with the key supplied by the caller, such as a dialog and side.
- It guarantees that pending work is flushed before switching to a different key.
- It schedules both an animation-frame flush and a timer fallback.
- It exposes explicit `flush`, `dispose`, and diagnostic `pendingCount` operations.

The Delta Batcher does not own chat state, interpret message content, or replace the stream reducer. The caller supplies `applyOne`, which determines how an already-batched entry is applied.

## Position in the Chat Stream

The module sits between a raw transport or stream host and the chat reducer. The surrounding chat stream uses `ChatStreamEntry` values, while the batcher narrows the accepted subset to `DeltaEntry` values. A host remains responsible for applying control, completion, error, and other non-delta entries in the required synchronous order.

```mermaid
flowchart LR
    Transport["Raw Chat Transport"] --> Host["Stream Host"]
    Host -->|"Delta Entry"| Batcher["Delta Batcher"]
    Host -->|"Control or Completion Entry"| Flush["Flush Pending Deltas"]
    Batcher -->|"Coalesced DeltaEntry"| Apply["applyOne"]
    Flush --> Apply
    Apply --> Reducer["Chat Stream Reducer"]
    Reducer --> State["Chat Thread State"]
```

The caller should use the following ordering for a non-delta entry:

1. Pass the entry to `push`.
2. If `push` returns `false`, call `flush`.
3. Apply the non-delta entry synchronously through the normal stream path.

This ordering ensures that completion or phase state is not observed before all earlier deltas have reached the reducer.

## Core Components

### Delta Entry

`DeltaEntry` is the batcher's accepted entry shape:

- `chunks` contains exactly one chunk.
- That chunk is either `text-delta` or `reasoning-delta`.
- `seq` is optional and is preserved when present.

`DeltaChunk` is the corresponding TypeScript extraction from `UiChunk` for those two chunk types. The `isDeltaEntry` type guard checks the one-chunk requirement and the chunk type.

An entry with multiple chunks is not a delta entry, even if one of its chunks is a text or reasoning delta. The caller must handle such an entry outside the batch queue.

### Create Delta Batcher Options

`CreateDeltaBatcherOptions<K>` configures the generic key type and callbacks:

| Option | Type | Description |
|---|---|---|
| `applyOne` | `(entry: DeltaEntry, key: K \| undefined) => void` | Applies one queued or coalesced delta against the key that owned the batch. |
| `onFlushed` | `(appliedCount: number) => void` | Optional callback invoked after a flush that applied at least one delta. |
| `fallbackMs` | `number` | Optional timer delay. Defaults to `DELTA_FLUSH_FALLBACK_MS`, which is `50` milliseconds. |

`applyOne` receives the key captured for the batch, not necessarily the key passed to the most recent `push` call. This distinction is important when a host changes dialogs or sides between transport entries.

### Delta Batcher

`DeltaBatcher<K>` exposes the operational API:

| Member | Behavior |
|---|---|
| `push(entry, key?)` | Queues a valid delta and returns `true`; returns `false` for non-delta entries. A key change flushes the previous batch first. |
| `flush()` | Cancels scheduled work, applies all pending entries synchronously, and invokes `onFlushed` when applicable. |
| `dispose()` | Flushes pending entries and releases scheduled timers. Hosts should call this during teardown. |
| `pendingCount` | Read-only count of queued entries after coalescing. |

`createDeltaBatcher` defaults the key type to `unknown`, so callers that do not need routing can use the batcher without supplying a key type.

## Batching and Coalescing

The batcher maintains an append-only `pending` array. Every accepted entry is copied into that array. The final pending entry can be replaced by a coalesced entry when all of the following conditions hold:

1. A pending tail exists.
2. The incoming sequence advances beyond the tail sequence, or both entries are sequence-less.
3. The two chunks have the same type.
4. The two chunks have the same wire `id`.

When those conditions hold, the batcher concatenates the two delta strings and stamps the merged entry with the incoming sequence when one exists. The result is still one `DeltaEntry` and therefore requires one `applyOne` call instead of two.

```mermaid
flowchart TD
    Incoming["Incoming ChatStreamEntry"] --> Valid{"Exactly One Delta Chunk?"}
    Valid -->|"No"| Reject["Return false"]
    Valid -->|"Yes"| Tail["Inspect Pending Tail"]
    Tail --> Compatible{"Same Type, Same ID, Advancing Sequence?"}
    Compatible -->|"Yes"| Merge["Concatenate Delta Text"]
    Compatible -->|"No"| Append["Append Separate DeltaEntry"]
    Merge --> Schedule["Schedule Flush"]
    Append --> Schedule
    Reject --> Caller["Caller Flushes and Applies Directly"]
```

### Sequence Safety

The sequence check deliberately prevents unsafe coalescing:

- If both entries have sequences, the incoming sequence must be greater than the tail sequence.
- If the tail is sequence-less, only a sequence-less incoming entry can coalesce onto it.
- A sequence-bearing entry does not coalesce onto a sequence-less tail.
- A sequence-less entry does not coalesce onto a sequence-bearing tail.
- A repeated or out-of-order sequence is retained as a separate entry.

Keeping an unsafe entry separate allows the downstream reducer's sequence gate to drop a duplicate or stale entry. The batcher therefore does not need to implement host-specific sequence deduplication and does not risk concatenating text that should have been rejected.

## Key Routing Semantics

The optional `key` is an opaque routing token. The batcher does not inspect it; it only compares keys with `Object.is`.

When `push` receives a key different from the key associated with pending work, it performs these operations in order:

1. Flush the pending entries using the previous key.
2. Store the new key.
3. Evaluate and queue the new entry.

This prevents a delta for one dialog or side from being applied to another. It also means a non-delta entry with a new key still causes the previous batch to flush before `push` returns `false`.

```mermaid
sequenceDiagram
    participant Host as Stream Host
    participant Batch as Delta Batcher
    participant First as Previous Reducer
    participant Second as New Reducer
    Host->>Batch: push(deltaA, keyA)
    Batch-->>Host: true
    Host->>Batch: push(deltaB, keyB)
    Batch->>First: applyOne(batchA, keyA)
    Batch->>Second: queue deltaB for keyB
    Batch-->>Host: true
```

A key can be `undefined`. The implementation tracks whether a key has been seen separately from the key value itself, so the first push establishes the batch's routing context even when the value is `undefined`.

## Scheduling and Flush Lifecycle

After a valid delta is queued, the batcher schedules one pending flush. It does not schedule another flush while either scheduling handle is active.

- When `requestAnimationFrame` is available, it schedules an animation-frame callback.
- It always arms a `setTimeout` fallback using `fallbackMs`.
- Whichever callback runs first clears both scheduling handles through `flush`.
- The timer fallback remains necessary because animation frames can pause in background tabs or hidden panels.

```mermaid
stateDiagram-v2
    [*] --> Empty
    Empty --> Scheduled: push valid delta
    Scheduled --> Scheduled: push compatible or separate delta
    Scheduled --> Empty: animation frame or timer fires
    Scheduled --> Empty: flush called
    Empty --> Empty: push non-delta
    Scheduled --> Disposed: dispose called
    Empty --> Disposed: dispose called
    Disposed --> [*]
```

The flush operation is synchronous. It first cancels scheduled work, then swaps the pending array with an empty array, captures the batch key, applies each entry, and finally invokes `onFlushed` with the number of applied entries.

If there is no pending entry, `flush` returns without calling `applyOne` or `onFlushed`.

## Flush and Disposal Process

```mermaid
flowchart TD
    Start["flush or dispose"] --> Cancel["Cancel Animation Frame and Timer"]
    Cancel --> HasPending{"Pending Entries?"}
    HasPending -->|"No"| Done["Return"]
    HasPending -->|"Yes"| Capture["Capture Batch and Routing Key"]
    Capture --> Apply["Apply Each DeltaEntry"]
    Apply --> Notify["Call onFlushed with Applied Count"]
    Notify --> Done
```

`dispose` calls `flush` before cancelling scheduled handles again. This makes teardown safe for a host that is unmounting, replacing a transport, or removing a dialog. Pending tail deltas are applied rather than silently discarded.

## Typical Integration Pattern

The following example shows the intended host-side control flow. The example keeps non-delta application outside the batcher because only the host knows how those entries affect stream state.

```typescript
const batcher = createDeltaBatcher<StreamRoute>({
  applyOne: (entry, route) => {
    if (route) {
      dialogStore.apply(route.dialogId, route.side, entry);
    }
  },
  onFlushed: (appliedCount) => {
    metrics.recordDeltaBatch(appliedCount);
  },
});

function accept(entry: ChatStreamEntry, route: StreamRoute): void {
  if (!batcher.push(entry, route)) {
    batcher.flush();
    applyControlEntry(route, entry);
  }
}

function close(): void {
  batcher.dispose();
}
```

The host should use a stable route representation when possible. Since routing changes are detected with `Object.is`, creating a new object for every entry will intentionally force a flush for every entry.

## Performance Characteristics

The batcher's primary optimization is reducing the number of reducer applications:

- Without batching, each delta can invoke the reducer independently.
- With batching, compatible consecutive deltas are combined and applied once per scheduled flush.
- The `pendingCount` value reflects post-coalescing entries, not the number of calls to `push`.
- Different chunk types, different wire IDs, non-advancing sequences, and key changes create separate ordering boundaries.

The batching window is normally tied to the next animation frame, but the fallback timer guarantees progress when the page is backgrounded. The fallback is not an optional backup that is armed only when animation frames are unavailable; it is always scheduled alongside the animation frame.

## Correctness Invariants

The following invariants define the module's behavior:

1. A non-delta entry is never queued by the batcher.
2. A valid delta is applied only through `applyOne` after a flush.
3. Pending work is always applied with the key that owned it.
4. A key transition flushes the old key before queueing new-key work.
5. Only compatible, sequence-safe consecutive deltas are coalesced.
6. A flush applies entries in their pending order.
7. `onFlushed` is called only after at least one entry has been applied.
8. `dispose` does not lose pending deltas.
9. At most one animation-frame handle and one timer handle are active for a batch.

## Operational Guidance

### When to Call `flush`

Call `flush` before applying any entry that `push` rejects. Also call it when a host needs deterministic state immediately, such as before reading reducer state for a synchronous transition or before replacing a stream route.

### When to Call `dispose`

Call `dispose` when the owning stream host, dialog subscription, or transport is torn down. This guarantees that a final queued delta is applied and that scheduled callbacks do not remain associated with the released host.

### How to Interpret `pendingCount`

Use `pendingCount` for diagnostics and tests. It reports the number of entries that would be applied, after compatible entries have been coalesced. It does not report raw transport throughput or the number of deltas received.

### What the Batcher Does Not Guarantee

The batcher does not validate the semantic contents of a delta, deduplicate all transport events, manage reducer state, or apply non-delta entries. Sequence gating, message construction, completion handling, and cross-dialog projections remain responsibilities of the chat stream host and reducer.

## Testing Considerations

Tests for this module should cover the following observable behavior:

- A valid text delta returns `true` and becomes pending.
- A valid reasoning delta returns `true` and becomes pending.
- An entry with zero or multiple chunks returns `false`.
- An entry with a different chunk type returns `false`.
- Compatible same-ID deltas concatenate their `delta` values.
- Different IDs and different chunk types remain separate.
- Advancing sequence numbers can coalesce, while repeated or out-of-order numbers cannot.
- Sequence-less deltas coalesce only with a sequence-less tail.
- A key change flushes the old batch with the old key.
- `flush` is synchronous and invokes `onFlushed` with the post-coalescing count.
- The timer fallback flushes work even when animation frames do not run.
- `dispose` applies the tail and releases scheduled work.
- Repeated `flush` and `dispose` calls are harmless when no entries remain.

## Summary

The Delta Batcher is a small scheduling and ordering layer for frontend chat streaming. It accepts only single-chunk text and reasoning deltas, coalesces safe consecutive updates, flushes on animation frames with an always-armed timer fallback, and preserves routing boundaries through opaque keys. Its explicit lifecycle methods let stream hosts keep reducer state current during normal operation and teardown without duplicating batching logic across React and non-React integrations.
