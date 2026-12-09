# Engine And Streams

The Engine And Streams module is the orchestration layer for OpenFrame's unified web chat. It combines a transport, optional dialog history, and a thread store into one `UnifiedChatState` consumed by chat hosts such as the hub, Mingo, and Fae experiences.

The module has two cooperating hooks:

- `useChatEngine` is the public integration boundary. It coordinates dialog selection, history hydration, live-tail processing, stream turns, approvals, optimistic sends, refreshes, display actions, and usage reporting.
- `useStreamTurns` is an engine-internal adapter for request/response stream transports. It reads streamed chunks, handles stream lifecycle, and delegates all message reduction to the selected `ChatThreadStore`.

The implementation is part of the frontend core package published by this repository as `@flamingo-stack/openframe-frontend-core`.

## Module Responsibilities

Engine And Streams gives every host the same chat behavior while allowing each host to provide its own backend capabilities. The host supplies a `ChatTransport`, and may supply a `ChatHistoryBackend`, a persistent thread store, rendering metadata, and callbacks for host-specific behavior.

The module is responsible for:

- Maintaining the active dialog and its thread key.
- Supporting both live-tail transports and request/response stream transports.
- Hydrating threads from paginated history without mixing results after a dialog switch.
- Buffering or replaying events so history and live data do not duplicate messages.
- Sending messages optimistically and reconciling echoes, failures, refusals, and stops.
- Handling approvals and escalation offers with optimistic state transitions and rollback on failure.
- Exposing dialog-list operations when the host supplies dialog management callbacks.
- Reporting model identity, token usage, context budgets, and usage breakdowns.
- Gating network work with the `active` option and optional refresh permissions.

## Architecture Overview

The public hook separates host capabilities from chat state. A transport owns wire communication, the history backend owns durable dialog and message reads, and the thread store owns the reducer state that becomes the rendered conversation.

```mermaid
flowchart LR
    Host["Chat Host"] --> Engine["useChatEngine"]
    Engine --> Transport["ChatTransport"]
    Engine --> History["ChatHistoryBackend"]
    Engine --> Store["ChatThreadStore"]
    Transport --> Tail["Live Tail or Stream"]
    History --> Records["Dialog and Message Records"]
    Store --> State["UnifiedChatState"]
    State --> UI["Chat UI"]
```

`useChatEngine` selects one transport mode for the lifetime of the hook. A transport with `kind: 'stream'` is handled by `useStreamTurns`; other transports are treated as live tails and can additionally publish, stop, approve, reject, or fetch missed chunks.

```mermaid
flowchart TD
    Config["UseChatEngineConfig"] --> Mode{{"Transport Kind?"}}
    Mode -->|"stream"| Stream["useStreamTurns"]
    Mode -->|"live tail"| TailEngine["Live Tail Coordination"]
    Stream --> Reducer["ChatThreadStore Reducers"]
    TailEngine --> Reducer
    Reducer --> Unified["UnifiedChatState"]
```

## Core Components

### Use Chat Engine

`useChatEngine(config, options)` returns the unified state and commands used by the chat UI. Its `UseChatEngineConfig` contains the integration ports and policy choices.

Important configuration groups include:

- **Transport:** `transport` supplies live-tail or stream behavior.
- **History:** `history` optionally supplies dialog lists, dialog records, paginated messages, creation, rename, archive, deletion, restoration, and compaction.
- **Thread lifetime:** `store` allows a host to keep threads outside the component lifetime. Without it, the hook creates an internal store.
- **Selection:** `dialogId` makes selection controlled in bare-transport mode. Without controlled selection, the engine owns selection with `selectDialog`.
- **Presentation:** assistant identity, authors, avatars, slash commands, model labels, and approval types shape the returned state without changing transport behavior.
- **Recovery:** `refresh`, `rememberDialog`, `sendFailureText`, `sendRefused`, and observers control polling, persistence, errors, and host notifications.
- **Activation:** `active: false` disables network work while preserving the in-memory thread.

The hook returns messages, actions, loading and connection state, dialog capabilities, pagination commands, send and stop commands, history reload commands, usage information, and display/discuss actions.

### Use Stream Turns

`useStreamTurns` is used only when the transport has `kind: 'stream'`. It exposes:

- `send`, which opens a message turn and consumes its chunks.
- `answer`, which sends an approval response and continues the associated message.
- `stop`, which aborts the current request and marks the turn as user-aborted.
- `abort`, which cancels stream reading when leaving a dialog or starting a new chat.
- `streamOpen`, which remains true from request start until the reader stops.
- `writingMessageId`, which keeps the current message identity stable while the reader drains.

