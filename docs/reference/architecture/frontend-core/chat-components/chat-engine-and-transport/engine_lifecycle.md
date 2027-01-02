# Engine Lifecycle

The Engine Lifecycle module is the session-level orchestration layer for OpenFrame's unified chat experience. It turns a transport, a history backend, and a thread store into one `UnifiedChatState` that can be consumed by chat panels, sidebars, approval surfaces, and embeddable views.

The module coordinates dialog selection, thread hydration, live-tail or stream processing, optimistic sends, approval actions, reconnection, refresh, context-budget reporting, and lifecycle-safe cleanup. Its central design goal is that a host owns one engine for the lifetime of a chat session rather than allowing each visual panel to create its own list, stream, or thread.

## Scope and Responsibilities

Engine Lifecycle is responsible for:

- Selecting and retaining the active dialog in managed, controlled, or single-thread modes.
- Connecting a live-tail transport or stream transport to the appropriate thread.
- Hydrating threads from historical messages without allowing stale asynchronous reads to overwrite a newer dialog.
- Buffering and replaying chunks during initial connection and reconnection.
- Queuing sends until history and subscription state make publication safe.
- Managing optimistic user rows, failed sends, refused sends, approval resolution, and escalation actions.
- Creating dialogs, opening dialogs, starting draft dialogs, and clearing or replacing threads.
- Refreshing dialog lists and open-dialog records when titles, statuses, or turn completion can arrive without an event.
- Exposing model, token, context-window, connection, loading, and dialog capabilities through a stable unified state.
- Sharing the engine with descendant surfaces through React context.

It deliberately does not define a concrete backend. The host supplies the transport and history capabilities through `UseChatEngineConfig`.

## Module Components

The module is assembled from four documented public components:

| Component | Role |
| --- | --- |
| `useChatEngine` | Main lifecycle coordinator and producer of `UnifiedChatState`. |
| `ChatEngineProvider` | React context provider for sharing one engine with descendant surfaces. |
| `useDialogCreate` | Tracks an in-flight dialog creation and lets sends wait for its resulting identifier. |
| `useNewDialog` | Implements clear-thread and start-new-dialog commands for stream and live-tail modes. |

The implementation is located in the frontend library under `openframe-frontend-core/src/components/chat/engine/`.

## Architecture Overview

```mermaid
flowchart TD
    Host["Chat Host"] --> Config["UseChatEngineConfig"]
    Config --> Engine["useChatEngine"]
    Engine --> Transport["ChatTransport"]
    Engine --> History["ChatHistoryBackend"]
    Engine --> Store["ChatThreadStore"]
    Engine --> State["UnifiedChatState"]
    State --> Provider["ChatEngineProvider"]
    Provider --> Panels["Chat Panels and Surfaces"]
    Engine --> Create["useDialogCreate"]
    Engine --> NewDialog["useNewDialog"]
    Transport --> Processor["Chunk Processing and Turn Handling"]
    History --> Hydration["History Hydration and Dialog Records"]
    Processor --> Store
    Hydration --> Store
```

A host supplies capabilities rather than coupling the engine to a particular API. The engine adapts both transport families:

- A **live-tail transport** receives events through `useLiveTail` and publishes messages with transport commands such as send, stop, approve, and reject.
- A **stream transport** opens turns directly. The stream can mint a dialog on the first turn, and `useStreamTurns` owns the turn-level stream lifecycle.

The transport kind is fixed for the lifetime of an engine instance. This prevents a mounted engine from changing its lifecycle semantics halfway through a session.

## Engine State Ownership

### Active Dialog Selection

The engine supports three selection models:

1. **Managed selection**: when `history.fetchDialogs` exists, the engine owns the dialog list and selection. Search, owner scope, pagination, deletion, archiving, and selection are coordinated in one place.
2. **Controlled selection**: when no dialog list is supplied but `dialogId` is explicitly supplied, the host owns selection. Engine commands do not replace that value.
3. **Internal selection**: when neither capability is supplied, the engine retains its own selection. A remembered dialog can be restored through `rememberDialog`.

A stream transport without dialog history behaves as a single-thread chat. The server may mint the dialog identifier during the first turn, but the engine keeps the thread under its draft key until the minted identifier is known.

```mermaid
stateDiagram-v2
    [*] --> NoDialog
    NoDialog --> Creating: create dialog
    Creating --> Active: dialog created
    NoDialog --> Draft: stream send begins
    Draft --> Active: server mints dialog
    Active --> Hydrating: select dialog
    Hydrating --> Active: first history page accepted
    Active --> NoDialog: clear or leave dialog
    Active --> Creating: start another dialog
    Creating --> NoDialog: creation fails
```

