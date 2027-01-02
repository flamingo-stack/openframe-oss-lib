# Chat Main Ui

## Overview

The Chat Main Ui module is the presentation and orchestration layer for OpenFrame's reusable chat experiences. It provides the complete surface around a conversation: navigation, chat history, archive management, message rendering, contextual record selection, file attachments, composer behavior, responsive layouts, and host-specific extensions.

The module lives in the `frontend-core` artifact and is consumed as part of the published `@flamingo-stack/openframe-frontend-core` package. It is intentionally host-driven: hosts supply conversation data, transport behavior, entity search, navigation, identity, and mutation callbacks, while the module supplies consistent interaction patterns and visual structure.

The primary composition point is `EmbeddableChat`. Smaller components can also be used independently in ticket drawers, embedded examples, marketing demos, sidebars, or host-owned chat shells.

## Module Position

```mermaid
flowchart LR
    Host["Host application"] --> Runtime["Chat runtime and engine"]
    Runtime --> Embeddable["Embeddable Chat"]
    Embeddable --> Navigation["Navigation and history"]
    Embeddable --> Thread["Message thread"]
    Embeddable --> Composer["Composer and context"]
    Thread --> Cards["Entity cards and actions"]
    Composer --> Attachments["Attachments"]
    Composer --> Picker["Context picker"]
    Runtime --> Transport["SSE or NATS transport"]
    Transport --> Embeddable
```

The module does not define a single backend contract. `EmbeddableChat` uses `useRequiredChatRuntime`, `useUnifiedChat`, and the active chat engine to obtain the appropriate transport and data source. The same UI can therefore run as a self-managed Mingo chat, an embedded host chat, or a split layout in which the host owns the surrounding page.

## Main Responsibilities

- Present a responsive chat panel, drawer, inline panel, or host-owned shell.
- Display current conversations, archived conversations, search results, ownership scopes, statuses, and pagination states.
- Render the conversation thread with loading, streaming, approval, escalation, ticket-event, attachment, source, record-card, and playbook content.
- Provide a composer with text entry, stop/send behavior, slash commands, file uploads, context memory, entity selection, mentions, model usage, and host actions.
- Keep host-owned data and navigation decisions outside the reusable visual components.
- Preserve layout stability during loading, identity resolution, uploads, responsive transitions, and streaming updates.
- Provide keyboard and screen-reader behavior for menus, pickers, lists, dialogs, and live status regions.

## Architecture Overview

```mermaid
flowchart TD
    Entry["Embeddable Chat"] --> Shell["Panel shell"]
    Shell --> Layout["Responsive panel layout"]
    Layout --> Rail["Mingo chat rail"]
    Layout --> Header["Mingo chat header"]
    Layout --> Content["Thread, archive, or welcome"]
    Layout --> ComposerArea["Composer area"]
    Rail --> History["Current chat history"]
    Rail --> Archive["Archive navigation"]
    Content --> MessageList["Chat message list"]
    MessageList --> MessageRows["Message rows and turns"]
    MessageList --> EntityCards["Entity cards and record actions"]
    MessageList --> Events["System, ticket, approval, and escalation events"]
    ComposerArea --> Composer["Chat composer"]
    Composer --> Input["Chat input"]
    Composer --> ContextMemory["Context memory bar"]
    Composer --> ContextPicker["Context picker"]
    Composer --> AttachmentUi["Attachment UI"]
```

### Host and Runtime Boundary

`EmbeddableChatProps` exposes host integration points without forcing a particular application shell. Important host responsibilities include:

- Supplying controlled or uncontrolled open state.
- Providing `ChatRuntime` through the required runtime provider.
- Supplying a chat engine when the host owns the conversation lifecycle.
- Supplying entity types and `renderItems` for context selection.
- Resolving host navigation through runtime-aware links.
- Handling record-specific cards, chips, approval editors, tool summaries, and applied-rule actions.
- Handling file upload, signing, download, and preview callbacks for OpenFrame attachments.

The component distinguishes the hub's own chat from an externally supplied engine. When no host engine is present, the panel runs the hub-style chat path. When an engine is present, the host controls the conversation while the module continues to render the shared interface.

### Shell Modes

`EmbeddableChat` supports three shell modes:

