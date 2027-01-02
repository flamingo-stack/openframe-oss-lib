# Chat Types

## Purpose

The Chat Types module is the shared TypeScript contract for OpenFrame chat experiences in `openframe-frontend-core`. It defines the data exchanged between chat transports, message decoders, dialog-management engines, React components, entity cards, and host applications.

The module is intentionally transport-neutral at its public surface. A consumer can render the same chat shell whether messages arrive through server-sent events or NATS, while transport adapters retain their protocol-specific implementation details.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` npm package. The repository graph records published version `0.0.108`.

## Architecture Overview

Chat Types is organized around a small set of contracts:

- **Domain vocabulary** describes chat modes, authors, owners, assistants, approvals, and connection states.
- **Network contracts** describe chunks, NATS topics, WebSocket messages, pagination, retries, and network responses.
- **Message contracts** describe persisted message parts, live tool events, approvals, escalations, ticket events, email, token usage, and historical rows.
- **Transport and processing contracts** describe catch-up, subscriptions, buffering, stream state, and the unified chat engine.
- **UI contracts** describe component props, imperative refs, composer behavior, attachment handling, context selection, and dialog lists.
- **Entity contracts** provide stable card payloads for data-room documents, GitHub activity, HubSpot tickets, investor updates, onboarding guides, programs, roadmap items, and Slack messages.

```mermaid
flowchart TD
    Host["Host Application"] --> Engine["Unified Chat Engine"]
    Engine --> Transport["SSE or NATS Transport"]
    Transport --> Network["Network Types"]
    Network --> Processing["Chunk Processing and Buffering"]
    Processing --> Messages["Message and Protocol Types"]
    Messages --> UI["Chat Components and Composer"]
    Messages --> Entities["Entity Card Types"]
    UI --> Host
