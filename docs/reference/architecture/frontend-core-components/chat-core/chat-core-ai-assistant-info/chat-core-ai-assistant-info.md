# Chat Core Ai Assistant Info

## Overview

The Chat Core Ai Assistant Info module is the typed, presentational foundation for OpenFrame's chat experience. It lives in the `openframe-frontend-core` package under `src/components/chat` and supplies the public React props, interaction shells, lifecycle cards, composer primitives, conversation navigation, and loading states used by Mingo, Guide mode, embedded chat panels, ticket conversations, and assistant surfaces.

The module is intentionally host-driven. It owns layout, accessibility, visual states, local interaction state, and stable UI contracts; the host supplies identity, transport, entity data, navigation, persistence, and mutation callbacks. The module is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108`.

## Purpose and Design Principles

- **One composable chat surface:** `EmbeddableChat` coordinates the runtime, transport modes, dialog history, composer, thread, archive, and optional drawer shell.
- **Host-owned data:** entity search, dialog persistence, attachments, record rendering, navigation, and backend actions arrive through props, contexts, or runtime adapters.
- **Stable loading geometry:** lists and cards render skeletons with the same structural footprint as their loaded state to reduce layout shift.
- **Explicit lifecycle states:** approval, escalation, loading, archived, locked, failed, and unknown outcomes are represented rather than inferred from presentation.
- **Responsive composition:** the same primitives support a floating drawer, an inline panel, a docked composer, a split thread, a narrow list, and a wide history rail.
- **Accessibility by default:** controls expose labels and pressed or expanded states, status changes use live regions where appropriate, and keyboard handling covers Escape, Enter, and IME composition.
- **Theme-token styling:** components use ODS semantic tokens and shared UI primitives instead of page-specific colors or routes.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host Application"] --> Runtime["Chat Runtime Context"]
    Runtime --> Shell["Embeddable Chat"]
    Shell --> Transport["Guide SSE or Mingo NATS Adapter"]
    Shell --> Dialogs["Dialog and Archive Management"]
    Shell --> Thread["Message Thread"]
    Shell --> Composer["Chat Composer"]
    Shell --> Navigation["Headers and Chat History"]
    Composer --> Context["Entity Context and Attachments"]
    Thread --> Cards["Approvals, Records, Citations, and Lifecycle Cards"]
    Transport --> Thread
    Dialogs --> Navigation
    Host --> Context
    Host --> Cards
```

`EmbeddableChat` is the orchestration boundary. Most sibling components are independently reusable and can be mounted without the full panel. Their contracts are described below by responsibility rather than by implementation order.

## Component Families

### Assistant Identity and Status

`AiAssistantInfoProps` describes the shared lifecycle receipt shell used for handoffs, technician joins, ticket resolution, and reopening. `AiAssistantInfo` renders an optional icon or leading avatar, a title, an optional wrapping body, and an optional formatted timestamp. The `leading` slot takes precedence over `icon`, while the title remains single-line so the timestamp remains visible at narrow widths. The shell changes alignment and surface treatment through `useChatAppearance` and `CHAT_APPEARANCE`.

`GuideModeBannerProps` describes the full-width Guide mode indicator. `GuideModeBanner` communicates that the current session is exploratory and non-operational, with an optional explanatory tooltip. `CyclingPhraseProps` supports animated, width-reserved assistant copy for promotional or empty-state surfaces.

### Assistant Questions and Quick Actions

`AskPrompt` and `AskPromptsProps` define page-provided questions. `AskPrompts` renders the assistant launcher and fixed question slots; on narrow surfaces the chips scroll horizontally, while content-sized medium layouts stack them. A question opens the configured chat source and sends either its explicit `prompt` or its label. Loading uses the same slot count as the loaded state.

`AssistantAskPromptsProps` adds runtime wiring. `AssistantAskPrompts` reads `AssistantRuntimeContext`, page topic information, and the ask-surface hook, then chooses a row or card presentation. It suppresses itself when no assistant is available and coordinates exclusions so multiple page surfaces do not offer the same question.

`QuickActionSetProps` and the Mingo quick-action wall provide a shared row for actions above a composer or inside an empty state. The optional topic stamp identifies the page context, and `reserve` keeps the row's height while actions are loading or empty. `GuideQuickAction` and `GuideWelcomeProps` provide Guide-specific greeting, identity, slash-command onboarding, and quick-action contracts.

