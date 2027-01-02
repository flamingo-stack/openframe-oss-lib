# Chat Controls And Cards

## Overview

The Chat Controls And Cards module contains the focused interaction surfaces used by the Mingo chat experience in `openframe-frontend-core`. It provides the chat header, dialog orchestration, record-style information cards, onboarding and slash-command cards, and the animated edge-light decoration used by chat hosts.

The module is intentionally presentational and host-driven. It does not own chat persistence, transport, navigation state, or command execution. Instead, consumers provide titles, targets, menu items, callbacks, loading state, and visual content through typed props. This keeps the components reusable across panel, page, empty-state, and entity-card contexts while leaving application behavior to the surrounding chat modules.

The module consists of five core public prop contracts:

| Component | Primary Responsibility | Interaction Model |
| --- | --- | --- |
| `MingoChatHeader` | Renders chat identity and header actions | Callback-driven controls and optional menus |
| `ChatDialogModals` | Composes rename, archive, and unarchive dialogs | Target-driven modal state |
| `MingoInfoCard` | Presents a linked or interactive entity summary | Anchor, button, static, menu, or host action |
| `MingoOnboardingCard` | Presents an onboarding or slash-command suggestion | Card click or independent action chips |
| `MingoEdgeLight` | Adds a non-interactive animated outline accent | CSS animation over a relative host |

## Module Boundaries

The module sits below the chat component layer and above shared UI primitives. The supplied components import common buttons, modals, labels, menus, loading primitives, icons, avatar helpers, and formatting utilities. They do not directly call APIs or access a chat store.

```mermaid
flowchart TD
    Host["Chat Host"] --> Header["MingoChatHeader"]
    Host --> Dialogs["ChatDialogModals"]
    Host --> Info["MingoInfoCard"]
    Host --> Onboarding["MingoOnboardingCard"]
    Host --> Edge["MingoEdgeLight"]
    Header --> SharedHeader["Buttons, Menus, Avatars"]
    Dialogs --> SharedDialogs["Modal, Label, Button"]
    Info --> SharedInfo["Links, Menus, Loading, Tags"]
    Onboarding --> SharedOnboarding["Buttons, Loading Scope"]
    Edge --> ChatStyles["Chat Animation Styles"]
    Host --> ChatState["Chat State and Actions"]
    ChatState --> Header
    ChatState --> Dialogs
```

### Responsibilities

- **The host owns state.** A host decides which chat is selected, whether a list is open, which dialog target is pending, and what each callback does.
- **The components own presentation.** Components choose layout, accessibility labels, visual variants, loading geometry, and valid interactive markup.
- **Shared primitives own consistency.** Buttons, menus, modals, tags, skeletons, icons, and avatars provide the common design-system behavior.
- **The module does not infer domain behavior.** For example, archive and unarchive callbacks are emitted by the modal layer; persistence and refresh are implemented by the consumer.

## Architecture Overview

```mermaid
flowchart LR
    State["Host State"] --> HeaderState["Header Props"]
    State --> DialogState["Dialog Targets"]
    State --> CardState["Entity and Command Data"]
    HeaderState --> HeaderView["Header View"]
    DialogState --> DialogView["Modal Views"]
    CardState --> InfoView["Info Card View"]
    CardState --> OnboardingView["Onboarding Card View"]
    HostSurface["Chat Surface"] --> EdgeView["Edge Light Overlay"]
    HeaderView --> HostSurface
    DialogView --> HostSurface
    InfoView --> HostSurface
    OnboardingView --> HostSurface
    EdgeView --> HostSurface
```

The architecture has two broad paths:

1. **Control path:** user actions in the header or cards invoke callbacks supplied by the host. The host updates state and may reopen the component with new props.
2. **Display path:** host data is converted into titles, descriptions, avatars, status tags, menu groups, targets, and loading indicators. The components render those values without taking ownership of the data lifecycle.

## Mingo Chat Header

`MingoChatHeader` renders the top navigation bar for a chat. It supports two major variants:

- **Panel variant:** a chat is shown inside a closable or collapsible panel. The header can contain a list toggle, title, subtitle, avatar, chat menu, custom actions, collapse control, and close control.
- **Page variant:** the chat is the page itself and cannot be closed by this header. It can show title metadata, custom actions, an optional avatar, an archive restore control, and a menu.

