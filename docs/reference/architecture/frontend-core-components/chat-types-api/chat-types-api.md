# Chat Types Api

The Chat Types Api module defines the TypeScript contracts shared by OpenFrame chat clients, transport adapters, API integrations, and React hooks. It does not implement networking or state management. Instead, it describes the request and response payloads used to create and list dialogs, send messages, submit approvals, and update chat settings, together with the option and return types for NATS and JetStream subscriptions.

The module is implemented in `openframe-frontend-core/src/components/chat/types/api.types.ts` and is part of the `@flamingo-stack/openframe-frontend-core` frontend library.

## Purpose and Scope

Chat Types Api provides a stable boundary between chat UI code and the systems that deliver chat data:

- HTTP or application API clients use the request and response interfaces.
- NATS subscriptions use the subscription option and return interfaces.
- JetStream subscriptions use replay, resynchronization, and catch-up contracts.
- Message catch-up logic uses sequence-aware chunk processing contracts.
- Approval and settings flows share explicit success and error shapes.

The module intentionally imports related types rather than redefining them. `ChunkData`, `NatsMessageType`, and `FetchChunksFunction` come from the network type layer; `ChatType` comes from the chat type layer; and `NatsBeforeReconnect` comes from the NATS integration layer.

## Architectural Position

Chat Types Api sits between the transport and presentation layers. Transport implementations satisfy the callback and lifecycle contracts, while chat components and state stores consume the normalized status and response values.

```mermaid
flowchart LR
    UI["Chat UI and Hooks"] --> Contracts["Chat Types Api"]
    Contracts --> Http["Dialog, Message, Approval, and Settings API"]
    Contracts --> Nats["NATS WebSocket Transport"]
    Contracts --> JetStream["JetStream Ordered Consumer"]
    Contracts --> Network["Network and Chunk Types"]
    Contracts --> ChatTypes["Chat Domain Types"]
    Contracts --> Reconnect["NATS Reconnect Contract"]
```

The module is therefore a contract module, not a service module. It contains interfaces only; behavior such as fetching, reconnecting, buffering, deduplicating, and rendering belongs to consumers of these interfaces.

## Contract Families

The definitions fall into five related families:

| Family | Main contracts | Responsibility |
| --- | --- | --- |
| Chunk catch-up | `UseChunkCatchupOptions`, `UseChunkCatchupReturn` | Recover and process missed chat chunks using an optional sequence checkpoint. |
| NATS subscription | `UseNatsDialogSubscriptionOptions`, `UseNatsDialogSubscriptionReturn` | Describe live dialog subscriptions over NATS WebSocket. |
| JetStream subscription | `UseJetStreamDialogSubscriptionOptions`, `UseJetStreamDialogSubscriptionReturn` | Describe ordered replay, live tailing, reconnect recovery, and stream sequence tracking. |
| Chat API | `ChatAPIRequest`, `ChatAPIResponse`, `DialogCreate*`, `DialogList*` | Model message submission and dialog lifecycle operations. |
| Approval and settings | `Approval*`, `ChatSettings`, `UpdateSettings*` | Model approval decisions and per-chat configuration updates. |

## Subscription and Recovery Model

The subscription contracts distinguish a live connection from the completeness of the data visible to the client. A connection can be re-established before replay has delivered all messages, so callers must use the JetStream `caughtUpCount` signal before refetching persisted history.

```mermaid
flowchart TD
    Start["Dialog subscription enabled"] --> Connect["Open NATS WebSocket"]
    Connect --> Live["Receive live events"]
    Connect --> Replay["Replay retained JetStream events"]
    Live --> Gap{{"Disconnect or resync detected?"}}
    Replay --> ReplayDone["Replay complete"]
    Gap -->|"No"| Live
    Gap -->|"Yes"| Rebuild["Rebuild or reconnect consumer"]
    Rebuild --> Replaying["Deliver events after last known sequence"]
    Replaying --> CaughtUp["Increase caughtUpCount"]
    CaughtUp --> Refetch["Refetch persisted history"]
    ReplayDone --> Live
    Refetch --> Live
```

