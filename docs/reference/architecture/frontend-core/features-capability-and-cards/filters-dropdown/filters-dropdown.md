# Filters Dropdown

The Filters Dropdown module provides a reusable React control for selecting, searching, applying, and resetting grouped filters. It supports checkbox, radio, and select sections; controlled synchronization with externally applied filters; responsive mobile presentation; floating portal rendering; collision-aware placement; and keyboard-accessible focus management.

The module is implemented in `openframe-frontend-core/src/components/features/filters-dropdown.tsx`. It is part of the Frontend Core library and is designed to be embedded in table headers, toolbar controls, and other filterable views.

## Responsibilities

- Render a trigger supplied by the consumer or a default Filters button.
- Present multiple filter sections through `FilterSectionList`.
- Maintain draft selections while the panel is open.
- Search options independently within sections that enable search.
- Apply draft selections through `onApply`.
- Restore section defaults through Reset.
- Preserve applied selections when the panel is reopened.
- Position the panel around clipping containers, scrolling tables, and collision boundaries.
- Return focus to the trigger when the panel closes.
- Expose a convenience hook for consumers that want local applied-filter state.

## Module Architecture

The module has three primary layers:

1. **Public state and configuration** — `FiltersDropdownProps`, `FilterSection`, `FilterOption`, and `FilterSearch` define the consumer-facing contract.
2. **Panel orchestration** — `FiltersDropdown` owns opening, closing, draft selection, synchronization, focus, placement, transitions, and callbacks.
3. **Option rendering** — `FilterSectionList` renders section headers, searches, options, loading states, empty states, and selection controls.

```mermaid
flowchart TD
    Consumer["Filter Consumer"] --> Trigger["Trigger Element or Default Button"]
    Consumer --> Config["FilterSection Configuration"]
    Config --> Dropdown["FiltersDropdown"]
    Trigger --> Dropdown
    Dropdown --> State["Draft Selection State"]
    Dropdown --> Queries["Section Search Queries"]
    Dropdown --> Placement["Responsive and Floating Placement"]
    Dropdown --> Focus["Focus and Keyboard Management"]
    Dropdown --> SectionList["FilterSectionList"]
    SectionList --> Options["Section Options and Selection Controls"]
    Dropdown --> Apply["onApply Callback"]
    Dropdown --> Reset["onReset Callback"]
```

## Public Components And Types

### FilterOption

`FilterOption` describes one selectable item or separator:

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable option identifier. |
| `label` | `string` | User-visible option label. |
| `value` | `string \| number \| boolean` | Domain value represented by the option. |
| `count` | `number` | Optional result count displayed by the option renderer. |
| `type` | `'option' \| 'separator'` | Optional rendering distinction for separators. |

The dropdown ultimately reports selected values as strings. Consumers should therefore use stable string identifiers or ensure that the downstream section-list logic maps values consistently to string selections.

### FilterSection

`FilterSection` groups options and controls how they behave:

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | Key used in the selected-filter record. |
| `title` | `string` | Section heading and, for custom triggers, the fallback dialog name. |
| `type` | `'checkbox' \| 'radio' \| 'select'` | Selection behavior for the section. |
| `options` | `FilterOption[]` | Options available in the section. |
| `allowSelectAll` | `boolean` | Enables section-level Select All behavior when supported by the renderer. |
| `defaultSelected` | `string[]` | Initial and Reset selections for the section. |
| `loadOnOpen` | `boolean` | Keeps the section visible while its options are loaded after opening. |
| `loading` | `boolean` | Displays loading rows and prevents Select All from acting before options arrive. |
| `search` | `FilterSearch` | Enables a search field for the section. |

A search query remains active for the current opening of the panel and is reset when the panel is opened again. Search matching is word-prefix based, while selected options remain visible even when they do not match the query.

### FilterSearch

`FilterSearch` currently contains one property:

| Property | Type | Description |
| --- | --- | --- |
| `placeholder` | `string` | Placeholder and accessible name for the section search field. |

