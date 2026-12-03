# Transport And History

The Transport And History module defines the backend boundary for the OpenFrame chat engine. It separates two concerns that vary by host application:

- **Transport**: how a user turn is sent and how answer chunks arrive.
- **History**: how dialogs, persisted messages, metadata, and dialog actions are read and changed.

The module is implemented in `openframe-frontend-core/src/components/chat/engine/chat-transport.ts` and `openframe-frontend-core/src/components/chat/engine/mingo-graphql-history.ts`. The chat engine consumes these capabilities without knowing whether the host uses NATS WebSocket, JetStream, a native bridge, server-sent streaming, or OpenFrame GraphQL.

## Module Scope

The module supplies the following public abstractions and adapters:

| Area | Components | Responsibility |
| --- | --- | --- |
| Live-tail transport | `ChatLiveTailTransport`, `ChatLiveTailOptions`, `UseChatLiveTail` | Publishes a turn and receives answer events from a subscription. |
| Stream transport | `ChatStreamTransport`, `ChatStreamTurn`, `ChatTurnRefused` | Opens a request whose asynchronous response is the answer stream. |
| History | `ChatHistoryBackend`, `FetchDialogMessagesResult`, `ChatDialogRecord` | Reads dialog lists and messages and exposes optional dialog actions. |
| NATS adapters | `natsWsLiveTail`, `jetStreamLiveTail` | Adapts NATS and JetStream subscription hooks to the live-tail contract. |
| Replay protection | `redeliveryGate`, `useRedeliveryGate` | Drops duplicate events from at-least-once replaying tails. |
| GraphQL history | `createMingoGraphqlHistory` | Reads paginated OpenFrame messages. |
| GraphQL dialog management | `createMingoGraphqlDialogs`, `dialogItemOfNode` | Reads dialog lists and implements dialog metadata and lifecycle mutations. |

The module does not interpret UI chunks, reduce chat state, or decide thread behavior. Those responsibilities remain in the chat engine and stream-processing layers that call these ports.

## Architectural Position

The host assembles a transport and a history backend and passes them to the chat engine. The engine owns orchestration such as sending, loading history, deduplicating back-fill, handling approval cards, and updating the active thread.

```mermaid
flowchart LR
    Host["Chat Host"] --> Engine["Chat Engine"]
    Engine --> Transport["Chat Transport"]
    Engine --> History["Chat History Backend"]
    Transport --> LiveTail["Live Tail Adapter"]
    Transport --> Stream["Request Stream"]
    LiveTail --> Nats["NATS WebSocket"]
    LiveTail --> JetStream["JetStream Consumer"]
    LiveTail --> Bridge["Native Or Tauri Bridge"]
    Stream --> ChatEndpoint["Streaming Chat Endpoint"]
    History --> GraphqlHistory["GraphQL History Adapter"]
    GraphqlHistory --> Graphql["OpenFrame GraphQL"]
```

The transport kind is fixed for the life of an engine. A host chooses either a live tail or a stream transport rather than switching between them while the engine is active.

## Transport Models

### Live-Tail Transport

`ChatLiveTailTransport` represents a publish-and-subscribe conversation:

1. The engine calls `publish` with the text, dialog identifier, attachments, and composer context.
2. The transport publishes the request to its backend.
3. The backend emits answer chunks on the dialog subscription.
4. `useLiveTail` forwards raw payloads and their `NatsMessageType` to the engine.

The transport can optionally provide operations for stopping an answer, answering approval cards, and accepting or rejecting escalation offers.

```mermaid
sequenceDiagram
    participant Engine as Chat Engine
    participant Tail as Live Tail
    participant Backend as Chat Backend
    Engine->>Tail: enable subscription for dialog
    Tail-->>Engine: onSubscribed
    Engine->>Tail: publish text and options
    Backend-->>Tail: answer event
    Tail-->>Engine: onEvent payload and message type
    Backend-->>Tail: completion or more events
    Tail-->>Engine: onReplayComplete or onResync
```

The `enabled` flag controls subscription activation. `dialogId` identifies the active dialog. `onConnect` signals that the tail connected, while `onSubscribed` signals that it is listening to the dialog. A transport with `awaitsSubscription` can require the engine to wait for the latter before publishing so that the first answer event is not lost.

