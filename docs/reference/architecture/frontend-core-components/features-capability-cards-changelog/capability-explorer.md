# Capability Explorer

## Introduction

The Capability Explorer is a reusable React and TypeScript feature component in the OpenFrame frontend component library. It presents a collection of product capabilities as selectable jobs that a product can perform. Each capability can include an icon, title, explanatory copy, highlights, an example request and outcome, a rendered product screen, and an optional footer.

The component adapts the same content to two responsive layouts:

- On content-large screens, it renders a vertical, keyboard-navigable tab list beside one fixed-height detail panel.
- Below the content-large breakpoint, it renders the capabilities as a swipeable snap carousel of cards.

The host application owns the capability data, the active capability, URL or hash synchronization, labels, and screen rendering. Capability Explorer owns presentation, responsive layout, loading states, keyboard behavior, accessibility relationships, and carousel integration.

Source: [Capability Explorer implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/capability-explorer.tsx)

## Module Context

Capability Explorer is a child of the frontend capability cards and changelog feature area. It is part of the `openframe-frontend-core` frontend library, whose published npm artifact is `@flamingo-stack/openframe-frontend-core`.

The component is intentionally host-driven. It does not fetch capabilities, interpret URLs, create product screens, or choose avatars. Instead, it receives those concerns through `CapabilityExplorerProps`, which keeps the component suitable for product, marketing, and embedded capability surfaces.

```mermaid
flowchart TD
    Host["Host page or feature"] --> Data["CapabilityExplorerItem data"]
    Host --> State["activeId and onActiveChange"]
    Host --> Screen["renderScreen callback"]
    Host --> Labels["CapabilityExplorerLabels"]
    Data --> Explorer["Capability Explorer"]
    State --> Explorer
    Screen --> Explorer
    Labels --> Explorer
    Explorer --> Wide["Large-screen tab and panel"]
    Explorer --> Compact["Compact snap carousel"]
    Explorer --> Loading["Responsive loading skeleton"]
```

## Responsibilities And Boundaries

### Responsibilities

Capability Explorer is responsible for:

- Rendering each capability as a list item, detail panel, or carousel card.
- Switching between the large-screen and compact layouts using `useContentLgUp`.
- Rendering capability icons, titles, captions, badges, highlights, examples, screens, and footers.
- Limiting visible highlights to the first three entries.
- Providing a fixed visual frame so loaded content and skeleton content have matching dimensions.
- Managing roving tab focus and `ArrowUp`, `ArrowDown`, `Home`, and `End` keyboard navigation on large screens.
- Connecting tabs and the active detail panel with ARIA roles and identifiers.
- Delegating compact carousel behavior to `SnapCarousel` and its controls.
- Rendering an accessible loading region and responsive skeletons while data is unavailable.

### Host Responsibilities

The host is responsible for:

- Supplying the capability collection and stable capability IDs.
- Choosing and persisting `activeId`.
- Handling `onActiveChange`, including URL-hash or application-state updates.
- Rendering the capability-specific product screen through `renderScreen`.
- Supplying localized labels and optional requester and responder marks.
- Deciding when the capability query is loading and, when useful, providing `skeletonCount`.
- Providing any anchors used by links to capability IDs. Capability Explorer deliberately does not place the host anchor on the tab itself.

### Non-Responsibilities

Capability Explorer does not perform data fetching, filtering, sorting, pagination, routing, analytics, or screen-specific business logic. It also does not infer who requested or answered an example: party-specific values are supplied by the item, and missing values fall back to the shared labels and marks.

## Architecture Overview

The implementation has three presentation layers and a shared content model:

1. `CapabilityExplorer` is the public orchestration component.
2. `CapabilityExplorerSkeleton` mirrors both responsive layouts while content loads.
3. `Example`, `ExampleSkeleton`, `Highlights`, and `JobHeadSkeleton` provide focused rendering units.
4. Shared design-system components provide buttons, icons, avatars, truncation, loading scopes, skeletons, and carousel behavior.

