# Chat Stream Reducer

The Chat Stream Reducer is the framework-free state machine that turns OpenFrame chat stream entries into an immutable, render-ready conversation state. It is the single accumulation boundary for live hub events, NATS-delivered chunks, replayed history, optimistic sends, approval projections, and direct human messages.

The implementation is in [`chat-stream-reducer.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/stream/chat-stream-reducer.ts). It belongs to the Frontend Core library's Chat Stream and Delta area and is consumed by the dialog-store and transport adapters rather than by React directly.

## Purpose And Responsibilities

The reducer coordinates concerns that surround message accumulation:

- Applies each `ChatStreamEntry` at most once when a sequence number is available.
- Delegates chunk-to-message mutation to the shared wire and message accumulators.
- Maintains the active assistant message and streaming phase.
- Creates and reconciles optimistic user messages and assistant placeholders.
- Deduplicates server echoes, replayed prompts, and sequence-less participant rows.
- Preserves approval decisions across replays, dialog switches, and persisted-state merges.
- Blocks assistant output after a technician or other participant takes over direct mode.
- Restores parked state after dialog-store LRU eviction.
- Emits model metadata and change notifications without owning timers, network connections, or UI rendering.

It deliberately does not subscribe to SSE or NATS, schedule work, persist state, or render controls. An adapter supplies entries and commands; the reducer returns state and invokes optional effects.

## Architectural Position

The reducer sits between transport-specific adapters and the shared chat protocol accumulators. A transport decoder produces a `ChatStreamEntry`, which contains one or more `UiChunk` values and may contain `seq` and server event time `at`. The reducer applies policy around those chunks, then delegates actual message-part accumulation to `applyChunkToMessages` through the wire state.

```mermaid
flowchart LR
    Hub["Hub Stream"] --> Adapter["Transport Adapter"]
    Nats["NATS Or Replay"] --> Adapter
    History["History Hydration"] --> Store["Dialog Store"]
    Adapter --> Reducer["Chat Stream Reducer"]
    Store --> Reducer
    Reducer --> Protocol["Chat Protocol Accumulator"]
    Protocol --> State["Chat Reducer State"]
    Reducer --> Effects["Metadata Effect And Change Notification"]
    State --> UI["Chat UI"]
```

The reducer's source file imports protocol types and operations from the Frontend Core chat protocol, including wire-state creation, chunk application, message content keys, participant chunks, approval status helpers, playbook metadata, and history-merge identifiers. Those collaborators define the message-part format; this module defines stream lifecycle, ownership, deduplication, and restoration policy.

## Core State Model

`ChatReducerState` is the render-facing snapshot:

| Field | Meaning |
| --- | --- |
| `messages` | Ordered `ChatMessage` rows, including user, assistant, and system messages. |
| `streamingPhase` | Current `StreamingPhase`, normally `idle`, `thinking`, or `streaming`. |
| `writingMessageId` | Assistant message currently selected by the wire state, or `null`. |
| `dialogTokenUsage` | Latest token-usage data supplied by the stream. |
| `liveModel` | Provider, display label, and context-window information for the active model. |
| `approvalStatuses` | Known request-id to approval-status values used to make replayed cards non-actionable when already resolved. |

The returned state is cached. Between mutations, repeated reads preserve object identity. Internal bookkeeping such as the sequence cursor, pending echo entries, replay flags, and suppression counters is intentionally excluded from the render snapshot and is exposed only through dedicated methods when the host must park it.

```mermaid
flowchart TD
    Entry["Chat Stream Entry"] --> Gate{{"Sequence Already Applied?"}}
    Gate -->|"Yes"| Drop["Drop Entry"]
    Gate -->|"No"| Chunks["Apply UiChunk Values In Order"]
    Chunks --> Policy["Lifecycle, Ownership, And Dedup Policy"]
    Policy --> Accumulator["Shared Message Accumulator"]
    Accumulator --> Snapshot["Invalidate Cached State"]
    Snapshot --> Notify["Optional onChange"]
```

## Public Types And Construction

### `ChatStreamReducerOptions`

The factory accepts optional host policy:

- `approvalStatuses` seeds the approval map.
- `isDirectMode` starts the direct-mode barrier in the engaged state.
- `onEffect` receives `onMetadata` effects when model metadata arrives.
- `onChange` runs after a state mutation or other state-visible update.
- `ownEchoIncludesAdmin` enables ADMIN-authored rows to consume optimistic echoes. It must be enabled only when the local operator is the admin-side sender.
- `selfUserId` identifies the local user. It may be a value or a getter, with a getter preferred when authentication can rehydrate or change during the reducer lifetime.

The factory is `createChatStreamReducer(options)`. It creates a private wire state with generated assistant ids and event-time-aware timestamps, then returns the `ChatStreamReducer` command surface.

### `ChatReducerEffect`

The only effect type is `onMetadata`. It reports model display name, model name, provider name, and context-window size. The reducer also stores the same information in `liveModel` for state consumers.

### `BeginSseSendOptions`

This describes a host-initiated send: `text`, optional file parts, an optional `hidden` flag, and an optional `playbookCommand`. It is used by `beginSseSend`, while `pushOptimisticSend` is the more general optimistic local-send path.

### `PendingEcho`

A pending echo contains the sent `text` and the wall-clock time at which the reducer armed it. The host can retrieve these entries and restore them after an evicted reducer is recreated.

### `InitializeExtras`

Parked state can restore:

- approval statuses;
- the highest applied sequence;
- whether the trailing replay was already matched;
- pending optimistic echoes;
- whether the incomplete tail indicates that the agent remains busy.

Restoration is monotonic: a parked sequence cannot move the gate backward, resolved approval statuses are not downgraded to `pending`, and expired echo entries are discarded.

## Entry Processing And Ordering

`apply(entry)` is the only operation that consumes a wire entry. For numeric sequences, the reducer drops an entry when `entry.seq` is less than or equal to `lastAppliedSeq`, then advances the cursor before processing chunks. This protects against JetStream redelivery and other at-least-once delivery. It also intentionally discards genuinely out-of-order entries: the supported transports are assumed to be in order, and adding an unbounded reorder buffer would add latency and state.

The entry's `at` value is used as the event timestamp while its chunks are written. This matters during replay: persisted rows should retain the server-side event time rather than the time a reconnect delivered the event again. When no event time is available, the reducer uses arrival time.

Chunks are applied in their original order. After the batch, known approval answers are resolved so a replayed approval request does not re-arm a card that this client has already answered.

### Chunk Categories

| Chunk category | Reducer behavior |
| --- | --- |
| `start` | Opens a stream, sets `streaming`, chooses or adopts an assistant row, and settles playbook metadata. |
| `finish`, `abort`, `error` | Ends the stream, purges stale echo entries at the appropriate boundary, writes the terminal chunk, and normally returns to `idle`. |
| `message-metadata` | Updates `liveModel`, emits `onMetadata`, and writes the metadata chunk. |
| `text-delta` | Moves `thinking` to `streaming` and writes assistant text. |
| Tool approval response | Mirrors approval status unless the response grants the local row, then writes the response. |
| Escalation offer | Reuses a previously known status when a replay shows a pending card again. |
| `data-error` | Writes an inline error and unlocks when no stream is still active. |
| Chat participant data | Routes message requests, direct messages, or system rows to participant handlers. |
| Token usage | Replaces `dialogTokenUsage`. |
| Dialog closed | Has no message write. |
| Other chunks | Are passed to the shared message accumulator. |

## Turn Lifecycle

A host may initiate a turn with `beginSseSend`, which appends a user row when text or files exist, appends an empty assistant placeholder, selects that placeholder in the wire state, and enters `thinking`. Empty metadata-only sends do not create a visible user row.

`start` changes the phase to `streaming`. If the last assistant row is an empty placeholder and the chunk names that message, the reducer writes into it. When a history tail is being re-streamed, `armAdoptTrailingAssistant(true)` causes the existing incomplete assistant row to be adopted; the first body-writing chunk removes the old body while preserving source parts, avoiding duplicate streamed content.

`finish`, `abort`, or `error` calls `endStream`. The reducer writes the terminal chunk, clears stream ownership, purges stale optimistic echoes when appropriate, and returns to `idle`. A host command, `endSseTurn`, removes a trailing empty placeholder unless an interruption notice requires that row to remain.

```mermaid
stateDiagram-v2
    [*] --> idle
    idle --> thinking: beginSseSend or pushOptimisticSend
    idle --> thinking: agentBusyState
    thinking --> streaming: start or text-delta
    thinking --> idle: data-error without open stream
    streaming --> idle: finish, abort, or error
    streaming --> streaming: message and tool chunks
    thinking --> idle: endSseTurn
    streaming --> idle: endSseTurn
    idle --> idle: direct-mode teardown
```

A tool approval card is not itself evidence that the agent is working. `signalsAgentBusy` treats approved tool responses and unbatched tool inputs as busy signals, but treats approval requests, tool outputs, and tool failures as boundaries or completed work. `adjustAgentBusySuppression` temporarily prevents replayed catch-up chunks from acquiring a new busy lock.

## Optimistic Sends And Echo Deduplication

`pushOptimisticSend` immediately adds a user bubble when the text or attachments have content, adds an empty assistant placeholder, arms a one-shot echo entry, selects the placeholder, and enters `thinking`. A file-only message is visible; an empty text-only control send is not. `retractOptimisticSend` removes the associated user row and still-empty placeholder, consumes its echo entry, and returns to `idle` without removing rows that arrived afterward.

Echo handling uses several safeguards:

1. Sequence identity drops a repeated sequence before participant handling.
2. A matching optimistic echo is consumed once by text.
3. `selfUserId` prevents a declared different author from consuming the local echo.
4. ADMIN rows can consume echoes only when `ownEchoIncludesAdmin` is true.
5. Sequence-less transports use a short same-author content window.
6. A bounded list prevents a backend that never echoes from growing memory without limit.

The unattributed path uses `OWN_ECHO_TTL_MS` (30 seconds). When the inbound author matches `selfUserId`, `OWN_ECHO_AUTHOR_TTL_MS` (10 minutes) is used as a backstop for slow replay. The longer TTL still expires because the same user may send from another tab or device. `MAX_PENDING_ECHOES` is five. A configured author id with an inbound row lacking `userId` produces one warning and deliberately fails open to text-plus-TTL matching.

At turn end, entries armed before the observed turn boundary are purged. Entries armed during that turn remain eligible because their echo may still be in flight. A replaying backlog disables this purge while the host reports that the backlog is being delivered; otherwise a replayed boundary could remove a live echo and create a duplicate user bubble.

## Participant Rows And Ownership

`data-chat-participant` is divided by `data.kind`:

- `message-request` becomes a user-authored row and may represent the local optimistic send's server echo.
- `direct-message` becomes a direct human row. Its author kind is admin when the owner is ADMIN and user otherwise.
- Other participant kinds become system rows.

Rows preserve text, attachments, display name, author type, context items, playbook command, creation time, and sequence coverage where applicable. A row with a sequence stamps `metadata.streamSeq`, allowing history merging to distinguish persisted coverage from an in-flight synthetic message.

System ticket-file receipts receive additional placement logic. Because the receipt may be published after the reply starts while history stores it with the preceding message, the reducer inserts it above the current assistant reply or empty placeholder when appropriate.

## Direct-Mode Barrier

Direct mode is an allowlist, not a blocklist. Once `isDirectMode` is set or a direct participant message is observed, only these chunk types pass:

- `data-chat-participant`;
- `data-dialog-closed`;
- `data-ticket-event`.

All assistant and tool chunks are dropped. The first blocked chunk tears down the stream, finishes the partial assistant message, clears the wire message id, and returns the phase to `idle`. `directTeardownFired` ensures the teardown is performed once, including when the agent was busy outside an open stream.

```mermaid
flowchart TD
    Incoming["Incoming UiChunk"] --> Barrier{{"Direct Mode Active?"}}
    Barrier -->|"No"| Normal["Normal Chunk Dispatch"]
    Barrier -->|"Yes"| Allowed{{"Participant, Dialog Closed, Or Ticket Event?"}}
    Allowed -->|"Yes"| Direct["Apply Allowed Chunk"]
    Allowed -->|"No"| Teardown["Finish Partial Assistant And Set Idle"]
```

## Approvals And Cross-Side Projection

Approval state is keyed by request id and is independent of the message part that displays a card. `setApprovalStatus` sets or removes one status. `mergeApprovalStatuses` adopts unknown entries and upgrades `pending` to any resolved status, but never downgrades a resolution to `pending`. This is intentionally source-independent: either a stream or persisted store may be newer.

When a replayed approval request is encountered, `knownApprovalAnswer` and `resolve` synthesize the appropriate resolution chunks so the replayed card reflects the known answer. `projectApprovalResolution` applies the resolution to the local message and mirrors the status. `projectToolChunk` is merge-only: it applies a projected tool chunk only when an existing message already holds that chunk, so cross-side fan-out cannot create an unrelated card or re-enter sequence processing.

Approval statuses survive `clearThread` and `resetForDialogSwitch` because request ids are global and a missing history row must not make a resolved approval actionable again. A full `reset` clears them.

## History, Replay, And Eviction

`initializeWithState(messages, extras)` hydrates history and optionally restores parked reducer internals. History is normalized with one plan per run. `prependMessages` merges an older page, while `setMessages` replaces the current list.

The trailing-replay controls handle a subtle case: history may contain a user prompt without a stream sequence, and the live tail may replay that prompt after reload. `setTailReplaysHistory` declares whether such a replay is possible. The reducer compares author type, text and attachments, sequence coverage, and—when available—server publish time. `REPLAY_PUBLISH_TOLERANCE_MS` is three seconds. Once matched, `trailingReplayMatched` prevents the next identical message from being treated as another replay.

For an incomplete assistant tail, `armAdoptTrailingAssistant` tells the next `start` to reuse the history row. For a tail that is still replaying backlog, `setReplayingBacklog(true)` prevents replay boundaries from changing turn timing and allows the reducer to step around an optimistic placeholder. The backlog turn is inserted above the pending send, then the placeholder is restored as the target for the send's eventual turn.

A dialog store can park `getLastAppliedSeq()`, `getPendingEchoes()`, and `getTrailingReplayMatched()` on eviction. Restoring these values prevents duplicate stream application, duplicate optimistic bubbles, and repeated trailing-prompt replay handling. The sequence cursor only advances; restored echoes are copied, capped, and expired entries are removed.

`resetForDialogSwitch` clears dialog-scoped messages, wire selection, stream state, model metadata, and replay flags, but deliberately preserves approval statuses and the agent-busy suppression reference count. `clearThread` clears messages while retaining approvals. `reset` is the complete reset, including approvals and sequence state.

## Command Surface

The returned `ChatStreamReducer` groups operations by responsibility:

| Group | Methods |
| --- | --- |
| Stream input | `apply` |
| Hydration and reset | `initializeWithState`, `setMessages`, `prependMessages`, `clearThread`, `reset`, `resetForDialogSwitch` |
| Sends and turn ownership | `pushOptimisticSend`, `retractOptimisticSend`, `beginSseSend`, `continueMessage`, `endSseTurn`, `failTurn` |
| Phase and metadata | `setPhase`, `setApprovalStatus`, `mergeApprovalStatuses`, `setDirectMode`, `setDialogTokenUsage` |
| Replay coordination | `adjustAgentBusySuppression`, `armAdoptTrailingAssistant`, `setTailReplaysHistory`, `setReplayingBacklog` |
| Cross-side projection | `projectApprovalResolution`, `projectToolChunk` |
| Parkable bookkeeping | `getLastAppliedSeq`, `getPendingEchoes`, `getTrailingReplayMatched` |
| Echo handling | `consumeOwnEcho` |

`continueMessage(messageId)` redirects subsequent writes to an existing assistant message, which is used when an approval response continues a card's answer. `failTurn` writes an error onto the current turn, leaves existing content intact, and returns the phase to `idle`.

## Data Flow Example

```mermaid
sequenceDiagram
    participant Host as Host Adapter
    participant Reducer as Chat Stream Reducer
    participant Wire as Wire State
    participant UI as Chat UI
    Host->>Reducer: pushOptimisticSend(text, files)
    Reducer->>UI: user row plus assistant placeholder
    Host->>Reducer: apply(entry with start)
    Reducer->>Wire: select placeholder and apply start
    Wire-->>Reducer: accumulated assistant state
    Host->>Reducer: apply(entry with text delta)
    Reducer->>Wire: apply text delta and stamp stream sequence
    Reducer->>UI: streaming assistant snapshot
    Host->>Reducer: apply(entry with message request echo)
    Reducer->>Reducer: consume one-shot optimistic echo
    Reducer->>Host: no duplicate user row
    Host->>Reducer: apply(entry with finish)
    Reducer->>UI: completed turn and idle phase
```

## Invariants And Extension Guidance

Maintainers extending this module should preserve these invariants:

- Do not bypass `apply` for transport events; otherwise sequence idempotency and event-time stamping are lost.
- Keep message mutation in the shared accumulator so all sources use the same part semantics.
- Add new assistant chunk types to the direct-mode allowlist only when they are explicitly safe after human takeover. The allowlist intentionally blocks future assistant types by default.
- Preserve `streamSeq` on assistant and participant writes that carry persistence-relevant content. History merging relies on it to avoid deleting in-flight rows.
- Do not widen echo matching without an expiry, cap, and author decision. A duplicate bubble is preferred to silently swallowing another person's message.
- If a future transport can reorder events, change the sequence gate here; do not compensate downstream.
- When adding resettable fields, update both `reset` and `resetForDialogSwitch` and document deliberate survivors.
- Use `selfUserId` as a getter when identity can change during a retained reducer's lifetime.

The module is intentionally pure with respect to framework and transport concerns. Tests and hosts can drive it synchronously with entries and commands, inspect stable snapshots, and verify lifecycle behavior without a browser, network connection, timer, or React runtime.
