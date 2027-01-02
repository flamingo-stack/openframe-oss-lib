# Tab Selector

The Tab Selector module provides a reusable, accessible segmented control for choosing one active tab from a list of items. It is implemented in the OpenFrame frontend core package and combines typed tab definitions, shared button and label primitives, responsive sizing, visual variants, optional badges and icons, disabled-state handling, and horizontal scrolling for dynamic tab sets.

Source: [Tab Selector implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tab-selector.tsx)

## Purpose and Scope

The Tab Selector module is responsible for presenting and changing a single selected value. It does not own selection state, fetch tab data, synchronize the selection with a URL, or render tab-panel content. The consuming component supplies the current value and receives the next value through a callback.

The module supports two common layouts:

- A full-width segmented row whose regular tabs divide the available width equally.
- A compact or scrollable row for constrained layouts, icon-oriented controls, and tab sets whose labels are not known in advance.

It also adapts automatically when rendered inside an Actions Menu header. In that context, the selector removes its own frame and uses the header's fixed-height presentation instead of requiring a call-site-specific style override.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Parent component"] --> Props["TabSelectorProps"]
    Props --> Selector["TabSelector"]
    Selector --> Context["Actions Menu header context"]
    Selector --> Label["Shared Label primitive"]
    Selector --> Segment["Shared Button primitive"]
    Selector --> Item["TabSelectorItem data"]
    Segment --> Browser["Rendered button segments"]
    Browser --> Callback["onValueChange callback"]
    Callback --> Consumer
```

The component is intentionally controlled. The parent remains the source of truth for the selected tab, while the Tab Selector translates a segment click into the selected item's identifier.

## Public API

### TabSelectorItem

`TabSelectorItem` describes one segment in the control.

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Unique identifier for the tab. It is compared with `value` to determine the active segment. |
| `label` | `string` | No | Visible text for the tab. Omit it for an icon-only tab. |
| `ariaLabel` | `string` | No | Accessible name for an icon-only tab. It is applied when `label` is omitted. |
| `icon` | `React.ReactNode` | No | Content rendered before the label. |
| `disabled` | `boolean` | No | Disables this item without disabling the rest of the selector. |
| `badge` | `React.ReactNode` | No | Content rendered after the label, such as a count or status indicator. |

Each item should have a unique `id`. Duplicate identifiers make active-state matching ambiguous and can produce duplicate React keys.

### TabSelectorProps

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `value` | `string` | — | Identifier of the currently selected item. |
| `onValueChange` | `(value: string) => void` | — | Called with the clicked item's `id`. |
| `items` | `TabSelectorItem[]` | — | Items rendered from left to right. |
| `variant` | `'primary' \| 'secondary'` | `'primary'` | Controls the segment tone. Primary uses the accent treatment; secondary uses the softer treatment supplied by the button primitive. |
| `size` | `'default' \| 'compact'` | `'default'` | Selects the normal full-height control or the compact icon-oriented treatment. |
| `label` | `string` | — | Optional text displayed above the segment row. |
| `disabled` | `boolean` | — | Disables every item and applies the disabled presentation to the root. |
| `scrollable` | `boolean` | `false` | Makes tabs intrinsic-width and enables horizontal scrolling. |
| `className` | `string` | — | Additional classes applied to the root container. |

## Controlled Selection Flow

The selected value is read from `value` on every render. A click never mutates local state inside the module. Instead, it invokes `onValueChange` with the clicked identifier; the parent then updates `value`, causing the matching segment to render as active.

```mermaid
sequenceDiagram
    participant Parent as Parent component
    participant Selector as Tab Selector
    participant Button as Segment button
    Parent->>Selector: Pass value and items
    Selector->>Button: Render each item
    Button->>Selector: User clicks an enabled segment
    Selector->>Parent: onValueChange(item.id)
    Parent->>Selector: Re-render with new value
    Selector->>Button: Set active state on matching segment