- `drawer`: the default floating right-side panel with its own Radix drawer, overlay, resizing, and mobile scroll handling.
- `none`: a shell-less body intended to live inside a host-provided dialog or drawer.
- `inline`: a non-dialog panel docked into the page layout. It does not take focus merely because it mounted.

The `threadContainer` option adds a split mode. The header and thread are portalled into a host element while the composer remains in its original location. This allows a persistent composer dock beneath a page or work area without remounting the draft, staged context, picker, or uploads.

## Conversation Lifecycle

```mermaid
sequenceDiagram
    participant User as "User"
    participant Panel as "Chat panel"
    participant Engine as "Chat engine"
    participant Transport as "Chat transport"
    participant Thread as "Message thread"

    User->>Panel: Open chat or start a new chat
    Panel->>Engine: Read dialogs and active conversation
    Engine->>Transport: Fetch history or create dialog
    Transport-->>Engine: Dialog and message data
    Engine-->>Panel: Loading, empty, or conversation state
    User->>Panel: Send prompt
    Panel->>Engine: Send text and optional context
    Engine->>Transport: Publish request
    Transport-->>Engine: Stream chunks and status changes
    Engine-->>Thread: Incremental message state
    Thread-->>User: Render answer, cards, sources, and working state
```

The component treats a conversation as open as soon as selection begins, not only after message history arrives. This prevents a blank welcome screen from flashing while a selected conversation is loading. The message list then receives an explicit loading state and draws its own skeleton.

A new chat can be started by the rail, a quick action, an imperative `startNewChat` call, or a host event. `prefillDraft` can additionally seed text and context items before the user sends anything.

## Navigation and History

### `MingoChatRail` and Sidebar Primitives

`MingoChatRail` provides two related presentations:

- The fixed-width panel rail with the Mingo mark, new-chat action, archive action, pinned commands, status glyphs, and current chats.
- The history section that can be placed in a host's main navigation sidebar.

`ChatNavSidebar` supplies the generic layout: logo, primary actions, caption, optional header, independently scrolling list, and pinned footer. `ChatListItem` supplies the shared loading and loaded row geometry for chat lists.

Rows support:

- Active-chat highlighting.
- Unread, working, and approval status indicators.
- Owner avatars.
- Rename, copy-link, compact-memory, and archive menus.
- Skeleton rows with stable title widths.
- Infinite scrolling through an intersection sentinel.

`mingoDialogStatusOf` uses the host status callback first and falls back to an unread indicator when a dialog reports unread messages.

### Search

`ChatHeaderSearchField` replaces the header title area rather than adding a second list toolbar. It keeps local input responsive, emits a debounced query after 300 milliseconds, and collapses on Escape or when an empty field loses focus. The host owns the query and performs server-side filtering; the history list does not filter locally.

### Date Grouping

`groupDialogsByDay` groups dialogs according to the viewer's local calendar day. It distinguishes Today, Yesterday, dated older groups, and undated dialogs. Calendar arithmetic is used for local midnight boundaries so daylight-saving transitions do not turn a calendar day into a fixed 24-hour interval.

`MingoChatHistory` uses the same grouped-list pattern for current chats and archive pages. It supports scroll-based or button-based pagination and keeps the loading skeleton shaped like the loaded list.

### Archive and Dialog Actions

`ChatArchivePage` and `MingoArchiveList` present archived conversations. The archive distinguishes:

- First-page loading.
- A failed first page with a retry action.
- An empty archive.
- A populated archive with owner and relative-time metadata.
- Additional pages.

`chatDialogMenuItems` is the single menu builder used by headers and history rows. It only includes actions for which the host supplied handlers, and keeps the order and wording consistent. `ChatDialogModals` groups rename, archive, and unarchive confirmation flows. `ChatHeaderRenameField` provides an inline alternative with selected initial text, Enter/blur save, and Escape cancel.

## Chat Header and Panel Layout

`MingoChatHeader` supports panel and page variants. The panel variant can expose list toggle, restore, actions, collapse, and close controls. The page variant is intended for split layouts and presents title metadata and host-provided header actions without panel-only controls. A column look adapts the header to a narrow work-area column.

`EmbeddableChat` measures the panel with `ResizeObserver` and enables the wide two-column layout only when the panel can fit both the rail and the conversation. Rail expansion and collapse animate the outer width and opacity while preserving the inner rail width, avoiding mid-transition content squashing.

