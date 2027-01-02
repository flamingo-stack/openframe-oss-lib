# View Toggle

The View Toggle module provides a compact, accessible control for switching between grid and table presentations of the same collection. It is a client-side React component in the Frontend Core library. The component owns the visual toggle surface, while the parent owns the selected view mode and decides how content is rendered.

Source: [View Toggle implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/view-toggle.tsx)

## Purpose and Scope

View Toggle standardizes a two-option view selector across OpenFrame interfaces. It provides:

- A constrained `grid` or `table` selection model.
- Controlled-state behavior through `value` and `onValueChange`.
- Keyboard and accessibility behavior through the shared toggle-group UI primitive.
- Consistent ODS colors, borders, spacing, hover states, and disabled styling.
- Grid and table icons that communicate the active presentation mode.

The component does not render either view, persist the selection, fetch data, or synchronize the mode with a URL. Those responsibilities remain with the consuming feature.

## Location and Public API

The implementation is located at `openframe-frontend-core/src/components/features/view-toggle.tsx` and exports the following public items:

| Export | Kind | Description |
| --- | --- | --- |
| `ViewToggle` | React component | Renders the two-state view selector. |
| `ViewMode` | Type | Union of the supported modes: `grid` and `table`. |
| `ViewToggleProps` | Type | Props accepted by the component. |

### `ViewToggleProps`

| Property | Type | Required | Default | Description |
| --- | --- | --- | --- | --- |
| `value` | `ViewMode` | Yes | — | Currently selected mode. |
| `onValueChange` | `(value: ViewMode) => void` | Yes | — | Receives a valid mode after the user selects a different option. |
| `disabled` | `boolean` | No | `false` | Disables the group and both options. |
| `className` | `string` | No | — | Additional classes merged onto the outer toggle group. |
| `size` | `'default' \| 'sm' \| 'lg'` | No | `'default'` | Size passed to both toggle buttons. |
| `aria-label` | `string` | No | `Switch between grid and table view` | Accessible name for the toggle group. |

The component requires a valid `ViewMode` as its `value`. The callback is deliberately typed with the same union, so consumers do not need to handle arbitrary strings.

## Architecture Overview

View Toggle is a thin composition layer around shared UI and icon primitives. The parent supplies state; the component maps that state to two toggle items and emits only validated transitions.

```mermaid
flowchart LR
    Parent["Parent Feature"] -->|"value and callback"| ViewToggle["View Toggle"]
    ViewToggle --> Group["Toggle Group"]
    Group --> GridItem["Grid Option"]
    Group --> TableItem["Table Option"]
    GridItem --> GridIcon["Grid View Icon"]
    TableItem --> TableIcon["Table View Icon"]
    ViewToggle --> ClassMerge["Class Merge Utility"]
    Group --> ODS["ODS Design Tokens"]
```

### Internal Responsibilities

1. `VIEW_MODES` defines the runtime allowlist containing `grid` and `table`.
2. `ViewMode` derives the corresponding TypeScript union from that allowlist.
3. `isViewMode` validates the string emitted by the toggle-group primitive.
4. `ViewToggle` binds the controlled value and callback to the group.
5. Each `ToggleGroupItem` applies active, inactive, hover, and disabled classes.
6. The icon color follows the same active and disabled state as its item.

### Dependency Roles

| Dependency | Role in View Toggle |
| --- | --- |
| Shared `ToggleGroup` | Provides a single-select toggle-group interaction model. |
| Shared `ToggleGroupItem` | Represents an individual grid or table choice and receives the size and disabled state. |
| `cn` utility | Merges base, state, and consumer-provided CSS classes. |
| `GridViewIcon` | Visual indicator for the grid option. |
| `TableViewIcon` | Visual indicator for the table option. |
| ODS tokens | Supply border, surface, accent, text, hover, and icon colors. |

## State and Event Flow

The component is controlled. It does not call React state hooks and does not change its own `value`. A selection event travels to the parent, which rerenders the component with the new value.

```mermaid
sequenceDiagram
    participant User
    participant Toggle as View Toggle
    participant Group as Toggle Group
    participant Parent as Parent Feature
    User->>Group: Select grid or table
    Group->>Toggle: Emit selected string
    Toggle->>Toggle: Validate against grid and table
    alt Different valid option
        Toggle->>Parent: Call onValueChange(new mode)
        Parent->>Toggle: Render with updated value
        Toggle->>Group: Mark selected item active
    else Active option selected again
        Toggle->>Toggle: Ignore empty or unchanged selection
    else Invalid value
        Toggle->>Toggle: Ignore the event
    end
```

### Selection Rules

The event handler receives a plain string from the toggle group. This is broader than `ViewMode`, so the component applies two guards:

- `isViewMode(newValue)` rejects values outside the runtime allowlist.
- `newValue !== value` rejects a repeated selection of the already active option.

A single-select toggle group may report an empty string when the active option is clicked again. The empty value is therefore intentionally ignored instead of being passed to the parent. This preserves the component's two-state contract and prevents the controlled `value` from becoming invalid.

```mermaid
flowchart TD
    Start["Toggle event"] --> Validate["Is the value grid or table?"]
    Validate -->|"No"| Ignore["Ignore event"]
    Validate -->|"Yes"| Changed["Is it different from current value?"]
    Changed -->|"No"| Ignore
    Changed -->|"Yes"| Notify["Call onValueChange"]
    Notify --> Rerender["Parent rerenders with new mode"]
```

