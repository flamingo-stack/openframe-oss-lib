# Chat Utils

The Chat Utils module is the shared frontend utility layer for OpenFrame chat surfaces. It contains pure decision helpers, transport adapters, persistence boundaries, navigation primitives, history reconciliation, attachment state transitions, presentation helpers, and compatibility contracts used by Mingo, Fae, guide chat, ticket chat, and embedded chat experiences.

The module is implemented in the `openframe-frontend-core` package under `src/components/chat/utils`. Most functions are framework-independent and return data or new state rather than mutating React state. Browser-dependent utilities are isolated to navigation, icon loading, persistence, and upload boundaries.

## Purpose And Responsibilities

Chat Utils coordinates concerns that must remain identical across chat surfaces:

- Resolve record destinations, source-row actions, tab targets, and click behavior through one navigation policy.
- Preserve server-minted conversation identities without storing message history in the browser.
- Fetch, rename, archive, and restore conversation summaries through the chat API contract.
- Merge persisted history with realtime and optimistic messages without duplicate turns or message loss.
- Convert persisted historical rows into the same `ChatMessage` shape produced by live stream processing.
- Model attachment validation, upload progress, server scanning, recovery, counting, and accessible presentation.
- Keep citations, entity cards, search rows, and source chips visually and behaviorally consistent.
- Provide shared prompt, slash-command, ticket-receipt, approval, author, and scripted-stream behavior.
- Load named icons lazily while preserving server-rendered markup and stable placeholders.

## Architecture Overview

Chat Utils sits between protocol and runtime layers on one side and chat components and host applications on the other. Host applications provide runtime decisions such as URL composition, navigation, authentication, table mappings, and upload endpoints. Chat Utils supplies deterministic policy and normalized results.

```mermaid
flowchart LR
    Protocol["Chat Protocol And Wire Types"] --> Utils["Chat Utils"]
    Runtime["Chat Runtime And Host Callbacks"] --> Utils
    Utils --> Thread["Thread State And History"]
    Utils --> Navigation["Cards, Chips, And Links"]
    Utils --> Attachments["Attachment Composer"]
    Utils --> Presentation["Chat Presentation"]
    Thread --> ChatUI["Chat Components"]
    Navigation --> ChatUI
    Attachments --> ChatUI
    Presentation --> ChatUI
    Utils --> Services["SSE, GraphQL, NATS, And Upload Services"]
```

## Core Design Principles

### One Shared Rule Per Cross-Surface Concern

The module deliberately centralizes policies that otherwise tend to drift. `resolveSourceRowCTA` answers what a source row does, `navLinkTarget` combines URL resolution with tab selection, and `executeNavigation` performs navigation. Cards, citations, search results, and inline chips should not implement local variants of these rules.

### Pure State Transitions Where Possible

Attachment tray updates, history merging, citation grouping, approval display, ticket receipts, and scripted playback are expressed as pure functions. React hooks own effects, timers, subscriptions, and requests; the utility functions own the state transition itself. This separation makes edge cases testable without rendering a chat surface.

### Host-Owned Addresses And Runtime Behavior

Chat Utils does not invent application routes. A host may provide `composeContentUrl`, `navigate`, `openExternal`, `decideNewTab`, source-table mappings, or an embed content origin. When those callbacks are absent, utilities use safe fallbacks and preserve external URLs rather than guessing a host route.

### Server State Is Authoritative

Conversation IDs are server-minted, message history is server-side, attachment acceptance is checked again by the server, and historical rows are decoded through the same protocol machinery as live chunks. Client-side validation improves responsiveness but is not a security boundary.

## Utility Areas

### Navigation And Record Destinations

The navigation group contains `card-destination`, `chat-nav-resolution`, `decide-new-tab`, `execute-navigation`, `nav-anchor-props`, and `source-row-cta`.

`SourceRowInput` describes a record or document row with its source repository, document type, identifier, title, external URL, platform, and optional document-tree path. `resolveSourceRowCTA` turns that input into a `SourceRowCTA` containing:

- A source icon and accessible icon label.
- A host-composed, sanitized destination URL or `null`.
- The destination platform.
- Whether the row can be used for an Ask drill-in.
- A synthesized `ChatRef` for that drill-in.