```mermaid
flowchart LR
    Props["CapabilityExplorerProps"] --> Orchestrator["CapabilityExplorer"]
    Orchestrator --> Breakpoint["useContentLgUp"]
    Orchestrator --> Scope["useLoadingScope"]
    Orchestrator --> WideView["Large-screen explorer"]
    Orchestrator --> CompactView["SnapCarousel cards"]
    Orchestrator --> Skeleton["CapabilityExplorerSkeleton"]
    WideView --> Example["Example"]
    WideView --> Highlights["Highlights"]
    CompactView --> Example
    Skeleton --> ExampleSkeleton["ExampleSkeleton"]
    Skeleton --> LoadingItems["LoadingItems and skeleton primitives"]
    WideView --> DesignSystem["Buttons, icons, truncation, avatars"]
    CompactView --> DesignSystem
```

## Data Model

### Capability Explorer Item

`CapabilityExplorerItem` represents one product job:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Stable key used by `activeId`, carousel keys, and tab IDs. |
| `title` | `string` | Capability name shown in the list, card, and detail panel. |
| `iconName` | `string` optional | Icons-v2 name used to render the capability icon. |
| `intro` | `string` | Short explanation of the capability. |
| `highlights` | `readonly string[]` optional | Supporting bullets; only the first three are displayed. |
| `caption` | `string` optional | Secondary line, such as what the capability is built on. |
| `badge` | `ReactNode` optional | Host-provided mark beside the title. |
| `example` | object or `null` optional | Request and outcome example, with optional party overrides. |
| `footer` | `ReactNode` optional | Content pinned below the screen within the fixed panel or card. |

The item model keeps content flexible while leaving the visual shell consistent. The product screen is not embedded in the item; it is produced by the `renderScreen` callback so the host can select the appropriate view for each item.

### Example Parties

`CapabilityExampleParty` describes one side of an example conversation:

- `name` overrides the shared requester or responder label.
- `note` adds a secondary description beside the name.
- `mark` supplies the host's avatar or agent mark.

When an item does not provide a party-specific value, the component falls back independently for each field. The requester and responder marks are rendered in a fixed 24-pixel area so the example layout remains aligned.

### Labels

`CapabilityExplorerLabels` contains accessible and visible text supplied by the host:

- `list` labels the capability list or carousel.
- `requester` and `responder` identify the two example turns.
- `requesterNote` and `responderNote` provide optional secondary party text.
- `previous` and `next` label carousel controls.

This makes the component localizable without embedding product-specific names in the library.

## Responsive Rendering

The breakpoint hook determines the complete layout rather than merely changing individual styles. When the breakpoint is not yet known, the component renders a skeleton to avoid briefly rendering both layouts or shifting the page.

```mermaid
flowchart TD
    Start["Capability Explorer receives props"] --> ScopeCheck{{"Loading scope or loading prop?"}}
    ScopeCheck -->|"Yes"| Loading["Render loading skeleton"]
    ScopeCheck -->|"No"| EmptyCheck{{"No capability items?"}}
    EmptyCheck -->|"Yes"| Null["Render nothing"]
    EmptyCheck -->|"No"| Breakpoint["Read content-large breakpoint"]
    Breakpoint --> UnknownCheck{{"Breakpoint unknown?"}}
    UnknownCheck -->|"Yes"| MeasuredSkeleton["Render skeleton using item count"]
    UnknownCheck -->|"No"| LayoutCheck{{"Content-large screen?"}}
    LayoutCheck -->|"Yes"| TabPanel["Render vertical tab list and detail panel"]
    LayoutCheck -->|"No"| Carousel["Render snap carousel cards"]
```

### Large-Screen Layout

The large-screen layout uses a two-column grid:

- The left column is a scrollable vertical `tablist` with a maximum width of 360 pixels.
- The right column is a fixed-height panel containing the active capability.
- The detail panel is 824 pixels high.
- The top area contains the title, intro, highlights, and optional example.
- The screen area occupies the main 420-pixel section.
- An optional footer occupies a 52-pixel area at the bottom.

