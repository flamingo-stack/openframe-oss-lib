# Ui Responsive Scroll Search

The Ui Responsive Scroll Search module is a small, reusable frontend UI module in the OpenFrame Frontend Core library. It combines three concerns that commonly appear together in dense application surfaces:

- A layout-preserving responsive wrapper for icon blocks.
- Scroll-position awareness and directional edge fading for overflowing content.
- An accessible, debounced search field with filter chips, result navigation, loading states, grouping, and mobile collapse behavior.

The module is implemented in three TypeScript React files under `openframe-frontend-core/src/components/ui/`:

- `responsive-icons-block-stub.tsx`
- `scroll-fade.tsx`
- `search-input.tsx`

Its public component and type surface is intentionally independent of business-domain data. Consumers provide search results, filter chips, renderers, and event callbacks while the module owns presentation state, keyboard interaction, responsive behavior, and overflow affordances.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Responsive["ResponsiveIconsBlock"]
    Consumer --> ScrollShadow["ScrollShadow"]
    Consumer --> SearchInput["SearchInput"]
    ScrollShadow --> ScrollFade["useScrollFade"]
    ScrollFade --> FadeMask["Directional Edge Fade"]
    SearchInput --> QueryState["Controlled Or Uncontrolled Query"]
    SearchInput --> Debounce["Debounced Query"]
    SearchInput --> Popover["Radix Popover Results"]
    SearchInput --> Chips["Visible And Hidden Filter Chips"]
    SearchInput --> Keyboard["Keyboard And Selection Handling"]
    SearchInput --> Results["SearchInputResults"]
```

`ResponsiveIconsBlock` is a structural boundary. `ScrollShadow` is a behavior and presentation wrapper built on `useScrollFade`. `SearchInput` is the orchestration component: it combines local state with shared hooks and child UI primitives such as tags, buttons, the hidden-tags popup, and result rows.

## Module Responsibilities

| Area | Public API | Responsibility |
| --- | --- | --- |
| Responsive icon layout | `ResponsiveIconsBlock`, `ResponsiveIconsBlockProps` | Renders optional children with caller-provided classes without imposing layout policy. |
| Scroll affordances | `useScrollFade`, `ScrollShadow`, `ScrollShadowProps` | Detects whether content continues beyond each tracked edge and applies a shared fade mask. |
| Search contracts | `SearchResult`, `FilterChipData`, `SearchInputProps` | Defines the data and callback contracts for search results and selected filters. |
| Search interaction | `SearchInput` | Provides query input, debouncing, result presentation, keyboard navigation, selection, clearing, filtering, and responsive collapse. |

## Component Relationships

```mermaid
flowchart LR
    SearchField["SearchInput"] --> Query["Query Value"]
    SearchField --> FilterChips["Filter Chips"]
    SearchField --> ResultList["Result List"]
    Query --> Debounced["Debounced Query"]
    Debounced --> Visibility["Dropdown Visibility"]
    FilterChips --> ChipLimit["Auto Limited Chips"]
    ChipLimit --> HiddenPopup["Hidden Tags Popup"]
    ResultList --> Highlight["Highlighted Result"]
    Highlight --> Selection["onResultSelect"]
    ScrollWrapper["ScrollShadow"] --> ScrollElement["Scrollable Element"]
    ScrollElement --> Observer["Resize And Mutation Observers"]
    Observer --> EdgeState["Top Bottom Left Right State"]
    EdgeState --> ScrollWrapper