Document rows use their sanitized tree path when appropriate. Other rows use their external URL. The host's `composeContentUrl` remains the single address rule, and `safeHref` prevents unsafe schemes from reaching the DOM.

`recordRowOf` and `resolveCardDestination` apply the same row policy to entity cards. `resolveRecordDestination` additionally computes the tab decision, so a card, source chip, citation, search result, and record anchor can agree on both destination and target.

`navLinkTarget` resolves embed-mode relative URLs against `defaultContentOrigin` and calculates whether the link opens in a new tab. `decideNewTab` applies the ordered policy:

1. Embedded content opens in a new tab unless the URL is an absolute same-origin host route.
2. An explicit `openIn` value wins in host mode.
3. The legacy `alwaysNewTab` flag is honored.
4. Different target platforms open in a new tab.
5. The origin comparison is the final fallback.

`executeNavigation` is the sole click execution primitive. It ignores empty destinations, leaves modifier and non-primary clicks to native browser behavior, opens new-tab destinations through the host or browser, and sends same-tab destinations through the host router. Same-page hash navigation is handled before router navigation so hash listeners and scroll behavior still run after a soft navigation.

```mermaid
flowchart TD
    Row["Source Or Record Row"] --> CTA["Resolve Source Row CTA"]
    CTA --> Compose["Host URL Composer"]
    Compose --> Target["Resolve Runtime Href And Tab Target"]
    Target --> Click["Execute Navigation"]
    Click -->|"Same tab"| HostRouter["Host In-App Router"]
    Click -->|"New tab"| External["Host Opener Or Browser"]
    Click -->|"Hash target"| Hash["Same-Page Hash Navigation"]
```

`isModifierClick`, `stripSameOriginToPath`, `resolveHrefForRuntime`, and `resolveExternalNavigation` handle browser details such as protocol-relative URLs, embed origins, popup-blocker constraints, and same-origin path conversion. Relative URLs in embed mode require a configured `defaultContentOrigin`; otherwise the utility warns during development and leaves the URL unchanged.

### Conversation Storage And Conversation Lists

`createChatConversationStorage` persists only the server-minted conversation ID. Message contents remain on the server and are reopened through the history endpoint. The storage adapter is namespaced by chat source and, when present, the lower-cased proxy-auth email. The namespace is recomputed on every read and write, allowing an identity change during a page lifetime to use a separate key.

`pruneStaleChatConversationStorage` removes retired key shapes and sibling identity keys for the selected source while protecting similarly prefixed sources. Browser and storage failures are non-fatal.

`ChatConversationsApi` is the wire client for conversation summaries:

| Operation | Request | Result |
| --- | --- | --- |
| Fetch | `GET <base>?status=&limit=&cursor=&search=` | Normalized dialogs and `nextCursor` |
| Rename | `PATCH <base>/<id>` with `{ title }` | No result body required |
| Archive | `PATCH <base>/<id>` with `{ archived: true }` | No result body required |
| Restore | `PATCH <base>/<id>` with `{ archived: false }` | No result body required |

The client uses `embedAuthedFetch` with its default credentials behavior, unwraps response envelopes, rejects malformed rows, converts ISO timestamps to `Date`, and surfaces server error messages through the shared error reader.

### History Processing And Reconciliation

`processHistoricalMessages` converts persisted `HistoricalMessage` rows into rendered `ChatMessage` objects. It uses the shared decoder and chunk application reducer so a reloaded answer has the same part structure as a live answer. It also reconstructs:

- Assistant turn boundaries across rows.
- Stable turn IDs based on the final row in a turn.
- Model, provider, author, avatar, and assistant metadata.
- Client, administrator, and email authorship.
- Email envelopes, attachments, context items, and standalone system rows.
- Ticket-file receipts and persisted stream sequence metadata.
- Known approval answers and escalation states supplied by the host.

`mergeHistoryWithRealtime` reconciles chronological processed history with the host's realtime store. It recognizes synthetic IDs, optimistic sends, request IDs, approval batches, ticket event sequences, user-content twins, assistant text prefixes, and per-role stream sequence coverage. The important invariant is freshness: a persisted snapshot may be behind the live stream, so a synthetic message is removed only when the snapshot proves that the corresponding turn is represented.