### FiltersDropdownProps

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `triggerElement` | `ReactNode` | — | Custom trigger, such as a table-header control. |
| `triggerLabel` | `string` | `'Filters'` | Label for the default trigger button and fallback dialog name. |
| `sections` | `FilterSection[]` | required | Sections rendered in the panel. |
| `onApply` | `(filters: Record<string, string[]>) => void` | required | Receives the draft selections when Apply is clicked. |
| `onReset` | `() => void` | — | Called when Reset is clicked. |
| `className` | `string` | — | Classes for the trigger container. |
| `dropdownClassName` | `string` | — | Classes for the panel. |
| `currentFilters` | `Record<string, string[]>` | — | Externally applied selections synchronized into the draft state. |
| `placement` | `'bottom-start' \| 'bottom-end' \| 'bottom'` | `'bottom-start'` | Preferred desktop placement. |
| `responsive` | `boolean` | `true` | Enables the mobile fixed layout below the small-screen breakpoint. |
| `floating` | `boolean` | `false` | Portals the desktop panel and positions it as a fixed overlay. |
| `onOpenChange` | `(open: boolean) => void` | — | Called once for each open-state change before the opened panel is painted. |

## Selection State Model

The dropdown separates **draft selections** from **applied selections**:

- Draft selections live in `selectedFilters` and change immediately as the user picks options.
- Apply sends the current draft record to `onApply`, then closes the panel.
- Reset replaces the draft record with each section's `defaultSelected`, calls `onReset`, and closes the panel.
- Reopening the panel preserves the draft state unless the consumer supplies a changed `currentFilters` value.
- The default trigger is marked active when the total number of selected values is greater than zero.

The `currentFilters` synchronization is content-based. The component serializes the incoming record and compares that serialized content rather than relying on object identity. This prevents a parent that reconstructs an equivalent object on every render from overwriting local draft changes unnecessarily.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Opened: Trigger activates
    Opened --> Drafting: Panel receives focus
    Drafting --> Drafting: Pick or search
    Drafting --> Applied: Apply
    Drafting --> Defaults: Reset
    Drafting --> Closed: Escape, outside click, Tab out, or trigger
    Applied --> Closed: Close after callback
    Defaults --> Closed: Close after callback
    Closed --> Synchronized: External currentFilters changes
    Synchronized --> Closed: Render updated selections
```

## Opening And Closing Flow

The open state is controlled internally by `isOpen`. Rendering and visual visibility are deliberately separate:

- Opening sets `shouldRender` immediately so the panel mounts in its closed visual state.
- Two animation frames later, `isVisible` becomes true and the CSS transition runs.
- Closing removes the visible state immediately, allowing the exit transition to play.
- The panel remains mounted for `ANIMATION_MS`, which is 200 milliseconds, before unmounting.
- If an open or close is interrupted, CSS transitions can continue from the current computed state rather than restarting an animation.

`onOpenChange` is delegated to `useOpenChangeCallback`, ensuring that consumers receive one notification per state change. The callback is intended for hosts that need to begin loading options as soon as the panel opens.

```mermaid
sequenceDiagram
    participant User
    participant Trigger
    participant Dropdown
    participant List
    participant Consumer

    User->>Trigger: Activate trigger
    Trigger->>Dropdown: Set open state
    Dropdown->>Consumer: onOpenChange(true)
    Dropdown->>Dropdown: Mount closed panel
    Dropdown->>List: Focus search or first option
    Dropdown->>Dropdown: Enable visible transition
    User->>List: Change draft selections
    User->>Trigger: Activate Apply
    Trigger->>Dropdown: Submit draft record
    Dropdown->>Consumer: onApply(filters)
    Dropdown->>Consumer: onOpenChange(false)
    Dropdown->>Trigger: Restore focus
    Dropdown->>Dropdown: Complete exit and unmount