The hook does not interpret chunks into UI messages itself. It applies chunks to the thread store, leaving reduction and rendering state to the store and its reducers.

### Thread Store Boundary

Both transport modes write through a `ChatThreadStore`. The store provides the durable-in-memory boundary for:

- Optimistic user messages and assistant placeholders.
- Streaming phases such as thinking, active streaming, and idle.
- Chunk application and message completion.
- Approval status and escalation resolution.
- Direct mode and agent-busy state.
- History hydration and prepending older pages.
- Token usage and live model metadata.

When a `side` is configured, the engine requires a side-aware store created for dialog sides. The effective key then identifies both the dialog and the side, allowing related views to share approval and tool-run state without treating each side as a separate dialog.

## Transport Modes

### Live-Tail Mode

A live-tail transport receives events for a selected dialog. The engine may use `useLiveTail` to subscribe, resume from a sequence, receive replay notifications, and process events through catch-up buffering. It may also expose commands such as `publish`, `stop`, `approve`, `reject`, `approveEscalation`, and `rejectEscalation`.

Live-tail mode supports two recovery shapes:

- A non-replaying tail uses history back-fill and chunk catch-up when it connects or reconnects.
- A replaying tail resumes after the highest persisted stream sequence and reports replay boundaries so the reducer can suppress duplicates and preserve send ordering.

### Stream Mode

A stream transport opens a turn for each send. The server may mint a dialog identifier during the first streamed response. The engine then adopts that identifier, keeps the existing thread under the turn's key, and updates the dialog list when appropriate.

A stream has no independent live tail. Its request owns the answer, and `stop` aborts that request. An approval is a second stream request that continues the message containing the approval card.

## Dialog Ownership And Selection

The engine has three selection arrangements:

1. **Managed mode:** `history.fetchDialogs` exists. The engine owns the dialog list, search, owner scope, and selection.
2. **Controlled mode:** no managed list exists and `dialogId` is provided. The host owns the active dialog, including `null` for no selection.
3. **Engine-selected mode:** no managed list and no controlled `dialogId`. The engine manages selection with `selectDialog`.

A stream transport without a managed list is treated as a single hidden thread. Its active dialog is not exposed as a dialog-list selection until the server mints one and the host has a managed history backend.

```mermaid
flowchart TD
    Start["Chat Engine Mounted"] --> Managed{{"fetchDialogs Provided?"}}
    Managed -->|"yes"| ManagedSelection["Engine Owns List and Selection"]
    Managed -->|"no"| Controlled{{"dialogId Provided?"}}
    Controlled -->|"yes"| HostSelection["Host Owns Selection"]
    Controlled -->|"no"| EngineSelection["Engine Owns Selection"]
    ManagedSelection --> Thread["Resolve Dialog Thread Key"]
    HostSelection --> Thread
    EngineSelection --> Thread
```

Dialog keys normally use the dialog identifier, or the internal `__draft__` key when no dialog is selected. A stream-created dialog temporarily uses the draft or turn key until the server identifier is known; the engine records an alias so the active thread is not duplicated.

## History Hydration And Pagination

When a dialog becomes active, the engine reads its first message page if `fetchDialogMessages` is available. Each request is tagged with the dialog and a monotonically increasing load sequence. A late response for a dialog that is no longer active is ignored.

The first page is a hydration boundary:

- Existing persisted messages are processed with `processHistoricalMessages`.
- A stream thread that already contains the send that created a dialog prepends history rather than replacing the optimistic turn.
- A live-tail thread can arm replay adoption while catch-up buffering is active.
- The highest stored `streamSeq` becomes the resume point for a replaying tail.
- Older pages are prepended when `loadMoreMessages` is called.
- A failed older-page read stops repeated requests until a later successful read clears the failure.

A newly created intent dialog may not be immediately readable from the server. The engine performs one delayed reread before declaring the first page missing. Sends waiting for that page are released only after the final first-page outcome is known.

```mermaid
sequenceDiagram
    participant UI as Chat UI
    participant Engine as useChatEngine
    participant History as History Backend
    participant Store as Thread Store
    participant Tail as Live Tail
    UI->>Engine: Select dialog
    Engine->>History: Fetch first message page
    Engine->>Tail: Subscribe or start catch-up
    History-->>Engine: History page and sequence
    Engine->>Store: Hydrate or prepend messages
    Tail-->>Engine: Live or replayed chunks
    Engine->>Store: Apply chunks and reconcile duplicates
    Store-->>UI: Unified thread state
```

## Live-Tail Catch-Up And Replay

A non-replaying tail can miss events while the engine is inactive or while reconnecting. The engine uses `useChunkCatchup` to buffer live events, fetch missed chunks when possible, and then release the buffered sequence through the same chunk processor.

