# Delta Batcher

The Delta Batcher is a framework-free TypeScript utility for buffering incremental chat-stream updates before they are applied to a reducer. It accepts only single-chunk `text-delta` and `reasoning-delta` entries, coalesces safe consecutive updates, and schedules a bounded flush using both `requestAnimationFrame` and a timer fallback.

Its primary goal is to reduce reducer work during high-frequency streaming without changing stream ordering, dialog routing, or sequence-number semantics. The implementation is shared by hosts that consume raw transport events, including React and non-React chat integrations.

Source: [`delta-batcher.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/delta-batcher.ts)

## Responsibilities

The Delta Batcher has four responsibilities:

1. **Recognize batchable entries** — accept only entries containing exactly one text or reasoning delta.
2. **Preserve routing** — associate a pending batch with the key supplied by the caller and flush before switching keys.
3. **Reduce update frequency** — merge safe consecutive deltas into one reducer application per frame or fallback interval.
4. **Guarantee delivery** — provide synchronous `flush` and teardown-safe `dispose` operations so pending tail data is not lost.

It does not own transport delivery, reducer state, duplicate filtering, dialog storage, or completion-state handling. A caller remains responsible for synchronously applying entries that `push` rejects.

## Position in the Streaming Pipeline

The batcher sits between a raw stream transport and a reducer or thread store. The transport can send mixed entry types, while the batcher handles only incremental text and reasoning updates. Non-delta entries bypass the batch and should be applied by the caller after the batch has been flushed.

```mermaid
flowchart LR
    Transport["Raw chat transport"] --> Dispatcher["Stream dispatcher"]
    Dispatcher --> Batcher["Delta Batcher"]
    Batcher --> Reducer["Chat stream reducer"]
    Dispatcher -->|"non-delta entry after flush"| Reducer
    Reducer --> Store["Thread or dialog store"]
```

This ordering is important for completion and lifecycle events. A completion entry must not be applied while earlier deltas are still queued, otherwise reducer state can indicate completion before the visible content is fully applied.

## Core Components

### `DeltaChunk`

`DeltaChunk` is a type derived from `UiChunk`. It includes only chunks whose type is `text-delta` or `reasoning-delta`. The batcher treats these chunks as append operations.

### `DeltaEntry`

`DeltaEntry` represents exactly one delta chunk:

- `seq` is an optional sequence number used to determine whether coalescing is safe.
- `chunks` is a tuple containing one `DeltaChunk`.

The single-element tuple is intentional. It makes the batcher’s append-only assumptions explicit and prevents multi-chunk entries from being mistaken for simple deltas.

### `CreateDeltaBatcherOptions<K>`

The factory accepts three options:

| Option | Required | Description |
| --- | --- | --- |
| `applyOne` | Yes | Applies one pending or coalesced delta against the reducer associated with a routing key. |
| `onFlushed` | No | Runs after a flush that applied at least one delta and receives the post-coalescing count. |
| `fallbackMs` | No | Timer fallback delay in milliseconds. Defaults to `DELTA_FLUSH_FALLBACK_MS`, which is `50`. |

The generic `K` represents an opaque routing token. It may identify a dialog, conversation, stream, or another reducer target. The batcher compares keys with `Object.is` and does not inspect or transform them.

### `DeltaBatcher<K>`

The returned interface exposes:

| Member | Behavior |
| --- | --- |
| `push(entry, key?)` | Queues a valid delta and returns `true`; returns `false` for any other entry. |
| `flush()` | Synchronously applies all queued entries and cancels scheduled work. |
| `dispose()` | Flushes pending entries and releases scheduled timer and animation-frame handles. |
| `pendingCount` | Reports the number of queued entries after coalescing. |

## Batching Behavior

### Entry Validation

`isDeltaEntry` returns `true` only when both conditions hold:

1. The entry has exactly one chunk.
2. That chunk has type `text-delta` or `reasoning-delta`.

An entry with multiple chunks, a tool event, a lifecycle event, or any other chunk type is not queued. `push` returns `false`, allowing the caller to flush and apply that entry synchronously.

### Key Boundaries

A pending batch belongs to one key. On every `push`, the batcher compares the new key to the pending key:

- If the key is unchanged, the entry can join the current batch.
- If the key changes, the current batch is flushed using the previous key before the new key becomes active.
- The first push establishes the key, including when the key is `undefined`.

This prevents a delta from one dialog or stream from being applied to another.

### Safe Coalescing

A new delta is merged into the pending tail only when all of the following are true:

- A pending tail exists.
- The sequence number advances according to the batcher’s sequence rules.
- The existing and incoming chunks have the same type.
- The existing and incoming chunks have the same chunk identifier.

When merged, the text in `delta` is concatenated in arrival order. If the incoming entry has a sequence number, the merged entry receives that latest sequence number.

The batcher never coalesces across different chunk types or identifiers. For example, a text delta and a reasoning delta remain separate even if they arrive consecutively.

### Sequence Rules

Sequence numbers protect the append-only merge from redelivered or out-of-order data:

- If the tail has a sequence number, the incoming sequence must be present and strictly greater than the tail sequence.
- If the tail has no sequence number, the incoming entry must also have no sequence number.
- An incoming entry that does not advance the sequence is queued separately rather than merged.

This deliberately leaves duplicate and stale-entry filtering to the reducer. A stale entry can therefore reach `applyOne` as its own entry, where the reducer’s `seq <= lastAppliedSeq` policy can discard it without allowing the batcher to concatenate stale text into a newer entry.

## Scheduling And Flush Semantics

After a valid entry is queued, `schedule` arms work only if neither a frame nor a timer is already pending.

- When `requestAnimationFrame` exists, a frame callback is scheduled for responsive foreground rendering.
- A `setTimeout` fallback is always scheduled, even when animation frames are available.
- The fallback protects hidden or background tabs, where animation frames can pause.
- Whichever callback runs first clears the other scheduled handle through `flush`.

A flush takes a snapshot of the pending array, clears the live queue, captures the associated key, and calls `applyOne` for every entry in order. `onFlushed` receives the number of entries in that snapshot only after all applications complete.

```mermaid
flowchart TD
    Push["push entry"] --> KeyCheck{"Same routing key?"}
    KeyCheck -->|"No"| PreviousFlush["Flush pending entries with previous key"]
    PreviousFlush --> Validate["Validate single delta"]
    KeyCheck -->|"Yes"| Validate
    Validate -->|"Invalid"| Reject["Return false to caller"]
    Validate -->|"Valid"| Coalesce{"Safe consecutive delta?"}
    Coalesce -->|"Yes"| Merge["Concatenate delta and keep latest sequence"]
    Coalesce -->|"No"| Queue["Append separate pending entry"]
    Merge --> Schedule["Arm frame and fallback timer"]
    Queue --> Schedule
    Schedule --> FlushTrigger["Frame or timer fires"]
    FlushTrigger --> Apply["Apply entries in order"]
    Apply --> Notify["Call onFlushed with applied count"]
```

## End-To-End Interaction

The following sequence shows the normal path for two deltas, followed by a non-delta entry. The dispatcher flushes before applying the non-delta entry so reducer ordering remains intact.

```mermaid
sequenceDiagram
    participant T as Transport
    participant D as Dispatcher
    participant B as Delta Batcher
    participant R as Reducer
    T->>D: text-delta A
    D->>B: push delta A with key K
    B-->>D: true
    T->>D: text-delta B
    D->>B: push delta B with key K
    B-->>D: true
    B->>R: applyOne coalesced A plus B with key K
    T->>D: completion entry
    D->>B: flush
    B->>R: pending deltas are applied first
    D->>R: apply completion entry synchronously
```

## Lifecycle And State Model

The implementation maintains four categories of internal state:

- **Pending entries** — the post-coalescing queue.
- **Pending key** — the key associated with that queue.
- **Frame handle** — the scheduled animation-frame callback, when available.
- **Timer handle** — the always-armed fallback callback.

There is no explicit public state machine, but the observable lifecycle is:

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Scheduled: Valid push
    Scheduled --> Scheduled: Another valid push
    Scheduled --> Idle: Frame or timer flushes
    Scheduled --> Idle: Explicit flush
    Idle --> Idle: Invalid push returns false
    Idle --> Disposed: dispose
    Scheduled --> Disposed: dispose flushes then releases handles
    Disposed --> Disposed: No further lifecycle guarantee
```

`dispose` is intended for teardown. It flushes first, ensuring queued tail deltas are applied, then calls cancellation logic so timer and animation-frame handles are released. Calling `flush` directly is appropriate when a caller needs ordering but intends to continue using the batcher.

## Typical Integration Pattern

A dispatcher should treat the return value from `push` as part of the contract. A `false` result means the entry was not queued and must be handled synchronously by the caller.

```typescript
const batcher = createDeltaBatcher<DialogId>({
  applyOne: (entry, dialogId) => {
    reducer.applyDelta(dialogId, entry);
  },
  onFlushed: (appliedCount) => {
    metrics.recordDeltaBatch(appliedCount);
  },
});

function handleEntry(entry: ChatStreamEntry, dialogId: DialogId): void {
  if (!batcher.push(entry, dialogId)) {
    batcher.flush();
    reducer.applyEntry(dialogId, entry);
  }
}

function teardown(): void {
  batcher.dispose();
}
```

The example preserves the required ordering: pending deltas are applied before an unsupported or non-delta entry is applied. The exact reducer and dialog types are host concerns and are not supplied by the Delta Batcher.

## Operational Characteristics

### Throughput

For a stream containing many consecutive deltas for the same identifier, the reducer receives one `applyOne` call per coalesced entry rather than one call per transport event. A nominal 60-delta-per-second stream can therefore be reduced to approximately one reducer update per animation frame when its entries are safely mergeable.

The `pendingCount` value reflects this optimized queue, not the number of raw events received.

### Latency

Foreground environments usually flush on the next animation frame. Environments without animation-frame support, or environments where the frame callback is delayed, flush through the fallback timer. The default fallback is 50 milliseconds, but callers can tune it with `fallbackMs`.

### Ordering

Within a batch, `applyOne` is called in queue order. Key changes force a boundary. Non-delta entries require the caller to flush before synchronous application. These rules preserve transport order at the reducer boundary.

### Memory

The batcher stores only the current pending batch. Each coalesced entry replaces the previous tail with a new object whose delta text is concatenated. A flush releases the batch reference before invoking callbacks, allowing the queue to accept new entries during or after application.

## Edge Cases And Guarantees

- **Empty flush:** A flush with no pending entries only cancels scheduled work and does not call `onFlushed`.
- **Invalid entry after a key change:** The key boundary is processed before validation. An invalid entry therefore flushes the previous key and establishes the new key, but it is not queued.
- **Repeated key objects:** Keys are compared with `Object.is`, so object identity and JavaScript primitive semantics determine whether a boundary is created.
- **Undefined keys:** `undefined` is a valid routing value. The internal `hasKey` flag distinguishes “no key has been established” from an established `undefined` key.
- **Mixed identifiers:** Consecutive deltas with different `id` values are kept as separate entries.
- **Mixed delta types:** Text and reasoning deltas are never merged together.
- **Out-of-order sequences:** Entries whose sequence does not advance are preserved as separate entries for reducer-level duplicate or stale filtering.
- **Timer and frame race:** Both scheduling mechanisms may be armed, but `flush` cancels the remaining handle after the first callback runs.
- **Teardown:** `dispose` flushes before cancellation, so queued deltas are not silently dropped.

## Testing And Diagnostics

Tests and diagnostics can inspect `pendingCount` to verify coalescing behavior:

- It should increase for distinct, non-coalescible entries.
- It should remain unchanged when a safe consecutive delta replaces the tail.
- It should return to zero after `flush` or `dispose` completes.

Important behavioral cases to cover include:

1. A text delta followed by a same-id, advancing text delta is merged.
2. A reasoning delta is not merged with a text delta.
3. A same-id delta with a stale or equal sequence is not merged.
4. A key change flushes the old key before accepting the new key.
5. An invalid entry returns `false` and is not applied by the batcher.
6. A timer fallback flushes when animation frames are unavailable or delayed.
7. `dispose` applies the tail and clears scheduled work.

## Design Summary

The Delta Batcher is intentionally small and host-neutral. Its central invariant is that optimization must never change the reducer-visible order or routing of stream entries. Coalescing is therefore limited to append-compatible deltas with compatible identifiers and advancing sequence numbers. Scheduling improves rendering efficiency, while explicit flush and disposal APIs preserve correctness at event and component boundaries.