The page variant also supports the `column` look. This is intended for a work-area chat column and changes cell sizing, typography, borders, avatar placement, and squeezed-column behavior.

### Header Layout

```mermaid
flowchart LR
    Panel["Panel Variant"] --> Toggle["Optional List Toggle"]
    Toggle --> Identity["Title, Subtitle, Avatar"]
    Identity --> Restore["Optional Unarchive"]
    Restore --> Menu["Chat Actions Menu"]
    Menu --> Actions["Host Action Cells"]
    Actions --> Collapse["Optional Collapse"]
    Collapse --> Close["Optional Close"]
    Page["Page Variant"] --> PageIdentity["Title and Metadata"]
    PageIdentity --> PageRestore["Optional Unarchive"]
    PageRestore --> PageMenu["Chat Actions Menu"]
    PageMenu --> PageActions["Host Action Cells"]
```

### Header State And Behavior

- `variant` selects panel or page behavior. Page headers suppress the panel-only list, collapse, and close controls even if callbacks are provided.
- `look="column"` applies only to the page variant and moves the avatar into its own header cell.
- `meta` is filtered for empty values and rendered as dot-separated trailing metadata. During rename mode, metadata and the panel subtitle are hidden.
- `avatar` is rendered only when a name or avatar URL is available. The panel uses a 32-pixel round avatar; the column look uses a 20-pixel avatar cell.
- `menuItems` and `extraMenuItems` become separate menu groups. The first group receives a separator when present, allowing chat-specific actions to be distinguished from host-level actions.
- `actions` creates ordered icon cells after the menu. Each action must supply a stable `id`, accessible `label`, icon, and callback.
- `onRestore` adds an unarchive control. `onCollapse` and `onClose` are rendered only for panel headers.
- `renaming` swaps the title for `ChatHeaderRenameField`. The current title is used as the field key and initial value, while submit and cancel remain callback-driven.
- `listOpen` controls the pressed state and accessible label of the list toggle.

### Header Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Header as MingoChatHeader
    participant Host as Chat Host
    participant State as Host State
    User->>Header: Selects a header control
    Header->>Host: Calls the supplied callback
    Host->>State: Updates chat, panel, menu, or list state
    State-->>Host: Produces updated props
    Host-->>Header: Renders the updated header
```

The header deliberately does not close menus, mutate dialog targets, or persist a renamed title itself. Those operations belong to the callback owner.

## Chat Dialog Modals

`mingo-chat-modals.tsx` defines three action dialogs and one composite component:

- `RenameChatModal` collects a non-empty chat name and submits a trimmed value.
- `ArchiveChatModal` confirms that a chat should be hidden from current chats.
- `UnarchiveChatModal` confirms that an archived chat should return to current chats.
- `ChatDialogModals` renders all three dialogs from target objects and setter callbacks.

### Target-Driven Composition

`ChatDialogModals` uses `null` as the closed state for each target. A non-null `renameTarget`, `archiveTarget`, or `restoreTarget` opens the corresponding modal. This gives a dialog manager a uniform contract: select a target to open a dialog, then clear the target to close it.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> RenameOpen: rename target selected
    Closed --> ArchiveOpen: archive target selected
    Closed --> RestoreOpen: restore target selected
    RenameOpen --> Closed: cancel or save
    ArchiveOpen --> Closed: cancel or confirm
    RestoreOpen --> Closed: cancel or confirm
```

### Rename Behavior

`RenameChatModal` keeps a local input value, seeds it from `initialName`, and reseeds when the modal opens for a different target. The reseeding occurs during render so a mounted-but-closed modal does not briefly display the previous chat name during the next opening frame.

Save is enabled only when the trimmed input is non-empty. Pressing Enter uses the same save path as the Save button, and the callback receives the trimmed name. The modal itself does not update the target title; the host must apply the result and pass the new title back.

### Archive And Unarchive Behavior

The archive and unarchive dialogs contain explanatory copy and equally sized Cancel and confirmation buttons. Archive uses the destructive button treatment. Unarchive uses the accent treatment. Confirmation callbacks do not receive a target argument because the target is already represented by the corresponding host state.