A replaying tail starts after the history's maximum persisted sequence. During replay, the engine marks the thread as replaying so reducer behavior can distinguish historical backlog from a new turn. Replay windows are closed when the tail reports completion or after a ten-second safety cap.

The catch-up logic protects several invariants:

- History is applied before a non-replaying catch-up is released.
- Live events received while catch-up is active enter the same deduplication path.
- A stale reconnect cannot write into a newly selected dialog.
- A replayed approval or tool event cannot leave the composer permanently locked when its terminal event was not replayed.
- Ticket file events do not advance the resume sequence past an unfinished message start.

## Sending And Publish Ordering

A send first updates the local thread optimistically. In live-tail mode, `publishInto` then determines whether publishing is safe.

It may wait for:

- The dialog's first history page, so that hydration cannot overwrite the optimistic send.
- Tail subscription, when publishing before subscription could lose the echo or answer.
- Earlier unsent sends, so sends are published in order.

The default subscription wait is 30 seconds. If the wait ends because the dialog was not readable or the tail did not subscribe, the engine reports a connection failure. If the user stops while a send is waiting, the send is cancelled locally and is not sent to the server.

A transport can distinguish a server refusal from an ordinary send failure. Refusals retract the optimistic user row and placeholder. Other failures leave an optional failure row produced by `sendFailureText`, and return the composer to idle.

```mermaid
flowchart TD
    Send["User Sends Message"] --> Optimistic["Push Optimistic Send"]
    Optimistic --> StreamCheck{{"Stream Transport?"}}
    StreamCheck -->|"yes"| OpenTurn["Open Stream Turn"]
    StreamCheck -->|"no"| FirstPage{{"First Page Ready?"}}
    FirstPage -->|"no"| WaitPage["Await History Page"]
    WaitPage --> PageResult{{"Readable?"}}
    PageResult -->|"no"| ConnectFailure["Fail Connection"]
    PageResult -->|"yes"| Subscribe
    FirstPage -->|"yes"| Subscribe{{"Tail Subscription Needed?"}}
    Subscribe -->|"yes"| WaitSubscription["Await Subscription"]
    Subscribe -->|"no"| Publish["Publish"]
    WaitSubscription -->|"subscribed"| Publish
    WaitSubscription -->|"timeout or left"| ConnectFailure
    OpenTurn --> Chunks["Apply Stream Chunks"]
    Publish --> Events["Process Echo and Answer Events"]
    Chunks --> Finish["Finish or Abort Turn"]
    Events --> Finish
```

## Stream Turn Lifecycle

`useStreamTurns.send` performs the following sequence:

1. Rejects the request if another stream is still writing.
2. Calls `beginSseSend` to create the optimistic user row and assistant placeholder.
3. Creates an `AbortController` and marks `streamOpen`.
4. Calls `openTurn` with the current dialog, text, attachments, and optional command override.
5. Applies each returned chunk to the thread store.
6. Adopts a server-minted dialog when a chunk names one.
7. Flushes pending reducer work before ending the turn.
8. Marks failures with an error row unless the request was aborted.
9. Calls `onSettled` for a non-aborted completed request.

A user stop preserves the partial answer and marks it aborted. An abort caused by leaving the dialog prevents the old stream from writing further, even if its reader has not finished yet.

Approval answers use a related lifecycle. The engine identifies all pending tool parts in the approval batch, applies `tool-approval-response` chunks, continues the original message, and opens an approval stream. A refused approval receives `APPROVAL_REFUSED`; an interrupted or uncertain request receives `APPROVAL_OUTCOME_UNKNOWN` so the UI does not imply that the action definitely ran.

## Approvals And Escalation Offers

Live-tail approvals are handled through transport callbacks. Approving optimistically marks the request approved and locks the composer only when the approval took the idle thread into a thinking phase. Rejecting does not lock the composer. If the backend call fails, the engine restores the previous status and releases a lock that it took itself.

Escalation offers use `projectApprovalResolution` immediately. A failed answer restores the offer to pending. Capabilities are exposed only when the corresponding transport callback exists.

When `sendSupersedesPending` is enabled, a new send locally rejects the latest pending approval and cancels the latest pending escalation offer before publishing. This keeps the visible thread aligned with the backend's supersession semantics.

## Dialog Management

In managed mode, the engine delegates list behavior to `useManagedDialogList`. The returned state supports:

- Initial and incremental dialog loading.
- Server-side search and owner scope.
- Rename, archive, unarchive, and delete operations when callbacks exist.
- Immediate top insertion for newly created dialogs.
- Moving a settled dialog to the top.
- Record patches so rename and archive results are visible before the next list refresh.