The merge also preserves older messages outside a paginated window, pins a richer streaming twin over partial history, removes persisted ticket-event parts from live copies, and avoids treating repeated user text as an automatic duplicate when it may represent a new send.

`flattenMessagePagesChronological` reverses newest-first pages into chronological order. `maxPersistedStreamSeq` provides the history watermark used by hosts to select replay offsets. `computeHistoryPrepend` adds older pages without disturbing visible messages and can refresh the boundary message when its parts changed.

```mermaid
sequenceDiagram
    participant History as "History Endpoint"
    participant Processor as "Historical Processor"
    participant Live as "Realtime Reducer"
    participant Merge as "History Merge"
    participant UI as "Chat UI"

    History->>Processor: Persisted rows and sequence metadata
    Processor->>Merge: Chronological ChatMessage history
    Live->>Merge: Realtime and optimistic messages
    Merge->>Merge: Compare IDs, content, request keys, and watermarks
    Merge->>UI: Ordered deduplicated thread
```

`thread-display` applies the final display-level rules. `threadForDisplay` keeps the answered copy of approval or escalation blocks, removes empty assistant bubbles, and allows a host-specific part filter. `awaitsDecision` and `awaitsOtherTier` distinguish gates answered by the current surface from gates handled by another approval tier. `withThreadAuthor` and `withEmbeddedChatAuthor` fill missing names and avatars without overwriting explicit persisted authors. `isForeignReply` defines unread replies as assistant answers or administrator messages, excluding failed assistant messages.

### Attachments

The attachment utilities form a small state machine from file selection through send:

```mermaid
stateDiagram-v2
    [*] --> Picked
    Picked --> Refused: "Client checks fail"
    Picked --> Uploading: "Accepted and queued"
    Uploading --> Uploading: "Progress update"
    Uploading --> Scanning: "Server scan starts"
    Uploading --> Ready: "Server accepts"
    Scanning --> Ready: "Server accepts"
    Scanning --> Refused: "Blocked or failed"
    Uploading --> Refused: "Upload or completion fails"
    Ready --> [*]: "Included in message"
    Refused --> [*]: "Excluded or restored"
```

`validateOpenFrameAttachments` checks file size, magic-byte type, text decoding, archive policy, per-message limits, and per-chat limits in pick order. It distinguishes empty files, disallowed types, and disallowed archives. Text files without signatures are accepted only when the extension is allowed and a bounded probe decodes as text without a NUL character.

`stageOpenFrameChecks` converts validation results into tray items and upload entries. `openFrameUploadAttachment` performs the host-provided create, PUT-with-progress, and complete calls. `OpenFrameUploadQueue` limits concurrent uploads while preserving insertion order and allows queued work to be removed or cleared.

`applyOpenFrameServerStatus` handles server states including uploading, scanning, ready, blocked, and failed. Ready state preserves a local preview and retains an earlier token estimate when the server does not repeat it. `openFrameWaitingFiles`, `overdueOpenFrameFiles`, and `countOpenFrameStatusFailure` support polling and timeout recovery.

The tray tally helpers account for attachments that the server count may not include yet. `openFrameChatTallyAt`, `openFrameChatTallySent`, and `openFrameChatTallyRestored` reconcile server counts with in-flight sends and failed-send restoration. `openFrameChatFileCount` avoids undercounting when the loaded thread contains only a partial history window.

`openframe-attachment-view` owns user-facing attachment copy and accessibility data: filename splitting, token estimates, image detection, error captions, pending notes, counters, send gating, accessible names, and ready-file selection. `summarizeOpenFrameTray` produces one complete view model for the tray, including notices, error notes, context-token warnings, and message/chat limits.

### Sources, Citations, Cards, And Visual Consistency

`splitCitedSources` separates retrieved source rows into cited and uncited groups. It preserves reader order from citations, linked records, and record cards; canonicalizes record references; expands cited collections only when an individual record of that type was not already cited; excludes collection-only and video-card rows from the source strip; and groups the result by source table.

`sourceTitleOf`, `sourceRowInputOf`, and `groupedRowLabels` normalize source titles, source repository metadata, platform ownership, and citation-number presentation. The resulting row can be passed directly to `resolveSourceRowCTA`, keeping citation behavior aligned with cards and search results.