## Mingo Info Card

`MingoInfoCard` is a compact entity summary designed to appear both as a standalone card and inline inside a chat message paragraph. Its markup is intentionally phrasing-content-only: the card uses `span`, `a`, `img`, and `button`-compatible primitives rather than block containers so it remains valid when inserted into paragraph content.

### Content Model

An info card can render:

- A leading image with initials fallback, or a boxed icon.
- A required title and optional description.
- An optional status pill using the shared tag palette.
- An optional overflow menu with grouped actions.
- A host-provided trailing action, such as Detach, through `MingoInfoCardActionProvider`.
- A navigation anchor or a button-like click target for the main content region.
- A loading skeleton with matching card geometry.

### Interaction Precedence

The card uses an explicit precedence order:

1. If `loading` is active, render the skeleton and no interactive content.
2. If `anchorProps` is supplied, render the content region as a link. Anchor behavior takes precedence over `onClick`.
3. Otherwise, if `onClick` is supplied, render the content region as a button.
4. Otherwise, render a static content region.
5. Render a provider action instead of the overflow menu when an action context is present.
6. If no provider action exists and `menuGroups` is non-empty, render the overflow menu.

This structure keeps the trailing action or menu outside the primary anchor or button, preventing nested interactive elements.

```mermaid
flowchart TD
    Start["Info Card Render"] --> Loading{{"Loading Active?"}}
    Loading -->|"Yes"| Skeleton["Render Card Skeleton"]
    Loading -->|"No"| Anchor{{"Anchor Props Present?"}}
    Anchor -->|"Yes"| LinkRegion["Render Main Region as Link"]
    Anchor -->|"No"| Click{{"Click Handler Present?"}}
    Click -->|"Yes"| ButtonRegion["Render Main Region as Button"]
    Click -->|"No"| StaticRegion["Render Static Main Region"]
    LinkRegion --> Trailing["Add Provider Action or Menu"]
    ButtonRegion --> Trailing
    StaticRegion --> Trailing
    Trailing --> Complete["Render Complete Card"]
```

### Image Fallback And Loading

When `imageSrc` is provided, initials derived from `imageAlt` are placed behind the image. If the image fails to load, its display is hidden and the fallback becomes visible. When no image is present, `icon` is used inside a 40-pixel media box. If neither is supplied, the media slot is omitted.

Loading can come from the explicit `loading` prop or the surrounding loading scope. The skeleton preserves the leading media area, title and description lines, and trailing status-like slot so loaded and loading cards keep comparable geometry.

## Mingo Onboarding Card

`MingoOnboardingCard` renders a row in the chat empty state for onboarding guidance or slash-command suggestions. It supports an icon, title, slash-command label, description, action chips, and an optional card-level click handler.

The component has two interaction modes:

- **Single-action card:** when `onClick` is supplied and there are no action chips, the entire card is a row button.
- **Multi-action card:** when `actions` is non-empty, the card remains a static container and each action is an independent outline button. Each action stops propagation before invoking its callback.

If there is no click handler and no action list, the card is informational only.

### Onboarding Card Loading

The loading form is deliberately shaped like the loaded card. It includes an icon placeholder, an irregular title width, a slash-command placeholder, one or two description lines, and either known action placeholders or three typical action-chip placeholders when actions have not been loaded yet.

`skeletonIndex` cycles through predefined variants. This prevents a stacked loading list from appearing as a uniform block while keeping the same index deterministic across renders. When known actions are present, they remain visible but are wrapped in an inert loading state until the card is ready.

```mermaid
flowchart LR
    Input["Command or Onboarding Data"] --> Scope["Loading Scope or Loading Prop"]
    Scope --> Loading{{"Still Loading?"}}
    Loading -->|"Yes"| LoadingShape["Stable Card Skeleton"]
    Loading -->|"No"| Actions{{"Actions Present?"}}
    Actions -->|"Yes"| ActionCard["Static Card with Action Chips"]
    Actions -->|"No"| Click{{"Card Click Present?"}}
    Click -->|"Yes"| ClickCard["Interactive Row Button"]
    Click -->|"No"| InfoCard["Static Information Card"]
```

## Mingo Edge Light