`ComposerSheet` supplies a mobile or layered conversation sheet. It provides a scrim, an optional resize tab, keyboard resizing, a minimum height, a measured layer ceiling, and a host-owned dismissal callback. The sheet intentionally avoids transforms so portalled menus remain correctly positioned.

## Composer

### `ChatComposer`

`ChatComposer` is a presentational composition around `ChatInput`. Its major states are:

- Live input.
- Archived read-only placeholder with an unarchive affordance.
- Locked input with host-provided explanatory copy.
- Sending or streaming input with stop behavior.
- Context-enabled input with an embedded plus menu and context chips.
- OpenFrame attachment-enabled input with tray, drag/drop, paste, and send gates.
- A composer with model and usage information.
- A docked composer with optional safe-area handling and host footer actions.

The composer owns no conversation state. The parent supplies callbacks and current selections. `EmbeddableChat` owns the state transition that clears or restores staged context after a send, failed send, or dialog switch.

### Attachments

The standard attachment primitives are `ChatAttachmentAddButton`, `ChatAttachmentFileInput`, `useChatAttachmentPicker`, and `ChatAttachmentChipStrip`.

The picker:

- Uses the shared MIME allow-list.
- Allows multiple files.
- Enforces the concurrent upload slot limit.
- Resets the native input after selection so the same file can be selected again.
- Does not use camera-only capture behavior on mobile.

The chip strip shows image thumbnails from temporary object URLs, file extensions for non-images, upload progress, error text, and an accessible remove action. Object URLs are cached per `File` and revoked when the file leaves the component lifecycle.

OpenFrame attachment components provide a separate, richer path for Mingo and Fae:

- `OpenFrameAttachmentTray` lays out staged files above or below the input.
- `OpenFrameAttachmentTile` renders upload, scanning, ready, and error states.
- `OpenFrameAttachmentNotes` explains rejected files, context limits, and pending uploads.
- `OpenFrameDropOverlay` covers a drop zone during drag-over.
- `OpenFrameMessageAttachments` renders sent files, image grids, single-image aspect ratios, previews, and a lightbox.

The library never invents a download URL. Hosts provide attachment preview and open callbacks so authentication and signing remain in the host boundary.

## Entity Context and Mentions

### Context Memory

`ChatContextMemoryBar` renders host-collected navigation context as a compact summary above the composer input. It is intentionally separate from selected context chips:

- Memory is ambient context sent with every message.
- Selected chips are explicit context attached to the current draft.

The bar can show a loading placeholder, a leading host control, a count, an expandable list of remembered items, and per-item removal. It closes its popover on Escape or outside press and uses capture-phase listeners to work inside resizable drawers and content-editable inputs.

### Picker Structure

`ChatComposerPlusMenu` and `ChatContextPicker` form a three-level interaction:

1. Root actions such as Upload File and Assign Item.
2. Entity-type list.
3. Searchable, multi-select item list.

The host supplies `ChatContextPickerConfig.entityTypes`, `search`, and `renderItems`. The library does not know whether an item is a device, organization, ticket, script, or another domain record.

`ContextPickerPopover` provides shared placement, height measurement, outside-click handling, Escape layering, and focus preservation. `ContextMenuRow`, `ContextMenuActiveRow`, and `ContextItemsList` provide shared row semantics and loading geometry.

`ContextItemsSearch` debounces queries by 300 milliseconds and wraps host-rendered results in Suspense and an error boundary. Failed searches expose Retry and reset the query boundary. `ContextItemsList` supports selection caps, selected-state checks, empty results, loading rows, and scroll-triggered page loading.

### Keyboard Behavior

`usePlusMenuTrigger` and `usePickerKeyboard` implement menu-button behavior:

- Enter, Space, or Down opens the menu.
- Up opens it at the last row.
- Arrow keys move through enabled rows and wrap.
- Home and End jump to the first and last row.
- Escape moves back one level or closes the picker.
- Keyboard closure returns focus to the plus trigger.
- Touch opening does not steal focus from the message editor.

The `@` mention path opens directly at the type level, keeps typing focus in the editor, and commits selected records as inline record links plus structured context items.

### Record Picker Reuse

`RecordPicker`, `RecordField`, and `record-field-presenter` reuse the same host-fed item readers as the composer context picker. OpenFrame record types are resolved through the host's picker configuration; other record sources use the runtime's content reader. This keeps entity naming and selection behavior consistent between chat mentions and playbook forms.