```

This arrangement keeps the component compatible with parent-owned state, URL synchronization, persisted preferences, and data-driven tab changes without coupling the selector to any of those mechanisms.

## Rendering and State Model

For every item, the component derives two values:

- `isActive`: true when `value` equals `item.id`.
- `isDisabled`: true when the entire selector is disabled or the individual item is disabled.

The derived values affect both behavior and presentation:

```mermaid
flowchart TD
    Start["Render item"] --> Match{{"value matches item id?"}}
    Match -->|"Yes"| Active["aria-pressed true and active data state"]
    Match -->|"No"| Inactive["Unselected segment"]
    Active --> Disable{{"Selector or item disabled?"}}
    Inactive --> Disable
    Disable -->|"Yes"| Disabled["Button disabled"]
    Disable -->|"No"| Enabled["Button invokes onValueChange"]
```

The active state is exposed through `aria-pressed` and `data-state="active"`. Primary items additionally receive `data-tone="accent"`; secondary items omit that tone marker so the shared button styling can provide the secondary treatment.

## Layout and Visual Behavior

### Default Layout

By default, the row has a border, rounded corners, shared background, and full width. Each enabled or disabled segment uses `flex-1`, so the items divide the row evenly. This is appropriate when the set is bounded and labels are expected to fit within a common-width control.

The default height is 44 pixels at the base content size and 48 pixels at the `content-md` breakpoint, expressed through the component's design-token utility classes.

### Compact Layout

Compact mode is intended for icon-only or highly constrained controls. It uses an intrinsic-width outer row, segment widths of 32 pixels at the base size and 36 pixels at `content-md`, and icon boxes of 16 pixels or 20 pixels respectively. The icon wrapper forces descendant SVG content to fill that box.

Compact mode does not itself hide labels. Consumers that need an icon-only presentation should omit `label`, provide `ariaLabel`, and supply an icon.

### Scrollable Layout

When `scrollable` is true, the row enables horizontal overflow and each segment uses intrinsic sizing rather than `flex-1`. The segment also uses a non-shrinking basis so labels can extend beyond the viewport and remain reachable through horizontal scrolling.

Scrollable mode is useful for dynamic or data-derived labels. It is not necessary for a small, known set of short labels.

### Actions Menu Header Layout

The `useIsInActionsMenuHeader` context determines whether the selector is rendered in an Actions Menu header. When the context reports that it is inside the header, the component uses a flush presentation:

- Fixed 40-pixel height.
- Full available width.
- No selector-owned border or outer rounding.
- Existing inner padding, segment gap, and segment radius remain in place.

The context changes only the selector's frame. It does not change selection semantics, item disabling, or callback behavior.

## Component Interaction

```mermaid
flowchart LR
    ItemData["TabSelectorItem[]"] --> Map["Map items to segments"]
    Value["Controlled value"] --> ActiveState["Compute active state"]
    DisabledProp["Selector disabled"] --> DisabledState["Compute disabled state"]
    ItemDisabled["Item disabled"] --> DisabledState
    ContextValue["Actions Menu context"] --> Frame["Choose framed or flush row"]
    Variant["Visual variant"] --> Tone["Set segment tone"]
    Size["Size option"] --> Dimensions["Choose segment and icon dimensions"]
    Scrollable["Scrollable option"] --> Width["Choose equal or intrinsic widths"]
    Map --> Segment["Button segment"]
    ActiveState --> Segment
    DisabledState --> Segment
    Tone --> Segment
    Dimensions --> Segment
    Width --> Segment
    Frame --> SegmentRow["Segment row"]
    Segment --> SegmentRow