### Approval and Escalation Lifecycle

`ApprovalBatchMessageProps` is the central approval-card contract. `ApprovalBatchMessage` supports two deliberate variants:

- **Admin:** expandable tool-call rows, command previews, arguments, results, policy-review rows, execution status, escalation warnings, explanations, and approval controls.
- **Client:** generated explanation titles and approve/reject controls without exposing commands, scripts, arguments, or execution details.

`ApprovalStatusTagProps` describes the status presentation for approving, approved, cancelled, rejected, failed, and unknown outcomes. `ApprovalWaitingLine` and `ApprovalFootStatus` keep pending and resolved text in one live region. A pending click leaves controls inert until the server outcome arrives, preventing a second action from moving the card unexpectedly.

`EscalationOfferMessageProps` adapts a ticket-escalation offer into the client approval variant. It deliberately delegates to `ApprovalBatchMessage` so escalation uses the same copy, status pill, and button geometry. Its approve and reject callbacks remain distinct because they target ticket-escalation mutations rather than tool approval endpoints.

```mermaid
flowchart TD
    Wire["Lifecycle Message"] --> Kind{"Approval or Receipt?"}
    Kind -->|"Approval"| Batch["Approval Batch"]
    Batch --> Variant{"Viewer Variant"}
    Variant -->|"Admin"| Admin["Commands, Policy, Execution, Actions"]
    Variant -->|"Client"| Client["Explanation, Status, Actions"]
    Kind -->|"Escalation offer"| Escalation["Escalation Offer"]
    Escalation --> Client
    Kind -->|"Lifecycle receipt"| Info["Assistant Info"]
```

### Composer, Attachments, and Context

`ChatComposerProps` is the public contract for the input area. It supports archived read-only mode, a host lock, send and stop callbacks, length limits, slash commands, model and usage display, menu actions, safe-area handling, edge-light decoration, context memory, entity selection, previews, and OpenFrame attachments.

`ChatComposerLock` supplies the lock copy shown where the prompt would normally appear. When locked, the input, context picker, menu, chips, and send affordances are inert. Archived chats replace the input with an unarchive message.

`ChatAttachmentAddButtonProps` and the attachment chip-strip contracts separate file selection from staged-file presentation. The add button preserves its footprint when attachments are disabled, enforces the concurrent upload limit, accepts the shared MIME list, resets the input so the same file can be selected again, and exposes a useful limit label. Image chips receive an object URL immediately; the URL is memoized per `File` and revoked on cleanup.

`ChatContextMemoryBarProps` represents ambient navigation memory. The bar summarizes remembered entities and opens a removable list without owning the entity data. `ChatComposerPlusMenuProps`, `ChatContextPickerProps`, and `ChatContextChipStripProps` cover explicit message context:

1. The plus control opens the picker.
2. The picker presents root actions, entity types, and a searchable item list.
3. The host renders per-type data through `renderItems`.
4. Selection is capped by `CHAT_CONTEXT_ITEMS_DEFAULT_MAX` unless configured otherwise.
5. Selected items become removable chips and are passed back through host callbacks.

Search is debounced before host rendering, item loading is Suspense-compatible, and fetch failures have a retry boundary. The picker measures the available space above the plus button so it remains usable inside drawers and clipped layouts.

`ContextItemsListProps` and `ContextMenuRowProps` are the reusable data-level contracts. They provide selection markers, disabled rows at the cap, empty states, load-more behavior, and loading rows.

### Conversation Navigation and History

`ChatPanelHeaderProps` and `ChatPanelHeaderMobileProps` define desktop compact and mobile full-screen header variants. The headers expose back, close, archive, restore, rename, compact, copy-link, archive navigation, and inline search actions. `ChatDialogMenuActions` centralizes menu ordering and wording so desktop headers, mobile headers, and history rows do not diverge.

`ChatHeaderRenameFieldProps` supplies inline rename behavior. It selects the current title on mount, saves on Enter or blur, cancels on Escape, ignores composing Enter from an IME, and settles only once. `ChatHeaderSearchFieldProps` supplies debounced server-side search with an animated collapse path and an immediate clear on Escape or empty blur.