```

## Responsive Icons Block

### Purpose

`ResponsiveIconsBlock` is a deliberately minimal wrapper for icon-oriented content that needs a stable component contract. It accepts optional children and an optional `className`, then renders the children inside a single styled container.

The implementation does not calculate breakpoints or alter children. Responsive behavior is delegated to the supplied class names and the surrounding layout. This makes the component safe to use as a compatibility boundary where callers need a named component but different applications control the actual responsive styles.

### Public Contract

`ResponsiveIconsBlockProps` contains:

- `children?: React.ReactNode`: content rendered inside the block.
- `className?: string`: classes applied to the wrapper.

### Rendering Behavior

1. The component receives children and an optional class name.
2. It creates one wrapper element.
3. It forwards the class name to that wrapper.
4. It renders children unchanged.

There is no internal state, event handling, accessibility behavior, or styling default. Consumers should provide any required sizing, alignment, wrapping, and breakpoint classes.

## Scroll Fade

### Purpose

The scroll-fade implementation gives users a visual indication that a scrollable region contains content outside the current viewport. It supports vertical, horizontal, and bidirectional scrolling and only fades edges where additional content exists.

The implementation is contained in `scroll-fade.tsx` and exposes both a low-level hook and a drop-in wrapper:

- `useScrollFade(axis)` supplies refs, edge state, and an update callback.
- `ScrollShadow` creates the scrollable container and applies the edge mask automatically.

### Tracked Axes

`ScrollFadeAxis` supports three values:

- `vertical`: tracks top and bottom edges. This is the default.
- `horizontal`: tracks left and right edges.
- `both`: tracks all four edges.

The hook determines edge state from the scroll container dimensions:

- A top or left fade is active after the user has moved away from the corresponding origin.
- A bottom or right fade is active when scrollable content remains beyond the viewport.
- A small one-pixel threshold prevents insignificant measurements from producing a visible fade.

### Measurement And Updates

`useScrollFade` uses several update paths so the edge state remains correct as content changes:

1. `useLayoutEffect` performs an initial measurement before paint.
2. The returned `update` callback is intended for the scroll container's `onScroll` handler.
3. `ResizeObserver` re-measures when the container dimensions change.
4. `MutationObserver` re-measures when descendants are added, removed, or changed. This covers list growth that changes `scrollHeight` without resizing the container itself.
5. All observers are disconnected during cleanup.

The hook avoids state updates when the four edge flags have not changed, reducing unnecessary renders during scrolling and observation callbacks.

### `useScrollFade` Contract

The hook returns:

- `scrollRef`: ref to attach to the scrollable element.
- `fadeTop`: whether content exists above the viewport.
- `fadeBottom`: whether content exists below the viewport.
- `fadeLeft`: whether content exists to the left.
- `fadeRight`: whether content exists to the right.
- `update`: callback for scroll events or explicit re-measurement.

A consumer using the hook directly is responsible for applying its own visual treatment.

### `ScrollShadow` Contract

`ScrollShadowProps` extends standard `HTMLDivElement` attributes and adds:

- `axis?: ScrollFadeAxis`: directions to track, defaulting to `vertical`.
- `fadeSize?: number`: depth of the edge fade in pixels, defaulting to the shared `SCROLL_FADE_PX` value.
- `scrollClassName?: string`: classes for the inner scrollable element.
- `children: React.ReactNode`: content inside the scroller.

The wrapper renders an outer relative container and an inner scrollable element. It enables horizontal overflow unless the axis is vertical, and vertical overflow unless the axis is horizontal. The shared `edgeFadeMask` utility receives only the currently active edges, so the mask disappears automatically at the start and end of the content.

### Typical Uses

- Long filter menus and result lists.
- Wide tables that overflow horizontally.
- Panels that can scroll in either direction.
- Any surface where a scrollbar is hidden or visually secondary but overflow still needs to be discoverable.

## Search Input

### Purpose

`SearchInput` is a reusable search and filter field with a Radix-based results popover. It supports both controlled and uncontrolled query state, debounced search behavior, result grouping, custom result rendering, filter-chip management, keyboard navigation, loading and empty states, and a mobile-friendly collapsed presentation.

The component does not perform a network request itself. The host owns query execution and supplies `results`, `isLoading`, and callbacks. This keeps asynchronous data fetching, routing, and domain-specific selection outside the shared UI module.

### Data Types

#### `SearchResult`

A result has the following fields:

- `id: string`: stable identity for selection and accessibility identifiers.
- `title: string`: primary display text.
- `description?: string`: optional supporting text.
- `path?: string`: optional navigation or domain path.
- `type?: string`: optional result category.
- `icon?: React.ReactNode`: optional result icon.
- `metadata?: Record<string, unknown>`: optional host-defined metadata.

#### `FilterChipData`

A filter chip contains:

- `id: string`: identifier passed to `onFilterRemove`.
- `label: string`: visible label.
- `variant?: 'selected' | 'category' | 'subcategory' | 'tag'`: visual category mapped to the shared `Tag` component.
- `loading?: boolean`: indicates that the label is still being resolved and should use the chip loading form.

### Query State And Debouncing

The component supports two query modes:

- Controlled mode: pass `onChange` and optionally `value`. The host owns the current value.
- Uncontrolled mode: omit `onChange`; the component stores the value initialized from `defaultValue`.

`useDebounce` derives a debounced query from the current value. The dropdown automatically becomes eligible when the debounced query length reaches `minQueryLength`, which defaults to two characters. `debounceMs` defaults to 300 milliseconds and can be set to zero to disable debouncing.

`onChange` receives the raw value immediately. `onSubmit` receives the current query when Enter is pressed without a highlighted result. It also receives an empty string when the field is cleared, ensuring a previously applied search can be removed promptly.

### Dropdown And Results

Results are displayed in a Radix popover anchored to the search field. The popover:

- Matches the trigger width.
- Uses viewport collision padding supplied by `useViewportCollisionPadding`.
- Repositions continuously so it follows the field when a mobile keyboard changes the viewport.
- Prevents automatic focus theft when it opens and restores focus to the input.
- Uses a scroll area with a maximum viewport height.
- Shows `SearchInputResults`, which handles result rows, grouping, loading rows, and empty-result messaging.

The host can override automatic visibility with `showDropdown`. By default, the dropdown requires an open field, a non-collapsed field, an enabled component, and a debounced query meeting the minimum length.

When `groupBy` is supplied, results are collected into a `Map` keyed by the returned group name while preserving the flat result array for keyboard indexing. This allows grouped rendering without changing selection indexes.

### Keyboard Interaction

The input implements the following keyboard behavior:

- `ArrowDown`: opens the field if necessary and advances the highlighted result, wrapping to the first result.
- `ArrowUp`: moves to the previous result, wrapping to the last result.
- `Enter`: selects the highlighted result or submits the current query when no result is highlighted.
- `Escape`: closes the result list, clears highlighting, and collapses an empty collapsible field without propagating the key event to the containing surface.
- `Backspace`: when the query is empty and chips exist, removes the last chip through `onFilterRemove`.

The component resets the highlighted index when the number of flattened results changes. The active result is exposed through `aria-activedescendant`, and the results container uses a listbox role when it is not loading.

### Result Selection

Mouse selection forwards modifier-key state to `onResultSelect`, including meta, control, shift, alt, and mouse button values. This lets a host implement command-click, control-click, shift-click, or middle-click behavior even though result rows are rendered as option-like elements rather than native anchors.

Keyboard selection invokes the callback without mouse modifiers. After either selection path, the dropdown closes.

### Filter Chips And Overflow

Filter chips render inline before the text input. The component uses `useAutoLimitTags` to measure available width and determine how many chips can remain visible. `limitTags` accepts a fixed number or `auto`, with `auto` as the default.

Important behaviors include:

- At least one chip remains visible whenever chips exist.
- The input placeholder changes to `Add filter...` while chips are present.
- Hidden chips are represented by a configurable `+N` label.
- Selecting the overflow badge opens `HiddenTagsPopup` outside the clipped chip row.
- The popup is positioned under the badge using a layout effect so it follows badge movement as chips are removed.
- Disabled fields retain chip labels but remove their close affordances.

The `getLimitTagsText` callback customizes the overflow label, while `onFilterRemove` receives the removed chip identifier.

### Collapsible Mobile Mode

When `collapsible` is enabled, the field can render as a magnifier-sized control on narrow screens. The search-collapse hook determines whether the field is collapsed based on focus and whether it holds a query or chip.

The collapsed mode is designed to preserve row height and avoid moving neighboring content. Tapping the control expands it and focuses the input. It remains open while it contains text or chips, and Escape or focus loss can collapse it when empty. On wider layouts the full field remains visible.

### Disabled Mode

`disabled` is a full interaction mode rather than a visual hint. In this mode:

- The native input is disabled.
- The dropdown cannot open.
- The clear button is hidden.
- Chip removal is disabled.
- The field uses disabled text and placeholder styling.
- The outer field communicates the disabled state through cursor and opacity styles.

### Accessibility And Focus

The search field coordinates several accessibility behaviors:

- The input uses `aria-autocomplete="list"` unless result presentation is explicitly disabled.
- `aria-controls` points to the results list while loaded results are visible.
- `aria-activedescendant` identifies the highlighted result.
- The results container uses `role="listbox"` only when it is not in a loading state.
- The collapsed trigger has an accessible label derived from the placeholder.
- The overflow chip badge exposes its expanded state and hidden-chip count.
- Clear and chip actions use explicit labels or host-provided chip semantics.

### Search Input Lifecycle

```mermaid
sequenceDiagram
    participant User
    participant Input as "SearchInput"
    participant Host
    participant Results as "Result Provider"

    User->>Input: Types query
    Input->>Host: onChange raw value
    Input->>Input: Debounce query
    Input->>Host: Requests or derives results
    Host-->>Input: results and loading state
    Input->>Input: Opens and positions popover
    User->>Input: Uses arrows or clicks a result
    Input->>Host: onResultSelect result and modifiers
    Input->>Input: Closes popover