### NATS WebSocket Subscription

`UseNatsDialogSubscriptionOptions` configures a general NATS dialog subscription:

- `enabled` controls whether the subscription should be active.
- `dialogId` scopes events to a dialog; `null` represents an unavailable dialog identity.
- `topics` selects message categories and defaults to `['message']`.
- `onEvent` receives an unknown payload plus its `NatsMessageType`.
- `onConnect`, `onDisconnect`, and `onSubscribed` expose lifecycle transitions.
- `getNatsWsUrl` supplies the WebSocket URL lazily and may return `null` while configuration is unavailable.
- `clientConfig` optionally supplies NATS client identity and credentials.
- `onBeforeReconnect` allows the host to refresh cookies or tokens before reconnecting and can return a `pause` or `terminal` verdict through `NatsBeforeReconnect`.
- `reconnectionBackoff` overrides retry timing without requiring callers to provide every setting.

The corresponding `UseNatsDialogSubscriptionReturn` reports `isConnected`, `isSubscribed`, and a `reconnectionCount`. The count starts at zero and increments after a disconnect has been followed by a reconnect.

### JetStream Dialog Subscription

`UseJetStreamDialogSubscriptionOptions` adds ordered-consumer semantics to the NATS contract:

- `streamName` identifies the JetStream stream and defaults to `CHAT_CHUNKS`.
- `topic` selects the single message topic for the ordered subscription.
- `optStartSeq` controls replay. A sequence resumes from the following stream sequence; `0` replays retained data; `null` or `undefined` starts a live-only consumer.
- `onReplayComplete` marks completion of the initial backlog.
- `onCatchUpStart` marks a later replay caused by a rebuilt consumer or reconnect.
- `inactiveThresholdMs` configures cleanup behavior for a live-only consumer.
- `resyncSignal` lets an embedding host report a possible gap when browser visibility events are insufficient.

`UseJetStreamDialogSubscriptionReturn` separates two important signals:

| Property | Meaning | Appropriate consumer action |
| --- | --- | --- |
| `isConnected` | The transport is connected. | Update connectivity UI. Do not assume history is complete. |
| `isSubscribed` | The consumer has been established. | Update subscription status. |
| `reconnectionCount` | The live tail was re-established or rebuilt. | Observe the transition, but wait for catch-up before refetching. |
| `caughtUpCount` | A post-gap replay has delivered all retained events, or could not resume. | Refetch persisted history and merge after replay. |
| `currentStreamSeq` | Highest JetStream sequence observed, or `null` before delivery. | Persist or use as a replay checkpoint. |

This distinction prevents a history fetch from racing ahead of replayed messages and rendering duplicate turns.

### Chunk Catch-Up

`UseChunkCatchupOptions` configures recovery from an API-backed chunk source:

- `dialogId` identifies the dialog to recover.
- `onChunkReceived` receives each `ChunkData` together with its `NatsMessageType`.
- `chatTypes` limits recovery to selected `ChatType` values and defaults to `['CLIENT_CHAT']`.
- `fetchChunks` permits a custom API implementation; consumers can omit it to use the default fetch-based implementation.

`UseChunkCatchupReturn` exposes the operational controls for a catch-up implementation:

- `catchUpChunks(fromSequenceId)` starts recovery from an optional sequence.
- `processChunk` processes a chunk and returns whether it was accepted, with `forceProcess` available for exceptional replay cases.
- `resetChunkTracking` clears deduplication state.
- `startInitialBuffering` and `isBufferingActive` manage the initial buffering phase.
- `processedCount()` returns a live getter rather than a render state snapshot.
- `resetAndCatchUp()` resets guards and recovers from the last known sequence after reconnection.

## API Payload Contracts

### Message Submission

`ChatAPIRequest` represents a message addressed to a specific dialog:

| Field | Type | Description |
| --- | --- | --- |
| `dialogId` | `string` | Target dialog identifier. |
| `message` | `string` | User-authored message content. |
| `metadata` | `Record<string, unknown>` | Optional caller-defined context. |

`ChatAPIResponse` returns a boolean `success` flag and may include a generated `messageId` or an error string. The optional fields allow a failed response to omit an identifier and a successful response to omit an error.

### Dialog Creation

`DialogCreateRequest` accepts an optional display `name` and arbitrary `metadata`. `DialogCreateResponse` returns the required `id` and `createdAt` values, with the name remaining optional.

```mermaid
sequenceDiagram
    participant UI as Chat UI
    participant API as Chat API Client
    participant Store as Dialog State
    UI->>API: Create dialog with optional name and metadata
    API-->>Store: DialogCreateResponse
    Store-->>UI: Render dialog id, name, and createdAt
```

### Dialog Listing

`DialogListRequest` supports optional pagination and sorting:

- `page` and `pageSize` define the requested page.
- `orderBy` accepts `createdAt`, `updatedAt`, or `name`.
- `orderDirection` accepts `asc` or `desc`.

`DialogListResponse` contains dialog summaries, the total number of matching dialogs, and the effective `page` and `pageSize`. Each summary includes required `id` and `createdAt` values, with optional name, update time, last message, and message count.

### Approval Decisions

`ApprovalRequest` carries a required `requestId` and an `approved` boolean. `reason` is optional and can explain either a rejection or an approval requiring an audit note. `ApprovalResponse` reports `success` and optionally an error.

```mermaid
flowchart TD
    ApprovalMessage["Approval request message"] --> Decision["User chooses approve or reject"]
    Decision --> Payload["ApprovalRequest with requestId and approved"]
    Payload --> Endpoint["Approval API"]
    Endpoint --> Result{{"Successful response?"}}
    Result -->|"Yes"| Continue["Continue tool or workflow"]
    Result -->|"No"| Error["Show error and retain decision context"]
```

### Chat Settings

`ChatSettings` models optional presentation and behavior preferences:

| Field | Type | Purpose |
| --- | --- | --- |
| `assistantName` | `string` | Display name for the assistant. |
| `assistantType` | `string` | Assistant classification or mode. |
| `avatarUrl` | `string` | Assistant avatar location. |
| `autoScroll` | `boolean` | Whether new content should move the view. |
| `soundEnabled` | `boolean` | Whether chat sound cues are enabled. |
| `notificationsEnabled` | `boolean` | Whether chat notifications are enabled. |

`UpdateSettingsRequest` wraps `Partial<ChatSettings>`, allowing a caller to update only selected settings. `UpdateSettingsResponse` reports success and may return the resulting full `ChatSettings` object or an error.

## End-to-End Data Flow

The following flow shows how the contracts cooperate during a dialog session. The API creates or lists dialogs, the live transport delivers events, and chunk catch-up fills gaps that cannot be recovered from the live tail alone.

```mermaid
flowchart LR
    DialogAPI["Dialog API"] --> DialogState["Dialog State"]
    DialogState --> Subscription["NATS or JetStream Subscription"]
    Subscription --> Events["Payload and Message Type"]
    Events --> ChunkProcessor["Chunk Processor"]
    ChunkProcessor --> MessageState["Chat Message State"]
    Subscription --> GapSignal["Reconnect or Resync Signal"]
    GapSignal --> Catchup["Chunk Catch-Up API"]
    Catchup --> ChunkProcessor
    MessageState --> UI["Chat Components"]
    UI --> Settings["Update Settings API"]
    UI --> Approval["Approval API"]
```

## Usage Guidance

### Selecting a Transport Contract

Use the general NATS contract when the consumer needs live events and lifecycle callbacks without JetStream replay semantics. Use the JetStream contract when the consumer needs ordered delivery, retained-event replay, stream sequence checkpoints, or explicit post-gap recovery signals.