```

## Rendering Modes And Placement

### Desktop Inline Mode

With `floating={false}` and a viewport at or above the small-screen breakpoint, the panel is rendered inside the component container as an absolutely positioned element. The requested placement maps to these classes:

- `bottom-start`: aligned to the container's left edge.
- `bottom-end`: aligned to the container's right edge.
- `bottom`: centered under the trigger.

The component calculates the available horizontal room from all ancestors that clip horizontal overflow. If the preferred placement cannot fit, it flips between start and end when the opposite side can fit. This keeps a filter attached to the relevant table column rather than measuring only against the viewport.

### Floating Mode

With `floating={true}`, the desktop panel is rendered through `createPortal` into the configured portal container, or `document.body` as a fallback. The panel uses fixed positioning so it can escape clipping ancestors and follow the trigger during scrolling and resizing.

The floating layout algorithm:

1. Measures the trigger and panel width.
2. Restricts horizontal placement to the clipping room associated with the trigger and optional collision boundary.
3. Measures natural panel height from the option list's `scrollHeight`.
4. Caps the option list at 250 pixels while keeping Reset and Apply visible.
5. Opens below when the panel fits or when below has at least as much room as above.
6. Opens above when below is insufficient and above provides more room.
7. Holds the current side while it still has room for a useful panel, preventing threshold flicker during scrolling.
8. Closes a floating panel when its table header is no longer visible in the horizontal room.

The panel uses an 8-pixel gap from the trigger and a 320-pixel default width.

### Mobile Mode

When `responsive` is enabled and `window.innerWidth < 640`, the panel becomes a fixed, centered panel with left and right margins. Its vertical position is still measured against the trigger and collision boundary. The mobile panel remains on screen while scrolling and resizing, but it is not considered detached when the trigger scrolls out of view.

Setting `responsive={false}` disables mobile treatment regardless of the measured viewport width.

```mermaid
flowchart TD
    Open["Panel Opens"] --> MobileCheck{{"Responsive and viewport below 640?"}}
    MobileCheck -->|"Yes"| Mobile["Fixed mobile panel"]
    MobileCheck -->|"No"| FloatingCheck{{"Floating enabled?"}}
    FloatingCheck -->|"Yes"| Portal["Portalled fixed panel"]
    FloatingCheck -->|"No"| Inline["Inline absolute panel"]
    Portal --> Collision["Measure clipping and collision boundaries"]
    Mobile --> Collision
    Collision --> Side["Choose below or above"]
    Collision --> Width["Constrain horizontal room"]
    Inline --> Flip["Flip placement when preferred side cannot fit"]
```

## Component Interaction

`FiltersDropdown` depends on several local primitives:

| Dependency | Role in the module |
| --- | --- |
| `FilterSectionList` | Renders configured sections, search fields, loading states, empty states, and option interactions. |
| `useFilterQueries` | Stores one search query per section and resets queries for a new opening. |
| `useOpenChangeCallback` | Reports open-state changes at the required lifecycle point. |
| `useIsomorphicLayoutEffect` | Applies measured fixed positioning before the browser paints. |
| `usePortalContainer` | Provides the portal destination for floating panels. |
| `useCollisionBoundary` | Provides an optional overlay boundary, such as a chat panel, that the floating panel must remain inside. |
| `Button` | Supplies the default trigger and Reset, Apply controls. |
| `cn` | Combines state- and placement-dependent class names. |

The panel communicates selection changes to `FilterSectionList` through `onPick`. The callback receives a section identifier and a transformation function, allowing each update to derive its result from the latest section selection and avoiding stale state when several picks occur close together.

## Interaction And Accessibility

### Trigger Semantics

The default trigger is a compact link-style `Button` with:

- `aria-expanded` reflecting whether the panel is open.
- `aria-haspopup="dialog"` identifying the panel type.
- `aria-controls` pointing to the panel only while it is mounted.
- An active visual state when selections exist.

A custom trigger is cloned only when it is a valid React element. The clone receives the same ARIA attributes. Non-element nodes are rendered unchanged inside the wrapper.

### Dialog Semantics

The panel has `role="dialog"`, a generated identifier, and an accessible label. For a custom trigger, the first section title is used as the fallback label; otherwise the trigger label is used.

The panel itself is focusable with `tabIndex={-1}`. When it opens, focus moves in this order:

1. The first section search field.
2. The first available option.
3. The panel itself when the section is loading or empty.

Reset and Apply are intentionally not selected as the initial focus target when there is nothing to pick.

### Keyboard Behavior

- **Escape** closes the panel, prevents the browser default, stops propagation, and restores trigger focus.
- **Tab** moves normally among panel controls.
- **Tab past the final control** closes the panel and returns focus to the trigger.
- **Shift+Tab before the first control** closes the panel and returns focus to the trigger.
- The panel does not implement a modal focus trap.

The explicit trigger restoration handles browsers and embedded WebViews that may not focus a clicked button automatically. It also prevents focus from falling back to the document body after a portalled panel unmounts.

## Outside Click And Detachment Handling

While open, the component installs a delayed `mousedown` listener. The delay prevents the same opening gesture from being interpreted as an outside click. A click is ignored when it lands inside either the component container or the panel. This is important in floating mode because the portalled panel is outside the trigger container.

A floating panel also listens during capture for scrolling and listens for resizing. It remeasures its position after those events. Scroll events originating inside the option list are ignored because scrolling the list should not reposition the panel.

If a floating panel's header is no longer visible in the table's horizontal viewport, the panel closes. Any unapplied selections remain in draft state and are available the next time the panel opens.

## Convenience Hook

`useFiltersDropdown(initialSections)` manages the applied-filter record for common local-state usage. It returns:

| Return value | Description |
| --- | --- |
| `appliedFilters` | The last applied filter record. |
| `handleApply` | Stores a filter record received from `FiltersDropdown`. |
| `handleReset` | Restores each section's `defaultSelected` value. |
| `getActiveFiltersCount` | Counts selected values across sections. |

The hook is intentionally separate from the dropdown's draft state. A consumer can pass `appliedFilters` back through `currentFilters` so reopening starts from the last applied values.

```tsx
const { appliedFilters, handleApply, handleReset } = useFiltersDropdown(sections);

