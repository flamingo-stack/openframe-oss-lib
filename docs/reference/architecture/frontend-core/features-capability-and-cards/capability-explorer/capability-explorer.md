# Capability Explorer

The Capability Explorer is a responsive React component for presenting the jobs a product can perform. It combines a capability list, explanatory copy, optional highlights, a conversational request-and-outcome example, and a product screen supplied by the host application.

The component is intentionally data-driven: the host owns capability data, the selected capability, URL or hash synchronization, avatars, labels, and the screen renderer. Capability Explorer owns the presentation, responsive layout, keyboard interaction, loading skeletons, truncation, and carousel behavior.

Source: [Capability Explorer implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/capability-explorer.tsx)

## Purpose And Scope

Capability Explorer is designed for a product or marketing surface where users need to understand several related capabilities without leaving the current page. It supports two presentation modes:

- On content widths at or above the `lg` breakpoint, a vertical tab list appears beside one fixed-height detail panel.
- Below the `lg` breakpoint, capabilities appear as equal-height cards in a swipeable snap carousel.

Each capability can provide:

- A stable identifier and title.
- An optional icons-v2 icon and badge.
- Introductory text and up to three displayed highlights.
- An optional caption such as the technology or product layer behind the capability.
- An optional conversational example with requester and responder metadata.
- An optional footer describing what the capability is built on or replaces.
- A host-rendered product screen in compact or full-size form.

Capability Explorer does not fetch data, choose a capability by itself, create the page anchor targeted by a URL hash, or define the contents of the product screen.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host page"] --> Data["Capability items"]
    Host --> State["activeId and onActiveChange"]
    Host --> Renderer["renderScreen"]
    Data --> Explorer["Capability Explorer"]
    State --> Explorer
    Renderer --> Explorer
    Explorer --> Breakpoint{{"Content width"}}
    Breakpoint -->|"Large"| Tabs["Vertical tab list and detail panel"]
    Breakpoint -->|"Small"| Carousel["Snap carousel of capability cards"]
    Explorer --> Loading["Loading scope and skeletons"]
    Explorer --> A11y["Tab, carousel, and keyboard semantics"]
```

The component is a presentation boundary between host-owned content and shared frontend primitives. Its main dependencies are the frontend core breakpoint hook, sizing and class utilities, icon and avatar components, loading primitives, button styles, snap-carousel primitives, and truncation components.

## Core Contracts

### CapabilityExplorerItem

`CapabilityExplorerItem` describes one product capability.

| Field | Type | Behavior |
| --- | --- | --- |
| `id` | `string` | Stable identity used by `activeId`, selection changes, carousel keys, and the generated tab id. |
| `title` | `string` | Capability name shown in the list, card, and detail panel. |
| `iconName` | `string` optional | Icons-v2 name used to render the capability icon tile. |
| `intro` | `string` | Main explanatory copy. It is clamped differently by layout. |
| `highlights` | `readonly string[]` optional | Only the first three entries are rendered in the large detail panel. |
| `caption` | `string` optional | Secondary line below the title, commonly used for a “built on” description. |
| `badge` | `ReactNode` optional | Host-provided mark displayed beside the title. |
| `example` | object or `null` optional | Optional requester and responder exchange. |
| `footer` | `ReactNode` optional | Optional line pinned near the bottom of the rendered capability. |

The `example` object contains `request`, `outcome`, and optional `requester` and `responder` parties. A party can provide a name, note, mark, and loading state. If a party omits a value, the component falls back to the matching value in `CapabilityExplorerLabels` or to the host-level mark.

### CapabilityExampleParty

`CapabilityExampleParty` lets a capability override the identity shown for either side of an example while preserving the host’s visual language. The `mark` is rendered in a fixed 24-pixel container. When `loading` is true, the name becomes a text skeleton while the supplied host mark remains responsible for its visual loading state.

### CapabilityExplorerLabels

Labels are required for accessible and localized text:

- `list` names the capability list or carousel for assistive technology.
- `requester` names the default requester.
- `responder` names the default responder.
- `requesterNote` and `responderNote` provide optional secondary identity text.
- `previous` and `next` label carousel controls when supplied.

### CapabilityExplorerProps

The required props are:

- `items`: ordered capability data.
- `labels`: accessible and display labels.
- `activeId`: host-controlled selected capability id.
- `onActiveChange`: callback invoked when the user selects or navigates to a capability.
- `renderScreen`: callback that receives the item and `{ compact }`, then returns the host-owned product screen.

Optional props provide requester and responder fallback marks, loading state, skeleton count, and a custom class name. `fold` is retained for compatibility but is deprecated and ignored.

## Component Interaction

```mermaid
sequenceDiagram
    participant Host as Host page
    participant Explorer as Capability Explorer
    participant Screen as Screen renderer
    participant User as User

    Host->>Explorer: items, labels, activeId, callbacks
    Explorer->>Screen: renderScreen(active, compact=false)
    Explorer-->>User: Large tab panel or small carousel
    User->>Explorer: Click, swipe, or keyboard navigation
    Explorer->>Host: onActiveChange(nextId)
    Host->>Explorer: Updated activeId
    Explorer->>Screen: renderScreen(nextItem, layout option)
    Explorer-->>User: Updated capability view
