# Tab Navigation

The Tab Navigation module provides a reusable React tab bar for OpenFrame frontend surfaces. It combines tab presentation, responsive overflow behavior, active-state indicators, loading placeholders, optional vertical navigation, URL synchronization, and deferred tab-body rendering in one component API.

The module is implemented in [`tab-navigation.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tab-navigation.tsx). It belongs to the frontend UI component family and is represented in the module tree under `ui-tab-navigation-selector-table`.

## Purpose And Scope

Tab Navigation solves more than selecting one item from a list. It provides a consistent interaction contract for tabbed pages:

- Tabs can be controlled by the parent or synchronized with a query parameter.
- The tab strip remains responsive when labels overflow horizontally.
- The active underline is measured from the rendered tab and animated between tabs.
- Tabs can display icons, avatars, status dots, badges, tooltips, secondary labels, progress, and custom accent colors.
- Loading states preserve the approximate geometry of the eventual tab strip.
- A vertical orientation delegates row behavior to `VerticalTabList`.
- Slow tab bodies can remain visible while the next body is prepared, with an explicit stale-state signal.

The module does not own tab-panel data fetching. Callers provide the tab definitions and may render the selected panel through the `children` render prop.

## Exported Core Types

### TabItem

`TabItem` describes one navigable tab:

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identifier used for selection and URL values. |
| `label` | `string` | Primary visible label. |
| `icon` | `React.ComponentType<React.SVGProps<SVGSVGElement>>` | Optional leading icon. |
| `component` | `React.ComponentType<any>` | Optional panel component supplied by the embedding application. |
| `indicator` | `success \| warning \| error` | Optional status dot. |
| `badge` | `string` | Optional badge appended to the label and included in the accessible name. |
| `tooltip` | `string` | Optional description displayed on hover and focus. |
| `sublabel` | `string` | Optional quieter secondary line. |
| `avatar` | `React.ReactNode` | Optional leading avatar or logo, preferred over `icon`. |
| `progress` | `number` | Optional active-tab progress fraction, clamped to the range 0–1. |
| `accent` | `string` | Optional CSS color for the active icon and underline. |
| `href` | `string` | Optional vertical-navigation destination or related row link. |

The `component` field intentionally remains broad because a heterogeneous tab list cannot express every embedding application's panel prop type. Consumers with required panel props should type their own surrounding tab-panel contract rather than assuming that `TabItem` validates those props.

### TabNavigationUrlSyncOptions

`TabNavigationUrlSyncOptions` configures URL-driven selection:

| Property | Default | Description |
| --- | --- | --- |
| `paramName` | `tab` | Query-string parameter containing the selected tab ID. |
| `replaceState` | `true` | Uses replacement navigation when true; uses push navigation when false. |

The public component also supports the `TabNavigationVariant` values `default` and `admin`. The variant changes the visual treatment of the strip, while `TabNavigationVariantProvider` supplies a default variant to descendants.

## Architecture Overview

The implementation separates concerns into a navigation body, a memoized horizontal bar, loading presentation, and optional vertical-list presentation.

```mermaid
flowchart TD
    Consumer["Embedding Page"] --> Navigation["TabNavigation"]
    Navigation --> Mode["URL Sync Selection"]
    Mode --> Body["TabNavigationBody"]
    Body --> Bar["Memoized TabBar"]
    Body --> Skeleton["TabNavigationSkeleton"]
    Body --> Vertical["VerticalTabList"]
    Body --> Panel["Deferred Tab Body"]
    Bar --> Button["Tab Buttons"]
    Bar --> Indicator["Measured Underline"]
    Bar --> Overflow["Horizontal Overflow And Fades"]
    Mode --> Router["Router Query Update"]
    Panel --> Stale["isStale State"]
```

### `TabNavigation`

`TabNavigation` is the public entry point. It deliberately chooses between two component paths:

- Without `urlSync`, it renders `TabNavigationBody` with no search-parameter hook.
- With `urlSync`, it renders `UrlSyncedTabNavigation`, which reads search parameters before passing them to the body.

This split prevents ordinary controlled tab bars from opting into browser-rendered search-parameter behavior and keeps non-URL tab pages suitable for static or CDN-oriented rendering.

### `TabNavigationBody`

The body resolves the active tab, handles controlled or URL-synced changes, selects horizontal versus vertical presentation, determines loading behavior, and invokes the panel render prop.

It uses `TabNavigationVariantContext` when the caller does not provide an explicit `variant`. `TabNavigationVariantProvider` is useful when a layout contains multiple bars with the same visual style.

### `TabBar`

`TabBar` is memoized with `memo`. Scroll position, resize measurements, overflow fades, and underline placement are local to this component. Keeping those concerns below `TabNavigationBody` prevents a heavy tab panel from re-rendering merely because the user scrolls the tab strip.

### Loading Presentation

`TabNavigationSkeleton` reproduces the strip's approximate structure using `LoadingItems`, `UnifiedSkeleton`, and `TextLineSkeleton`. It can represent avatar-leading tabs and tabs with sublabels. If `staticLabels` is enabled while loading, the real bar is rendered inert instead of replaced with skeleton rows, preserving static labels without allowing interaction.

## Selection Modes

### Controlled Mode

Controlled mode is the default. The caller supplies `activeTab` and receives changes through `onTabChange`.

```tsx
<TabNavigation
  tabs={tabs}
  activeTab={activeTab}
  onTabChange={setActiveTab}
/>
```

The component does not maintain the selected ID in this mode. The parent remains the source of truth.

### URL-Synchronized Mode

Set `urlSync` to `true` or to an options object to make the query string the navigation boundary.

```tsx
<TabNavigation
  tabs={tabs}
  urlSync={{ paramName: 'section', replaceState: true }}
  defaultTab="overview"
/>
```

The initial selection is resolved in this order:

1. A valid tab ID from the configured query parameter.
2. `defaultTab`, when supplied and available as a fallback value.
3. The first tab in the array.
4. An empty string when no tab is available.

When a user clicks a tab, the component updates its internal selection immediately, records the pending URL value, and schedules router navigation in a transition. The navigation uses `scroll: false`, so changing a query parameter does not move the page to its top.

The synchronization effect distinguishes three cases:

1. The URL value is one of the component's own pending writes, so it is acknowledged without moving the active tab backward.
2. The URL has not changed, but the tab list has changed, so the current value is revalidated against the new tab IDs.
3. The URL changed externally, such as through back navigation or another link, so the URL wins and pending writes are discarded.

This pending-write queue prevents a delayed router update from undoing a fast tab click.

## Tab Bar Behavior

### Active Underline Measurement

The bar stores one underline element for the entire strip. It measures the active button's `offsetLeft` and `offsetWidth`, then positions the underline with a translation and an actual width.

This approach is important because tab widths depend on label content, responsive typography, badges, avatars, and sublabels. A layout effect measures the first position before paint, avoiding an entrance animation from the left edge when a deep link opens a later tab. Subsequent tab changes animate the underline unless reduced motion is requested.

The measurement is refreshed when:

- The active tab or tab list changes.
- The strip is resized through `ResizeObserver`.
- Web fonts finish loading and may change label widths.

An unknown active ID or empty tab list collapses the underline instead of leaving it under a previously selected button.

### Horizontal Overflow

The tab row is horizontally scrollable while its scrollbar is hidden. The component supports trackpad gestures, native horizontal scrolling, and mouse wheels. A vertical wheel delta is converted to horizontal movement when the strip can consume it; at either edge, the event is allowed to bubble so the page can continue scrolling.

Left and right fades appear when content overflows in the corresponding direction. `showLeftGradient` and `showRightGradient` can force a fade even when the browser reports no overflow. The bottom border adapts to the fades with a matching gradient.

When the active tab changes, the bar nudges only the strip viewport far enough to reveal the selected button. The first placement uses instant scrolling, while later changes use smooth scrolling.

### Progress Tabs

If the active tab has a `progress` value, the underline becomes a progress line. Values are clamped to 0–1. A new run starts empty, waits for two animation frames so the empty state is painted, and then grows linearly to the target. A decreasing value or a change to another tab starts a new run rather than animating backward from the previous tab.

Without `progress`, the underline represents selection and spans the full active tab. With `progress`, it grows from the active tab's leading edge.

### Variants And Layout

The `default` variant uses adjacent tabs and relies primarily on the underline. The `admin` variant adds spacing and an accent fade for active and hovered tabs.

Additional layout controls include:

- `stretchTabs`: gives tabs equal flexible width.
- `tabAlign="start"`: aligns content to the leading edge, useful for stretched tabs.
- `shadowClassName`: chooses the color used by overflow fades.
- `className`: styles the outer strip frame.
- `progressTransitionMs`: controls progress-line duration.

## Tab Content And Deferred Rendering

The `children` render prop receives the deferred active tab ID and an object containing `isStale`.

```tsx
<TabNavigation tabs={tabs} activeTab={activeTab} onTabChange={setActiveTab}>
  {(tabId, { isStale }) => (
    <section data-stale={isStale || undefined}>
      {renderPanel(tabId)}
    </section>
  )}
</TabNavigation>
```

The bar changes immediately on click, but the body uses `useDeferredValue`. If the newly selected panel suspends or takes time to load, the previous panel can remain visible while the new panel becomes ready. During that interval, `isStale` is true because the bar's active ID differs from the deferred body ID.

Consumers should use `isStale` to dim or annotate old content when stale data could be mistaken for the newly selected panel. Expensive panel rendering should also be memoized because the render prop can run for both the previous and next IDs during a transition.

## Loading And Accessibility Behavior

The loading decision combines the explicit `loading` prop with the nearest loading scope. Horizontal loading has two forms:

- Skeleton mode draws the configured number of placeholder tabs.
- Static-label mode draws the real bar with `aria-hidden` and `inert`, making it visible but non-interactive.

Skeleton geometry can be described explicitly with `skeletonCount`, `skeletonAvatar`, and `skeletonSublabel`. When omitted, these are inferred from the loaded `tabs` array where possible.

Tab buttons use the shared `Button` tab styling and expose active state through `data-state="active"`. A badge is added to the tab's accessible label in the form `Label (Badge)`. Tooltips are attached to the tab itself, so focus and hover reveal the same description without moving click ownership away from the button. Status dots are decorative visual indicators and are positioned on avatars or icons, or inline for text-only tabs.

For vertical navigation, callers can provide `label` and `panelId`; the delegated `VerticalTabList` uses these values to establish the relationship between the list and its panel.

## Vertical Orientation

Set `orientation="vertical"` to delegate presentation to `VerticalTabList`:

```tsx
<TabNavigation
  orientation="vertical"
  tabs={tabs}
  activeTab={activeTab}
  onTabChange={setActiveTab}
  label="Settings sections"
  panelId="settings-panel"
/>
```

Vertical mode keeps selection handling, URL synchronization, loading state, and auto-advance decisions in `TabNavigationBody`, while the list component owns row layout and vertical interaction. `autoAdvance` can provide scenario-player behavior, and `skeletonRowAvatar` supplies the placeholder visual for unread rows.

## Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Bar as TabBar
    participant Body as TabNavigationBody
    participant Router
    participant Panel as Deferred Panel
    User->>Bar: Selects a tab
    Bar->>Body: Sends tab ID
    Body->>Body: Updates visible active ID
    Body->>Bar: Re-renders underline immediately
    Body->>Router: Schedules query update when URL sync is enabled
    Body->>Panel: Defers selected panel ID
    Panel-->>Body: Reports stale state until ready
    Panel-->>Body: Renders the selected panel when ready
```

## Utility Functions

### `getTabById`

`getTabById(tabs, tabId)` returns the matching `TabItem` or `undefined`. It performs a simple first-match lookup by `id`.

### `getTabComponent`

`getTabComponent(tabs, tabId)` returns the selected tab's `component`, or `null` when the tab or component is absent. This is useful for callers that map tab IDs to panel components without duplicating lookup logic.

## Integration Guidance

Use Tab Navigation when the selected view is a small, stable set of sibling destinations. Keep tab IDs stable because they are used by controlled state, URL values, active-button lookup, and deferred panel rendering.

Recommended practices:

- Provide an explicit `defaultTab` for URL-synced bars whose tab list may load asynchronously.
- Use `staticLabels` only when labels are configuration rather than data being fetched.
- Use `isStale` when panels can suspend or when old content would be misleading during a transition.
- Prefer `avatar` when the leading visual is not an SVG icon; it takes precedence over `icon`.
- Keep progress values on the active tab and start a run above zero when the UI should show an initial filled segment.
- Avoid changing tab IDs while a URL navigation is in flight unless the list itself genuinely changed.
- Use `TabNavigationVariantProvider` at a layout boundary when several bars share the same visual variant.

## Component Relationships

The module relies on shared frontend primitives for buttons, tags, tooltips, loading scopes, skeletons, class merging, navigation shims, and vertical tab rows. It does not introduce a data store or persistence layer. URL persistence is performed through the application's navigation adapter, while panel data and panel loading remain the responsibility of the embedding feature.

```mermaid
flowchart LR
    Definitions["TabItem Definitions"] --> Selection["Active Tab Resolution"]
    Selection --> Presentation["Horizontal Bar Or Vertical List"]
    Presentation --> Interaction["Click, Wheel, Focus, Tooltip"]
    Interaction --> Selection
    Selection --> Url["Optional Query Parameter"]
    Selection --> Body["Deferred Panel Render Prop"]
    Loading["Loading Scope Or Loading Prop"] --> Presentation
    Variant["Variant Provider"] --> Presentation
```

## Operational Summary

Tab Navigation is a presentation and interaction boundary for tabbed OpenFrame frontend features. Its most important design decisions are the split between URL-aware and URL-free rendering, memoization of the strip, measured underline placement, protection against stale URL writes, and deferred panel rendering with an explicit stale signal. Together these decisions keep tab feedback immediate while allowing complex panels and asynchronously loaded tab sets to remain stable and accessible.