`chatChipClass` centralizes chip tone and density. The `primary` tone makes an inline record part of sentence content, while `secondary` is suited to citation metadata. `chip`, `list-row`, and `card-row` densities share the same visual family but provide different touch targets and framing.

`CompactCardSkeleton` and `ActivityRowSkeleton` provide stable loading geometry for compact entity cards and activity rows. Their configurable slots, title widths, metadata rows, badges, trailing icons, and fixed cells prevent layout shifts while card data loads.

`card-destination` also supplies the title and destination normalization used by cards. A fetched row's `title` is preferred over `name`, and bare record IDs are not shown as human titles once a row has loaded.

### Icon Resolution And Loading

`icon-library` provides the public design-level API:

- `resolveIcon` always returns a component, using a design or brand variant and a fallback glyph.
- `findIcon` returns `null` when no design icon exists.
- `brandLogoForName` resolves a named brand logo.
- `ICON_OPTIONS` defines the curated slash-command picker values.
- `platformMarkRef` and `PlatformMark` apply the platform-mark convention and platform palette.

`icon-loading` keeps icon selection as data. Generated-set and Lucide icons are loaded by name only when needed, with shared loader tables, deduplicated requests, retry backoff after failures, stable component identity, and an empty SVG placeholder in the browser. Server-rendered SVG markup is preserved during hydration, avoiding layout movement and unnecessary redraws.

`IconRef` can name a generated-set export or Lucide icon and can carry size and multi-color mark behavior. `NamedIcon` is the data-driven boundary used by server-facing components. Unknown names fall back at the library layer where appropriate; required icon paths throw when a configured icon is mandatory.

### Prompts, Commands, Tickets, And Tool Display

`buildDiscussPrompt` creates the shared Ask Mingo sentence. It sanitizes titles, falls back to `this item` when a title is missing or is only the record ID, and can append a type-and-ID reference for transports without structured entity filtering.

`buildAutoContinuationDirective` emits the hidden post-approval user message used to prevent duplicate tool calls. It has distinct branches for ticket creation, ticket closure, and ticket updates, and always instructs the model to produce prose rather than call a tool in that turn. The directive prefix is a cross-process contract and must remain identical between client and server.

`slash-dispatch-utils` contains the portable wire subset of slash-command behavior. `parseWireCommandOverride` accepts only bounded, pattern-checked entity filters and retrieval-query overrides. It excludes system prompt addenda from client input. `sanitizeTitleForChat`, `formatSingularLookupInvocation`, `extractEntityIdFilter`, and `buildDiscussAddendum` provide safe text and structured lookup behavior for chat surfaces.

`ticket-receipt` creates the first assistant message for tickets created through supported form or dashboard sources. It preserves a stable ticket-derived message ID and formats the creator, title, and description consistently.

`tool-part-display` converts tool and progress parts into execution rows and approval-batch view models. It handles running, success, failure, unknown outcomes, refusal, approval tiers, batch-level status, per-tool arguments, policy review, and answer-in-flight state. `thread-display` then decides which approval or escalation block is visible and whether the thread waits for the current user.

### Scripted Streams

`buildStreamFrames` turns a stored message list into deterministic mock-stream frames for demos, onboarding, documentation, and preview modes. User messages appear whole, assistant turns pause in `thinking`, text is revealed while preserving whitespace, tool and approval parts appear as complete units, and the typing indicator remains active until the terminal frame. The function is deterministic for a shared message prefix, which lets a continuation resume without changing earlier frames.

## Public Component Inventory

The current module exposes the following principal contracts and helpers:

| Area | Main Contracts And Functions |
| --- | --- |
| Auto continuation | `BuildAutoContinuationOptions`, `buildAutoContinuationDirective` |
| Record destinations | `CardDestination`, `CardDestinationInput`, `RecordDestination`, `RecordLinkTarget`, `resolveCardDestination`, `resolveRecordDestination`, `recordLinkTargetOf` |
| Conversation storage | `PersistedChatConversation`, `createChatConversationStorage`, `pruneStaleChatConversationStorage` |
| Conversation API | `ChatConversationsApi`, `createChatConversationsApi` |
| Navigation | `ExternalNavResolution`, `DecideNewTabInput`, `ExecuteNavigationClickArgs`, `ExecuteNavigationImperativeArgs`, `NavClickEvent`, `NavLinkTarget`, `resolveHrefForRuntime`, `resolveExternalNavigation`, `decideNewTab`, `navLinkTarget`, `executeNavigation`, `executeNavigationImperative` |
| Sources | `CitedSources`, `SourceRowInput`, `SourceRowContext`, `SourceRowCTA`, `splitCitedSources`, `resolveSourceRowCTA` |
| History | `HistoryMergeInput`, `HistoryPrependResult`, `TwinSignals`, `ProcessHistoricalMessagesResult`, `mergeHistoryWithRealtime`, `computeHistoryPrepend`, `processHistoricalMessages` |
| Attachments | `OpenFrameTrayEntry`, `OpenFrameWaitingFile`, `OpenFrameReadyAttachment`, `OpenFrameStagedPick`, `OpenFrameUploadHandlers`, `OpenFrameUploadQueue`, `OpenFrameAttachmentCounts`, `OpenFrameTraySummary` |
| Icons | `IconOption`, `IconRef`, `MarkColors`, `resolveIcon`, `findIcon`, `iconOf`, `NamedIcon`, `PlatformMark` |
| Prompt and command helpers | `DiscussPromptRef`, `BuildDiscussPromptOptions`, `buildDiscussPrompt`, `WireCommandOverride`, `CommandOverride`, `parseWireCommandOverride`, `formatSingularLookupInvocation` |
| Display helpers | `ThreadAuthorNames`, `EmbeddedChatAuthorDefaults`, `ApprovalBatchView`, `ChatTicketReceipt`, `StreamFrame` |

## Integration Guidance

### For Host Chat Implementations

1. Provide a `ChatRuntime` with source identity and navigation callbacks.
2. Route every card, source chip, search result, citation, and markdown link through `resolveSourceRowCTA`, `navLinkTarget`, and `executeNavigation` rather than composing local URLs.
3. Persist only the server-minted conversation ID through `createChatConversationStorage`.
4. Process fetched rows with `processHistoricalMessages`, then reconcile them with live state using `mergeHistoryWithRealtime`.
5. Pass accurate history fetch timestamps and stream sequence watermarks whenever the transport exposes them.
6. Keep upload effects and React state in the host hook while using the attachment utility transitions for each state change.
7. Use the shared author and display helpers after transport-specific processing and before rendering.

### For Embedded Chat

Configure `defaultContentOrigin` for hub-owned relative destinations. Treat `hostRoute` as a host-owned relative route and pass it consistently to `navLinkTarget` and navigation execution. Provide `openExternal` when popup behavior must be controlled by the host. Do not assume a relative URL belongs to the embedder unless the host explicitly marked it as a host route.

### For New Utility Code

Prefer a pure function when a concern can be expressed as data transformation. Keep browser APIs, network requests, timers, and React subscriptions at the boundary. Reuse existing protocol predicates and canonicalizers. When adding a cross-surface rule, place it in the utility that owns that decision and make all consumers call it.

## Failure And Safety Boundaries

- Unsafe or malformed URLs resolve to no destination rather than becoming clickable.
- Missing source metadata falls back to a file icon and a non-askable row.
- Missing conversation data produces an empty normalized list, while non-success HTTP responses remain errors.
- Storage failures, blocked local storage, and unavailable browser APIs do not prevent chat rendering.
- Client attachment checks are advisory; server status can block or fail an item after upload.
- Aborted uploads report no later callbacks.
- A partial history snapshot never automatically proves that all realtime messages are persisted.
- Approval and escalation IDs are scoped carefully to avoid deduplicating a later, distinct turn.
- System prompt addenda are never accepted from the wire command override.
- Icon load failures are retried after a delay rather than on every render.

## Package And Repository Context

Chat Utils is part of the published `@flamingo-stack/openframe-frontend-core` package from the OpenFrame OSS Library. The repository publishes that package at version `0.0.108` according to the repository ecosystem facts. The library is consumed by OpenFrame frontend integrations, while the module itself depends on shared chat protocol, runtime, type, and utility contracts within the frontend core package.

The repository is maintained at [flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib). This documentation describes the `openframe-frontend-core/src/components/chat/utils` implementation represented by the supplied core components.
