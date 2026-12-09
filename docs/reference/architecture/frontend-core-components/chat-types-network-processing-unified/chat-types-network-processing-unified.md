# Chat Types Network Processing Unified

The Chat Types Network Processing Unified module is the transport-neutral type layer for OpenFrame chat. It connects network-delivery contracts, stream-processing contracts, and the unified state returned to chat consumers. The module is implemented in the `openframe-frontend-core` frontend library and supports both Guide mode over server-sent events (SSE) and Mingo mode over NATS.

It contains no connection manager, decoder, buffer implementation, or React hook. Instead, it defines the stable contracts that those implementations exchange: streamed chunks, network envelopes, processing lifecycle, dialog management, message operations, token telemetry, and connection state.

## Module Scope

The module is composed of three source files:

| Area | Source file | Responsibility |
| --- | --- | --- |
| Network | `openframe-frontend-core/src/components/chat/types/network.types.ts` | NATS, WebSocket, chunk, retrieval, response, and error contracts. |
| Processing | `openframe-frontend-core/src/components/chat/types/processing.types.ts` | Stream lifecycle, buffering, processing options, and observable processing state. |
| Unified Chat State | `openframe-frontend-core/src/components/chat/types/unified-chat-state.types.ts` | The common adapter contract consumed by chat panels and embedders. |

Detailed references are available in [Network](network.md), [Processing](processing.md), and [Unified Chat State](unified_chat_state.md).

## Architectural Role

The module sits between transport adapters and presentation-level chat components. Network adapters deliver or retrieve `ChunkData`; processing implementations buffer and transform those chunks; SSE and NATS adapters expose their results through `UnifiedChatState`.

```mermaid
flowchart LR
    Guide["Guide SSE Adapter"] --> Network["Network Contracts"]
    Mingo["Mingo NATS Adapter"] --> Network
    Network --> Chunks["ChunkData"]
    Chunks --> Processing["Processing Contracts"]
    Processing --> Messages["Processed Chat Messages"]
    Guide --> Unified["UnifiedChatState"]
    Mingo --> Unified
    Messages --> Unified
    Unified --> Shell["Chat Shell And Embedders"]
```

The central design rule is that consumers depend on capability presence and the unified state shape, not on the active transport. This keeps transport-specific branching inside adapters and makes the same chat UI usable with different backends.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Transport as "SSE or NATS Transport"
    participant Network as "Network Types"
    participant Buffer as "Buffer Manager"
    participant Processor as "Stream Processor"
    participant Adapter as "Chat Adapter"
    participant UI as "Chat Consumer"

    Transport->>Network: Receive or retrieve wire data
    Network-->>Buffer: Provide ChunkData
    Buffer-->>Processor: Flush ordered chunks
    Processor->>Processor: Apply filtering and status precedence
    Processor-->>Adapter: Produce message and stream state
    Adapter-->>UI: Return UnifiedChatState updates
    UI->>Adapter: Invoke send, stop, dialog, or pagination operation
