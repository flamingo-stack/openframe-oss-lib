# Ui Vertical Tab List

The Ui Vertical Tab List module provides an accessible, responsive vertical navigation component for sentence-length tab labels. It renders the same tab model in two presentation modes: links on narrow layouts where a companion panel cannot fit, and ARIA tabs on larger layouts where the selected tab controls one panel.

The module also supports loading placeholders, custom row rendering, optional avatars and icons, keyboard navigation, and timed auto-advance indicators. Its implementation is part of the OpenFrame Frontend Core package and is defined in [`vertical-tab-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/vertical-tab-list.tsx).

## Purpose and Scope

Ui Vertical Tab List is intended for content strips and detail views whose tab labels may occupy several lines. The component addresses four related concerns in one boundary:

- **Responsive navigation:** it renders page links below the `content-lg` breakpoint and an in-page tablist at or above that breakpoint when every tab provides an `href`.
- **Panel selection:** it reports the selected tab through `onTabChange` and associates tab elements with a single optional panel identifier.
- **Perceived loading:** it can render a row-shaped skeleton while the tab data or surrounding loading scope is still resolving.
- **Progressive presentation:** it can show a bottom progress line while a row is open and an auto-advance clock is running.

The component is presentational. The caller owns the tab collection, active-tab state, panel rendering, navigation state, and the meaning of each tab identifier.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Embedding Feature"] --> Props["VerticalTabListProps"]
    Props --> State["Active Tab and Run State"]
    Props --> Loading["Loading Decision"]
    Loading --> Skeleton["Vertical Tab List Skeleton"]
    State --> Responsive["Responsive Renderer"]
    Responsive --> Links["Link Rows for Narrow Layouts"]
    Responsive --> Tabs["ARIA Tab Rows for Wide Layouts"]
    Links --> Row["Row Content"]
    Tabs --> Row
    Row --> Visuals["Icon or Avatar, Label, Accent, Progress"]
    Tabs --> Panel["Caller-Owned Tab Panel"]
```

### Main Components

| Component or type | Responsibility |
| --- | --- |
| `VerticalTabList` | Coordinates loading, responsive rendering, active-row state, keyboard navigation, and click handling. |
| `VerticalTabListProps` | Defines the controlled input contract for tabs, selection, labels, panel linkage, loading, and auto-advance. |
| `TabAutoAdvance` | Defines the duration and play/pause state for the active row's progress line. |
| `VerticalTabRows` | Customizes skeleton count, loading avatars, and label rendering. |
| `RowContent` | Shared internal row renderer used by both links and tabs so the two responsive forms remain visually consistent. |
| `VerticalTabListSkeleton` | Internal loading renderer that preserves the list shape while tab rows are being read. |
| `verticalTabId` | Internal exported helper that creates a tab ID from a panel ID and tab ID. |

## Input Model

### `VerticalTabListProps`

| Property | Type | Description |
| --- | --- | --- |
| `tabs` | `TabItem[]` | Ordered rows to render. Each row needs an `id` and `label`; icons, avatars, and links are optional. |
| `activeTab` | `string` | Controlled identifier for the currently open row. |
| `onTabChange` | `(tabId: string) => void` | Callback invoked when a row is clicked or reached with keyboard navigation. |
| `label` | `string` | Optional accessible name applied to the navigation and tablist containers. |
| `panelId` | `string` | Optional ID of the one panel controlled by the tabs. It is also used to generate tab IDs. |
| `autoAdvance` | `TabAutoAdvance` | Optional timed-progress configuration for the active row. |
| `loading` | `boolean` | Explicitly requests the skeleton state. Defaults to `false`. |
| `rows` | `VerticalTabRows` | Optional customization for loading rows and label content. |
| `className` | `string` | Optional class names applied to the rendered list containers. |

The component also observes `useLoadingScope()`. Consequently, a surrounding loading scope can put the list into its skeleton state even when the local `loading` property is false. The effective loading value is the logical OR of the loading scope and the local property.

### `TabItem` Features Used by the List

The shared `TabItem` type supports more metadata than this module needs. Ui Vertical Tab List directly uses the following row properties:

- `id` for selection, React keys, focus movement, and generated accessibility IDs.
- `label` as the default row text.
- `icon` when no `avatar` is supplied.
- `avatar` as the preferred leading visual.
- `href` to enable the narrow-layout link representation.

A caller may use `rows.render` to interpret additional tab metadata, such as a badge or sublabel, without changing Ui Vertical Tab List itself.

## Responsive Rendering

The component deliberately keeps both responsive forms in the document when links are available:

```mermaid
flowchart LR
    TabsInput["Tabs with href on Every Row"] --> Narrow["Below content-lg"]
    TabsInput --> Wide["At content-lg and Above"]
    Narrow --> LinkNav["Navigation with Link Rows"]
    Wide --> TabNav["Vertical role=tablist"]
    LinkNav --> Page["Navigate to the Row's href"]
    TabNav --> Selection["Call onTabChange"]
    Selection --> Content["Caller Updates the Panel"]
```

The `links` condition is true only when `tabs` is non-empty and every row has an `href`. In that case:

- The link navigation receives `content-lg:hidden` and is visible on narrow layouts.
- The ARIA tablist receives `hidden content-lg:flex` and is visible on larger layouts.
- Both forms use the same `RowContent`, active styling, run counters, auto-advance configuration, and optional custom renderer.

If any row lacks an `href`, only the tablist is rendered. This prevents a partially linked collection from presenting inconsistent navigation semantics.

When `tabs` is empty, the component still renders the tablist container in the non-loading state, but no row can be selected by keyboard. A caller should normally provide a non-empty collection when the list is interactive.

## Interaction and Accessibility

### Selection and Focus

Ui Vertical Tab List is controlled by `activeTab`. Clicking a tab calls `onTabChange(tab.id)`; it does not update the selected value internally. The embedding feature must update `activeTab` in response to that callback.

The tablist uses a roving tab-index pattern:

- The active tab receives `aria-selected="true"`.
- The selected row is normally the only row with `tabIndex={0}`.
- Other rows receive `tabIndex={-1}`.
- `role="tab"` is applied to each wide-layout button.
- `aria-orientation="vertical"` identifies the navigation direction.
- `aria-controls` references the supplied `panelId`.
- When `panelId` is supplied, each tab receives an ID generated by `verticalTabId(panelId, tab.id)`.

If `activeTab` does not match any row, the first row becomes the keyboard entry point. This allows the list to remain reachable while the caller resolves or corrects an externally supplied selection. The component does not silently change the active value in that situation.

### Keyboard Navigation

Keyboard handling is attached to the tablist container. The following keys wrap or jump through the ordered `tabs` collection:

| Key | Result |
| --- | --- |
| `ArrowDown` | Moves to the next row, wrapping to the first row. |
| `ArrowUp` | Moves to the previous row, wrapping to the last row. |
| `Home` | Moves to the first row. |
| `End` | Moves to the last row. |

For a handled key, the component prevents the browser default, calls `onTabChange` for the destination, and focuses the destination element. Other keys are left untouched.

The caller should render the matching panel with `role="tabpanel"` and an `aria-labelledby` value that points to the active tab ID when using `panelId`. The list documents that relationship through its props, but panel markup remains the caller's responsibility.

## Row Presentation

Each row is composed by `RowContent` in this order:

1. An explicitly supplied `avatar`, or the tab's `icon` rendered at `h-6 w-6`.
2. The label output from `rows.render(tab)`, when provided.
3. Otherwise, the tab's `label`.

The label wrapper uses `min-w-0 flex-1`, allowing long labels to wrap within the available row width. The active row renders a card-colored background and an accent border at the leading edge. Its visual layer fades with an opacity transition; reduced-motion users do not receive that transition.

The shared row class gives the list a vertical layout and a persistent left border. The active row's thicker accent line is drawn over that baseline, which makes selection visible without changing the row's dimensions.

## Loading Behavior

Loading is selected when either `loading` is true or `useLoadingScope()` returns true. The normal links and tabs are replaced by an `aria-hidden` skeleton list.

The skeleton count is selected in this order:

1. `rows.skeletonCount`, when specified.
2. The number of supplied `tabs`.

Each loading row uses the same tab-row styling as the finished component. A caller can provide `rows.skeletonAvatar` for the leading visual and `rows.render()` for a custom label placeholder. Without a custom renderer, the component uses responsive text-line skeletons:

- Three lines in a narrow list.
- Two lines from 480 pixels of the list's own container width.
- One line from 720 pixels of the list's own container width.

This uses container-query classes rather than viewport assumptions, so the placeholder adapts when the list is placed in a differently sized panel.

## Auto-Advance and Run State

`TabAutoAdvance` has two fields:

| Property | Type | Meaning |
| --- | --- | --- |
| `durationMs` | `number` | CSS animation duration for the active row's bottom progress line. |
| `playing` | `boolean` | Whether the progress animation is running or paused. |

The component tracks how many times each tab has opened. Every time `activeTab` changes, the selected tab receives a new run number. That number is used as the progress element's React key, restarting the fill animation from the beginning for the newly opened row.

The progress line is rendered only when auto-advance is configured and the row has opened at least once. It:

- Fills from left to right over `durationMs`.
- Runs only while the row is active and `playing` is true.
- Pauses when `playing` is false.
- Uses `motion-reduce:hidden` to avoid the animation for reduced-motion users.
- Fades with the active-row visual layer when the row closes.

Ui Vertical Tab List does not advance the active tab by itself. The embedding feature must observe the configured duration and call `onTabChange` when it wants to open the next row. The component supplies the visual clock and pause state, while selection remains caller-controlled.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Caller as Embedding Feature
    participant List as Ui Vertical Tab List
    participant User as User
    participant Panel as Controlled Panel
    Caller->>List: Provide tabs and activeTab
    List->>List: Choose links or tabs by layout
    User->>List: Click a row or press an arrow key
    List->>Caller: onTabChange(nextTabId)
    Caller->>List: Render with updated activeTab
    List->>List: Increment the selected row run
    Caller->>Panel: Render content for the selected tab
```

## State and Data Flow

```mermaid
flowchart TD
    ExternalState["Caller-Owned activeTab"] --> Render["VerticalTabList Render"]
    Render --> Entry["Keyboard Entry Row"]
    Render --> Open["Open Row Styling"]
    Render --> Run["Per-Row Run Counter"]
    Input["Click or Keyboard Event"] --> Callback["onTabChange"]
    Callback --> ExternalState
    Auto["autoAdvance.playing and durationMs"] --> Progress["Active Row Progress Line"]
    Run --> Progress
    LoadingScope["Loading Scope or loading Prop"] --> LoadingGate["Effective Loading"]
    LoadingGate --> Skeleton["Responsive Skeleton Rows"]
```

The run counter is internal visual state, while selection is external controlled state. This separation means a parent can synchronize selection with a URL, a router, or another feature without the list assuming how that state is stored.

## Integration Guidance

A typical integration should:

1. Build an ordered `TabItem[]` collection with stable IDs and labels.
2. Keep the selected ID in the parent feature and pass it as `activeTab`.
3. Update that selected ID in `onTabChange`.
4. Pass `panelId` when the selected row controls a specific tab panel.
5. Provide `href` for every row only when the narrow layout should navigate to page-level content.
6. Use `rows.render` when labels need multi-line markup or when tab metadata must be displayed.
7. Set `loading` or provide a loading scope while the tab collection is unavailable.
8. Set `autoAdvance.playing` to false when the parent pauses a demo or carousel; the component will pause its visual progress line without changing selection.

## Design Constraints and Edge Cases

- **Mixed link coverage:** one missing `href` disables the link representation for the entire collection.
- **Unknown active ID:** the first available row is focusable, but the callback is not fired automatically.
- **No rows:** the component renders no selectable items and keyboard navigation has no destination.
- **Loading accessibility:** the skeleton is marked `aria-hidden` because it is a visual placeholder, not an interactive navigation structure.
- **Motion sensitivity:** both active-row transitions and progress animation provide reduced-motion behavior.
- **Panel ownership:** the component supplies tab semantics and relationships, but it does not render or fetch panel content.
- **Auto-advance ownership:** the component displays timing state; the parent decides when to switch tabs.

## Source Reference

The implementation and the exported types documented here are in [`openframe-frontend-core/src/components/ui/vertical-tab-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/vertical-tab-list.tsx).