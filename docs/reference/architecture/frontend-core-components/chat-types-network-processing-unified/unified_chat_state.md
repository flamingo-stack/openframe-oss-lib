# Unified Chat State

The Unified Chat State module defines the transport-neutral contract used by OpenFrame chat surfaces. It presents one state shape to consumers while allowing the active conversation to run over either Guide mode's server-sent events (SSE) transport or Mingo mode's NATS transport.

The module is a TypeScript type layer, not a transport implementation. It describes message state, streaming state, dialog history, optional dialog-management capabilities, usage telemetry, attachments, and connection health. A public unified chat hook selects an adapter based on the active mode and returns this contract so chat shells do not need to branch on transport.

Source: [`unified-chat-state.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/unified-chat-state.types.ts)

## Purpose And Design Goals

Unified Chat State solves four related problems:

- **Transport abstraction:** SSE and NATS adapters expose the same operations to `EmbeddableChat`, `MingoChat`, and custom embedders.
- **Stable rendering inputs:** Message renderers receive messages, actions, loading flags, and streaming phases without knowing how chunks arrived.
- **Capability-driven UI:** Optional callbacks and `dialogCapabilities` describe what the active host can do. The UI checks capability presence rather than identifying a transport.
- **Mode-specific telemetry without leakage:** Common fields are always available, while telemetry that only one backend can provide is nullable or optional.

The contract is intentionally broader than a simple message array. A chat panel may own a single thread, or it may own a searchable, paginated conversation list with archive, rename, restore, and scope controls. Both cases are represented by the same state object.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Chat Shell Or Embedder"] --> Hook["Public Unified Chat Hook"]
    Hook --> Decision{"Active Transport?"}
    Decision -->|"Guide mode"| Sse["SSE Adapter"]
    Decision -->|"Mingo mode"| Nats["NATS Adapter"]
    Sse --> Contract["UnifiedChatState Contract"]
    Nats --> Contract
    Contract --> Thread["Message Thread UI"]
    Contract --> Dialogs["Dialog List And Management UI"]
    Contract --> Usage["Usage And Connection UI"]
```

The consumer depends on the contract, not on either adapter. This prevents transport-specific conditions from spreading through the chat component tree. The adapter remains responsible for translating backend events, persistence, pagination, and failures into the common state shape.

## Contract Composition

The module groups its public types into six areas:

1. **Dialog-list host contract:** `FetchDialogsParams`, `FetchDialogsResult`, and `ChatDialogCapabilities`.
2. **Mingo dialog telemetry:** `DialogTokenUsage`.
3. **Transport status:** `ChatConnectionState` and `StreamingPhase`.
4. **Guide usage telemetry:** `UnifiedUsageBreakdown`.
5. **Operation options:** `ChatNewDialogOptions` and `UnifiedSendMessageOptions`.
6. **Unified return value:** `UnifiedChatState`.

`EMPTY_DIALOG_CAPABILITIES` is the stable empty capability object for panels that do not expose optional conversation-list affordances. It is frozen and shared so memoized consumers do not see a new empty object on every render.

## Transport Responsibilities

### Guide Mode And SSE

Guide mode communicates with the hub backend through SSE. It may hydrate thread history from local storage and can expose Guide-specific actions such as `discussRef` and `displayRef`. Its per-turn telemetry includes the provider, model label, context-window limit, input and output tokens, cache-hit rate, and the cross-call usage breakdown.

The SSE adapter reports `connectionState` as `connected` when it is not processing a turn. SSE is request-response oriented and does not represent a persistent socket in this contract. Guide mode may leave Mingo-only fields such as `dialogTokenUsage` and `usagePanel` null.

### Mingo Mode And NATS

Mingo mode communicates with the OpenFrame backend through NATS. It can manage backend-backed dialogs, cursor pagination, archived records, dialog ownership scopes, live connection state, and cumulative dialog token usage.

NATS does not currently provide the same per-turn LLM metadata as Guide mode. Consequently, fields such as `currentProvider`, `currentModelLabel`, `currentInputTokens`, `currentOutputTokens`, `currentCacheHitRatePct`, and `currentUsageBreakdown` are null when the active transport is Mingo.

```mermaid
flowchart TD
    State["UnifiedChatState"] --> Common["Common Thread And Action Fields"]
    State --> Guide["Guide And SSE Fields"]
    State --> Mingo["Mingo And NATS Fields"]
    Common --> Messages["messages, actions, isLoading"]
    Common --> Operations["sendMessage, stopMessage, clearMessages"]
    Guide --> TurnUsage["Provider, model, token, and cache telemetry"]
    Guide --> References["discussRef and optional displayRef"]
    Mingo --> DialogUsage["dialogTokenUsage"]
    Mingo --> Socket["connectionState and dialog management"]
```

## Message Thread State

`messages` is the rendered conversation buffer. `actions` is a stable `ChatMessageActions` object that supplies behavior for message controls such as approval, rejection, ask-card options, and suggestion chips. Message parts do not hold callbacks themselves; renderers use this action object when presenting controls.

`displayApprovalTypes` optionally limits which approval tiers are shown while a request is pending. If it is absent, every tier can be drawn. `writingMessageId` identifies the message being updated when a turn continues a card or another non-tail message. If it is absent or null, consumers treat the last message as the write target.

`isLoading` is the flat input-lock signal. It covers server-side thinking, an open stream, and any other active user turn. `streamingPhase` adds the display detail needed by the status row:

- `idle`: no turn is in flight.
- `thinking`: the request was sent but no streamed text has arrived.
- `streaming`: the output stream is open and producing content.

`isHydratingHistory` is optional because only transports that rebuild a local message list from server-side history need it. `isMessagesLoading` separately indicates that history for the active dialog is being fetched, including paginated history loads.

## Message Operations

### Sending A Message

`sendMessage(text, options)` returns a promise resolving to `void` or a boolean. A false result may indicate a failed request and is useful to batch approval flows. The options remain deliberately narrow so both transports can honor the public surface.

`UnifiedSendMessageOptions` supports these inputs:

- `hidden`: adds a user turn to model history without rendering the user bubble. The assistant response still renders.
- `attachments`: image attachments for Guide/SSE. Mingo/NATS silently drops them because the agent backend does not currently accept image attachments.
- `contextItems`: entity references selected through the composer. The host converts them into its outgoing request shape.
- `openframeAttachments`: ready Mingo/Fae files identified by server attachment IDs. They may be sent even when the text is empty.
- `onSendFailed`: an optional callback that receives the transport error before the promise settles false, allowing a host to restore attachments or provide feedback.

`stopMessage` aborts an active stream and is a no-op while idle. `clearMessages` clears only the local message buffer and does not delete server-side history.

### Reference Actions

`discussRef` opens a focused Guide conversation for a specific `ChatRef`. It is a no-op in Mingo mode because the agent backend does not provide entity-ID-filtered retrieval.

`displayRef` is optional rather than a no-op. Guide mode can dispatch a display slash command through its registry, while an adapter without a display path omits the function. Consumers use presence to choose a working fallback instead of rendering a dead display action.

## Dialog Management

The dialog-management portion supports both local and backend-backed histories. Guide may use local storage, while Mingo generally uses paginated records from the OpenFrame backend.

### Dialog Identity And Selection

- `dialogs` contains the available records.
- `activeDialogId` identifies the selected dialog, or is null for draft state.
- `activeDialog` contains the resolved record for the open dialog, even when it is not present in the loaded list pages.
- `selectDialog` switches to an existing dialog or returns to draft state with null.
- `startNewDialog` creates a dialog where supported and returns its ID, or null when creation is unavailable.
- `dialogError` explains why the active dialog or its history could not be read.

A linked, archived, deleted, or not-yet-loaded conversation can be active without appearing in `dialogs`. The host must keep `activeDialog` consistent with `activeDialogId`; a record for another dialog is ignored by consumers. An archived active record makes the thread read-only until restored.

### Dialog Actions And Failure Semantics

The mutation methods intentionally have different error contracts:

- `deleteDialog` rejects when the backend operation fails. Callers must await or catch it so a confirmation UI can remain open and retry.
- `archiveDialog` also rejects on failure and keeps the row visible when the write does not land.
- `renameDialog` always resolves. It optimistically changes the title, rolls back on failure, and logs the error because callers commonly invoke it without awaiting.
- `reloadHistory` re-reads the active dialog through the same path used for the initial load.
- `isCompacting` locks the composer while context compaction is still running.

### Dialog Lists, Search, And Archive Capabilities

`dialogCapabilities` is the signal that a panel owns a conversation list. Its presence gates the history rail, stacked list, archive page, header search, and rename/archive menus. Individual fields then gate individual affordances:

- `canRename` and `canArchive` control the corresponding menu actions.
- `fetchArchivedDialogs` enables archive-page pagination.
- `unarchiveDialog` enables restoration.
- `searchQuery` and `onSearchChange` connect host-owned search state to the header and rail.
- `onCopyLink` delegates URL creation and clipboard behavior to the host.
- `compactDialog` starts host-owned context compaction.
- `emptyListSkipsToCompose` controls whether an unsearched empty list should land directly on the composer.

This capability model keeps policy in the host and presentation in the chat UI. The list never performs its own filtering when a host owns search or scope state.

## Pagination And Ownership Scope

`FetchDialogsParams` carries an optional cursor, page limit, search term, and ownership scope. The adapter owns cursor progression; the host only resolves the request against its backend. The `search` key should be omitted when no server-side search is active rather than supplied as an undefined property.

`FetchDialogsResult.dialogs` contains the page and `nextCursor` continues pagination. A null cursor means there are no more pages. The adapter exposes this through `hasMoreDialogs` and `loadMoreDialogs`, where the latter is a no-op when there is no next page.

Message history uses the analogous `hasMoreMessages` and `loadMoreMessages` pair. Dialog-list loading and message-history loading are separate concerns, represented by `isDialogsLoading` and `isMessagesLoading`.

`dialogScope` is either `my` or `all`. It is optional because some adapters have no ownership model. When present, `setDialogScope` changes the host-owned filter; the state must already contain dialogs matching the selected scope.

```mermaid
sequenceDiagram
    participant User as "User"
    participant List as "Dialog List"
    participant State as "Unified Chat State"
    participant Host as "Host Fetch Callback"
    participant Backend as "Dialog Backend"
    User->>List: "Scroll to the end"
    List->>State: "loadMoreDialogs()"
    State->>Host: "fetchDialogs(cursor, limit, search, scope)"
    Host->>Backend: "Resolve page request"
    Backend-->>Host: "dialogs and nextCursor"
    Host-->>State: "FetchDialogsResult"
    State-->>List: "Append page and update hasMoreDialogs"
```

## Usage And Token Telemetry

### Per-Turn Guide Telemetry

The following fields describe the current Guide/SSE turn and are null in Mingo mode:

- `currentProvider` identifies the provider family used for model presentation.
- `currentModelLabel` is the display name of the active model.
- `currentContextWindowMaxTokens` is the model context-window limit.
- `currentInputTokens` is the input count received from usage chunks.
- `currentOutputTokens` becomes available after the stream ends.
- `currentContextTokens` represents current context occupancy when supplied.
- `currentCacheHitRatePct` is calculated from cached reads over total input.
- `currentUsageBreakdown` contains sub-call usage for the Haiku rewriter, classifier, summarizer, and routed answer.

`UnifiedUsageBreakdown` remains null until the SSE finish chunk arrives. Consumers should therefore treat it as progressively hydrated telemetry rather than a guaranteed value during streaming.

### Per-Dialog Mingo Telemetry

`dialogTokenUsage` is cumulative state for the active Mingo dialog. It includes input, output, and total token sizes, optional context size, an optional backend chat type, and the cache split inherited from `TokenUsageCacheSplit`.

This value is distinct from per-turn fields. It can be hydrated when a dialog is opened and updated by live token-usage events, while Guide per-turn fields are driven by SSE usage chunks. The backend-provided total should be trusted even if it is not exactly the arithmetic sum of input and output, because cache reads may be counted separately.

`usagePanel` optionally supplies the detailed panel opened by the composer's token counter. Its presence is primarily a Mingo capability; absence leaves the counter as ordinary text.

## Connection And Loading State

`connectionState` has three values:

- `connected`: the transport is usable. Guide commonly remains in this state outside an active request.
- `connecting`: the transport is establishing or restoring its live connection.
- `disconnected`: the transport cannot currently maintain the live connection.

Mingo uses this state for reconnect UI because NATS has a persistent connection to monitor. Guide generally does not use it to model an SSE socket because its request-response lifecycle is represented by `isLoading` and `streamingPhase`.

The following state signals should not be conflated:

- `isLoading` locks the composer for an active turn.
- `isCompacting` locks the composer for context compaction.
- `isHydratingHistory` describes transcript reconstruction where supported.
- `isDialogsLoading` describes initial or active dialog-list loading.
- `isMessagesLoading` describes active-dialog history loading.
- `dialogsError` means the initial dialog-list request failed, not that the list is genuinely empty.

## Typical Consumer Flow

```mermaid
flowchart TD
    Open["Open Chat Panel"] --> Inspect["Inspect UnifiedChatState"]
    Inspect --> HasList{"dialogCapabilities present?"}
    HasList -->|"Yes"| ListView["Render Dialog List And Capabilities"]
    HasList -->|"No"| ThreadView["Render Single Thread"]
    ListView --> Choose["Select Or Create Dialog"]
    ThreadView --> Compose["Compose Message"]
    Choose --> Compose
    Compose --> Send["sendMessage(text, options)"]
    Send --> Thinking["streamingPhase = thinking"]
    Thinking --> Stream["streamingPhase = streaming"]
    Stream --> Finish["Update messages and telemetry"]
    Finish --> Idle["streamingPhase = idle"]
```

A consumer should render from state and invoke the exposed operations. It should not infer whether the active implementation is SSE or NATS from nullability alone, issue backend requests directly, or implement its own dialog pagination.

## Invariants For Implementers

Adapters implementing `UnifiedChatState` should preserve these invariants:

- Return the same semantic shape for both transports, including safe empty defaults for unsupported dialog operations.
- Keep capability presence meaningful. Omit unsupported optional callbacks instead of exposing no-op UI actions that appear usable.
- Keep `actions` referentially stable when its behavior has not changed.
- Keep `activeDialog` keyed to `activeDialogId` and update its archived status after restore.
- Set `nextCursor` to null when no further dialog page exists.
- Reject destructive dialog mutations when the backend write fails, but keep rename failure non-throwing with rollback.
- Preserve the distinction between cumulative dialog usage and current-turn usage.
- Report `streamingPhase` consistently across transports even when chunk boundaries differ.
- Treat unsupported Guide or Mingo operations as documented no-ops only where the contract explicitly allows them.

## Extension Guidance

`UnifiedSendMessageOptions` should gain a field only when both transports can honor it. Transport-specific options belong inside the adapter. New state fields should likewise express a consumer-visible capability or stable cross-transport concept rather than expose backend implementation details.

When adding a nullable field, document which mode populates it, when it becomes available, and what null means. When adding an optional callback, document whether absence means unsupported, unavailable for the current dialog, or intentionally disabled by host policy. This preserves the contract's capability-driven behavior and prevents consumers from branching on transport names.

## Summary

Unified Chat State is the boundary between OpenFrame chat presentation and conversation transport. It unifies message rendering, turn lifecycle, dialog history, capability negotiation, attachment handling, pagination, token telemetry, and connection health. Guide/SSE and Mingo/NATS can evolve independently behind this boundary while consumers continue to operate against one predictable state contract.