### Handling Reconnects Safely

A consumer should not treat `reconnectionCount` as proof that history is ready. For JetStream, wait for `caughtUpCount`, then refetch persisted history and merge it with the events already delivered. For the chunk catch-up contract, call `resetAndCatchUp()` after a reconnect when the consumer must recover from the last known sequence.

### Preserving Type Boundaries

Keep event payloads as `unknown` at the subscription boundary until the caller has validated or narrowed them. Preserve the associated `NatsMessageType` when passing an event downstream. This keeps transport concerns separate from message-specific parsing and avoids assuming that every topic has the same payload shape.

### Partial Settings Updates

Build `UpdateSettingsRequest` with only the settings that changed. The response may contain the server's complete settings object, so consumers should prefer the returned `settings` when present rather than reconstructing the complete state locally.

## Integration with Neighboring Chat Modules

The module tree places Chat Types Api beside the broader chat contracts and implementations:

- Chat Types Message defines message and tool-event data consumed by chat rendering and stream processing.
- Chat Types Network Processing Unified defines chunk, network response, buffering, and unified state primitives used by the API hook contracts.
- Chat Engine and Transport implements higher-level dialog stores and transports that can consume these option and return interfaces.
- Chat Stream Processing applies reducer and delta-batching behavior to events delivered through these contracts.
- Chat Core and Chat Hooks provide UI-facing components and hooks that use the API, subscription, and settings shapes.
- NATS Core supplies the reconnect callback contract referenced by `onBeforeReconnect`.

Those modules are intentionally referenced by role here rather than linked to files that have not been generated or verified in this documentation run.

## Error and Nullability Semantics

Several optional and nullable fields encode normal lifecycle states rather than exceptional failures:

- `dialogId: string | null` means a dialog may not yet be selected or available.
- `getNatsWsUrl()` returning `null` means the URL is not currently resolvable.
- Optional response `error` fields allow success and failure payloads to share one response type.
- Optional `messageId`, `settings`, and dialog summary fields reflect server-dependent availability.
- `currentStreamSeq: number | null` is `null` until the first JetStream event is observed.
- Optional retry settings inherit defaults from the underlying network configuration.

Consumers should branch on explicit success and lifecycle values instead of treating missing optional data as an implicit transport failure.

## Public Contract Inventory

The module exports these interfaces from `api.types.ts`:

- **Catch-up:** `UseChunkCatchupOptions`, `UseChunkCatchupReturn`
- **NATS:** `UseNatsDialogSubscriptionOptions`, `UseNatsDialogSubscriptionReturn`
- **JetStream:** `UseJetStreamDialogSubscriptionOptions`, `UseJetStreamDialogSubscriptionReturn`
- **Messages and dialogs:** `ChatAPIRequest`, `ChatAPIResponse`, `DialogCreateRequest`, `DialogCreateResponse`, `DialogListRequest`, `DialogListResponse`
- **Approvals:** `ApprovalRequest`, `ApprovalResponse`
- **Settings:** `ChatSettings`, `UpdateSettingsRequest`, `UpdateSettingsResponse`

Together, these interfaces define the typed API surface for dialog lifecycle operations, live and replayed event delivery, recovery after transport gaps, approval workflows, and chat personalization.

## Maintenance Considerations

Changes to these interfaces can affect every frontend consumer of `@flamingo-stack/openframe-frontend-core`. In particular:

- Renaming fields changes serialized API payloads or callback integrations.
- Changing optional fields to required fields can break existing adapters and mocks.
- Altering sequence or reconnection semantics can cause duplicate messages or missed history.
- Changing default topics, chat types, or stream names can silently alter runtime delivery.
- Adding new message types should be coordinated with the network, message, stream-processing, and UI layers.

When evolving the module, preserve the distinction between connection state, subscription state, replay completion, and persisted-history catch-up. That distinction is the central reliability guarantee of the Chat Types Api contract.
