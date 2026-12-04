# Chat Types Component

The Chat Types Component module defines the TypeScript contracts used by OpenFrame's chat presentation layer. It describes the props, refs, callbacks, and display models shared by chat containers, headers, message threads, composers, sidebars, attachment workflows, slash-command interactions, and status displays.

The module is intentionally declarative. It does not implement rendering, transport, persistence, or routing. Instead, it gives chat components a stable boundary between the host application, the chat protocol, and the visual components that consume those values.

Source: [`component.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/component.types.ts)

## Module Role

Chat Types Component sits at the presentation boundary of the frontend chat system. It imports domain and protocol types for messages, attachments, usage, context items, assistant identity, and tool execution, then composes them into component-facing contracts.

```mermaid
flowchart LR
    Host["Host Application"] --> Types["Chat Types Component"]
    Protocol["Chat Protocol Types"] --> Types
    Types --> Components["Chat UI Components"]
    Types --> Engine["Chat Engine And Transport"]
    Types --> Stream["Chat Stream Processing"]
    Components --> User["Chat User Experience"]
    Engine --> Components
    Stream --> Components
```

The module provides four kinds of contracts:

- **Layout contracts** for containers, headers, sidebars, message lists, and input controls.
- **Message contracts** for rendering protocol parts, approvals, tools, context, links, attachments, and interrupted streams.
- **Interaction contracts** for refs, sending, stopping, scrolling, mentions, slash commands, and model selection.
- **Display contracts** for typing, connection, thinking, compaction, model usage, clarification cards, and dialog history.

## Architecture Overview

The file is organized around the lifecycle of a chat surface rather than around a single component implementation.

```mermaid
flowchart TD
    Inputs["Chat Input And Composer"] --> Dialog["Dialog And Conversation"]
    Dialog --> Messages["Message List"]
    Messages --> Message["Enhanced Message"]
    Message --> Parts["Protocol Message Parts"]
    Message --> Cards["Entity And Record Renderers"]
    Message --> Attachments["Attachment Presentation"]
    Header["Chat Header"] --> Dialog
    Sidebar["Chat Sidebar"] --> Dialog
    Status["Connection And Progress Displays"] --> Messages
    Usage["Model And Usage Displays"] --> Header
```

### Boundary Dependencies

The contracts depend on types from adjacent chat areas:

| Dependency | Role In This Module |
| --- | --- |
| Chat protocol message types | Defines ordered message parts, roles, metadata, and ticket-file receipts. |
| Attachment profiles | Defines staged attachments, sent attachment records, and profile-specific limits. |
| Chat context types | Represents entity context attached to a user message and mention chips. |
| Chat message types | Supplies action callbacks, ask options, and tool execution data. |
| Chat identity types | Defines assistant, author, appearance, approval, and connection variants. |
| Chat reference types | Identifies records rendered as entity cards or record chips. |
| UI action and avatar types | Supports model menus, action groups, and hand-off team avatars. |
| Usage panel types | Supplies the optional token-usage panel attached to a model display. |

These are type-level dependencies. The module does not create network connections or invoke the imported services itself.

## Chat Surface Contracts

### Container And Header

`ChatContainerProps` extends the standard HTML attributes for a `div` and permits arbitrary React children. It is the basic host-shell contract for embedding a chat surface.

`ChatHeaderProps` describes the identity and controls shown above a conversation. It supports:

- User identity through `userName`, `userAvatar`, or a custom `userIcon`.
- Settings, new-chat, close, and back actions.
- Connection state and optional server information.
- Host-provided header actions.
- Ticket metadata through `ChatHeaderTicketInfo`, including lifecycle status, status name, kind, and color.
- Layout modes through `fullWidth` and `bare`.
- Loading skeletons for assistant identity and tenant branding.
- Optional MSP organization branding through `mspOrganization`.

`ticketInfo` takes precedence over the MSP organization section. This allows the same header contract to serve both a home chat and an open ticket conversation without changing the component API.

```mermaid
flowchart TD
    HeaderProps["Chat Header Props"] --> Identity["Identity Row"]
    HeaderProps --> Connection["Connection Line"]
    HeaderProps --> Ticket["Ticket Information"]
    HeaderProps --> Branding["MSP Organization Branding"]
    HeaderProps --> Actions["Header Actions"]
    Ticket -->|"takes precedence"| Branding
```

`ConnectionIndicatorProps` is deliberately small: the indicator receives only a `ConnectionStatus`. The host remains responsible for determining that status.

### Dialog History And Sidebar

`DialogItem` is the list-level representation of a conversation. It contains the stable dialog identifier and title, plus optional preview, timestamp, active state, unread count, ownership, archive state, title-generation state, and attachment count.

Ownership is represented as an optional object containing an owner identifier, display name, and avatar URL. This supports initials fallback and distinguishes the viewer's conversations from conversations owned by someone else.

`ChatSidebarProps` adds list behavior around dialog items:

- Create a new dialog.
- Select an existing dialog.
- Show loading and dialog-creation states.
- Paginate older history with `hasNextPage`, `isFetchingNextPage`, and `onLoadMore`.
- Control skeleton density through `pageSize`.

`DialogListItemProps` represents one row and can independently render a loading skeleton while retaining the row's data markers.

## Message Rendering Contracts

### Enhanced Message

`ChatMessageEnhancedProps` is the primary contract for rendering one `ChatMessage`. The required `role` and ordered `parts` preserve the protocol message structure. The remaining fields control identity, appearance, behavior, and host integration.

Important responsibilities include:

- **Speaker identity:** `name`, `assistantType`, `authorType`, `selfAuthorType`, `avatar`, and `assistantIcon`.
- **Thread consistency:** `appearance`, `nameEveryTurn`, and `approvalVariant` allow the list to establish a visual and audience context.
- **Streaming state:** `isTyping`, `progress`, and `interrupted` describe an active or incomplete turn.
- **Message actions:** `actions` supplies stable callbacks without embedding callbacks in protocol parts.
- **Context:** `contextItems`, `resolveContextIcon`, and `renderContextItem` represent manually attached entities.
- **Entity links:** `renderRecordChip` and `renderEntityCard` delegate application-specific entity rendering to the host.
- **Navigation:** `NavLinkAnchor` lets the host own routing behavior for ordinary markdown links.
- **Files:** `openframeAttachments`, `onOpenAttachment`, and `resolveAttachmentPreview` support sent OpenFrame files and images.
- **Ticket receipts:** `openframeTicketFiles` represents a ticket-file receipt as a distinct message adornment.

The host renderers are intentionally callbacks returning `ReactNode`. This keeps the library independent of application-specific entity models, fetching rules, icons, and route conventions.

```mermaid
flowchart LR
    Message["Chat Message"] --> Parts["Ordered Parts"]
    Message --> Metadata["Metadata And Progress"]
    Message --> Context["Context Items"]
    Message --> Records["Record Links"]
    Message --> Entities["Entity Cards"]
    Message --> Files["OpenFrame Attachments"]
    Parts --> Renderer["Message Renderer"]
    Metadata --> Renderer
    Context --> Renderer
    Records --> Host["Host Renderers"]
    Entities --> Host
    Files --> Renderer
    Host --> Renderer
```

### Message List

`ChatMessageListProps` coordinates a collection of messages and forwards most message-level presentation and host-rendering options to each `ChatMessageEnhanced` instance.

Its main concerns are:

1. **Loading:** `isLoading`, `pageSize`, and `fill` control the initial skeleton state.
2. **Streaming:** `isTyping`, `writingMessageId`, and `typingMessage` identify the active response.
3. **Scrolling:** `smoothScroll`, `autoScroll`, `pinBottom`, `overscrollContain`, and `fadeEnd` adapt the list to interactive panels and passive demonstrations.
4. **Layout:** `fullWidth` and the deprecated `contentClassName` control the content column.
5. **Pagination:** `hasNextPage`, `isFetchingNextPage`, and `onLoadMore` load older messages.
6. **Audience and identity:** `assistantType`, `approvalVariant`, `selfAuthorType`, `nameEveryTurn`, and `appearance` define how turns are presented.
7. **Host integration:** entity renderers, link anchors, attachment handlers, and `renderAfterMessage` add application-owned content without modifying the protocol message.

`ChatMessageListRef` exposes imperative scroll operations. `scrollToBottom` supports optional smooth scrolling, `getScrollPosition` provides measurements, and `setScrollPosition` restores a saved position.

### Display State Contracts

The following small contracts keep transient states consistent across chat surfaces:

| Type | Purpose |
| --- | --- |
| `ChatTypingIndicatorProps` | Configures typing dots, size, text, speaker name, and dot styling. |
| `ThinkingDisplayProps` | Displays a thinking label and whether it is still streaming. |
| `ContextCompactionDisplayProps` | Indicates whether context compaction started or completed. |
| `ToolExecutionDisplayProps` | Shows tool execution data with assistant identity and admin/client audience variants. |
| `AskDisplayProps` | Renders clarification cards and returns the selected label verbatim. |
| `ConnectionIndicatorProps` | Presents the current connection status. |

The `variant` on tool execution is an audience decision, not an assistant identity decision. A dashboard view of a Fae conversation therefore remains an admin view unless the host explicitly selects the client presentation.

## Composer And Input Contracts

### Chat Input

`ChatInputProps` extends textarea attributes while replacing the native submit behavior with chat-specific callbacks. It supports:

- Async or synchronous sending through `onSend`.
- Draft preservation when `onSend` returns `false` or resolves to `false`.
- Stop behavior through `onStop`.
- Sending, disabled, and technician hand-off states.
- Classic and v2 appearance modes.
- Width, row count, button label, and disabled-placeholder customization.
- Empty-text sends for attachment-only replies.
- Draft observation through `onValueChange`.
- Mention detection through `onMentionQueryChange`.
- Preview text that does not mutate the real draft.
- Character limits that refuse oversized sends without truncating input.
- Start and end adornments supplied by the surrounding composer.

The contract separates the displayed preview from the actual editor value. This permits a hover action to preview a prompt without destroying an in-progress draft.

### Input Ref And Mentions

`ChatInputRef` provides imperative operations for host-owned quick actions and mention workflows:

- Focus, blur, clear, get, and set the draft.
- Set a value and caret offset for find-style commands.
- Submit a value through the same guards as a manual send.
- Remove an active trailing mention trigger.
- Commit a typed mention as an `@type:id` token.

`MentionMeta` supplies the label and optional icon rendered in a mention chip. Multiple committed mentions can coexist in the draft.

```mermaid
sequenceDiagram
    participant User as User
    participant Input as Chat Input
    participant Host as Host Composer
    participant Picker as Context Picker
    User->>Input: Type an @ query
    Input-->>Host: onMentionQueryChange(query)
    Host->>Picker: Open picker with query
    User->>Picker: Select an entity
    Picker-->>Host: Entity and MentionMeta
    Host->>Input: commitMention(type:id, meta)
    Input-->>Host: onValueChange(updated draft)
    User->>Input: Send message
    Input-->>Host: onSend(message)
```

## Slash Command Contracts

Slash commands are modeled as server-provided summaries and host-owned actions.

`SlashCommandActionId` is the stable wire union:

- `browse` submits the command without an argument.
- `search` pre-fills a command followed by a space.
- `find` pre-fills quoted input and places the caret between the quotes.
- `display` represents direct server-side display of matched content.

`SlashCommandSummary` contains the command identifier, description, optional argument hint, source identity, human-readable label, action list, icon name, category, and optional display order. The server supplies resolved action labels so the component does not duplicate command configuration.

`SlashCommandsProp` gives the host control over command retrieval, source icon resolution, and action dispatch. The fetch callback accepts a prefix and optional abort signal, but does not accept a source parameter; source selection remains controlled by the server-side deployment boundary.

```mermaid
flowchart TD
    Draft["Draft Starts With Slash"] --> Fetch["Fetch Commands By Prefix"]
    Fetch --> Summaries["Command Summaries"]
    Summaries --> Dropdown["Autocomplete Dropdown"]
    Dropdown --> Select["Default Selection"]
    Dropdown --> Action["Declared Action"]
    Action --> HostMutation["Host Input Mutation"]
    HostMutation --> Draft
```

## OpenFrame Attachment Contracts

### Composer Attachments

`OpenFrameComposerAttachments` is an opt-in attachment surface. When absent, the composer behaves as it did without OpenFrame attachments. When present, it supplies:

- The assistant-specific attachment profile.
- Staged files in tray order.
- The count of files already sent in the chat.
- Optional remaining context tokens.
- A server refusal notice.
- Add and remove callbacks owned by the host.

The host owns validation, upload state, and item storage. The library consumes the staged representation and reports user actions back to the host.

### Chat Attachments

`OpenFrameChatAttachments` extends the composer contract with thread and send lifecycle behavior:

- Open a sent file.
- Resolve a signed preview URL for an image without a preview.
- Move staged files into a send through `onMessageSend`.
- Restore files after a failed send.
- Clear staged files when the conversation changes.

```mermaid
flowchart LR
    Pick["Pick, Drop, Or Paste"] --> Stage["Stage Attachment Items"]
    Stage --> Gate["Context And Limit Gate"]
    Gate -->|"allowed"| Send["onMessageSend"]
    Gate -->|"refused"| Notice["Display Notice"]
    Send --> Message["Sent Message Attachment IDs"]
    Message --> Thread["Attachment Tiles And Image Grid"]
    Send -->|"failure"| Restore["onMessageSendFailed"]
    Restore --> Stage
    Reset["Conversation Reset"] --> Clear["onComposerReset"]
    Clear --> Stage
```

## Model And Usage Contracts

`ModelDisplayProps` represents provider and model identity together with context usage. It supports loading skeletons, provider and model labels, context budget, used tokens, icon visibility, model selection, and usage-panel integration.

Optional usage details include:

- `ModelUsageBreakdown` for helper calls such as rewriter, classifier, and summarizer requests.
- `hitRatePct` for cache savings.
- `inputTokens` and `outputTokens` for answer-level token detail.
- `modelMenu` for provider and model selection.
- `usagePanel` for a richer usage drawer or panel.

`ModelMenu` groups actions and can disable changes while a reply streams. It can also enable a mobile drill-down presentation.

## Design Principles

### Host-Owned Application Knowledge

Entity cards, record chips, navigation, attachment signing, command routing, and context resolution remain host-owned. The library receives renderers and callbacks rather than importing application-specific services.

### Stable Protocol Boundaries

Messages remain protocol objects with ordered parts and metadata. Presentation options such as approval audience, author ownership, and appearance are supplied separately so the same message can render in different products.

### Progressive Opt-In

Features such as slash commands, OpenFrame attachments, context mentions, model menus, and usage panels are enabled by optional props. Existing consumers can omit them and retain the simpler behavior.

### Explicit Audience And Identity

Assistant identity (`assistantType`) is separate from viewer audience (`approvalVariant` or tool `variant`). Likewise, author identity is separate from the viewer's own author type. This prevents client-facing and administrator-facing presentation rules from being inferred incorrectly.

### Imperative Escape Hatches With Declarative Defaults

The primary APIs are declarative props. Refs are available where user flows require precise control over caret placement, immediate submission, mention replacement, or scroll restoration.

## Runtime Process Summary

```mermaid
flowchart TD
    Configure["Host Configures Chat Props"] --> Load["Load Dialog And Messages"]
    Load --> HeaderState["Render Header And Connection"]
    Load --> History["Render Dialog History"]
    History --> InputState["Render Input And Optional Attachments"]
    InputState --> Send["Submit Text Or Attachment Message"]
    Send --> Stream["Receive Streamed Message Parts"]
    Stream --> Update["Update Message List And Progress"]
    Update --> Scroll["Apply Scroll Policy"]
    Scroll --> Complete["Render Completion, Tool, Ask, Or Error State"]
    Complete -->|"new turn"| InputState
```

## Integration Guidance

When integrating the module:

1. Pass protocol messages unchanged to `ChatMessageListProps.messages`.
2. Keep host renderer identities stable with module constants or `useCallback`, especially for streaming message lists.
3. Set `selfAuthorType` explicitly when a thread can contain more than one user-like author.
4. Select `approvalVariant` and tool `variant` from the viewing surface, not merely from the assistant identity.
5. Use `fullWidth` for full-panel layouts instead of relying on an important-class override.
6. Pair passive scripted streams with `pinBottom` and `autoScroll={false}` when deterministic replay behavior is required.
7. Treat attachment callbacks as ownership boundaries: the host stages, signs, restores, and clears files.
8. Preserve clarification option labels exactly when implementing `AskDisplayProps.onSelect`.
9. Use `ChatInputRef.setValueAndCursor` for find commands so the caret lands inside the generated quotes.
10. Avoid mutating protocol message parts to attach UI callbacks; use the dedicated `actions` and renderer props.

## Error And Loading Behavior

Loading and failure states are represented as data and flags rather than hidden global behavior:

- Header and model loading use explicit skeleton flags.
- Message list loading can fill a fixed host box without growing a scrollbar.
- Input disabling can expose a reason-specific placeholder.
- Stream interruption is represented by `interrupted` on a message.
- Attachment refusal is represented by `notice` when no message row exists to explain the failure.
- Tool, thinking, compaction, connection, and clarification states each have focused display contracts.

This separation lets hosts choose their own transport and error-reporting mechanisms while keeping visual components predictable.

## Public Contract Inventory

The module exports contracts for:

- Containers, headers, connection indicators, sidebars, dialog rows, and dialog items.
- Enhanced messages, message lists, and message-list refs.
- Input controls, input refs, mentions, slash commands, and slash-command metadata.
- Composer and chat attachment workflows.
- Typing, thinking, tool execution, context compaction, and clarification displays.
- Model identity, model menus, token usage, and helper-call breakdowns.

Together, these types form the presentation API for reusable OpenFrame chat experiences across administrator, client, embedded, ticket, and demonstration surfaces.