## Message Thread

### Rows, Turns, and Loading

`ChatMessageRow` is the shared Slack-style row for community feeds and ticket conversations. It standardizes avatar geometry, name typography, relative time, body wrapping, footer slots, authenticated image fallback, and skeleton structure.

`ChatTurn` is the corresponding reusable layout for scripted or demo conversations. It supports avatar, name, metadata, time, quiet typography, arbitrary body content, and a matching skeleton. `WorkingLine` keeps a stable status region beneath the message scroller while a response is being produced, preventing the thread from jumping as tools and answer text appear.

### Rich Message Content

The module includes specialized message blocks for:

- Approval batches and escalation offers.
- Ticket escalation receipts.
- Ticket lifecycle events, including resolved and reopened states.
- Technician join and leave system events.
- Playbook input forms and playbook step progress.
- Entity cards, source actions, record chips, and host-provided card renderers.
- OpenFrame file and image attachments.

`EscalationOfferMessage` deliberately renders through the shared approval card rather than duplicating approval chrome. `TicketEventMessage` keeps the event vocabulary open by humanizing unknown event kinds instead of dropping them.

### Host Extensions

`ChatHostExtensionsProvider` supplies optional host behavior through context. Hosts can provide:

- Approval input editors for recognized tool calls.
- Tool-call summaries and detail renderers.
- Record cards for host-only record types.
- Approval scope labels.
- Applied-rule loading, labels, navigation, and actions.

`RecordActionsProvider` gives message record links and cards the same Ask and Display behavior. `ChatPanelContext` lets deeply nested cards close the chat after same-tab navigation or send a prompt without prop drilling.

### Navigation-Aware Links

`NavLinkAnchorViaRuntime` centralizes navigation decisions for markdown links, source chips, and inline records. It determines whether a destination opens in the current tab or a new tab, applies the appropriate anchor attributes, delegates navigation to the runtime, and closes the chat only for handled same-tab navigation. Modifier clicks and new-tab actions leave the panel open.

## Demo and Embedded Surfaces

`DemoChatWindow`, `DemoConversation`, and `DemoPersonFace` support marketing and product demonstrations:

- The window provides an app-frame header and a scrollable chat area.
- The conversation lazy-loads its player near the viewport.
- The player uses the product's own message thread so scripted output follows live-chat geometry.
- Loading and reduced-motion behavior remain deterministic.
- Person faces use staff-specific shape and agent accent behavior.

`previewMode` on `EmbeddableChat` creates a non-interactive visual mode. The panel blocks pointer interaction and autofocus, while the message scroller remains usable for reading the scripted content.

## State and Data Flow

```mermaid
flowchart TD
    Props["Host props"] --> ComposerState["Composer state"]
    Props --> DialogState["Dialog state"]
    Runtime["Chat runtime"] --> Engine["Unified chat engine"]
    Engine --> DialogState
    Engine --> Messages["Messages and streaming state"]
    DialogState --> LayoutState["Panel and rail layout"]
    Messages --> ThreadState["Thread rendering"]
    ComposerState --> ComposerView["Composer view"]
    Context["Host context resolver"] --> ComposerState
    Files["Host attachment callbacks"] --> ComposerState
    ComposerView --> Send["Unified send"]
    Send --> Engine
    Engine --> Messages
```

Key state rules:

- A dialog switch changes the composer scope and clears dialog-local context and standard attachments.
- A failed send can restore the draft's context items and host-owned OpenFrame files when the same composer is still mounted.
- A successful send closes the context picker and clears staged context after handing it to the engine.
- New-chat sends remain typable while the first turn creates the dialog; the composer scope distinguishes creation from an ordinary dialog switch.
- A pending host prefill waits until the new-chat composer is mounted before writing text and mention chips.
- The panel's rail collapse preference is persisted best-effort in local storage.

## Loading, Error, and Empty-State Conventions

The module consistently separates these states:

- Loading: draw the same geometry as the loaded content using skeleton rows, bars, and placeholders.
- Error: explain that the request failed and provide Retry when the host supplies it.
- Empty: explain that there is genuinely no content, such as No Current Chats or No Archived Chats.
- No search results: use search-specific wording rather than the no-data wording.

Lists use a single loading switch combining explicit props and `useLoadingScope`. This prevents nested Suspense or parent loading scopes from producing inconsistent geometry. First-page failures do not masquerade as empty lists.