The active item is selected by comparing each item's ID with `activeId`. If no item matches, `activeIndex` is clamped to zero and the first item becomes the displayed item, while the host is still responsible for correcting its controlled state.

### Compact Layout

The compact layout delegates item presentation and movement to `SnapCarousel`:

- Each capability is an equal-height card with a 700-pixel frame.
- Cards use an 86-percent basis so the next card can peek into view.
- The compact product screen is rendered with `{ compact: true }`.
- The active item is used as the carousel focus index.
- Carousel labels and controls come from the host-provided labels.
- The carousel receives stable keys from `item.id`.

## Selection And Interaction Flow

The component is controlled: a click or keyboard action calls `onActiveChange`, and the host supplies the resulting `activeId` back on the next render.

```mermaid
sequenceDiagram
    participant User as User
    participant Explorer as Capability Explorer
    participant Host as Host state
    participant Panel as Active panel or card
    User->>Explorer: Select capability or move focus
    Explorer->>Host: onActiveChange(item.id)
    Host-->>Explorer: New activeId
    Explorer->>Panel: Render selected item
    Panel-->>User: Show copy, example, screen, and footer
```

### Keyboard Navigation

The large-screen tab list implements roving focus:

- The selected tab has `tabIndex=0`.
- All other tabs have `tabIndex=-1`.
- `ArrowDown` moves to the next item and wraps to the first.
- `ArrowUp` moves to the previous item and wraps to the last.
- `Home` moves to the first item.
- `End` moves to the last item.
- The selected tab is focused after a keyboard selection.

The handler prevents the browser's default behavior only for recognized navigation keys. Other keys continue through normal browser and assistive-technology handling.

### Accessibility Relationships

The large-screen layout exposes:

- A vertical `tablist` labeled by `labels.list`.
- One `tab` per capability with `aria-selected`, `aria-controls`, and a stable ID from `capabilityTabId`.
- One `tabpanel` with a stable panel ID and `aria-labelledby` pointing to the active tab.

`capabilityTabId(id)` returns `${id}-tab`. This is deliberately distinct from the capability's own ID because the host may use the capability ID for a page anchor or hash target.

## Content Rendering Details

### Capability Header

A header may contain an icon tile, title, badge, and caption. The title is truncated to protect the fixed layout. On the large-screen list, the selected item receives the active card tone and cyan icon treatment; inactive items retain secondary text and reveal the chevron only for the selected item.

### Introduction And Highlights

The detail panel shows the title and introduction with line limits. Highlights are rendered as a one-column list with a cyan check icon. Empty or missing highlights produce no highlight list. More than three highlights are intentionally ignored to preserve the fixed panel geometry.

### Examples

An example consists of two stacked turns:

1. The requester name, optional note, and quoted request.
2. A separated responder turn with name, optional note, a check icon, and outcome.

Both request and outcome are truncated to two lines. The example is omitted entirely when `example` is absent or `null`; on large screens this also allows the introduction area to use a single column.

### Product Screens

`renderScreen` is called for the active large-screen item with `compact: false` and for every compact card with `compact: true`. The callback receives the complete item, allowing the host to render different levels of detail without duplicating selection logic.

### Footers

The footer is optional. In the compact card it is pushed to the bottom with an auto margin. In the large-screen panel it occupies the fixed footer area. This preserves alignment between capabilities with and without footer content.

## Loading Behavior

Capability Explorer has two loading entry points:

- The explicit `loading` prop indicates that the host's capability read is in progress.
- `useLoadingScope` detects when an enclosing page loading scope already owns the loading announcement.

When either state is active, the component returns `CapabilityExplorerSkeleton`. The skeleton draws both responsive forms in CSS-controlled containers, allowing the eventual layout to occupy the same geometry. When nested inside an existing loading scope, the skeleton does not announce a second loading region.