```

The Tab Selector delegates primitive-level styling and interaction to the shared Button component. This allows the selector to express its semantic state through button props and data attributes while keeping the visual implementation centralized in the UI component system. The optional heading is delegated to the shared Label component.

## Accessibility Behavior

The implementation provides the following accessibility behavior:

- Each segment is a real button with `type="button"`, preventing accidental form submission when the selector is placed inside a form.
- The active segment exposes `aria-pressed="true"`; inactive segments expose `aria-pressed="false"` through the boolean prop behavior.
- An icon-only item receives `aria-label` from `ariaLabel`.
- A labeled item does not add a second `aria-label`; its visible label remains the accessible name.
- Disabled items use the native button `disabled` state, which prevents activation and communicates unavailable state to assistive technology.
- Disabling the whole selector sets `aria-disabled` on the root and disables every child button. The root also receives reduced-opacity styling.

For icon-only items, always provide a meaningful `ariaLabel`. Visible labels should be preferred when space permits because they make the control's purpose immediately understandable.

## Usage Pattern

The following example shows the recommended controlled usage with a normal labeled selector:

```typescript
import { useState } from 'react';
import { TabSelector } from './tab-selector';

const items = [
  { id: 'overview', label: 'Overview' },
  { id: 'activity', label: 'Activity', badge: '3' },
  { id: 'settings', label: 'Settings' },
];

export function Example() {
  const [value, setValue] = useState('overview');

  return <TabSelector value={value} onValueChange={setValue} items={items} />;
}
```

An icon-only compact control should pair every omitted label with an accessible name:

```typescript
<TabSelector
  value={currentView}
  onValueChange={setCurrentView}
  size="compact"
  items={[
    { id: 'list', icon: <ListIcon />, ariaLabel: 'List view' },
    { id: 'grid', icon: <GridIcon />, ariaLabel: 'Grid view' },
  ]}
/>
```

For labels that may exceed the available width, use scrollable mode:

```typescript
<TabSelector
  value={selectedPurpose}
  onValueChange={setSelectedPurpose}
  scrollable
  items={purposes.map(purpose => ({
    id: purpose.id,
    label: purpose.name,
  }))}
/>
```

The examples illustrate the selector contract; the parent still owns the state and any content displayed below the control.

## Disabled-State Rules

There are two levels of disabling:

1. Set `disabled` on an item to prevent selection of that item while leaving other items interactive.
2. Set `disabled` on `TabSelector` to disable every item. The component-level flag takes precedence over each item's enabled state.

A disabled item cannot call `onValueChange`. A disabled selector can still display the currently selected item, but no item can be activated until the parent removes the selector-level disabled flag.

## Integration Guidance

When integrating the Tab Selector:

- Keep `value` stable and ensure it corresponds to an item whenever possible.
- Use unique item identifiers, since identifiers drive active-state matching and React keys.
- Use `primary` for an accent-emphasized choice and `secondary` when the control should use a softer surface.
- Use `compact` for icon-oriented controls, not merely as a substitute for missing label space.
- Use `scrollable` for unbounded or long-label collections; avoid combining expectations of equal-width tabs with intrinsic scrolling.
- Pass a `className` only for root-level layout adjustments. Prefer the component's `variant`, `size`, and `scrollable` props for selector behavior.
- Treat `onValueChange` as a request to change selection. Any data loading, routing, analytics, or panel rendering belongs in the parent.

## Design and Maintenance Notes

The module is a presentational boundary with a small state surface:

- Selection is controlled externally.
- Item metadata is data-driven.
- Layout mode is selected through explicit props and one ambient Actions Menu header context.
- Shared primitives remain responsible for common button and label behavior.
- Design-token utility classes encode spacing, borders, colors, and responsive dimensions.

Changes to the component should preserve the controlled callback contract, the native disabled behavior, and the accessible naming rule for icon-only items. Visual changes should be checked in both normal and Actions Menu header contexts, at the base and `content-md` sizes, and with both equal-width and scrollable rows.

## Edge Cases

- An empty `items` array renders an empty selector row. The component does not synthesize a default tab or invoke the callback.
- If `value` does not match an item, no segment is active. The parent should reconcile the value when items are loaded asynchronously or removed.
- If an icon-only item omits `ariaLabel`, the component cannot provide a meaningful accessible name; callers are responsible for supplying it.
- If multiple items share an `id`, all matching items are considered active and React keys are no longer unique. Consumers should reject duplicate identifiers before rendering.
- A badge is rendered as provided and is not interpreted by the selector. If the badge conveys essential information, its accessible behavior should be handled by the supplied badge content.