## Accessibility and Interaction Contracts

- Buttons and menu items expose explicit accessible labels for icon-only actions.
- Loading rows preserve names through `aria-label`, `aria-busy`, or inert skeleton markup where appropriate.
- Live progress and working states use status regions with polite announcements.
- Context item lists use menu, listbox, option, and dialog semantics according to the interaction level.
- Escape handling is layered so inner editors and pickers consume the key before an outer panel closes.
- Focus is returned to the triggering control after keyboard menu closure.
- Touch interactions avoid moving focus in ways that would unexpectedly open the mobile keyboard.
- Attachment previews and remove controls expose file names and state through accessible labels.

## Integration Checklist

1. Mount the required chat runtime provider.
2. Choose `shell`, `rail`, and optional `threadContainer` according to the host layout.
3. Supply `open` and `onOpenChange` together for controlled mode.
4. Supply stable host callbacks and renderer identities, especially `renderRecordChip`, `renderContextItem`, `renderItems`, and extension renderers.
5. Pass the host's dialog and message loading states so the module can draw stable skeletons.
6. Wire rename, archive, unarchive, copy-link, and compact-memory handlers only when supported.
7. For context selection, provide entity types, search, item rendering, and context-aware send handling.
8. For OpenFrame attachments, provide add, send, failure, preview, and open callbacks; do not construct signed URLs in the UI.
9. Use runtime-aware navigation for links that originate in chat content.
10. Keep host-owned data fetching and mutation policy outside the presentational components.

## Component Inventory

### Panel and Navigation

- `EmbeddableChat`
- `ComposerSheet`
- `MingoChatRail`
- `MingoHistoryRail`
- `MingoChatHeader`
- `ChatNavSidebar`
- `ChatListItem`
- `MingoChatHistory`
- `MingoArchiveList`
- `ChatArchivePage`
- `ChatHeaderSearchField`
- `ChatHeaderRenameField`
- `ChatDialogModals`
- `chatDialogMenuItems`

### Composer and Context

- `ChatComposer`
- `ChatAttachmentAddButton`
- `ChatAttachmentChipStrip`
- `useChatAttachmentPicker`
- `ChatContextMemoryBar`
- `ChatComposerPlusMenu`
- `ChatContextPicker`
- `ChatContextChipStrip`
- `ContextPickerPopover`
- `ContextItemsSearch`
- `ContextItemsList`
- `ContextMenuRow`
- `ContextMenuActiveRow`
- `RecordPicker`
- `RecordField`

### Thread and Message Presentation

- `ChatMessageRow`
- `ChatTurn`
- `WorkingLine`
- `ChatHostExtensionsProvider`
- `ChatPanelContext`
- `RecordActionsProvider`
- `EscalationOfferMessage`
- `TicketEscalatedMessage`
- `TicketEventMessage`
- `SystemEventMessage`
- `PlaybookInputsCard`
- `PlaybookStepsCard`
- `OpenFrameMessageAttachments`

### Attachment and Demo Support

- `OpenFrameAttachmentTray`
- `OpenFrameAttachmentTile`
- `OpenFrameAttachmentNotes`
- `OpenFrameDropOverlay`
- `OpenFrameAttachButton`
- `DemoChatWindow`
- `DemoConversation`
- `DemoPersonFace`
- `MingoEdgeLight`

## Source Files

The principal implementation files are available in the repository:

- [Embeddable Chat](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/embeddable-chat.tsx)
- [Chat Composer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/chat-composer.tsx)
- [Context Picker](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/chat-context-picker.tsx)
- [Context Picker Keyboard](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/chat-context-picker-keyboard.ts)
- [Mingo Chat Rail](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-rail.tsx)
- [Mingo Chat History](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-history.tsx)
- [Chat Host Extensions](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/chat-host-extensions.tsx)
- [Runtime Navigation Anchor](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/nav-link-anchor-via-runtime.tsx)

## Summary

The Chat Main Ui module is a host-integrated chat system rather than a single visual widget. `EmbeddableChat` coordinates runtime state, dialog management, responsive shell behavior, message presentation, context-aware composition, attachment workflows, and navigation. The surrounding primitives remain independently useful, but they share the same loading, accessibility, spacing, and interaction contracts so a chat behaves consistently whether it appears in a drawer, a page, a ticket conversation, a sidebar, or a product demonstration.