```

A historical retrieval path can use `FetchChunksFunction` with a dialog ID, chat type, and optional sequence position. This supports gap recovery and transcript hydration without coupling consumers to a particular network protocol.

## Network Contracts

The Network area defines the wire-facing vocabulary. Its key responsibilities are:

- Classifying NATS messages as normal or administrative traffic.
- Modeling connection sources and lifecycle statuses.
- Publishing shared timeout, retry, ping, polling, and message-limit defaults through `NETWORK_CONFIG`.
- Representing text, tool, approval, model, provider, and opaque backend data in `ChunkData`.
- Preserving message type with `BufferedChunk` while data waits for processing.
- Describing WebSocket configuration and message envelopes.
- Standardizing generic and paginated responses with `NetworkResponse` and `PaginatedResponse`.
- Providing structured diagnostics through `NetworkError`.

`ChunkData.type` is the discriminator. Its optional fields allow different chunk kinds to share one extensible envelope, while the index signature permits backend-specific fields that decoders can validate explicitly. `streamSeq` should be used for JetStream delivery position; the deprecated `streamState` field should not be used for new state logic.

See the detailed [Network](network.md) documentation for configuration values, chunk field groups, response semantics, and transport flows.

## Processing Contracts

The Processing area separates stream policy from execution. `MessageProcessingOptions` carries assistant presentation, chat-type filtering, and client-known approval or escalation states. The latter maps have precedence when live terminal updates arrive before their persisted rows or when the relevant rows are outside the currently fetched page.

`BufferManager` defines the minimal queue-like operations required by a processor: add, flush, clear, size, empty, and full. `BufferOptions` adds optional capacity, interval, flush, and overflow behavior. The concrete implementation decides whether it uses an array, queue, ring buffer, timer, or event-driven strategy.

`StreamProcessor` defines the lifecycle operations `start`, `stop`, `pause`, `resume`, `reset`, and `getState`. `StreamState` exposes active and paused status, processed-message counts, buffered-chunk counts, the latest processing time, and timestamped errors.

See the detailed [Processing](processing.md) documentation for lifecycle expectations, buffering invariants, approval-state precedence, and integration guidance.

## Unified Chat State

`UnifiedChatState` is the public boundary between transport adapters and chat shells. Both Guide/SSE and Mingo/NATS adapters satisfy it, even though their persistence and telemetry capabilities differ.

### Common Thread Operations

The state includes:

- `messages` and stable `actions` for rendering and message controls.
- `isLoading` and `streamingPhase` for input locking and thinking or streaming indicators.
- `writingMessageId` for updates that target a non-tail message.
- `sendMessage`, `stopMessage`, and `clearMessages` for thread operations.
- `discussRef` and optional `displayRef` for reference-driven Guide actions.

`UnifiedSendMessageOptions` supports hidden context turns, Guide image attachments, selected context items, Mingo attachment IDs, and a send-failure callback. The options remain deliberately narrow so both transports can honor the public surface; transport-specific extras stay inside adapters.

### Dialog Management

The contract supports both a single-thread panel and a full conversation-list surface. `dialogCapabilities` is the primary signal that the state owns a list. Its optional callbacks gate rename, archive, restore, search, copy-link, compaction, and empty-list behavior.

Dialog state includes the active record, selected ID, list loading and error signals, cursor pagination, message-history pagination, ownership scope, and mutation operations. Failure semantics are intentional:

- `deleteDialog` and `archiveDialog` reject on backend failure so callers can keep confirmation UI open and retry.
- `renameDialog` resolves after optimistic update and rolls back on failure because common callers do not await it.
- `startNewDialog` returns an ID when supported and `null` when creation is unavailable.
- `loadMoreDialogs` and `loadMoreMessages` are no-ops when their corresponding `hasMore` flag is false.

### Mode-Specific Telemetry

Guide/SSE exposes per-turn model and usage metadata, including provider, model label, context-window capacity, input and output tokens, cache-hit rate, and `UnifiedUsageBreakdown`. These values are nullable because usage arrives progressively and is not available in Mingo mode.

Mingo/NATS exposes `dialogTokenUsage` for cumulative per-dialog input, output, total, cache-split, and optional context-window data. It can also expose `usagePanel` and persistent `connectionState`. The backend-provided total must be trusted even when cache accounting makes it differ from the arithmetic sum of input and output.

### Loading And Connection Signals

Consumers should distinguish these signals:

- `isLoading`: an active user turn is running.
- `streamingPhase`: `idle`, `thinking`, or `streaming`.
- `isCompacting`: context compaction is locking the composer.
- `isHydratingHistory`: local or server transcript reconstruction is underway.
- `isDialogsLoading`: the dialog list is loading.
- `isMessagesLoading`: active-dialog history is loading.
- `dialogsError`: the initial dialog-list request failed.
- `connectionState`: transport health is `connected`, `connecting`, or `disconnected`.

See [Unified Chat State](unified_chat_state.md) for the complete operation and field-level contract.

## Transport Comparison

| Concern | Guide mode | Mingo mode |
| --- | --- | --- |
| Transport | SSE request and response stream | NATS persistent connection |
| Dialog history | May use local storage | Backend-backed, cursor-paginated history |
| Per-turn model telemetry | Available from SSE usage chunks | Generally null |
| Cumulative dialog usage | Usually null | Available through `dialogTokenUsage` |
| Reference actions | `discussRef` and, when supported, `displayRef` | `discussRef` is a no-op and `displayRef` may be omitted |
| Connection behavior | Usually reports connected outside a turn | Reports live reconnect health |
| Image attachments | Forwarded to the Guide endpoint | Silently dropped by the adapter when unsupported |
| Conversation capabilities | Optional local dialog management | Backend dialog management and ownership scope |

The table describes the intended contract behavior, not separate consumer APIs. Chat shells should continue to inspect state fields and capability presence rather than branch on `Guide` or `Mingo` mode.

## Integration Guidance

When implementing or consuming this module:

1. Treat `ChunkData.type` as a discriminator and validate optional fields before use.
2. Preserve `NatsMessageType` when buffering so administrative traffic is not reclassified.
3. Use `NETWORK_CONFIG` instead of duplicating timeout and retry literals.
4. Treat `payload`, `toolCalls`, and unknown chunk properties as opaque until validated.
5. Use client-known approval and escalation maps to reconcile live events with paginated history.
6. Keep `StreamState` consistent with processor lifecycle transitions and record recoverable failures with timestamps.
7. Gate UI affordances on optional callback presence, especially dialog capabilities and `displayRef`.
8. Await or catch rejecting dialog mutations; do not create unhandled rejections from delete or archive operations.
9. Treat nullable telemetry as progressive data rather than as a signal that a transport failed.
10. Keep transport-specific behavior in adapters so consumers remain compatible with both SSE and NATS.

## Boundaries And Dependencies

The module does not create NATS or WebSocket connections, define subjects, parse every backend chunk kind, implement retry loops, persist dialogs, render messages, or perform authentication. Those responsibilities belong to transport adapters, processing implementations, chat engines, and host applications.

The unified state types import chat-protocol message and attachment shapes, chat references, usage-panel data, component dialog records, context items, and message actions. The network types depend on the shared chat type discriminator, while processing depends on approval and assistant domain types plus `ChunkData`. These dependencies make the module an integration boundary rather than an isolated data model.

## Published Library Context

The source is part of the `@flamingo-stack/openframe-frontend-core` package published by OpenFrame OSS Library. The repository ecosystem records version `0.0.108` for the published package. The module is therefore a public frontend contract: changes to exported types can affect downstream frontend consumers and should be treated as compatibility-sensitive.

Source files:

- [Network source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/network.types.ts)
- [Processing source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/processing.types.ts)
- [Unified Chat State source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/unified-chat-state.types.ts)