```

The selection is controlled rather than internal. This allows a host to synchronize the selected capability with a URL hash, analytics state, or another page section. The component deliberately does not put the capability’s own `id` on a list element because the host owns the page anchor that a link targets. It generates a separate tab id with `capabilityTabId`.

## Large-Screen Layout

When `useContentLgUp` reports a large content width, the component renders a two-column layout:

1. A scrollable vertical tab list, capped at 360 pixels wide.
2. A fixed-height detail panel containing the selected capability.

The panel has a height of 824 pixels. Its top section is 256 pixels high and contains the title, intro, highlights, and optional example. The product screen occupies a 420-pixel region. An optional footer occupies a 52-pixel region.

```mermaid
flowchart TD
    Large["Large content width"] --> TabList["Vertical tab list"]
    TabList --> Selected["Selected capability"]
    Selected --> Top["Title, intro, highlights, and example"]
    Selected --> Product["Full product screen"]
    Selected --> Footer["Optional footer"]
    TabList -->|"Arrow keys, Home, End, or click"| Change["onActiveChange"]
    Change --> Selected
```

### Tab Semantics

The list uses `role="tablist"` with vertical orientation. Each capability is a `role="tab"` with:

- A generated id from `capabilityTabId(item.id)`.
- `aria-selected` reflecting the controlled active item.
- `aria-controls` pointing to the shared panel id.
- Roving tab focus: the selected tab has `tabIndex={0}`, while other tabs have `tabIndex={-1}`.
- An active state and visible chevron for the selected item.

The panel uses `role="tabpanel"` and points back to the selected tab with `aria-labelledby`.

### Keyboard Navigation

The list handles the following keys:

| Key | Result |
| --- | --- |
| `ArrowDown` | Moves to the next item, wrapping to the first item. |
| `ArrowUp` | Moves to the previous item, wrapping to the last item. |
| `Home` | Selects the first item. |
| `End` | Selects the last item. |

Navigation prevents the browser’s default behavior, invokes `onActiveChange`, and moves focus to the newly selected tab. Other keys are left untouched.

## Small-Screen Layout

Below the `lg` content breakpoint, Capability Explorer delegates the horizontal interaction model to `SnapCarousel`. Each item becomes a card slide with an 86 percent basis so the next card can peek into view. The carousel receives the active item’s index as `focusIndex`, allowing controlled selection to bring the corresponding card into view without scrolling the page.

Each card has a fixed 700-pixel height and contains:

1. The icon tile, title, badge, and caption.
2. Three-line introductory copy.
3. The compact product screen.
4. The optional conversation example.
5. The optional footer pinned to the remaining space.

The carousel receives `labels.list`, `labels.previous`, and `labels.next` for accessible labeling and control text. Its own autoplay and motion policy remain encapsulated by the shared carousel primitive; Capability Explorer only supplies the item data and active focus index.

## Product Screen Rendering

The host supplies `renderScreen(item, { compact })`. Capability Explorer calls it in two contexts:

- `compact: true` for the small-screen card carousel, where the screen is placed in the card’s compact screen region.
- `compact: false` for the large-screen detail panel, where the screen receives the full available screen region.

This contract keeps product-specific screens outside the explorer. A host can therefore reuse the same capability data with different screenshots, interactive previews, or responsive screen components without changing Capability Explorer’s selection and loading logic.

## Loading Behavior

Capability Explorer renders its own layout-matched skeleton rather than disappearing while capability data is read. There are three loading paths:

1. If the surrounding loading scope is active, the explorer renders a skeleton without announcing a second loading region.
2. If `loading` is true, it renders and announces its own `LoadingRegion`.
3. If the breakpoint is not measured yet, it renders a skeleton based on the item count so both responsive layouts remain visually stable.

The default skeleton count is eight jobs. Hosts can provide `skeletonCount` to match the query limit or expected result count. The deprecated `fold` prop has no effect.

```mermaid
stateDiagram-v2
    [*] --> LoadingScope
    LoadingScope --> Skeleton: scope active or loading true
    LoadingScope --> MeasureBreakpoint: data available
    MeasureBreakpoint --> Skeleton: width unknown
    MeasureBreakpoint --> Empty: items empty
    MeasureBreakpoint --> LargeLayout: width is large
    MeasureBreakpoint --> SmallLayout: width is small
    Skeleton --> LargeLayout: data and width available
    Skeleton --> SmallLayout: data and width available
    Empty --> [*]
    LargeLayout --> [*]
    SmallLayout --> [*]