### Thread Lifetime

The engine uses a supplied `ChatThreadStore` when a host needs threads to survive panel unmounts. If no store is supplied, it creates an engine-local store whose lifetime is the engine component.

A dialog side can be supplied for conversations that have multiple views, such as an end-user side and a technician side. Side-aware threads are keyed by dialog and side. The engine validates that the supplied store is compatible with side-aware identity; otherwise it throws early instead of silently mixing sides as separate dialogs.

Approval status is retained in an instance-lifetime map and merged into re-entered threads. This prevents a resolved approval from becoming actionable again after the user changes dialogs.

## Transport Lifecycle

### Live-Tail Mode

In live-tail mode, `useChatEngine` subscribes to the currently active dialog when `active` is true. The subscription receives:

- Raw chunks, optionally transformed by `transformChunk`.
- Connection notifications.
- Resynchronization notifications.
- Catch-up window notifications.
- Subscription confirmation.

A non-replaying tail uses a catch-up buffer. History is loaded first, live chunks are buffered while that read is in progress, and buffered chunks are then applied through the same chunk processor as live events. A replaying tail can resume after the highest stream sequence found in history.

### Stream Mode

In stream mode, the engine delegates turn operations to `useStreamTurns`. The returned state is still normalized into the same `UnifiedChatState` shape, but stream-specific actions answer approvals through the open turn rather than through live-tail approval commands.

A stream's first send can create a server-side dialog. The `onMinted` callback moves the active selection to the new identifier, preserves the thread that contains the turn, and inserts a provisional list row in managed mode. When the turn settles, the dialog list is refreshed or the existing row is moved to the top.

### Activity Gate

The `active` option gates network activity without discarding the thread. When inactive, the engine stops tail work, back-fill, history reads, and dialog-list reads. Re-activating the same engine resumes work against the retained thread.

## History Hydration and Replay Safety

History loading is guarded by dialog identity and monotonically increasing request sequences. Every page result is associated with the dialog for which it was requested. A slow response from a dialog that the user has left is discarded rather than applied to the newly selected thread.

The first history page is a hydration boundary. Depending on transport behavior, the engine can:

- Replace an empty thread with processed historical messages.
- Prepend history before an optimistic send that was already displayed.
- Preserve rows drawn by the tail while a reload was in flight.
- Record the highest stream sequence so a replaying tail resumes after known history.
- Adopt an incomplete assistant turn so the live tail can finish it.
- Mark a missing or failed history page without repeatedly corrupting the thread.

Historical messages are passed through `processHistoricalMessages`, which reconstructs display messages and approval state before the thread store receives them. Older pages are prepended through cursor pagination. If an older page fails, paging pauses until a later attempt succeeds.

```mermaid
sequenceDiagram
    participant Panel as Chat Panel
    participant Engine as Engine Lifecycle
    participant History as History Backend
    participant Store as Thread Store
    participant Tail as Live Tail
    Panel->>Engine: select dialog
    Engine->>History: fetch first message page
    Engine->>Tail: begin subscription or replay
    Tail-->>Engine: live chunks or buffered chunks
    History-->>Engine: historical page
    Engine->>Engine: validate dialog and request sequence
    Engine->>Store: hydrate and record stream sequence
    Engine->>Store: apply buffered or replayed chunks
    Engine-->>Panel: unified messages and loading state
```

## Sending a Message

A send is optimistic. The engine first adds the user's row and the expected turn state to the relevant thread, then decides whether publication is safe.

Publication can wait for:

- An in-flight dialog creation to return an identifier.
- The active dialog's first history page to finish.
- A live tail to subscribe to its dialog.
- Earlier sends that are already waiting to publish.
- A replay window that must deliver the current dialog's backlog in order.

The engine uses bounded waits. If the dialog cannot be read or subscribed within the relevant timeout, the send is treated as a connection failure. If the user stops a send before publication, the optimistic echo is consumed and no server stop command is issued for that unsent message.

A backend refusal is distinct from a transport failure. A refusal retracts the optimistic user row and lets the host explain the refusal. Other failures retain a failure row when `sendFailureText` returns text, or leave no failure text when the host returns `null`.