```

## Module Boundaries

The source files under `src/components/chat/types` divide responsibility as follows:

| Source file | Contract area | Main responsibility |
| --- | --- | --- |
| `chat.types.ts` | Chat vocabulary | Constants and unions for chat type, owner, role, author, assistant, approval, and connection state. |
| `api.types.ts` | API and subscriptions | Dialog APIs, approval and settings APIs, chunk catch-up, NATS subscriptions, and JetStream recovery. |
| `network.types.ts` | Transport wire data | NATS topics, network configuration, chunks, WebSocket messages, fetch callbacks, and response envelopes. |
| `message.types.ts` | Message data | Live and persisted message-part payloads, tool execution, approvals, escalations, ticket events, and token usage. |
| `processing.types.ts` | Processing lifecycle | Stream processors, buffers, stream state, and message-processing options. |
| `unified-chat-state.types.ts` | Public engine contract | The common state and operations exposed by SSE and NATS chat implementations. |
| `component.types.ts` | React component contracts | Props and refs for headers, message lists, inputs, indicators, approvals, models, dialogs, commands, and attachments. |
| `context-item.types.ts` | Context picker | Host-provided entity types, selected records, picker rendering, and mention support. |
| `entities/*.ts` | Card payloads | Typed projections consumed by chat entity cards and related API reads. |

## Core Vocabulary

### Chat Modes and Participants

`CHAT_TYPE` exposes `CLIENT_CHAT` and `ADMIN_AI_CHAT`, represented by the `ChatType` union. These values select the chat stream or API history being handled.

`OWNER_TYPE` distinguishes `CLIENT`, `ADMIN`, `ASSISTANT`, `EMAIL`, and `SYSTEM` owners. `MessageOwner` can additionally identify a machine, user, assistant model and provider, or an email address. `MESSAGE_ROLE` provides the standard `user`, `assistant`, and `system` roles.

`ASSISTANT_TYPE` identifies Fae and Mingo. `AUTHOR_TYPE` distinguishes user, admin, Fae, Mingo, and system authors. Component props use these values to decide alignment, names, avatars, and whether a turn belongs to the viewer.

`QuickAction` is the minimal `{ id, text }` shape used for prompt chips and other immediate actions.

### Approvals and Connections

Approval constants define `pending`, `approved`, `rejected`, and `cancelled` states. `ChatApprovalPartStatus` extends those values with `approving`, `failed`, and `unknown` so a rendered tool part can represent an incomplete or refused outcome without incorrectly displaying success.

`APPROVAL_BLOCK_VARIANT` separates the viewer from the assistant identity:

- `admin` may show command previews, arguments, results, and tool details.
- `client` shows the safe end-user presentation and must not expose raw commands or scripts.

`CONNECTION_STATUS` describes UI-level connection states, while `NatsConnectionStatus` supplies the equivalent network vocabulary. `ConnectionIndicatorProps` consumes the UI form.

## API and Subscription Contracts

### Request and Response Shapes

The API types cover:

- `ChatAPIRequest` and `ChatAPIResponse` for sending a message to a dialog.
- `DialogCreateRequest` and `DialogCreateResponse` for creating a conversation.
- `DialogListRequest` and `DialogListResponse` for ordered, paginated dialog history.
- `ApprovalRequest` and `ApprovalResponse` for approving or rejecting a request.
- `ChatSettings`, `UpdateSettingsRequest`, and `UpdateSettingsResponse` for assistant presentation and notification preferences.

These shapes keep request fields narrow and serializable. Optional metadata is represented as `Record<string, unknown>` so a host can add deployment-specific context without coupling the library to one backend schema.

### Chunk Catch-Up

`UseChunkCatchupOptions` describes history recovery after a reconnect. The caller supplies a dialog id, a chunk callback, optional chat types, and optionally a custom `fetchChunks` implementation. `UseChunkCatchupReturn` exposes:

- `catchUpChunks` to fetch from an optional sequence boundary.
- `processChunk` to de-duplicate and apply a chunk.
- `resetChunkTracking` and `resetAndCatchUp` for recovery.
- Initial buffering controls and a getter for the processed count.

### NATS Subscription

`UseNatsDialogSubscriptionOptions` configures a live NATS WebSocket subscription. It supports topic selection, lifecycle callbacks, authentication refresh through `onBeforeReconnect`, client credentials, and exponential retry tuning.

`UseNatsDialogSubscriptionReturn` reports connection and subscription state plus a reconnect counter. The counter is a signal that the caller may need to reconcile live data with persisted history.

### JetStream Subscription

`UseJetStreamDialogSubscriptionOptions` adds ordered replay to the NATS contract. `streamName`, `topic`, and `optStartSeq` define the replay point. `onReplayComplete` identifies the first backlog completion, while `onCatchUpStart` identifies later recovery. `resyncSignal` lets an embedding host explicitly report that a tail may have missed messages.

`UseJetStreamDialogSubscriptionReturn` distinguishes:

- `reconnectionCount`: the live tail was rebuilt or may have skipped messages.
- `caughtUpCount`: replay has completed and persisted history can safely be refetched.
- `currentStreamSeq`: the highest observed JetStream sequence.

This distinction prevents a history fetch from racing ahead of replay and rendering duplicate turns.

## Network and Stream Processing

### Network Types

`NatsMessageType` supports `message` and `admin-message`. `ChunkData` is the intentionally extensible wire shape for text, tools, approvals, model metadata, errors, and arbitrary backend additions. Its optional `sequenceId` supports API catch-up; `streamSeq` supports JetStream ordering.

`BufferedChunk` pairs a chunk with its NATS message type. `WebSocketMessage` and `WebSocketConfig` describe generic WebSocket integrations. `FetchChunksFunction` standardizes history retrieval. `NetworkResponse`, `PaginatedResponse`, and `NetworkError` provide common response and failure envelopes.

`NETWORK_CONFIG` centralizes connection timing, ping behavior, pagination limits, and retry backoff. The defaults include a 10-second connect timeout, 30-second ping interval, 1-second initial retry delay, 30-second maximum retry delay, and multiplier of 2.

### Processing Contracts

`MessageProcessingOptions` supplies assistant identity, avatar, chat filtering, and known approval or escalation states when processing history. The state maps allow live outcomes to win when the corresponding historical row is not in the fetched page.

`StreamProcessor` defines start, stop, pause, resume, reset, and state inspection operations. `StreamState` records activity, pause status, processed-message counts, buffered chunks, the last processing time, and timestamped errors.

`BufferManager` provides add, flush, clear, size, and fullness operations. `BufferOptions` allows bounded buffers, timed flushes, flush callbacks, and overflow reporting.

```mermaid
sequenceDiagram
    participant Host
    participant Subscription
    participant Catchup
    participant Processor
    participant History

    Host->>Subscription: Start live tail
    Subscription-->>Processor: Deliver chunk
    Processor-->>Host: Update message state
    Subscription-->>Host: Disconnect signal
    Host->>Catchup: Reset and catch up
    Catchup->>History: Fetch from last sequence
    History-->>Catchup: Return missed chunks
    Catchup->>Processor: Process de-duplicated chunks
    Processor-->>Host: Caught-up conversation
```

## Message Model

### Message Parts

`MessageDataBase` anchors the discriminated `MessageData` union. The union includes:

- `TEXT`, `THINKING`, `SYSTEM`, and `DIRECT_MESSAGE` for visible or transient text.
- `ASK` for clarification cards and exact-label responses.
- `ATTACHMENTS` and `RECORD_CARDS` for opaque or card-oriented payloads.
- `EXECUTING_TOOL` and `EXECUTED_TOOL` for tool lifecycle events.
- `APPROVAL_REQUEST` and `APPROVAL_RESULT` for approval workflows.
- `ESCALATION_OFFER` and `TICKET_ESCALATED` for handoff offers and completed escalation.
- `TICKET_FILES_ADDED` and `TICKET_EVENT` for ticket lifecycle receipts.
- `ERROR` and `AI_METADATA` for failure and model identity.
- `CONTEXT_COMPACTION_START` and `CONTEXT_COMPACTION_END` for memory compaction.
- `EMAIL` for inbound and outbound email envelopes.

`HistoricalMessage` wraps persisted parts with identifiers, dialog and chat metadata, timestamps, owners, stream coverage, attachments, applied Mingo rules, and session notes.

### Tool Execution and Approval

`ToolExecutionData` is the normalized render shape for a running or completed tool. It carries the integrated tool, function, human-readable title and explanation, policy review, parameters, result, success state, status label, request id, and timing.

`PolicyReviewData` records the source, decision, approval levels, operation codes, matched guardrail rules, and reason. The vocabulary remains open so newer backend decisions do not disappear during decoding.

`PendingToolCallData`, `ApprovalBatchData`, and `ApprovalBatchExecutionState` model multi-tool approvals. A batch can contain several calls and independently track queued, executing, completed, refused, or unknown outcomes. `ChatApprovalOptions` supports one-time approval, session or always scopes, edited tool inputs, and confirmation names.

`ChatMessageActions` is the render-time callback surface for approving, rejecting, resolving escalations, choosing suggestions, continuing playbooks, and selecting ask-card options. Message parts stay data-only and therefore remain safe to persist and replay.

### Escalations, Tickets, Email, and Usage

`EscalationOfferData` is a pending offer. `TicketEscalatedData` is the separate handoff receipt, with an open reason vocabulary for forward compatibility. `TicketEventData` represents lifecycle events such as resolved and reopened, while preserving unknown event kinds.

`EmailAddressData` and `EmailMessageData` model sender, recipients, subject, quoted text, delivery state, and automatic-message status. `DirectMessageData` is explicitly realtime-only and does not contribute content during history reload.

`TokenUsageData` reports input, output, total, and context sizes. `TokenUsageCacheSplit` optionally explains uncached input, cache reads, cache writes, and the compaction threshold.

## Unified Chat Engine Contract

`UnifiedChatState` is the central abstraction for consumers. Both SSE and NATS adapters satisfy this shape, so components do not branch on the active transport.

### Thread and Turn State

The contract exposes messages, stable render actions, optional approval-tier filtering, loading state, streaming phase, the message currently being written, and optional history hydration state. `sendMessage` accepts shared options such as hidden context turns, image attachments, entity context, OpenFrame file attachments, playbooks, send-failure reporting, and explicit open-dialog routing.

`stopMessage`, `clearMessages`, `discussRef`, and optional `displayRef` provide turn controls and entity-scoped retrieval actions. `ChatConnectionState` gives the shell a transport-neutral `connected`, `connecting`, or `disconnected` state. `StreamingPhase` standardizes `idle`, `thinking`, and `streaming`.

### Model and Usage Telemetry

The state exposes provider and model labels, context limits, current-turn input and output tokens, context occupancy, cache-hit rate, and a cross-call `UnifiedUsageBreakdown`. These values may be null for NATS-agent chats because the agent transport does not expose the same per-turn telemetry as SSE.

`DialogTokenUsage` separately represents cumulative usage for an active agent dialog. It must not be confused with current-turn usage.

### Dialog Management

`DialogItem` is the shared row model for conversation history. It supports titles, previews, timestamps, unread counts, owners, archive state, pending title generation, and attachment counts.

`FetchDialogsParams` and `FetchDialogsResult` define cursor-based host callbacks. `ChatDialogCapabilities` gates optional features such as rename, archive, restore, search, copy-link, memory compaction, and empty-list behavior. `EMPTY_DIALOG_CAPABILITIES` is a frozen singleton for stable memo dependencies.

The state then exposes dialog selection and creation, active-dialog resolution, deletion, rename and archive operations, loading and error signals, pagination, ownership scope, history reload, and message pagination. Capability presence—not transport identity—controls whether a UI affordance is rendered.

## Component Contracts

### Shell, Header, and Message List

`ChatContainerProps` provides a standard div container. `ChatHeaderProps` supports identity, avatar or icon, settings, new-chat, close and back actions, connection status, server URL, ticket metadata, header actions, organization branding, loading skeletons, full-width layout, and bare-card presentation.

`ChatMessageEnhancedProps` renders one `ChatMessage`'s ordered parts. It carries role, author identity, assistant identity, timestamps, typing and interruption state, actions, approval presentation, context chips, record-chip and entity-card host renderers, markdown link routing, attachments, ticket-file receipts, and playbook metadata.

`ChatMessageListProps` adds thread-level behavior: loading skeletons, typing state, writing-message targeting, smooth or automatic scrolling, passive replay pinning, overscroll containment, full-width content, fade-end presentation, infinite history loading, per-message render extensions, and forwarding of rendering callbacks. `ChatMessageListRef` supplies imperative scroll and position controls.

### Composer and Input

`ChatInputProps` defines text submission, stop behavior, disabled and awaiting-response states, layout, slash commands, empty sends, mentions, Escape handling, value change notifications, preview text, attachment support, and message length limits.

`ChatInputRef` supports focus, blur, clear, value access, imperative submission, cursor placement, mention-trigger removal, and mention commitment. `MentionMeta` supplies the display label and optional icon for an inline context chip.

`SlashCommandSummary`, `SlashCommandSummaryAction`, and `SlashCommandsProp` make command discovery host-driven. The server supplies command metadata and action labels; the host decides how `browse`, `search`, `find`, and `display` mutate the input.

`OpenFrameComposerAttachments` and `OpenFrameChatAttachments` keep file ownership in the host while the library renders the tray, counters, previews, send gate, and message attachments. The interfaces cover staging, removal, send extraction, failure restoration, conversation reset, and signed preview resolution.

### Indicators, Cards, and Model Presentation

The remaining component contracts cover connection and typing indicators, tool execution, errors, context compaction, thinking, ask cards, model display, model menus, usage breakdowns, dialog rows, sidebars, and list-item loading states.

`ToolExecutionDisplayProps` deliberately separates `assistantType` from the viewer `variant`: a Fae dialog can still be rendered in an admin surface. `AskDisplayProps` requires selected labels to be sent verbatim so backend classification remains deterministic.

## Context Picker Contracts

The context picker is inert unless a host supplies `ChatContextPickerConfig`. The library owns the picker shell, navigation, search field, loading and error chrome, selection cap, and chips. The host owns entity data.

- `ChatContextEntityType` defines a selectable entity category and optional backend record marker.
- `ChatContextItem` defines a selected record with type, stable id, label, and optional description.
- `PickedRecord` combines a playbook option with an optional context item.
- `ContextItemsRenderArgs` supplies the active type, debounced query, selected keys, toggle callback, limit state, and optional page size.
- `ChatContextPickerConfig` supplies ordered entity types, the host item renderer, a maximum selection count, and optional file upload behavior.

This boundary lets the same picker operate across Guide and Mingo modes without embedding entity-specific fetching or iconography in the library.

## Entity Card Types

Entity files define stable, minimal projections for chat cards. They are not database access layers; server-side visibility, hydration, and transforms remain host responsibilities.

| Entity type | Main contracts | Card-oriented data |
| --- | --- | --- |
| Data-room documents | `DataRoomDocCardItem` | Identity, title, path, preview, resolved URL, and source repository label. |
| GitHub activity | `GitHubActivityItem`, `GitHubActivityKind`, `PrReviewState` | Commit, pull request, or review identity, repository, timestamp, URL, and review state. |
| HubSpot tickets | `HubspotTicketItem` | Subject, preview, status, status label, priority, customer identity, timestamp, and permission-scoped URL. |
| Investor updates | `InvestorUpdate`, `MetricEntry`, `HighlightEntry`, `InvestorUpdateHighlights` | Reporting content, media, metrics, visibility, author, SEO data, and highlights. |
| Onboarding guides | `OnboardingGuide`, `OnboardingGuideFilters`, `OnboardingGuideListResponse`, `OnboardingGuideSectionSummary` | Ordered guide content, media, platform associations, tags, authors, workflow state, and related guides. |
| Programs | `BaseProgramItem`, `EventItem`, `PodcastItem`, `WebinarItem` | Common program presentation plus source-specific event, podcast, and webinar fields. |
| Roadmap | `RoadmapItem`, `RoadmapStaleness` | Status, votes, target version, ownership, screenshots, ClickUp identity, and freshness. |
| Slack | `SlackMessageItem` | Sanitized message title and preview, channel, timestamp, and permalink. |

### Investor Update Formatting

`formatInvestorUpdatePeriod` is the only executable helper in the entity type set. It formats UTC-pinned period endpoints as a short or long month-year range and uses `?` for an unreadable or missing endpoint. It has no database or state dependency.

### Generic Program Configuration

The program contracts provide a reusable abstraction over events, podcasts, and webinars. `ProgramConfig<T>` binds labels, date field, table, API endpoint, icons, external-link text, detail route, sorting, navigation, and card capabilities to a `BaseProgramItem` subtype.

`ProgramListResponse<T>`, `ProgramItemResponse<T>`, and `ProgramMedia` standardize list, detail, and media responses. `ProgramFilter` supports upcoming, past, or all records with pagination and search; `AdminProgramFilter` adds deletion, sorting, and administrative visibility.

## Data Flow and Integration Rules

```mermaid
flowchart LR
    User["User Input"] --> Composer["Chat Input and Context Picker"]
    Composer --> Send["UnifiedSendMessageOptions"]
    Send --> Adapter["SSE or NATS Adapter"]
    Adapter --> Backend["Chat Backend"]
    Backend --> Live["Live Chunks"]
    Live --> Decode["Decode and Normalize"]
    Decode --> Parts["Message Parts"]
    Parts --> Thread["Message List"]
    Backend --> History["Persisted History"]
    History --> Merge["History and Live Merge"]
    Merge --> Thread
    Parts --> Cards["Entity and Tool Cards"]
```

The following rules are important for implementers:

1. Keep message parts data-only. Put callbacks in `ChatMessageActions` or component props.
2. Treat sequence numbers and JetStream stream sequences as recovery metadata, not display content.
3. Refetch persisted history after `caughtUpCount`, not merely after `reconnectionCount`.
4. Treat unknown backend event and policy values as renderable open strings where the types permit them.
5. Keep host-specific entity fetching and routing behind render callbacks and picker configuration.
6. Use `approvalVariant` to protect end-client surfaces; do not infer viewer permissions from assistant identity.
7. Preserve exact ask-option and command-action labels when sending user selections.
8. Keep SSE-only telemetry nullable and do not manufacture values for NATS-agent conversations.

## Extension Guidance

When adding a new message kind, update the discriminated message-data union, the corresponding live chunk normalization, the persisted history shape, and the renderer contract together. When adding a new entity card, define the smallest wire projection the card needs and keep authorization, filtering, and database transforms in the host service.

When changing a public interface, check both published consumers: the OpenFrame OSS Frontend consumes the frontend package, and OpenFrame OSS Tenant consumes related OpenFrame libraries. Prefer additive optional fields, preserve literal wire values, and document whether a field is transport-specific, viewer-specific, or host-owned.

## Source Files

The contracts documented here are defined in the following verified repository files:

- [`chat.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/chat.types.ts)
- [`api.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/api.types.ts)
- [`network.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/network.types.ts)
- [`message.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/message.types.ts)
- [`processing.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/processing.types.ts)
- [`unified-chat-state.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/unified-chat-state.types.ts)
- [`component.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/component.types.ts)
- [`context-item.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/context-item.types.ts)