```

The skeleton mirrors the loaded geometry: list rows, card dimensions, panel sections, product-screen space, and conversation turns. This prevents layout movement when data arrives. Loading announcements use the label “Loading capabilities” inside the component’s loading region.

## Empty And Invalid Selection Behavior

If `items` is empty, the component returns `null`; it does not render an empty list or panel.

On the large layout, an unknown `activeId` falls back to the first item through the calculated active index. On the small layout, the carousel receives the result of `findIndex`; the shared carousel is responsible for interpreting that focus index. Hosts should keep `activeId` synchronized with an item id to provide predictable selection and URL behavior.

## Visual And Layout Invariants

The implementation uses fixed geometry to keep the selected capability from shifting when content changes:

- Large detail panel: 824 pixels high.
- Large top content region: 256 pixels high.
- Large product-screen region: 420 pixels high.
- Large optional footer region: 52 pixels high.
- Small card: 700 pixels high.
- Example mark container: 24 by 24 pixels.
- Highlight limit: three entries.

Text is truncated with `TruncateText` rather than allowed to expand the fixed regions. Intro text, titles, captions, request text, outcome text, and highlights therefore remain within the intended visual rhythm.

## Data Flow And Ownership

```mermaid
flowchart LR
    Source["Host data source"] --> Items["CapabilityExplorerItem[]"]
    Source --> Active["URL or page state"]
    Items --> Content["Titles, copy, examples, footer"]
    Active --> Selection["activeId"]
    Content --> Explorer["Capability Explorer"]
    Selection --> Explorer
    Explorer --> Callback["onActiveChange"]
    Callback --> Active
    Explorer --> Render["renderScreen"]
    Render --> Screen["Host-owned product screen"]
```

Ownership boundaries are important:

- The host owns data retrieval and mutation.
- The host owns the selected id and any URL synchronization.
- The host owns the content and visual identity of requester and responder marks.
- The host owns the product screen implementation.
- Capability Explorer owns layout, accessibility wiring, responsive switching, loading geometry, and user selection events.

## Integration Guidance

A host integrating Capability Explorer should:

1. Supply stable, unique `id` values for every item.
2. Keep `activeId` synchronized with an existing item where possible.
3. Implement `onActiveChange` as the single selection update path.
4. Provide a meaningful `labels.list` and localized requester and responder labels.
5. Pass `requesterMark` and `responderMark` when examples commonly use shared identities.
6. Use item-level party marks when a particular example names a different person or agent.
7. Return a compact screen from `renderScreen` when `compact` is true rather than relying on CSS alone.
8. Use `skeletonCount` when the host knows the number of jobs being queried.
9. Keep titles, captions, and highlight text short enough to remain useful when truncated.
10. Treat `footer` as optional content that must tolerate a constrained fixed-height region.

## Testing Considerations

Tests and host-level verification should cover:

- Empty items render nothing.
- The selected item is reflected in `aria-selected`, `aria-labelledby`, and `aria-controls`.
- Clicking a tab calls `onActiveChange` with the item id.
- Arrow, Home, and End keys select and focus the expected tab, including wraparound.
- The selected item is rendered with `compact: false` on large screens.
- Carousel cards are rendered with `compact: true` on small screens.
- The active carousel focus index tracks `activeId`.
- Only three highlights are displayed.
- Missing examples and footers do not create empty visual regions.
- Loading scope, explicit loading, and unknown breakpoint states render skeletons.
- A supplied `skeletonCount` controls the number of loading rows and cards.
- An item-specific party overrides the corresponding default label, note, and mark.
- Long titles, captions, requests, outcomes, and highlights remain contained by truncation.

## Related Module Context

Capability Explorer is a child of the frontend feature area that groups capability presentation and cards. It consumes shared frontend primitives for breakpoints, icons, avatars, loading, buttons, carousels, and text truncation. Those primitives are intentionally not reimplemented here; changes to their accessibility or sizing contracts can affect Capability Explorer’s layout and behavior.

The component is published as part of the OpenFrame frontend core package, which is the frontend library artifact produced by this repository. The published artifact and its downstream consumers are maintained at the repository level; this module itself has no server-side or persistence dependency.