`ChatNavSidebarItem` and `ChatNavSidebarProps` provide a general navigation rail. `ChatListItemProps` provides reusable title, subtitle, leading, trailing, active, compact, and loading row behavior. `ChatListEmptyStateProps` standardizes centered empty states for current chats, archives, and search results.

`MingoChatHistoryProps` renders dialogs grouped by Today, Yesterday, and Older, with active styling, unread counts, row actions, server-side search states, pagination, scroll fades, and loading pages. `DialogDayGroup` and `groupDialogsByDay` provide reusable local-calendar grouping that correctly handles time zones, daylight-saving boundaries, future timestamps, and undated dialogs.

`MingoChatListProps` defines the shared list data contract used by both the v2 rail and sidebar section. It includes ownership scope, status glyphs, search, cursor loading, retry states, row actions, and density. `MingoHistoryRailProps` places the shared history in a persistent split-layout column, while `MingoChatRailProps` supports either the v2 rail or a host sidebar section. `MingoArchiveListProps` is the archived-chat counterpart with owner avatars and relative timestamps.

### Panel Shell and Layout

`EmbeddableChatProps` is the top-level integration contract. It supports controlled or uncontrolled opening, drawer or shell-less rendering, preview mode, Guide and Mingo transports, active agent identity configuration, history rail policy, responsive appearance, context memory, record rendering, attachment integration, thread portals, model usage, quick actions, rename mode, safe-area behavior, and host lifecycle callbacks.

`EmbeddableChatHandle` exposes imperative operations that cannot be expressed reliably as passive props: starting a new chat, prefilling a draft with context mentions, opening the context picker, showing the capability prompt, and focusing the composer. `ChatPrefillDraft` carries the draft text and optional context items.

The panel uses three shell modes:

- `drawer`: the component supplies the Radix drawer, overlay, resize behavior, and mobile scroll protection.
- `none`: the host supplies the surrounding dialog while the component renders the body and accessible title.
- `inline`: the chat is docked in page layout without dialog semantics or an internal trigger.

`ComposerSheetProps` defines the resizable mobile or page sheet that can hold a portalled thread and docked composer. It clamps height to measured layer bounds, supports keyboard and pointer resizing, and uses a scrim callback for dismissal. `MingoEdgeLightProps` adds the optional animated border treatment without affecting pointer behavior.

`ChatPanelHandle` and `ChatPanelContext` provide opt-in descendant access to close the panel after same-tab navigation and to send a prompt without prop drilling. The context intentionally defaults to `null` outside a panel.

### Message Rows, Turns, and Entity Presentation

`ChatMessageRowProps` is the shared Slack-style row contract used by community and ticket feeds. It normalizes avatar sizing, fallback initials, display names, relative time labels, wrapped message bodies, and a surface-specific footer. Its loading form preserves avatar, header, and body geometry.

`ChatTurnProps` describes a scripted or demo conversation turn with avatar, speaker, metadata, time, body, and a matching skeleton. `ChatRef` is the opaque record reference used by cards and chips; entity vocabulary and rendering remain host-owned.

`InlineChipAnchor` and `InlineChip` render record and application links as inline text chips that wrap naturally. `MessageCitations` supplies per-message source parts and citation numbering through context so markdown links, record cards, and citation controls resolve against the message that contains them. `MingoInfoCardProps`, `MingoInfoCardStatus`, `MingoInfoCardAction`, and `MingoInfoCardAnchorProps` define compact entity cards with optional media, status, navigation, menus, host actions, and loading forms.

`MingoOnboardingCardProps` and `MingoOnboardingCardAction` define Guide slash-command cards. A card may be static, a single action, or a collection of action buttons; loading keeps known actions inert and renders structural skeletons.

## End-to-End Data and Interaction Flow

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Runtime as "Chat Runtime"
    participant Panel as "Embeddable Chat"
    participant Adapter as "Active Transport"
    participant Composer as "Chat Composer"
    participant Thread as "Message Thread"

    Host->>Runtime: Provide identity, source, endpoints, and navigation
    Host->>Panel: Mount props and optional shell
    Panel->>Adapter: Resolve Guide or Mingo mode
    Adapter-->>Panel: Dialogs, messages, capabilities, and usage
    Panel->>Thread: Render history, cards, citations, and lifecycle states
    Host->>Composer: Provide context and attachment callbacks
    Composer->>Panel: Send text, context items, and ready attachments
    Panel->>Adapter: Publish message
    Adapter-->>Thread: Stream response and execution updates
    Thread-->>Host: Invoke navigation, approval, display, or discuss callbacks