```

## Integration Guidance

### Choosing The Appropriate API

- Use `ResponsiveIconsBlock` when a named, class-driven wrapper is required and no internal behavior is needed.
- Use `ScrollShadow` for a complete scrolling surface with edge fades.
- Use `useScrollFade` when the scroll container or fade presentation must be composed into an existing component.
- Use `SearchInput` when the host can provide result data and selection behavior through callbacks.

### Host Responsibilities

The consuming feature should:

1. Supply stable result identifiers.
2. Decide how queries are fetched, cached, filtered, or routed.
3. Keep controlled `value` synchronized with `onChange` when using controlled mode.
4. Clear the applied search when `onSubmit` receives an empty string.
5. Handle modifier keys if background navigation or alternate selection is supported.
6. Remove filter-chip state in response to `onFilterRemove`.
7. Provide an appropriate `loadingRows` count when the backend has a known result limit.
8. Keep result rendering safe and consistent with the surrounding design system.

### State Ownership

```mermaid
flowchart TD
    HostState["Host Query And Filter State"] --> SearchInputState["SearchInput Presentation State"]
    SearchInputState --> Query["Text And Debounced Text"]
    SearchInputState --> Dropdown["Popover Visibility"]
    SearchInputState --> Highlight["Highlighted Index"]
    SearchInputState --> ChipLayout["Visible Chip Count"]
    HostState --> Results["Results And Loading"]
    HostState --> Callbacks["Submit Select And Remove"]
    SearchInputState --> Callbacks