## Rendering and Visual States

The outer group uses a flex layout with rounded corners, a border, a card-colored background, and internal padding. Consumers can add classes through `className`; the `cn` utility combines those classes with the component defaults.

Each option has the following behavior:

- The selected option receives the accent background and on-accent text color.
- The unselected option uses secondary text, then changes to hover background and primary text on pointer hover.
- Disabled options receive a not-allowed cursor and reduced opacity.
- Both buttons use a small padding value and a short transition for state changes.
- The icons use a fixed `h-5 w-5` size.
- An enabled active icon uses the ODS black system-grey token.
- An enabled inactive icon uses the ODS grey system-grey token.
- A disabled icon always uses the ODS grey system-grey token.

The `size` prop is passed to both toggle items. It controls the shared UI primitive's button sizing without changing the icon dimensions or the outer group layout.

## Accessibility Behavior

View Toggle delegates interaction semantics and keyboard navigation to the shared toggle-group primitive. It additionally supplies labels at both levels:

- The group receives the configurable `aria-label`, defaulting to `Switch between grid and table view`.
- The grid item is labeled `Grid view`.
- The table item is labeled `Table view`.

The `disabled` prop is applied to the group and to both individual items. This makes the disabled state explicit at the group and control levels and keeps the visual state synchronized with interaction behavior.

When embedding View Toggle in a feature, keep the group label specific to the surrounding context if multiple view selectors appear on the same page. For example, a feature may provide an `aria-label` that identifies which collection is being switched.

## Integration Pattern

A parent should store the selected mode and pass it back to View Toggle. The content renderer should use the same state so the control and the displayed layout remain synchronized.

```tsx
const [viewMode, setViewMode] = useState<ViewMode>('table');

return (
  <>
    <ViewToggle
      value={viewMode}
      onValueChange={setViewMode}
      aria-label="Switch device list view"
    />
    {viewMode === 'grid' ? <DeviceGrid /> : <DeviceTable />}
  </>
);
```

The example assumes that `ViewMode`, `ViewToggle`, `DeviceGrid`, and `DeviceTable` are available in the consuming feature. The important integration contract is that the parent owns the state and uses the same value to select the rendered presentation.

### Controlled-State Contract

The expected lifecycle is:

1. The parent initializes `value` to `grid` or `table`.
2. The user selects the other option.
3. View Toggle validates the emitted string.
4. View Toggle calls `onValueChange` only for a different valid option.
5. The parent updates its state.
6. React rerenders View Toggle and the corresponding content view.

If the parent does not update `value`, the callback may run but the visual selection will remain unchanged because View Toggle is controlled.

## Disabled and Customization Guidance

Use `disabled` when changing the presentation is temporarily unavailable, such as while the surrounding feature is loading or when the current resource does not support alternate layouts. The component will prevent interaction and apply disabled visuals to both choices.

Use `className` for feature-specific layout or surface adjustments. Preserve sufficient contrast between the selected accent state, unselected state, and disabled state. The component's default classes already establish the standard ODS surface and border treatment.

Use `size` when the surrounding toolbar has a compact or prominent control density. Both choices receive the same size, so the control remains visually balanced.

## Error Handling and Edge Cases

View Toggle has no asynchronous work and does not throw for invalid event strings. Its defensive behavior is local and predictable:

| Condition | Result |
| --- | --- |
| User selects the other valid option | `onValueChange` receives `grid` or `table`. |
| User selects the active option again | The empty or unchanged selection is ignored. |
| Toggle primitive emits an unsupported string | The event is ignored. |
| `disabled` is `true` | The group and both items are disabled. |
| Parent keeps the old `value` | The control remains visually on the old option. |

The compile-time API prevents normal consumers from passing an unsupported `value`, while `isViewMode` protects the runtime boundary where the shared primitive reports a string.

## Testing Considerations

Tests for a consumer or component-level suite should cover:

- `grid` renders as active when `value` is `grid`.
- `table` renders as active when `value` is `table`.
- Selecting the inactive option calls `onValueChange` with the expected mode.
- Selecting the active option does not call the callback with an empty string.
- Unsupported event values do not call the callback.
- `disabled` prevents interaction and applies disabled styling to both items.
- The default group label and both item labels are available to accessibility queries.
- A custom `aria-label`, `className`, and `size` are passed through as intended.
- The parent updates its state so the content layout and selected control remain synchronized.

Because the component uses shared UI primitives and generated icons, tests should verify user-observable semantics rather than implementation-specific DOM structure wherever possible.

## Design Boundaries

View Toggle intentionally does not provide:

- Persistence in local storage or a server-side preference.
- URL query-parameter synchronization.
- More than two view modes.
- Content rendering for either mode.
- Loading or error states for the surrounding data.
- Responsive rules that select a mode automatically.

Those concerns belong to the consuming feature or a higher-level state and navigation layer. If additional view modes are required, the runtime allowlist, public union, rendered items, labels, and tests must be extended together so the type-level and runtime contracts remain aligned.

## Summary

View Toggle is a reusable, controlled two-state presentation selector. It combines the shared toggle-group interaction model with ODS styling and dedicated grid and table icons. Its key reliability property is the guarded event boundary: only a different, valid view mode reaches the parent, while repeated selections and invalid strings are ignored. This keeps the control accessible and visually consistent without coupling it to the data or layout implementation of any consuming feature.