The default skeleton count is eight jobs. Hosts can pass `skeletonCount` to match the expected query limit. The deprecated `fold` prop is not used; skeleton rows are drawn from `skeletonCount` and are not folded.

The skeleton mirrors the important loaded dimensions:

| Layout element | Fixed size or rule |
| --- | --- |
| Large-screen panel | 824 pixels high |
| Large-screen top area | 256 pixels high |
| Large-screen screen area | 420 pixels high |
| Large-screen footer | 52 pixels high |
| Compact card | 700 pixels high |
| Example marks | 24 pixels |
| Highlight rows | Three maximum |
| Compact slide width | 86 percent basis |

```mermaid
flowchart LR
    Query["Host capability query"] --> Scope["Loading scope"]
    Scope --> Announce["LoadingRegion announcement"]
    Scope --> ListSkeleton["Capability list skeleton"]
    Scope --> PanelSkeleton["Capability panel skeleton"]
    ListSkeleton --> Stable["Stable layout dimensions"]
    PanelSkeleton --> Stable
    Stable --> Loaded["Loaded capability content"]
```

## Dependency Roles

The implementation composes existing frontend-core primitives rather than implementing equivalent behavior locally:

| Dependency | Role in Capability Explorer |
| --- | --- |
| `useContentLgUp` | Determines whether the large-screen layout is active. |
| `TILE_SIZE` | Supplies the standard icon tile sizing token. |
| `cn` | Combines conditional utility classes. |
| `AgentAvatar` and `SquareAvatar` | Render responder and requester marks, including loading avatars. |
| `EntityIcon` | Resolves an icons-v2 name into the capability icon. |
| `Chevron02RightIcon` and `CheckIcon` | Render selection and completion affordances. |
| `LoadingRegion` and unified skeletons | Provide loading announcements and visual placeholders. |
| `Button` and `BUTTON_KIND_CLASS` | Provide the accessible row treatment for large-screen tabs. |
| `LoadingItems` and `useLoadingScope` | Coordinate repeated skeleton rows and nested loading state. |
| `SnapCarousel`, `SnapCarouselControls`, and `SnapCarouselSlide` | Provide compact carousel movement, controls, and loading slides. |
| `TruncateText` | Enforces line limits and overflow behavior for variable content. |

These dependencies place Capability Explorer within the broader frontend component library's design system and loading conventions.

## State And Invariants

The component maintains only a DOM reference to the tab list. Capability selection is controlled externally. The following invariants shape the implementation:

- An empty item collection returns no UI.
- A missing or unmatched active ID displays the first item on large screens.
- The host remains the source of truth for the selected ID.
- The item ID is a data key, not the ID of the host's page anchor.
- Loaded and loading layouts use matching fixed-height boxes to minimize layout shift.
- The same content model powers both responsive layouts.
- Optional example and footer content never changes the overall panel or card height.
- At most three highlights are displayed.
- Every carousel item uses its stable capability ID as its key.

## Extension Guidance

When adding a capability, provide a stable `id`, concise `title`, and `intro`, then add optional presentation data as needed. Prefer host-owned marks and footer nodes over introducing product-specific assumptions into the shared component. If the capability has a screen, implement the screen in the host's `renderScreen` callback and support both compact and full rendering modes.

When adding labels, extend `CapabilityExplorerLabels` so accessible text remains host-controlled and localizable. When changing fixed dimensions, update both loaded and skeleton layouts together; otherwise the transition from loading to loaded content may shift the page.

When changing selection behavior, preserve the distinction between the host anchor ID and `capabilityTabId`. A capability's hash or page anchor must not land inside the tab list.

## Operational Summary

Capability Explorer is a presentation boundary between capability content and the frontend design system. The host supplies what a capability means and which screen represents it. Capability Explorer supplies a consistent, responsive, accessible way to browse those capabilities, with controlled selection, keyboard navigation, carousel behavior, and loading states that preserve the final layout.