```

## State and Loading Behavior

The components consistently distinguish these states:

- **Initial loading:** list and card skeletons occupy the loaded geometry.
- **Incremental loading:** existing rows remain visible while a sentinel or button loads another page.
- **Empty:** a dedicated empty state explains what the user can do next.
- **Error:** a retry state is used when no cached data exists; cached content remains visible during later failures.
- **Locked or archived:** controls remain in place but clearly communicate why input is unavailable.
- **Pending action:** approval controls remain present but inert until the outcome is authoritative.
- **Unknown outcome:** the UI avoids claiming success or failure when the transport cannot establish the result.

## Integration Contract

A host integrating the module should provide:

1. A chat runtime with a source identifier, identity, endpoints, and navigation behavior.
2. One or more transport configurations through `modes.guide` and/or `modes.mingo`.
3. Dialog operations when conversation history is enabled.
4. Stable callbacks for send, stop, selection, archive, rename, approval, and navigation actions.
5. Entity context configuration when the plus picker is enabled, including entity types and host-rendered items.
6. Attachment handlers when OpenFrame or Guide attachments are enabled.
7. Stable record and context-chip renderers when entity-specific navigation or live labels are required.

The library does not invent application routes. Navigation URLs and record semantics are supplied by the host or runtime.

## Public Component Inventory

The current module tree exposes the following component contracts:

- Assistant and prompts: `AiAssistantInfoProps`, `AskPrompt`, `AskPromptsProps`, `AssistantAskPromptsProps`, `GuideModeBannerProps`, `GuideQuickAction`, `GuideWelcomeProps`, `CyclingPhraseProps`.
- Approvals and lifecycle: `ApprovalBatchMessageProps`, `ApprovalStatusTagProps`, `EscalationOfferMessageProps`, `ExpandChevronProps`.
- Composer and context: `ChatComposerLock`, `ChatComposerProps`, `ChatAttachmentAddButtonProps`, `ChatContextMemoryBarProps`, `ChatComposerPlusMenuProps`, `ChatContextPickerProps`, `ChatContextChipStripProps`, `ContextItemsListProps`, `ContextMenuRowProps`.
- Panel and navigation: `EmbeddableChatProps`, `EmbeddableChatHandle`, `ChatPrefillDraft`, `ComposerSheetProps`, `ChatPanelHandle`, `ChatPanelHeaderProps`, `ChatPanelHeaderMobileProps`, `ChatHeaderRenameFieldProps`, `ChatHeaderSearchFieldProps`, `ChatDialogMenuActions`, `ChatNavSidebarItem`, `ChatNavSidebarProps`, `ChatListItemProps`.
- History and archive: `MingoChatHistoryProps`, `MingoArchiveListProps`, `MingoChatListProps`, `MingoHistoryRailProps`, `MingoChatRailProps`, `DialogDayGroup`.
- Message and entity rendering: `ChatMessageRowProps`, `ChatTurnProps`, `ChatRef`, `InlineChipAnchor`, `MessageCitations`, `MingoInfoCardProps`, `MingoInfoCardStatus`, `MingoInfoCardAction`, `MingoInfoCardAnchorProps`, `MingoOnboardingCardProps`, `MingoOnboardingCardAction`.
- Visual support: `MingoEdgeLightProps`, `QuickActionSetProps`.

## Maintenance Notes

- Preserve the distinction between client and admin approval views; command and execution details must not leak into the client variant.
- Keep host-owned data out of presentational primitives. Add a callback or renderer rather than coupling a component to an application route or entity registry.
- When adding a loading state, match the loaded component's outer geometry and list page size.
- Keep `ChatDialogMenuActions` as the source of truth for shared chat actions.
- Treat public prop and type names as package API. They are consumed by downstream OpenFrame applications and should be changed with a compatibility review.
- Verify any new documentation links or source references before publishing; this module's implementation is in the `openframe-frontend-core` package, not in a separate application repository.