### Stream Transport

`ChatStreamTransport` models a request whose response is the answer. The `openTurn` function receives a `ChatStreamTurn` and an `AbortSignal`, then resolves to an `AsyncIterable<UiChunk>`.

A stream turn is either:

- A `message` turn containing text, file parts, an optional dialog identifier, and an optional retrieval command override.
- An `approval` turn containing the original message, the tool parts being answered, the approval decision, and an optional reason.

The server may create a dialog during the first message. When that happens, `dialogIdOf` extracts the new identifier from a returned chunk.

`ChatTurnRefused` distinguishes a definitive server refusal from an uncertain failure. Its `serverMessage` preserves any user-facing explanation. Other failures indicate that the caller may not know whether the request ran, such as a server error or a stream that ended without a response.

```mermaid
flowchart TD
    Start["Engine Opens Turn"] --> Request["ChatStreamTransport.openTurn"]
    Request --> Response["Async UI Chunk Stream"]
    Response --> DialogId["Optional dialogIdOf"]
    Response --> EngineChunks["Engine Processes Chunks"]
    Request --> Refused["ChatTurnRefused"]
    Request --> Unknown["Uncertain Request Failure"]
```

### Transport Capabilities

A live-tail transport can expose these optional capabilities:

- `fetchChunks`: back-fills events when the tail itself does not replay missed data.
- `stop`: requests cancellation on the backend.
- `approve` and `reject`: resolve approval cards by request identifier.
- `approveEscalation` and `rejectEscalation`: resolve escalation offers through ticket-related mutations.

A stream transport can expose these optional capabilities:

- `dialogIdOf`: extracts a server-created dialog identifier from each chunk.
- `filePartsOf`: maps composer attachments to message file parts.
- `tableIdForDocumentType`: narrows retrieval for a document-specific Discuss action.

An omitted capability is meaningful. The chat engine hides or disables the corresponding affordance instead of assuming that every backend supports every operation.

## NATS And JetStream Adapters

### NATS WebSocket Tail

`natsWsLiveTail` adapts `useNatsDialogSubscription`. It subscribes to subjects associated with the active dialog and forwards connection and event callbacks. By default, the relevant subject topics are supplied by the subscription hook; a host may provide an explicit `topics` list.

This adapter is non-replaying. It therefore relies on `fetchChunks` and the engine's catch-up behavior to fill a gap after reconnecting. The adapter can also use `onSubscribed` when the host must publish only after the subscription is active.

### JetStream Tail

`jetStreamLiveTail` adapts `useJetStreamDialogSubscription` for an ordered, replaying consumer. It uses `fromSeq` as the optional starting stream sequence:

- `undefined` means history has not been read, so the subscription remains disabled.
- `null` means history contains no sequence and replay starts from the consumer's default position.
- A number starts replay after the history's last known sequence.

The adapter reports replay and recovery milestones through `onReplayComplete`, `onCatchUpStart`, and `onResync`. It may also call `onBeforeReconnect`, typically to refresh credentials before reconnecting.

```mermaid
flowchart TD
    HistoryRead["History Read"] --> Sequence["History Last Stream Sequence"]
    Sequence --> OpenConsumer["Open JetStream Consumer"]
    OpenConsumer --> Replay["Replay From Sequence"]
    Replay --> Gate["Redelivery Gate"]
    Gate --> Engine["Deliver Event To Engine"]
    ConsumerReconnect["Consumer Reconnect"] --> CatchUp["Catch Up Events"]
    CatchUp --> Resync["Refetch History"]
    Resync --> Engine
```

## At-Least-Once Delivery And Deduplication

JetStream and similar replaying tails can deliver an event more than once after reconnecting. `redeliveryGate` maintains the last accepted `streamSeq` for the current dialog:

1. A dialog change resets the remembered sequence to `-1`.
2. Payloads without a numeric `streamSeq` pass through.
3. A sequence less than or equal to the last accepted value is rejected.
4. A greater sequence is accepted and becomes the new high-water mark.