```mermaid
flowchart TD
    Send["User Sends Message"] --> Existing{"Active Dialog Exists?"}
    Existing -->|"No"| Create["Create or Start Draft Dialog"]
    Existing -->|"Yes"| Optimistic["Add Optimistic Row"]
    Create --> Optimistic
    Optimistic --> HistoryReady{"History Ready?"}
    HistoryReady -->|"No"| WaitHistory["Wait for First Page"]
    WaitHistory --> HistoryResult{"Readable?"}
    HistoryResult -->|"No"| Failure["Report Connection Failure"]
    HistoryResult -->|"Yes"| Subscribed
    HistoryReady -->|"Yes"| Subscribed{"Tail Subscription Needed?"}
    Subscribed -->|"Yes"| WaitTail["Wait for Subscription"]
    WaitTail --> TailResult{"Subscribed?"}
    TailResult -->|"No"| Failure
    TailResult -->|"Yes"| Publish
    Subscribed -->|"No"| Publish["Publish Message"]
    Publish --> Result{"Backend Result"}
    Result -->|"Success"| Turn["Process Echo and Turn"]
    Result -->|"Refused"| Retract["Retract Optimistic Send"]
    Result -->|"Other Failure"| FailedRow["Keep Failure Row if Configured"]
```

## Dialog Creation and New Dialog Commands

`useDialogCreate` tracks the newest creation operation in both React state and a ref. React state drives the visible creating indicator. The ref lets a send that occurs before the next render attach to the correct creation promise. A second send can therefore wait for the dialog that the first operation is opening instead of starting a competing creation.

Creation follows these rules:

- A launcher can create an intent dialog where the assistant greets first.
- A prompt or attachment can create a dialog and immediately publish the first user turn.
- A provisional `New Chat` list row can be inserted before the server-generated title arrives.
- Failed creation resolves to `null` and does not leave a dangling create reference.
- A creation started from a different dialog is cleared when the active dialog changes.

`useNewDialog` implements the public commands returned by the engine:

- `clearMessages` clears a live-tail thread or starts a fresh stream draft, depending on mode.
- `startNewDialog` creates and opens a dialog for live-tail mode.
- In stream mode, a new dialog is represented by a draft and is minted by the server on its first turn.
- A stream turn still writing belongs to the thread being left and is aborted before the new draft is selected.

## Approvals and Escalations

Approval actions are optimistic but reversible. When an approval is accepted, the engine marks it approved and locks the composer before calling the transport. If the call fails, the approval returns to its prior state and the lock is released only when that action acquired it.

Rejection does not lock the composer, allowing the user to correct the request immediately. Escalation offers use the same optimistic pattern: the card is projected to its resolved state, then restored to pending if the backend rejects the action.

Capabilities are gated by transport functions. A stream exposes stream answer commands, while live-tail mode exposes approval and escalation commands only when the transport supplies them.

## Direct Mode and Turn Completion

The host can set `directMode` when a person takes over a conversation. The engine writes this barrier into the thread reducer so assistant chunks after the takeover are handled according to direct-message rules.

The viewer's own direct-message echo closes the turn that the send opened. This prevents a direct reply from remaining in an assistant placeholder while the composer is incorrectly locked.

For live-tail transports, a lost turn-end event can leave a composer locked. When `busyMs` and `fetchDialog` are configured, the engine periodically reads the dialog record. An idle record can release the lock only when no newer tail event arrived during the read, avoiding premature unlocks during a real turn.

## Refresh and Reconciliation

Refresh is intentionally capability-based and bounded to the first dialog page and the active dialog record. `ChatEngineRefresh` provides:

- A normal refresh interval.
- A shorter interval while a generated title is pending.
- A shorter interval while the host expects an unannounced list change.
- A busy interval for recovering from a missing turn-end event.
- An optional `allowed` predicate for session visibility or authentication checks.

`soonestRefreshMs` selects the shortest positive interval whose reason is currently active. Failed refreshes leave the visible state unchanged and allow a later tick to retry.

Dialog records are also used to reconcile dialogs opened from links, notifications, or a remembered selection when those dialogs are not present in the currently loaded list. Opening another user's dialog can move the list scope from the viewer's dialogs to all dialogs when the host enables ownership scopes.

## Context, Model, and Usage Reporting

The engine exposes the latest model and usage through the unified state. It prefers live metadata, then the newest historical answer, then the host's configured baseline.

The context budget follows the current model rather than blindly following the last streamed answer:

1. Use the active dialog record's context size when available.
2. Otherwise use the dialog usage retained by the thread.
3. Otherwise use the live model's maximum context window.
4. While a turn is active, retain the budget captured when that turn began.

Usage breakdown data is treated as an opaque wire object and read defensively. Token pairs default missing output values to zero, and routed-answer fields default missing optional values rather than introducing invalid numbers into the unified state.

## React Context Integration

`ChatEngineProvider` places an existing `UnifiedChatState` into React context. Descendant surfaces call `useChatEngineContext` to retrieve it. A surface receives `null` when no host engine exists and can then choose to run a local engine.

This arrangement prevents duplicate lifecycle ownership. A host can mount one engine for a dock, history list, phone view, and approval surface, while each surface renders the same messages, actions, dialog list, connection state, and loading state.

