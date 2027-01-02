# Chat Transport

The Chat Transport module defines the backend ports used by the OpenFrame chat engine. It separates transport mechanics from conversation state, message processing, thread management, and user-interface behavior. A host supplies one transport for delivering answers and, when available, a history backend for reading and managing dialogs.

The implementation is in [`chat-transport.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/chat-transport.ts).

## Responsibilities

The Chat Transport module provides:

- A live-tail contract for chats whose answers arrive through a subscription.
- A request-stream contract for chats whose answers are returned by the send operation.
- Dialog-history capabilities, including loading, creating, renaming, archiving, compacting, and deleting dialogs.
- NATS WebSocket and JetStream adapter factories.
- At-least-once delivery protection for replaying tails.
- Shared types for turns, dialog pages, dialog creation, remembered dialogs, and NATS connection configuration.

It does not define the chat engine's chunk interpretation or thread rules. Those responsibilities remain with the engine that consumes these ports.

## Position in the Chat Architecture

Chat Transport is a child module of the chat engine and transport area within Frontend Core. It is used alongside the chat protocol, NATS integration, history, and lifecycle layers represented in the module tree. The transport supplies events and capabilities; the engine decides how those events update the active conversation.

```mermaid
flowchart LR
    Composer["Chat Composer"] --> Engine["Chat Engine"]
    Engine --> Transport["Chat Transport"]
    Engine --> History["Chat History Backend"]
    Transport --> LiveTail["Live Tail Subscription"]
    Transport --> Stream["Request Stream"]
    LiveTail --> Nats["NATS WebSocket or JetStream"]
    Stream --> Backend["Chat Backend"]
    History --> Backend
    LiveTail --> Engine
    Stream --> Engine
```

## Transport Models

`ChatTransport` is a discriminated union of two intentionally different models. An engine selects the model for its lifetime rather than switching between models during a conversation.

### Live-Tail Transport

`ChatLiveTailTransport` models a publish-and-subscribe interaction:

1. The engine calls `publish` with the user's text, dialog identifier, and composer context.
2. The transport publishes the request to the backend.
3. The answer arrives as one or more events on `useLiveTail`.
4. The engine receives each raw payload through `onEvent` and applies its own chunk-processing rules.

This model supports transports such as a NATS WebSocket subscription, a JetStream consumer, or a native bridge. A transport may optionally provide cancellation, approval, rejection, escalation, and history catch-up capabilities.

### Stream Transport

`ChatStreamTransport` models a request whose response is the answer:

1. The engine builds a `ChatStreamTurn`.
2. The engine calls `openTurn` with an `AbortSignal`.
3. The returned `AsyncIterable<UiChunk>` yields the answer incrementally.
4. Optional callbacks identify a server-created dialog and convert attachments into message file parts.

A stream may represent either a regular message or an approval response. A server refusal is represented by `ChatTurnRefused`; an error of another kind means that the caller cannot determine whether the turn ran.

```mermaid
flowchart TD
    Start["User submits a turn"] --> Select{{"Transport kind?"}}
    Select -->|"live-tail"| Publish["Publish turn"]
    Publish --> Subscribe["Receive subscribed events"]
    Subscribe --> EngineEvents["Pass events to chat engine"]
    Select -->|"stream"| Open["Open request stream"]
    Open --> Iterate["Iterate UI chunks"]
    Iterate --> EngineChunks["Pass chunks to chat engine"]
    EngineEvents --> Complete["Engine updates conversation"]
    EngineChunks --> Complete
```

## Live-Tail Contract

### `ChatLiveTailOptions`

The hook receives the lifecycle and delivery callbacks needed by a live subscription:

- `enabled` controls whether the tail is active.
- `dialogId` identifies the dialog being observed.
- `fromSeq` communicates the highest sequence already present in loaded history. `undefined` means history has not been read; `null` means history contains no sequence.
- `onEvent` receives a raw payload and its `NatsMessageType` topic classification.
- `onConnect` reports a connection or reconnection.
- `onResync` reports that a replaying tail has completed a catch-up and history should be refetched.
- `onReplayComplete` reports completion of the initial replay backlog.
- `onSubscribed` reports that the subscription is ready for a transport that must publish only after subscription.
- `onCatchUpStart` reports the beginning of replay after a gap.

`UseChatLiveTail` is the hook signature: it accepts these options and returns no value.

### `ChatLiveTailTransport`

The live-tail transport contains these capabilities:

- `useLiveTail` installs the subscription hook.
- `replays` states whether the tail recovers missed events itself.
- `awaitsSubscription` states whether publishing waits for `onSubscribed`, with the engine enforcing a 30-second wait window.
- `publish` sends text and `UnifiedSendMessageOptions`, including the active dialog identifier.
- `fetchChunks` optionally provides back-fill for a non-replaying tail.
- `stop` optionally cancels backend work for a dialog.
- `approve` and `reject` answer approval cards.
- `approveEscalation` and `rejectEscalation` resolve escalation offers through the host's escalation mechanism.

A non-replaying tail must be paired with a chunk back-fill capability when reconnection gaps must be recovered. A replaying tail reports resynchronization after it has delivered the retained gap.

## NATS Tail Adapters

### NATS WebSocket Tail

`natsWsLiveTail` creates a `UseChatLiveTail` adapter around `useNatsDialogSubscription`. It accepts a `ChatNatsConnection` and optional topic filters. The adapter forwards connection, subscription, and event callbacks without replay semantics. Its documented behavior is therefore to rely on engine-side catch-up through `fetchChunks` when a reconnect creates a gap.

The topics are subject suffixes for a dialog subscription. The implementation documents `message` and `admin-message` as examples of chat publishing topics, while the actual accepted values are represented by `NatsMessageType`.

### JetStream Tail

`jetStreamLiveTail` creates a replaying adapter around `useJetStreamDialogSubscription`. It accepts:

- A NATS WebSocket URL provider.
- Optional client credentials and a stream name.
- The message topic.
- An optional `onBeforeReconnect` callback, such as for token refresh.

The adapter does not enable the subscription until `fromSeq` is known. It passes `fromSeq` as `optStartSeq`, allowing the consumer to begin after the last sequence already held by dialog history. It also forwards replay lifecycle callbacks and invokes `onResync` whenever the subscription's caught-up count advances.

```mermaid
sequenceDiagram
    participant Engine as Chat Engine
    participant Tail as JetStream Tail
    participant History as Dialog History
    participant NATS as JetStream
    Engine->>History: Read history and last sequence
    History-->>Engine: Return fromSeq
    Engine->>Tail: Enable tail with fromSeq
    Tail->>NATS: Start consumer after fromSeq
    NATS-->>Tail: Replay retained events
    Tail-->>Engine: Deliver gated events
    Tail-->>Engine: Report replay complete
    Engine->>History: Refetch after resync
    History-->>Engine: Return authoritative history
```

## Redelivery Protection

### `redeliveryGate`

`redeliveryGate` creates a stateful predicate for at-least-once streams. It tracks the latest `streamSeq` separately for the current dialog:

- A payload without a numeric `streamSeq` passes through.
- A numeric sequence greater than the last delivered sequence passes through and becomes the new high-water mark.
- A sequence less than or equal to the high-water mark is rejected.
- Changing the dialog resets the high-water mark to `-1`.

This prevents a replayed event from appending duplicate text or duplicate rows after reconnect. The gate is deliberately based on stream sequence, not message content, because identical content can be validly delivered in different events.

```mermaid
flowchart TD
    Event["Incoming payload"] --> DialogCheck{{"Dialog changed?"}}
    DialogCheck -->|"yes"| Reset["Reset last sequence"]
    DialogCheck -->|"no"| Sequence["Read streamSeq"]
    Reset --> Sequence
    Sequence --> HasSequence{{"Numeric sequence?"}}
    HasSequence -->|"no"| Deliver["Deliver payload"]
    HasSequence -->|"yes"| Compare{{"Sequence above high-water mark?"}}
    Compare -->|"yes"| Advance["Advance high-water mark"]
    Advance --> Deliver
    Compare -->|"no"| Drop["Drop redelivery"]
```

### `useRedeliveryGate`

`useRedeliveryGate` adapts the predicate to React hook usage. It creates the gate once with `useState`, stores the latest dialog identifier and event callback in a ref, and returns a stable callback. This avoids resetting delivery state merely because React supplies a new callback on a later render while still delivering to the latest engine callback.

### Resynchronization Notification

The private `useResyncOn` hook remembers the caught-up count observed when a tail opened. When the count changes, it calls the latest `onResync` callback exactly once for that change. The latest callback is stored in a ref so callback identity changes do not cause stale delivery.

## Stream Turns

`ChatStreamTurn` represents the two operations a request-stream backend can receive.

### Message Turn

A message turn contains:

- `dialogId`, which may be `null` when the server creates the dialog.
- The text to send.
- File parts derived from composer attachments.
- An optional `commandOverride` for narrowing retrieval to a specific record.
- An optional `playbook` request.

### Approval Turn

An approval turn contains:

- The dialog identifier.
- The original card message.
- The tool parts answered by the user.
- An `approved` flag.
- An optional rejection reason.

`ChatTurnRefused` distinguishes a known server refusal from an unknown execution outcome. Its `serverMessage` preserves any user-facing server text supplied with the refusal, while its inherited error message describes the client-side failure.

## Dialog History Contract

`ChatHistoryBackend` is capability-based. Each method is optional, and the engine can hide the corresponding affordance when a capability is absent.

### Reading And Creating Dialogs

- `fetchDialogs` loads the dialog list and supports managed active-dialog behavior.
- `fetchDialogMessages` loads one cursor-based page, oldest first, as either historical rows or standard `ChatMessage` objects.
- `fetchDialog` loads the current dialog record, including optional token usage and stream state.
- `createDialog` creates a dialog and returns its identifier.
- `fetchArchivedDialogs` and `unarchiveDialog` support archived dialog workflows.

A message page returns `nextCursor`, optional token usage, and an optional `missing` flag for dialogs that cannot be read, such as deleted or unauthorized dialogs.

### Dialog Mutations

The backend may expose:

- `compactDialog` to compact dialog context.
- `deleteDialog` to remove a dialog.
- `renameDialog` to change its title.
- `archiveDialog` to move a dialog out of the active list.

### Creation Options And Records

`ChatCreateDialogOptions` carries an optional title, intent, first message, and send options. `ChatDialogRecord` combines the dialog list item with optional token usage and the backend's `IDLE` or `STREAMING` state.

`ChatRememberedDialog` is a small persistence port with `load` and `save`. The engine can use it to restore the last open dialog without coupling the transport to a particular storage implementation.

## Data And Error Flow

```mermaid
flowchart LR
    Attachments["Composer attachments"] --> FileParts["Chat file parts"]
    Text["User text"] --> Turn["Chat stream turn"]
    FileParts --> Turn
    Turn --> OpenTurn["openTurn"]
    OpenTurn --> UiChunk["UI chunk stream"]
    UiChunk --> DialogId["Optional dialogIdOf"]
    UiChunk --> Engine["Chat engine"]
    Engine --> HistoryRead["fetchDialogMessages"]
    HistoryRead --> Page["Historical page"]
    Page --> Engine
    Refusal["Server refusal"] --> Error["ChatTurnRefused"]
    OpenTurn --> Error
```

For live-tail transports, the analogous flow starts with `publish`, then passes raw payloads through the tail's event callback. For stream transports, `openTurn` owns the request lifetime and the `AbortSignal` terminates the stream when the engine cancels it.

## Integration Guidance

When adding a live-tail backend:

1. Implement `useLiveTail` with stable hook ordering on every render.
2. Declare whether the tail replays missed events.
3. If it replays, start from the history sequence and apply `useRedeliveryGate` or an equivalent gate before calling `onEvent`.
4. If it does not replay, provide `fetchChunks` when the backend supports catch-up.
5. Call `onSubscribed` before allowing a send when the initial answer could otherwise be missed.
6. Report replay and resynchronization boundaries through the lifecycle callbacks.

When adding a stream backend:

1. Implement `openTurn` as an abortable async iterable of `UiChunk` values.
2. Reject known server refusals with `ChatTurnRefused` and preserve the server message.
3. Implement `dialogIdOf` if the backend can mint a dialog during the first send.
4. Implement `filePartsOf` when attachments need a backend-specific conversion.
5. Implement `tableIdForDocumentType` when card-level retrieval narrowing is supported.

When adding history capabilities, expose only operations supported by the backend. The optional method design lets the engine keep unsupported controls unavailable rather than guessing at behavior.

## Invariants And Edge Cases

- A live-tail or stream transport is selected for the lifetime of an engine.
- JetStream subscription activation waits until the history sequence is known.
- A replaying tail must not deliver the same stream sequence twice for a dialog.
- A payload with no numeric sequence is not rejected by `redeliveryGate`.
- Switching dialogs resets redelivery tracking.
- A missing dialog page is represented explicitly with `missing`, not by an empty page alone.
- A null dialog identifier is valid for a first send when the backend creates the dialog.
- A refusal means the server answered that the turn did not run; an unknown transport failure does not make that claim.
- Stop behavior is capability-based: without `stop`, the engine can unlock the composer but cannot cancel backend work.

## Related Runtime Boundaries

The module's direct boundaries are the chat engine, chat protocol message and chunk types, NATS subscription hooks, and history implementations. The module tree places those concerns beside Chat Transport so that transport delivery, chunk interpretation, thread state, and lifecycle orchestration remain separately testable. This document intentionally describes only the transport boundary and does not duplicate the implementation details of those neighboring modules.