```

The host owns domain state and asynchronous data. The component owns transient presentation state such as popover visibility, highlighted index, measurement results, hidden-chip popup state, and responsive collapse state.

## Files And Public Symbols

| File | Public symbols |
| --- | --- |
| `responsive-icons-block-stub.tsx` | `ResponsiveIconsBlockProps`, `ResponsiveIconsBlock` |
| `scroll-fade.tsx` | `ScrollFadeAxis`, `useScrollFade`, `ScrollShadowProps`, `ScrollShadow` |
| `search-input.tsx` | `SearchResult`, `FilterChipData`, `SearchInputProps`, `SearchInput`, default export |

## Design Constraints And Maintenance Notes

- The search field depends on Radix Popover and Scroll Area primitives for positioning, focus control, collision handling, and result scrolling.
- The scroll fade relies on browser observer APIs when available and remains usable without them because explicit scroll events still call `update`.
- Search result indexing is based on the flattened result array, including when grouped presentation is enabled.
- Search clearing intentionally invokes `onSubmit('')` immediately rather than waiting for a subsequent render.
- The hidden-chip popup must remain outside the overflow-hidden chip row so its contents are not clipped.
- Changes to public types or callback semantics may affect downstream consumers of the published `@flamingo-stack/openframe-frontend-core` package.
