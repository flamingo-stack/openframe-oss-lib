# Status Filter Component

The Status Filter Component is a reusable client-side filter row for OpenFrame dashboards and other feature views. It renders a labeled group of single-select buttons, optionally exposes an `All` reset action, reports an aggregate item count, and preserves the loaded layout while status options or counts are being read.

The module is defined in [`status-filter-component.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/status-filter-component.tsx) within the published `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

The Status Filter Component centralizes the presentation and interaction rules for status-like facets:

- Displays a filter icon, configurable row label, and selectable options.
- Treats `all` as a built-in clear-selection value rather than a normal option button.
- Communicates selection changes to the owning page through `onStatusChange`.
- Keeps visible options available while selectively disabling values through `disabledValues`.
- Supports optional aggregate counts.
- Provides two loading presentations: generic option placeholders and label-preserving count placeholders.
- Reuses the same row dimensions and button sizing in its loaded and loading states to reduce layout shift.

The component does not own filter state, fetch status options, calculate counts, or apply filtering to a dataset. Those responsibilities remain with the consuming page or feature.

## Position in the Frontend Library

The component belongs to the frontend feature layer. It assembles shared presentation primitives rather than implementing a separate data or state-management subsystem.

```mermaid
flowchart TD
    Consumer["Dashboard or Feature View"] -->|"Props and callback"| StatusFilter["Status Filter Component"]
    StatusFilter -->|"Uses"| Button["Shared Button"]
    StatusFilter -->|"Uses"| LoadingScope["Loading Scope Context"]
    StatusFilter -->|"Uses"| Skeletons["Unified Skeletons"]
    StatusFilter -->|"Uses"| Icon["Lucide Filter Icon"]
    StatusFilter -->|"Emits selected value"| Consumer
```

The module is part of the `frontend-core` artifact. Its direct collaborators, as shown by the source, are:

| Dependency | Role in the component |
| --- | --- |
| `lucide-react` `Filter` | Supplies the filter glyph shown beside the row label. |
| `ICON_SIZE` | Provides the shared small icon size. |
| `cn` | Merges conditional and caller-provided class names for the skeleton row. |
| `InteractiveSkeleton` | Produces placeholder buttons when option labels are not available. |
| `TextLineSkeleton` | Reserves the shape of pending counts. |
| `Button` | Renders both interactive filter controls and inert-looking loading controls. |
| `useLoadingScope` | Allows an enclosing loading context to switch the row to its skeleton. |

The source documents and reuses these dependencies; it does not replace their styling, accessibility, or loading behavior.

## Component Contract

### `StatusOption`

`StatusOption` is the option model supplied by the consumer:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `value` | `string` | Yes | Stable value passed to `onStatusChange` when the option is selected. |
| `label` | `string` | Yes | Text rendered inside the option button, or inside the loading-state button when labels are known. |

The component removes an option whose value is exactly `all` from the supplied list. The built-in `All` control is rendered separately when `showAll` is enabled.

### `StatusFilterComponentProps`

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `selectedStatus` | `string` | — | Current selected value. The matching button receives the accent variant. |
| `onStatusChange` | `(status: string) => void` | — | Callback invoked with `all` or the selected option value. |
| `statusOptions` | `StatusOption[]` | — | Status-like choices to render, excluding the separately managed `all` choice. |
| `showCount` | `boolean` | `false` | Displays the aggregate count followed by `items`. |
| `count` | `number` | `0` | Aggregate count shown when `showCount` is enabled. |
| `className` | `string` | `''` | Additional classes appended to the row container. |
| `disabledValues` | `string[]` | `[]` | Values whose buttons remain visible but cannot be clicked. This can include `all`. |
| `label` | `string` | `'Status'` | Text shown beside the filter icon. It allows the row to represent another single-select facet. |
| `showAll` | `boolean` | `true` | Controls whether the built-in `All` button is rendered. |
| `loading` | `boolean` | `false` | Forces the component into its loading presentation. |
| `countsPending` | `boolean` | `false` | In loading mode, reserves space after known option labels for counts that have not arrived. |

The component is marked with `'use client'`, so it is intended for client-side rendering and callback-driven interaction.

## Rendering Architecture

The component has two principal render paths. The loaded path renders real controls; the loading path delegates to `StatusFilterComponentSkeleton`.

```mermaid
flowchart TD
    Start["Render Status Filter Component"] --> FilterOptions["Remove value all from status options"]
    FilterOptions --> LoadingCheck{"Loading scope active or loading prop?"}
    LoadingCheck -->|"Yes"| Skeleton["Render Status Filter Component Skeleton"]
    LoadingCheck -->|"No"| Row["Render filter row"]
    Row --> Label["Render icon and label"]
    Label --> AllCheck{"showAll enabled?"}
    AllCheck -->|"Yes"| AllButton["Render All button"]
    AllCheck -->|"No"| OptionButtons["Render option buttons"]
    AllButton --> OptionButtons
    OptionButtons --> CountCheck{"showCount enabled?"}
    CountCheck -->|"Yes"| Count["Render aggregate count"]
    CountCheck -->|"No"| Complete["Finish row"]
    Count --> Complete
```

### Loaded Row

The loaded row uses a flex container with wrapping, spacing, a border, a card background, and padding. It contains:

1. A filter icon and the configured `label`.
2. The optional `All` button.
3. One button per filtered status option.
4. The optional aggregate count.

The selected value is represented visually by the `accent` button variant. Unselected values use the `outline` variant. Every button is explicitly assigned `type="button"`, preventing accidental form submission when the row is placed inside a form.

### Loading Row

The skeleton uses the same row, label, button size, and count layout constants as the loaded component. This is intentional: a loading state should occupy approximately the same space as its eventual content.

The loading strategy depends on what the caller already knows:

- If option labels are unavailable, it renders `STATUS_FILTER_SKELETON_PILLS` interactive skeleton buttons. The current value is three placeholders.
- If option labels are available, it renders real-looking outline buttons containing those labels. When `countsPending` is enabled, a small text skeleton follows each label to reserve count space.
- If `showCount` is enabled, the aggregate count is represented by a text skeleton followed by `items`.
- The loading row is marked `aria-hidden` and `inert`, and its buttons have `tabIndex={-1}`, so placeholder controls are not exposed as usable actions.

## Interaction and State Flow

`StatusFilterComponent` is controlled. It reads `selectedStatus` from its caller and never changes that value internally. A click invokes the callback; the caller updates its state and passes the new selection back on the next render.

```mermaid
sequenceDiagram
    participant User
    participant Filter as Status Filter Component
    participant Parent as Consuming View
    User->>Filter: Click option button
    Filter->>Parent: onStatusChange selected value
    Parent->>Parent: Update filter state and data query
    Parent->>Filter: Pass updated selectedStatus
    Filter-->>User: Mark matching button as accent
```

### Selection Rules

- Clicking `All` emits the literal value `all`.
- Clicking a status option emits that option's `value`.
- The button whose value equals `selectedStatus` uses the accent variant.
- `disabledValues` affects clickability but not visibility. Disabled options continue to communicate the complete available set.
- The component does not prevent a caller from supplying a `selectedStatus` that is absent from `statusOptions`; in that case, no listed status button is selected visually unless it is `all` and `showAll` is enabled.

## Loading Behavior

Loading can be activated in either of two ways:

1. `loading` is `true` on the component.
2. `useLoadingScope()` returns `true` because an ancestor loading scope is active.

The loading-scope result and the explicit prop are combined as an OR condition. This lets a page opt into loading locally while also allowing a surrounding layout to coordinate loading across several controls.

```mermaid
flowchart LR
    Explicit["loading prop"] --> Decision{"Either source is true?"}
    Context["useLoadingScope result"] --> Decision
    Decision -->|"Yes"| Placeholder["Render loading row"]
    Decision -->|"No"| Interactive["Render interactive row"]
```

When labels are already known, the component passes the labels to the skeleton instead of replacing them with generic pills. This preserves wrapping behavior on narrow screens. `countsPending` is independent of the aggregate `showCount` setting: it reserves per-option count space, while `showCount` controls the separate aggregate count at the end of the row.

## Styling and Layout

The implementation centralizes the visual contract in constants:

- `STATUS_FILTER_ROW_CLASS` defines the responsive, wrapping row frame.
- `STATUS_FILTER_LABEL_CLASS` aligns the icon and label.
- `STATUS_FILTER_ICON_CLASS` applies the shared small icon size and accent color.
- `STATUS_FILTER_LABEL_TEXT_CLASS` applies the secondary text styling.
- `STATUS_FILTER_BUTTON_CLASS` applies the button text style.
- `STATUS_FILTER_COUNT_CLASS` keeps the count from shrinking and pushes it toward the available trailing space.
- `STATUS_FILTER_BUTTON_SIZE` keeps loaded buttons and skeleton buttons dimensionally consistent.
- `STATUS_FILTER_SKELETON_PILLS` defines the fallback number of generic option placeholders.

`className` is appended to the row in both loaded and skeleton modes. The skeleton uses `cn` to merge the shared row classes with the caller's classes, while the loaded path uses string interpolation. Consumers should therefore provide classes that are valid for the row container rather than trying to style individual generated buttons through `className`.

## Usage Pattern

A consuming view owns the state and translates the selected value into its own filtering logic:

```tsx
import { useState } from 'react';
import { StatusFilterComponent } from '@flamingo-stack/openframe-frontend-core';

export function DeviceStatusFilter() {
  const [selectedStatus, setSelectedStatus] = useState('all');

  return (
    <StatusFilterComponent
      selectedStatus={selectedStatus}
      onStatusChange={setSelectedStatus}
      statusOptions={[
        { value: 'online', label: 'Online' },
        { value: 'offline', label: 'Offline' },
      ]}
      showCount
      count={42}
    />
  );
}
```

The example illustrates the ownership boundary: the component emits a value, while the consuming view decides how that value changes a query, list, or dashboard.

## Reusing the Row for Other Facets

Although the default label is `Status`, the same component can represent another single-select facet by supplying `label`. For a facet that has no meaningful all-of-them state, set `showAll` to `false`.

```tsx
<StatusFilterComponent
  label="Discipline"
  selectedStatus={selectedDiscipline}
  onStatusChange={setSelectedDiscipline}
  statusOptions={disciplineOptions}
  showAll={false}
/>
```

The prop name `selectedStatus` remains part of the public contract even when the visible label describes another facet. A consumer should keep the callback and selected value synchronized with the option values it supplies.

## Access Gating with Disabled Values

`disabledValues` is designed for views that must show the complete status vocabulary while restricting which values a particular viewer can choose. Disabled values remain visible, but the shared `Button` receives `disabled={true}` and no click can invoke the callback through that control.

```tsx
<StatusFilterComponent
  selectedStatus="published"
  onStatusChange={setSelectedStatus}
  statusOptions={[
    { value: 'draft', label: 'Draft' },
    { value: 'published', label: 'Published' },
  ]}
  disabledValues={['draft']}
/>
```

This is a presentation-level interaction gate. Authorization and server-side access checks must still be enforced by the consuming application and its backend.

## Data and Event Flow

The module has no direct persistence or network behavior. Its data flow is local to the component boundary:

```mermaid
flowchart TD
    State["Consumer state"] --> Props["selectedStatus and statusOptions"]
    Props --> Render["Status Filter Component"]
    Render -->|"User selection"| Callback["onStatusChange value"]
    Callback --> Update["Consumer updates state or query"]
    Update --> State
    CountSource["Consumer count calculation"] -->|"count prop"| Render
    LoadingSource["Loading scope or loading prop"] --> Render
```

Because the component is controlled and side-effect free, it can be used with local arrays, query-derived options, or asynchronously loaded data without changing its internal selection model.

## Edge Cases and Operational Notes

- A supplied `all` option is filtered out and never produces a duplicate built-in button.
- `showAll={false}` removes the built-in `All` button, even if `statusOptions` contains an `all` option; that option is still filtered out.
- `disabledValues={['all']}` disables the built-in `All` button when it is rendered.
- Empty `statusOptions` produce a label row with only the optional `All` button and count in the loaded state.
- During loading, an empty option list produces generic skeleton pills. A non-empty list produces label-preserving skeleton buttons.
- `count` defaults to `0`; the count is not hidden when `showCount` is enabled.
- `countsPending` changes the loading placeholder only. It does not alter loaded option labels or count values.
- The skeleton is intentionally non-interactive and hidden from assistive technology while content is loading.
- The component does not debounce changes, validate option values, or synchronize selections with URL parameters.

## Maintenance Guidance

When changing this module, preserve the following contracts:

1. Keep the component controlled: selection should continue to flow through `selectedStatus` and `onStatusChange`.
2. Keep `all` separate from `statusOptions` so callers cannot accidentally render duplicate reset controls.
3. Update both loaded and skeleton paths when changing row, label, button, or count dimensions.
4. Keep loading placeholders inert and excluded from the accessibility tree.
5. Preserve `disabledValues` visibility semantics; disabling a value should not remove it from the row.
6. Keep the public prop defaults backward-compatible unless all consumers are migrated together.
7. Treat the published frontend package as a cross-repository API: downstream consumers may rely on the exported prop interfaces and component behavior.

## Summary

Status Filter Component provides a compact, controlled filter row for status and status-like facets. It combines shared button and skeleton primitives with explicit loading, access-gating, count, and reset-selection behavior. Its consumer owns state and data operations; the component owns consistent rendering, interaction events, and layout-preserving loading feedback.