`MingoEdgeLight` is a decorative overlay for a host element. It renders an absolutely positioned, pointer-events-free frame containing the animated edge element. The host should be positioned relatively so the overlay follows its border box.

The component accepts an optional `className`, typically used to mirror the host corner radius. It is marked `aria-hidden` because it conveys no information or interaction. Animation behavior, including reduced-motion behavior, is supplied by the chat animation styles rather than by React state.

```mermaid
flowchart TD
    Host["Relative Chat Host"] --> Overlay["MingoEdgeLight Overlay"]
    Overlay --> Frame["Absolute Frame"]
    Frame --> Ring["Masked Accent Ring"]
    Ring --> Motion["CSS Motion or Static Reduced Motion"]
    Overlay --> Events["Pointer Events Disabled"]
```

## Cross-Component Interaction Patterns

### Host-Owned Actions

All meaningful mutations are callback-based. A typical host can connect header controls, card actions, and modal confirmations to one state manager without requiring these components to know how chats are stored.

```mermaid
sequenceDiagram
    participant User
    participant Card as Card or Header
    participant Manager as Chat Action Manager
    participant Modal as Dialog Modals
    participant Data as Host Data Layer
    User->>Card: Requests rename or archive
    Card->>Manager: Selects dialog target
    Manager-->>Modal: Supplies non-null target
    Modal-->>User: Shows confirmation or rename form
    User->>Modal: Confirms action
    Modal->>Manager: Calls confirmation callback
    Manager->>Data: Persists the requested change
    Data-->>Manager: Returns updated chat state
    Manager-->>Card: Supplies refreshed props
```

### Loading Scope Consistency

`MingoInfoCard` and `MingoOnboardingCard` consult the shared loading scope in addition to their local loading prop. This lets a parent mark a whole region as loading while preserving the same component API. The components render inert or non-interactive placeholders rather than exposing actions that are not ready.

### Accessibility Contracts

- Header controls provide labels such as Show chat list, Chat actions, Collapse chat, Close, and Unarchive chat.
- Header list state uses `aria-pressed` to expose whether the list is open.
- Custom header actions use both an accessible label and a tooltip title.
- Info-card menus and provider actions receive explicit accessible names.
- The edge light is hidden from assistive technology.
- Loading onboarding cards use `aria-hidden` on the visual card while loading, avoiding misleading interaction with placeholder content.
- Interactive content is kept structurally separate from trailing menu and action cells.

## Styling And Layout Invariants

- Header controls use fixed cell widths, with special squeezed-column classes preserving the host actions that must remain visible.
- Header title regions use truncation and minimum-width constraints so action cells remain usable in narrow layouts.
- Info cards use a shared trailing-cell footprint for menu and provider actions.
- Info-card content, including its loading skeleton, remains inline-safe for chat paragraph insertion.
- Onboarding cards use bottom borders as stack dividers and remove the final divider with the last-item rule.
- The edge light does not affect layout because it is absolutely positioned and non-interactive.
- Visual tokens come from the existing design system, including ODS borders, cards, text colors, tags, spacing, and button variants.

## Extension Guidance

When adding a new control or card variant:

1. Keep domain state and persistence in the host or chat action manager.
2. Add a typed prop or action contract rather than reaching into a store from the component.
3. Preserve the separation between a primary link or button and trailing controls.
4. Provide an accessible label for every icon-only control.
5. Add a loading representation that matches the loaded geometry.
6. Reuse existing button, modal, menu, tag, avatar, and skeleton primitives.
7. Keep decorative elements hidden from assistive technology and disabled for pointer events when appropriate.
8. Preserve inline-safe markup for entity cards that can render inside chat paragraphs.

## Source Components

The module is implemented by these source files in `openframe-frontend-core`:

- `src/components/chat/mingo-chat-header.tsx`
- `src/components/chat/mingo-chat-modals.tsx`
- `src/components/chat/mingo-info-card.tsx`
- `src/components/chat/mingo-onboarding-card.tsx`
- `src/components/chat/mingo-edge-light.tsx`

The module exposes the prop contracts listed above. Internal helpers such as card media, skeleton rendering, menu grouping, and modal-specific components support those contracts but are not required to be managed directly by consumers.