<FiltersDropdown
  sections={sections}
  currentFilters={appliedFilters}
  onApply={handleApply}
  onReset={handleReset}
  triggerLabel="Status"
/>
```

## Typical Data Flow

```mermaid
flowchart LR
    Definitions["Section and option definitions"] --> Initial["Defaults or currentFilters"]
    Initial --> Draft["selectedFilters"]
    Draft --> Render["Rendered section controls"]
    Render --> Pick["User picks an option"]
    Pick --> Draft
    Render --> Search["User searches a section"]
    Search --> Queries["Per-section query state"]
    Queries --> Render
    Draft --> Apply["Apply"]
    Apply --> Callback["onApply record"]
    Callback --> Parent["Consumer applied state"]
    Parent --> Current["currentFilters"]
    Current --> Draft
    Draft --> Reset["Reset"]
    Reset --> Defaults["defaultSelected values"]
```

## Loading And Empty Sections

A section with `loadOnOpen` is rendered when the panel opens even if it has no options yet. While `loading` is true, the section displays loading rows and Select All waits for the options to arrive. If loading finishes without options, the section displays a No options state.

These states also affect initial focus. When no option can receive focus, the panel itself receives focus so Escape and Tab handling remain available without accidentally activating an action button.

## Integration Guidance

- Use stable section IDs because they are the keys in `Record<string, string[]>` passed to `onApply`.
- Treat `onApply` as the commit boundary; changes made before Apply are draft-only.
- Pass the applied record back through `currentFilters` when the parent owns filter state.
- Supply `defaultSelected` for every section that should have a meaningful Reset state.
- Use `loadOnOpen` and `loading` when option data is fetched in response to opening.
- Enable `floating` when a trigger is inside an `overflow-hidden` table header or another clipping region.
- Use `onOpenChange` to start loading data before the first opened frame is painted.
- Prefer a custom trigger when the filter belongs to a specific table column, and ensure the trigger contains a focusable control when focus should return there.
- Keep option-list content reasonably bounded; the floating panel caps its scrollable list at 250 pixels.

## Operational Invariants

The implementation relies on the following invariants:

- The panel width in desktop and floating layouts is 320 pixels unless overridden by consumer classes.
- The option-list maximum height is 250 pixels in the panel's built-in layout.
- The open and close transition duration is 200 milliseconds and must remain synchronized with `ANIMATION_MS`.
- Fixed positioning is recalculated before paint through the isomorphic layout effect.
- A floating panel is positioned relative to the trigger's visible room, not merely the browser window.
- Draft selections survive dismissal paths that do not explicitly reset them.
- External filter synchronization compares serialized content to avoid unnecessary state replacement.

## Maintenance Considerations

Changes to this module should be evaluated across four dimensions:

1. **State correctness** — Apply, Reset, dismissal, defaults, and `currentFilters` synchronization must not lose or unexpectedly overwrite draft selections.
2. **Layout correctness** — Desktop, mobile, floating, clipped, scrolled, and collision-boundary scenarios must remain aligned with the trigger.
3. **Accessibility correctness** — Trigger ARIA attributes, dialog labeling, initial focus, Escape, and focus restoration must continue to work for both default and custom triggers.
4. **Interaction correctness** — Outside clicks, portalled content, list scrolling, resize events, animation interruption, and detached table headers must not produce stale positioning or focus loss.

## Source Location

The module source is located at `openframe-frontend-core/src/components/features/filters-dropdown.tsx`. The option rendering boundary is `openframe-frontend-core/src/components/features/filter-section-list.tsx`.
