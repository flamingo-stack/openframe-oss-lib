# Chat Stream Reducer

The Chat Stream Reducer is the framework-free state coordinator for OpenFrame chat streams. It combines live stream entries, NATS-delivered chunks, historical messages, optimistic sends, approval state, and cross-side projections into one immutable state snapshot for a dialog store or UI adapter.

The module is implemented in [`chat-stream-reducer.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-stream-reducer.ts). It belongs to the Frontend Core Components chat stream processing area and is designed to work alongside the chat protocol, message mutation helpers, stream transport, history merge, and dialog-store layers.

## Responsibilities

The Chat Stream Reducer is responsible for:

- Applying ordered `ChatStreamEntry` values and their contained `UiChunk` values.
- Accumulating assistant text, reasoning, tool activity, approvals, errors, metadata, and terminal events into chat messages.
- Tracking the current streaming phase and the assistant message currently being written.
- Creating and reconciling optimistic user messages and assistant placeholders.
- Deduplicating at-least-once stream delivery, optimistic echoes, historical replays, and sequence-less participant messages.
- Preserving approval resolutions across replay, history hydration, dialog switches, and reducer eviction.
- Blocking assistant output after a technician or other direct participant takes over a dialog.
- Exposing parked bookkeeping so an LRU dialog store can recreate a reducer without losing idempotency or echo protection.

It does not render components, perform network I/O, schedule timers, subscribe to NATS, or own React state. Adapters provide entries and commands; consumers read `reducer.state` and decide how to render it.

## Position in the Chat Pipeline

The reducer is the convergence point for three input paths:

```mermaid
flowchart LR
    HubStream["Hub Stream"] --> UiReader["UI Chunk Reader"]
    NatsStream["NATS Chunk"] --> Decoder["Mingo Decoder"]
    History["History Messages"] --> HistoryMerge["History Merge"]
    UiReader --> Entry["Chat Stream Entry"]
    Decoder --> Entry
    Entry --> Apply["Reducer Apply"]
    Apply --> ChunkWriter["Chunk Accumulator"]
    ChunkWriter --> Messages["Chat Messages"]
    HistoryMerge --> Initialize["Reducer Initialization"]
    Initialize --> Messages
    Messages --> DialogStore["Dialog Store"]
    DialogStore --> ChatUi["Chat UI"]
```

The live paths are normalized to entries containing chunks and, where available, a stream sequence. Historical hydration uses `initializeWithState` rather than replaying the entire history as live traffic. This distinction lets the reducer restore coverage, approval knowledge, and parked transport cursors without treating persisted messages as new events.

## Architecture Overview

```mermaid
flowchart TD
    Options["Reducer Options"] --> Factory["createChatStreamReducer"]
    Factory --> PublicApi["Chat Stream Reducer API"]
    PublicApi --> ApplyPath["Apply Stream Entries"]
    PublicApi --> CommandPath["Adapter Commands"]
    PublicApi --> ProjectionPath["Cross-Side Projections"]
    ApplyPath --> SeqGate["Sequence Gate"]
    SeqGate --> DirectBarrier["Direct-Mode Barrier"]
    DirectBarrier --> ChunkDispatch["Chunk Dispatch"]
    ChunkDispatch --> ParticipantLogic["Participant Handling"]
    ChunkDispatch --> TurnLogic["Turn Handling"]
    ChunkDispatch --> MetadataLogic["Metadata and Usage"]
    ChunkDispatch --> WireAccumulator["Wire Accumulator"]
    CommandPath --> WireAccumulator
    CommandPath --> OptimisticLogic["Optimistic Send and Echo Tracking"]
    ProjectionPath --> ApprovalProjection["Approval Resolution"]
    ProjectionPath --> ToolProjection["Existing Tool Row Merge"]
    ParticipantLogic --> StateSnapshot["Cached State Snapshot"]
    TurnLogic --> StateSnapshot
    MetadataLogic --> StateSnapshot
    WireAccumulator --> StateSnapshot
    OptimisticLogic --> StateSnapshot
    ApprovalProjection --> StateSnapshot
    ToolProjection --> StateSnapshot
    StateSnapshot --> Consumer["Dialog Store or Host"]
```

The reducer uses a mutable internal implementation but exposes stable, immutable-looking snapshots. A state snapshot is invalidated only when render-relevant data changes or an adapter callback needs notification. The wire accumulator remains the single message-writing path for chunks, which prevents live and replayed sources from implementing different message semantics.

## Public State

`ChatReducerState` contains the data a host needs to render a dialog:

| Field | Meaning |
| --- | --- |
| `messages` | Ordered chat messages, including user, assistant, and system rows. |
| `streamingPhase` | Current activity state such as `idle`, `thinking`, or `streaming`. |
| `writingMessageId` | The message targeted by the wire accumulator, or `null` when no message is selected. |
| `dialogTokenUsage` | Latest token-usage data supplied by the stream. |
| `liveModel` | Provider, display label, model name, and context-window information from metadata. |
| `approvalStatuses` | Known request or offer statuses keyed by approval identifier. |

The sequence cursor, pending echo list, and trailing-replay flag are intentionally not render state. They are available through getter methods so a host can park and restore transport bookkeeping when a dialog reducer is evicted or recreated.

## State And Event Flow

```mermaid
sequenceDiagram
    participant Host as Host Adapter
    participant Reducer as Chat Stream Reducer
    participant Gate as Sequence Gate
    participant Writer as Wire Accumulator
    participant Store as Dialog Store

    Host->>Reducer: pushOptimisticSend(text, attachments)
    Reducer->>Store: onChange()
    Host->>Reducer: apply(entry)
    Reducer->>Gate: Check entry sequence
    Gate-->>Reducer: Accept unseen entry
    Reducer->>Writer: Apply start and content chunks
    Writer-->>Reducer: Updated message collection
    Reducer->>Store: onChange()
    Reducer-->>Host: state snapshot
    Host->>Reducer: apply(replayed entry)
    Reducer->>Gate: Check sequence again
    Gate-->>Reducer: Drop already applied entry
```

The gate is deliberately strict: an entry with `seq` less than or equal to the last applied sequence is discarded. The transport contract is at-least-once and in order. Therefore a lower sequence is treated as already applied, not buffered for later. Adding a reordering transport would require changing this gate rather than compensating in message rendering.

## Turn Lifecycle

A normal assistant turn is controlled by `start`, content chunks, and a terminal `finish`, `abort`, or `error` chunk.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Thinking: optimistic send or begin send
    Thinking --> Streaming: first text delta
    Thinking --> Streaming: assistant content arrives
    Streaming --> Idle: finish, abort, or error
    Thinking --> Idle: terminal event before content
    Streaming --> Idle: direct participant takes over
    Idle --> Thinking: approved tool work
    Thinking --> Thinking: tool work outside open turn
```

Important lifecycle rules include:

- `start` marks the reducer as inside a stream and selects or creates the assistant message being written.
- An empty optimistic assistant placeholder can be adopted by the next matching turn.
- `endStream` removes an empty placeholder unless it represents an interrupted turn.
- An approved tool can make the agent busy even when no assistant turn is currently open.
- `data-error` is written into the conversation, but it returns to `idle` only when an open stream does not still own the phase.
- A direct participant ends assistant activity and closes the current assistant message before later assistant chunks are discarded.

## Message Accumulation

The reducer delegates chunk-to-message semantics to `applyChunkToMessages`. The reducer supplies the surrounding thread behavior:

1. Select the target assistant message through the wire state.
2. Replace an adopted historical body when the replayed turn begins writing.
3. Apply the chunk through the shared accumulator.
4. Stamp `createdAt` and the highest consumed `streamSeq` onto changed assistant rows.
5. Preserve source parts while replacing the body of an adopted message.

The coverage stamp is important during history refresh. If an assistant row has consumed stream sequence `N`, a merge can distinguish an active synthetic row from a persisted row that existed before the stream. Coverage never moves backward when an older replay arrives.

## Optimistic Sends And Echo Protection

`pushOptimisticSend` creates a local user row when the send contains text or attachments, creates an empty assistant placeholder, moves the wire target to that placeholder, and records the text in a bounded pending-echo list. `retractOptimisticSend` removes the local bubble and empty placeholder when the server rejects the send before persistence.

Echo handling uses multiple layers:

1. **Sequence identity** drops a redelivered entry before chunk handlers run.
2. **One-shot optimistic echo matching** consumes a pending text once and prevents a duplicate user row.
3. **Author checks** prevent one technician's message from consuming another technician's pending echo when `selfUserId` is available.
4. **Same-author content windows** provide a fallback for sequence-less transports.
5. **Trailing replay detection** recognizes a historical prompt replayed by a resumed tail without mistaking a later repeated prompt for the replay.

The pending list is capped at five entries. An unattributed echo is armed for 30 seconds. An author-matched echo is allowed up to ten minutes as a backstop, although turn boundaries normally purge stale entries earlier. Restored entries are filtered by the ten-minute bound and capped again during initialization.

The `selfUserId` option may be a value or a getter. A getter is preferred when authentication can rehydrate, expire, or switch users while the reducer remains alive. If an author is configured but an inbound row has no author identifier, the reducer warns once and intentionally falls back to text and time matching rather than disabling deduplication entirely.

## Direct-Mode Barrier

Direct mode is an allowlist, not a denylist. Once direct mode is enabled, or once a direct participant message is observed, only these chunk types remain eligible:

- `data-chat-participant`
- `data-dialog-closed`

All other assistant chunks are dropped. The first dropped chunk tears down assistant activity exactly once, finishes the partially rendered assistant row, clears the wire target, and returns the phase to `idle`. This protects the conversation when a technician has taken over while an AI stream or post-approval tool operation is still producing events.

```mermaid
flowchart TD
    Incoming["Incoming Chunk"] --> Barrier{"Direct Mode Active?"}
    Barrier -->|"No"| Dispatch["Normal Dispatch"]
    Barrier -->|"Yes"| Allowed{"Participant or Dialog Closed?"}
    Allowed -->|"Yes"| DirectDispatch["Apply Direct-Side Event"]
    Allowed -->|"No"| Teardown["Finish Assistant State Once"]
    Teardown --> Drop["Drop Assistant Chunk"]
```

## Participant Messages

Participant chunks are separated into three handling paths:

### User Message Requests

A `message-request` can represent the local user's server echo, another user's message, or a replay of the trailing persisted prompt. The reducer compares text and attachments through an OpenFrame content key, preserves author type, copies display names and context items, and stamps stream sequence when present.

An ADMIN-authored request is echo-consumable only when `ownEchoIncludesAdmin` is enabled. This is necessary because the same reducer is used in environments where the local operator is either a client or an administrator. The default protects client-side views from silently deleting a technician's genuine response.

### Direct Messages

A `direct-message` always creates a participant row unless a recent sequence-less twin from the same author type is found. Technician and end-user messages use distinct author classifications so identical text from different sides cannot suppress one another.

### System Messages

System messages receive their own row and support ticket-file receipts. A ticket-file notice can be inserted above the assistant reply or empty placeholder currently being written, matching the persisted ordering. Sequence identity and a bounded text window prevent duplicate system notices.

## Approvals And Offers

Approval knowledge is maintained independently from the message rows. This lets a replayed approval card render with the resolution already known to the client.

`mergeApprovalStatuses` is state-monotonic:

- Unknown request identifiers are adopted.
- A resolved persisted status replaces an in-memory `pending` status.
- A persisted `pending` status never downgrades an already resolved status.
- Stream and persisted state therefore converge regardless of which source is newer.

When a replay contains an approval request whose answer is already known, `resolveKnownAnswers` synthesizes the appropriate resolution chunks after the entry has been processed. `projectApprovalResolution` performs the equivalent operation for a resolution observed on another side of the dialog.

## History Hydration And Replay

`initializeWithState` seeds messages and optionally restores parked state:

| Restored value | Purpose |
| --- | --- |
| `approvalStatuses` | Prevent resolved cards from becoming actionable again. |
| `lastAppliedSeq` | Keep the sequence gate forward-moving after reducer recreation. |
| `trailingReplayMatched` | Avoid replaying the same trailing prompt twice. |
| `pendingEchoes` | Preserve deduplication between an optimistic send and a reducer eviction. |
| `agentBusy` | Restore activity when an incomplete tail shows the agent is still working. |

The reducer supports two replay distinctions:

- `setTailReplaysHistory` says whether the live tail can deliver rows already present in history.
- `setReplayingBacklog` says that the tail is currently delivering the backlog captured when it subscribed.

While a backlog is replaying, turn timestamps and echo purging are suspended. If a backlog turn arrives while an optimistic send is waiting for its echo, the reducer temporarily steps around the send's assistant placeholder, places the backlog response in the correct position, and returns to the placeholder for the send's own turn.

`armAdoptTrailingAssistant` allows a resumed stream to take over an incomplete historical assistant row instead of creating a second assistant bubble. The first body-writing chunk removes the old body while retaining source parts that remain valid.

## Dialog Switching And Eviction

The reducer offers three reset scopes:

- `reset` clears the thread, approvals, sequence cursor, echo entries, wire state, and all stream flags.
- `clearThread` clears messages and wire targeting but is intended for retaining the reducer instance's broader approval context.
- `resetForDialogSwitch` clears dialog-scoped state while preserving approval statuses and the agent-busy suppression refcount.

The suppression refcount is deliberately not reset during a dialog switch. A catch-up operation may still be delivering chunks for the previous dialog, and clearing the count could allow stale activity to lock the newly selected dialog. Hosts should pair `adjustAgentBusySuppression(1)` and `adjustAgentBusySuppression(-1)` around each catch-up operation.

A dialog store can use `getLastAppliedSeq`, `getPendingEchoes`, and `getTrailingReplayMatched` with `InitializeExtras` to park a reducer during LRU eviction. `getPendingEchoes` returns a copy, ensuring that later consumption cannot mutate the parked snapshot.

## Adapter Commands

The public methods fall into four groups:

### Stream Input

- `apply(entry)` applies an ordered stream entry.
- `initializeWithState(messages, extras)` hydrates history and restores parked state.

### Thread Commands

- `setMessages` replaces the current message collection.
- `prependMessages` adds older history before the current thread.
- `pushOptimisticSend` adds a local send and assistant placeholder.
- `retractOptimisticSend` removes a rejected local send.
- `clearThread` removes the current thread while retaining the reducer instance.
- `resetForDialogSwitch` starts a new dialog scope.

### Turn And Status Commands

- `beginSseSend`, `continueMessage`, and `endSseTurn` support host-driven sends.
- `failTurn` writes a host-generated failure.
- `setPhase` overrides the current phase.
- `setApprovalStatus` and `mergeApprovalStatuses` update approval knowledge.
- `setDirectMode` engages or disengages the direct-mode flag.
- `setDialogTokenUsage` updates usage data.
- `adjustAgentBusySuppression` controls catch-up suppression.
- `armAdoptTrailingAssistant`, `setTailReplaysHistory`, and `setReplayingBacklog` describe replay context.

### Cross-Side Projections

- `projectApprovalResolution` adds an approval resolution to a row that already exists locally and updates the status map.
- `projectToolChunk` merges a tool chunk only when a local message already holds that chunk. It never creates a card on a side that does not own it and never re-enters the sequence stream.

## Metadata And Effects

A `message-metadata` chunk updates the internal `liveModel` projection and emits an `onMetadata` effect when model information is present. The effect is intentionally small and host-facing:

```typescript
const reducer = createChatStreamReducer({
  onEffect: effect => {
    if (effect.name === 'onMetadata') {
      // Update a model label or context display in the host.
    }
  },
  onChange: () => {
    // Ask the dialog store or host to read reducer.state.
  },
});
```

The reducer does not prescribe how effects are displayed. A host may show provider and model information beside the thread, log it, or ignore it.

## Invariants For Maintainers

The following invariants explain why the implementation is structured as it is:

- Every sequence-carrying transport entry is processed at most once per reducer instance.
- A lower or equal sequence is never buffered or applied later.
- A chunk that does not change messages or render state preserves existing references where possible.
- A direct participant cannot be erased by later assistant chunks.
- Resolved approval state cannot be downgraded to pending by stale persistence.
- Pending echo storage is bounded and expires even when a backend never echoes a send.
- An empty text-only metadata send does not create a visible user row; a files-only send does.
- A rejected optimistic send removes only its own empty placeholder and bubble, leaving rows that arrived later intact.
- Cross-side tool projection is merge-only and cannot create an unrelated tool card.
- History coverage is monotonic and is stamped on assistant content that consumes a stream sequence.

## Integration Guidance

Hosts integrating the Chat Stream Reducer should:

1. Create one reducer per dialog key and retain it for the dialog-store lifetime.
2. Feed entries in transport order and preserve their sequence values.
3. Hydrate history before or together with the first live tail, using `InitializeExtras` when replacing an evicted reducer.
4. Register optimistic sends before the corresponding server echo can arrive.
5. Supply `selfUserId` as a getter when identity can change without a full page reload.
6. Set `ownEchoIncludesAdmin` only on surfaces where the local operator is the ADMIN author.
7. Open `setReplayingBacklog(true)` around a reported tail catch-up and close it when the backlog completes.
8. Use `armAdoptTrailingAssistant(true)` when a resumed stream is known to replay an incomplete assistant tail.
9. Use `projectToolChunk` and `projectApprovalResolution` only for events observed through another dialog side or session.
10. Read `state` after `onChange`; do not mutate the returned message arrays or approval map.

## Failure Modes And Diagnostics

| Symptom | Likely cause | Diagnostic or correction |
| --- | --- | --- |
| A redelivered message appears twice | Sequence values were omitted or changed before `apply` | Preserve the transport `seq` and do not synthesize a new sequence per delivery. |
| An administrator's message disappears | `ownEchoIncludesAdmin` is enabled on a client-side surface | Disable it unless the local operator is the administrator. |
| Two technician messages with the same text collapse | `selfUserId` is missing, stale, or not in the same identifier space as the inbound author | Pass a live getter and verify the decoder exposes `userId`. |
| A resolved approval becomes actionable after refresh | Approval status was replaced rather than merged monotonically | Use `mergeApprovalStatuses` or restore `InitializeExtras.approvalStatuses`. |
| A resumed assistant response creates a second bubble | The host did not arm trailing-assistant adoption | Call `armAdoptTrailingAssistant(true)` before the replayed `start`. |
| An optimistic send is duplicated after dialog eviction | Pending echoes or the sequence cursor were not parked | Restore `pendingEchoes` and `lastAppliedSeq` during initialization. |
| A backlog response takes over a new send's placeholder | The host did not mark the tail as replaying backlog | Pair `setReplayingBacklog(true)` with the catch-up window. |
| The composer remains locked after direct takeover | A host bypassed reducer application or failed to deliver the direct participant chunk | Ensure direct participant events reach `apply`, and verify the barrier's teardown path runs. |

## Related Runtime Areas

The Chat Stream Reducer depends on the surrounding Frontend Core Components chat architecture, especially:

- Chat protocol chunk and message types for `UiChunk`, `ChatStreamEntry`, participant data, attachments, and message metadata.
- The shared chunk accumulator for message body mutation and wire state.
- Message mutation helpers for IDs, replay recognition, approval answers, resolution chunks, and recent-content deduplication.
- History merge logic for synthetic realtime identifiers and persisted coverage.
- Chat stream transport and dialog-store adapters for NATS delivery, SSE reads, hydration, LRU parking, and cross-side fan-out.

Those areas are intentionally not duplicated here. The Chat Stream Reducer owns the coordination policy around them: ordering, lifecycle, ownership, replay, deduplication, and state restoration.