`useRedeliveryGate` creates this gate once for the hook instance and keeps the latest dialog identifier and event callback in refs. This prevents a newly created callback on a render from resetting replay state.

The gate is intentionally scoped to a dialog. A sequence number from one dialog must not suppress an event from another dialog that happens to use the same sequence range.

## History Backend Contract

`ChatHistoryBackend` is capability-based. Each method is optional so a host can provide only the operations supported by its backend.

### Reading Dialogs And Messages

- `fetchDialogs` returns a paginated dialog list and supports the engine's list-management mode.
- `fetchArchivedDialogs` reads the archived list separately.
- `fetchDialogMessages` reads one message page, oldest first, using a cursor and limit.
- `fetchDialog` reads the active dialog's record, including token usage and stream state.

A message page can contain either decoded `HistoricalMessage` values in `messages` or standard `ChatMessage` values in `thread`. `nextCursor` is always present in the result contract. `missing` tells the engine that the dialog cannot be read, for example because it was deleted or belongs to another caller.

### Dialog Lifecycle Operations

The backend may implement:

- `createDialog` for opening a new dialog and optionally sending its first message.
- `renameDialog` for changing a title.
- `archiveDialog` and `unarchiveDialog` for list membership changes.
- `deleteDialog` for permanent removal.
- `compactDialog` for reducing the dialog context on the backend.

`ChatRememberedDialog` is a separate small persistence port. Its `load` and `save` methods allow a host to remember the active dialog without coupling the engine to browser storage or another persistence mechanism.

## OpenFrame GraphQL History

`createMingoGraphqlHistory` implements `fetchDialogMessages` using the GraphQL documents from the chat protocol. The host supplies `MingoGraphqlPost`, which owns the GraphQL client, endpoint, authentication, and error transport.

The adapter builds message query variables from the dialog identifier, optional chat type, cursor, and page size. It defaults to 50 messages per page. An absent `messages` connection is normalized to an empty page with no next cursor.

The `email` and `attachments` options can be booleans or functions. Functions are evaluated for every page, allowing a host to change feature availability without rebuilding the adapter. When enabled, the query requests the corresponding message data:

- Email mode includes sender and envelope information for email-to-ticket messages.
- Attachment mode includes message attachments and ticket-file receipt data.

The backend may reject a query when it does not support a requested feature. The adapter deliberately leaves that rejection available to the engine rather than silently returning incomplete history.

## OpenFrame GraphQL Dialog Management

`createMingoGraphqlDialogs` implements dialog lists and dialog actions with the OpenFrame GraphQL protocol. The host supplies:

- `agentTypes`, defining which agents' dialogs are visible.
- `statuses`, defining the active list's statuses.
- Optional `chatType`, controlling which token-usage entry is shown.
- Optional `pendingApproval` and `unread` fields for row-level status indicators.
- Optional `imageUrlOf` for converting stored image data into an absolute avatar URL.
- Optional token-usage split and attachment support.

### List Queries

Active list pages are filtered by agent types and statuses, optionally scoped to `MY` or `ALL`, searched by the supplied text, and sorted by descending `lastActivityAt`. The cursor follows that ordering. Archived pages use the `ARCHIVED` status and do not request pending approvals.

### Dialog Normalization

`dialogItemOfNode` converts a GraphQL dialog node into the shared `DialogItem` shape:

- The raw `dialogId` is retained for active-dialog checks and NATS subjects.
- Missing titles display as `New Chat`.
- A recently created untitled dialog receives `awaitsTitle` while its generated title is expected within ten minutes.
- Archived status, latest activity, attachment count, owner identity, and avatar URL are normalized.

The dialog record also exposes a constrained `streamState`: only `IDLE` and `STREAMING` are preserved; all other values become `null`.

### Token Usage

The adapter selects the usage entry matching `chatType`, or the first entry when no chat type is configured. It normalizes the primary counts to zero when absent and preserves optional cache and compaction fields only when the backend returned numeric values.

When `tokenUsageSplit` is enabled, the adapter reads the split through a separate query. The split read has bounded and failure-aware behavior:

- It waits up to four seconds.
- A timeout pauses further split reads for one minute.
- A schema refusal pauses split reads for thirty minutes.
- A transient network or server error does not pause the next attempt.
- A late refusal from a timed-out request still activates the longer refusal pause.

This prevents a slow or older backend schema from delaying every dialog record.

### Mutations And User Errors

Rename, archive, unarchive, and compact operations use GraphQL mutations. The adapter passes mutation input through `MingoGraphqlPost` and calls `throwOnUserErrors` on the mutation response. Consequently, application-level user errors are surfaced as failures even when the HTTP and GraphQL request itself completed successfully.

## End-To-End Flows

### Loading A Dialog

```mermaid
sequenceDiagram
    participant Engine as Chat Engine
    participant History as History Backend
    participant Graphql as GraphQL API
    Engine->>History: fetchDialog
    History->>Graphql: dialog query and token split query
    Graphql-->>History: dialog node and optional split
    History-->>Engine: ChatDialogRecord
    Engine->>History: fetchDialogMessages
    History->>Graphql: paginated messages query
    Graphql-->>History: messages connection
    History-->>Engine: messages and next cursor
    Engine-->>Engine: decode and merge thread history
```

### Sending With A Replaying Tail

```mermaid
flowchart TD
    Send["User Sends Turn"] --> EnsureHistory["Read History And Last Sequence"]
    EnsureHistory --> Subscribe["Subscribe From Last Sequence"]
    Subscribe --> Publish["Publish After Subscription"]
    Publish --> Events["Receive Replay And Live Events"]
    Events --> Deduplicate["Apply Stream Sequence Gate"]
    Deduplicate --> Reduce["Engine Reduces Chunks"]
    Reduce --> CatchUpCheck{{"Reconnect Or Gap?"}}
    CatchUpCheck -->|"Yes"| Refetch["Refetch History After Catch Up"]
    CatchUpCheck -->|"No"| Complete["Complete Turn"]
    Refetch --> Complete
```

### Sending With A Stream

A stream send does not require a subscription or a history sequence. The engine opens the turn, iterates the returned `UiChunk` values, and uses `dialogIdOf` when the server creates a dialog during the request. Aborting the signal ends the stream from the client side; a separate backend stop operation is only available for live-tail transports that implement it.

## Error And Recovery Semantics

The module preserves distinctions needed for safe recovery:

- A GraphQL refusal means the requested schema or operation cannot run and should not be retried unchanged.
- A transient GraphQL failure may be retried by the host or engine.
- `ChatTurnRefused` means the server explicitly rejected a stream turn and did not run it.
- An unknown stream failure means execution status may be uncertain.
- A missing dialog is represented as `null` from `fetchDialog` or `missing` on a message page.
- A replay gap is recovered by replaying from a sequence or by fetching chunks/history, depending on the transport.
- A duplicate replay event is dropped before it reaches engine state.

These distinctions prevent duplicate messages, lost first events, and unsafe retries from being hidden behind a generic error path.

## Integration Guidance

A host integrating this module should:

1. Select one transport kind for the engine lifetime.
2. Provide a stable `dialogId` source and preserve raw dialog identifiers when constructing subjects or requests.
3. For replaying tails, delay subscription until history establishes `fromSeq` and apply `useRedeliveryGate`.
4. For non-replaying tails, implement `fetchChunks` or an equivalent history back-fill path.
5. Set `awaitsSubscription` when publishing before subscription would lose the beginning of an answer.
6. Expose only history capabilities supported by the backend.
7. Treat refusal, missing data, transient failure, and uncertain execution as separate states.
8. Pass the host's authenticated GraphQL client through `MingoGraphqlPost`; the adapter does not create credentials or an endpoint.
9. Enable email, attachment, unread, approval, and token-split fields only when the target backend supports them.

## Source Components

The documented implementation is contained in:

- `openframe-frontend-core/src/components/chat/engine/chat-transport.ts`
- `openframe-frontend-core/src/components/chat/engine/mingo-graphql-history.ts`

The first file defines transport and history contracts, NATS and JetStream adapters, and replay protection. The second file maps the OpenFrame GraphQL dialog and message model into those contracts.