```mermaid
flowchart LR
    Session["Chat Session"] --> Engine["One Engine Instance"]
    Engine --> Context["Chat Engine Context"]
    Context --> Dock["Dock Surface"]
    Context --> History["History Surface"]
    Context --> Phone["Phone Surface"]
    Context --> Approvals["Approval Surface"]
    Engine --> OneTail["One Active Tail"]
    Engine --> OneStore["One Thread Store"]
```

## Public Configuration Surface

### `UseChatEngineConfig`

The most important configuration groups are:

- **Ports**: `transport`, `history`, and optional `store`.
- **Selection**: `dialogId`, `rememberDialog`, `side`, and dialog scopes.
- **Presentation**: assistant identity, authors, avatars, model labels, and chat type filters.
- **Send policy**: optimistic failure text, refusal detection, pending-action supersession, email envelopes, and chunk transformation.
- **Observation**: chunk observers, direct-message rules, debugging, and action-error callbacks.
- **Dialog behavior**: greeting text, slash-command catalog, copy-link behavior, empty-list behavior, and refresh policy.

### `UseChatEngineOptions`

The `active` option controls network activity while preserving local thread state. It defaults to `true`.

### `ChatEngineRefresh`

Refresh settings should be chosen with the host's backend latency and event guarantees in mind. A normal interval handles title and list convergence; shorter intervals should be reserved for states where the host expects a near-term update.

## Unified State Produced by the Engine

The returned state combines rendering data, commands, and lifecycle status:

| Area | Representative state or command |
| --- | --- |
| Messages | `messages`, `writingMessageId`, `isLoading`, `isCompacting` |
| Sending | `sendMessage`, `stopMessage`, `clearMessages`, `startNewDialog` |
| Dialogs | `dialogs`, `activeDialogId`, `activeDialog`, `selectDialog` |
| Dialog management | `renameDialog`, `archiveDialog`, `deleteDialog`, `reloadDialogs` |
| History | `reloadHistory`, `loadMoreMessages`, `hasMoreMessages` |
| Actions | approval, rejection, escalation, suggestions, playbooks, discuss, and display actions |
| Connection | `connectionState`, `dialogError`, `isMessagesLoading` |
| Usage | current provider, model label, context window, input tokens, output tokens, and breakdown |
| Capabilities | `dialogCapabilities`, pagination flags, and dialog scope controls |

The engine returns stable command groupings where possible so downstream message and panel components can memoize against action identity rather than rebuilding controls for every render.

## Failure and Recovery Behavior

The lifecycle is designed to fail locally and recover on the next eligible operation:

- Stale history responses are ignored.
- A failed refresh preserves the current list and record.
- A failed approval restores its pending state.
- A failed send can preserve a failure row or retract a refused send.
- A failed first page marks the dialog as unreadable without applying partial data.
- A missing fresh dialog is re-read once before being declared unavailable.
- A reconnect rehydrates history before catch-up for non-replaying tails.
- A dead catch-up window closes after a bounded period so echo suppression cannot remain enabled forever.
- Stopping unsent work cancels local waiters without issuing an unnecessary server stop.

## Operational Invariants

Maintainers should preserve these invariants when changing the module:

1. A response for one dialog must never mutate another dialog's thread.
2. A send must not publish before the required history and subscription barriers are satisfied.
3. Optimistic rows must have a defined resolution for success, refusal, stop, and failure.
4. A stream's minted dialog must retain the turn thread that created it.
5. The active transport kind must remain fixed for an engine instance.
6. A side-aware engine must use a side-aware store.
7. Approval resolution must remain globally remembered across dialog switches.
8. Refresh and recovery must not overwrite newer tail events.
9. An inactive engine must preserve state while avoiding network work.
10. Context and usage values must remain finite and consistent when wire fields are incomplete.

## Source Components

The Engine Lifecycle implementation is defined by these source components:

- `UseChatEngineConfig` and `ChatEngineRefresh` in `openframe-frontend-core/src/components/chat/engine/use-chat-engine.ts`.
- `ChatEngineProviderProps` in `openframe-frontend-core/src/components/chat/engine/chat-engine-context.tsx`.
- `UseDialogCreateResult` in `openframe-frontend-core/src/components/chat/engine/use-dialog-create.ts`.
- `NewDialogCommands` in `openframe-frontend-core/src/components/chat/engine/use-new-dialog.ts`.

Supporting transport, reducer, history, and chunk-processing behavior is intentionally delegated to the engine collaborators supplied by the frontend library. The Engine Lifecycle module composes those collaborators into one host-facing lifecycle rather than duplicating their domain-specific implementations.