An open dialog can be read separately from the list. This supports links, notifications, archived dialogs, and dialogs outside the currently loaded list pages. The record supplies the title, owner, archived state, stream state, and token usage.

The engine also supports remembered selection through `rememberDialog`. A controlled host does not save selection because the host owns that value.

## Refresh And Recovery

`ChatEngineRefresh` controls polling for data that may change without an event. The normal `intervalMs` can be shortened while:

- A dialog title is still being generated.
- The host expects a list change.
- A busy dialog needs a record read to detect that the backend returned to `IDLE`.

The optional `allowed` callback prevents a timer from reading while a session is unavailable or a view is hidden. Refresh timers do not replace the displayed list on a failed read; they try again on the next tick.

A busy recovery read can release a composer locked by a lost terminal event. It only closes the turn when the record says `IDLE`, no newer tail event arrived after the read began, and the dialog is still active.

## Usage, Models, And Context Budgets

The engine reports the current model and usage from different sources depending on transport mode:

- A stream uses the newest assistant message's usage metadata.
- A live tail uses dialog-level token usage and live model metadata.
- A history model label can describe the newest historical assistant answer.
- Host-provided model settings provide the baseline before a turn reports its model.

The context budget prefers the active dialog record's context size, then dialog usage, then the live model's context window. When a turn is already answering, its budget is held constant until the turn ends so a model change cannot alter the budget displayed for an in-flight response.

The wire-level usage breakdown is normalized into optional token pairs for the rewriter, classifier, summarizer, and routed answer. Missing or malformed fields are ignored or defaulted safely rather than producing undefined numeric values.

## Message Actions And Entity Commands

The returned `actions` object changes with transport state:

- While a stream request is open, only ask and suggestion actions are exposed.
- Otherwise, approval actions are included when supported, along with ask and suggestion actions.

`discussRef` creates a prompt for a referenced entity. Stream mode additionally supplies a `commandOverride` containing the entity table and identifier, narrowing retrieval to that record. Live-tail mode embeds the reference in the prompt because the live-tail path does not provide the same record-filtered retrieval capability.

`displayRef` is available only when a slash-command catalog contains a command with the `display` action. The command is selected by the reference's source repository or document type, and its value prefers a metadata slug, then a sanitized title, then the entity identifier.

## State And Error Semantics

The engine deliberately distinguishes several states:

- **Connecting:** a live-tail dialog is active but has not produced an event yet.
- **Connected:** no live tail is required, the engine is inactive, no dialog is selected, or the selected tail has delivered an event.
- **Loading:** a turn, compaction, or stream reader is active.
- **Dialog error:** the open dialog record or its first history page could not be read.
- **Dialogs error:** the managed dialog list could not be read.
- **Send refusal:** the server rejected the message before it was stored, so optimistic rows are retracted.
- **Send failure:** the outcome is not known to be a pre-storage refusal, so the row may remain with failure text.
- **Approval uncertainty:** an interrupted approval is shown as unknown rather than silently marked approved or rejected.

These distinctions allow a host to present accurate recovery actions without duplicating transport-specific logic.

## Integration Guidance

A host integrating Engine And Streams should:

1. Choose a stable transport kind for the lifetime of the hook.
2. Provide a thread store when threads must survive component unmounts.
3. Provide history callbacks when the host needs dialog lists, durable hydration, or pagination.
4. Treat callback presence as capability: omit unsupported operations rather than providing placeholders.
5. Keep `dialogId` controlled only when the host intentionally owns selection.
6. Set `active` to false for mounted but hidden chat modes to preserve state without network activity.
7. Supply `sendRefused` when the backend has a reliable pre-storage refusal classification.
8. Supply `refresh` when titles, stream state, or list changes do not arrive as events.
9. Use a side-aware store whenever `side` is configured.
10. Keep host-specific rendering in the UI and host-specific wire details in the transport or history backend.

## Source Components

The documented implementation is contained in:

- `openframe-frontend-core/src/components/chat/engine/use-chat-engine.ts`
  - `UseChatEngineConfig`
  - `ChatEngineRefresh`
  - `useChatEngine`
  - Supporting dialog, history, catch-up, action, and usage orchestration
- `openframe-frontend-core/src/components/chat/engine/use-stream-turns.ts`
  - `UseStreamTurnsArgs`
  - `StreamTurns`
  - `useStreamTurns`
  - Stream send, approval, stop, abort, and minted-dialog handling

The surrounding transport, thread-store, chunk-processor, history, and UI types are integration dependencies of this module. Their concrete behavior is selected by the host through the interfaces described above.
