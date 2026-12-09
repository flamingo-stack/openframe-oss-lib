# Features Start Status Subtitles Ticket

The Features Start Status Subtitles Ticket module is a focused collection of reusable React and TypeScript UI primitives from the OpenFrame frontend core library. It brings together four related concerns:

- A branded conversion button for starting an OpenFrame trial.
- A reusable, loading-aware single-select status or facet filter.
- A canonical editor for SRT subtitle content.
- An accessible, responsive sortable list for ticket-status configuration rows.

The module is part of the published npm package `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in this repository's ecosystem metadata. Its components are designed for composition by frontend applications rather than for direct data access. Applications provide callbacks, option data, and row renderers; the module owns presentation, loading states, keyboard and touch interaction patterns, and consistent OpenFrame styling.

## Module Scope

The module contains the following verified source files:

| Area | Component | Responsibility |
| --- | --- | --- |
| Start Experience | `StartWithOpenFrameButton` | Renders a themed OpenFrame call-to-action with logo, loading behavior, and a Beta badge. |
| Status Filtering | `StatusFilterComponent` | Renders a status or single-facet filter with optional counts, disabled values, and skeleton states. |
| Subtitle Editing | `SubtitlesEditor` | Provides the shared SRT editing surface for generated or manually edited subtitles. |
| Ticket Status Configuration | `TicketStatusConfigList` | Coordinates reorderable configuration rows across desktop drag and drop and touch move controls. |

The corresponding implementation files are [Start With OpenFrame Button](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/start-with-openframe-button.tsx), [Status Filter Component](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/status-filter-component.tsx), [Subtitles Editor](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/subtitles-editor.tsx), and [Ticket Status Config List](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ticket-status-config-list/ticket-status-config-list.tsx).

Detailed component documentation:

- [Start With OpenFrame Button](features-start-status-subtitles-ticket/start_with_openframe_button/start_with_openframe_button.md)
- [Status Filter](features-start-status-subtitles-ticket/status_filter/status_filter.md)
- [Subtitles Editor](features-start-status-subtitles-ticket/subtitles_editor/subtitles_editor.md)
- [Ticket Status Config List](features-start-status-subtitles-ticket/ticket_status_config_list/ticket_status_config_list.md)

## Architecture Overview

The module follows a presentational-component architecture. Parent applications own state and side effects, while the components normalize interaction and visual behavior.

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> Start["Start With OpenFrame Button"]
    Consumer --> Filter["Status Filter Component"]
    Consumer --> Editor["Subtitles Editor"]
    Consumer --> Config["Ticket Status Config List"]
    Start --> Button["Shared Button"]
    Start --> Logo["OpenFrame Logo Icon"]
    Filter --> Loading["Loading Scope And Skeletons"]
    Filter --> Button
    Editor --> Textarea["Shared Textarea"]
    Editor --> Badge["AI Generated Badge"]
    Config --> Sortable["Sortable List"]
    Config --> Move["Touch Move Buttons"]
    Config --> Row["Ticket Status Config Row"]
```

The shared dependencies are intentionally narrow:

- `StartWithOpenFrameButton` delegates button semantics to the shared `Button`, branding to `OpenframeLogoIcon`, and the Beta affordance to `StatusBadge`.
- `StatusFilterComponent` uses `Button`, `useLoadingScope`, `InteractiveSkeleton`, and `TextLineSkeleton` so loaded and loading layouts share the same row geometry.
- `SubtitlesEditor` uses the shared `Label`, `Textarea`, `Badge`, and closed-caption icon components.
- `TicketStatusConfigList` composes `SortableList`, `useSortableItem`, `SortableMoveButtons`, `TicketStatusConfigRow`, and loading-scope primitives.

## Data And Interaction Flow

```mermaid
sequenceDiagram
    participant Consumer as "Frontend Consumer"
    participant Module as "Feature Component"
    participant Shared as "Shared UI Primitive"
    participant State as "Consumer State"

    Consumer->>Module: Provide props and current state
    Module->>Shared: Render themed controls and loading state
    Consumer->>Module: Click, type, or reorder
    Module->>State: Invoke callback with normalized value
    State-->>Consumer: Update application state
    Consumer->>Module: Render updated props
```

No component in this module performs network requests, persistence, or mutation of external state. This keeps the components suitable for dashboards, settings pages, marketing surfaces, media editors, and embedded workflows.

## Start With OpenFrame Button

`StartWithOpenFrameButton` is a forward-ref button for the Flamingo header and other trial-entry surfaces. It extends the shared button props while intentionally controlling the shared button's `variant`, `size`, and `leftIcon` values.

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `children` | `ReactNode` | `Start Free Trial` | Button label or custom content. |
| `mode` | `outline \| yellow \| pink \| purple \| cyan` | `outline` | Selects the color treatment and icon contrast. `pink` and `purple` use the same Flamingo pink treatment. |
| `buttonSize` | `sm \| md \| lg` | Shared-button default | Maps `sm` to `small-legacy`; `md` and `lg` to the shared default size. |
| `loading` | `boolean` | `false` | Passes loading state to the shared button and removes the left logo icon while loading. |
| `buttonBackgroundColor` | `string` | Not set | Custom background color, primarily useful in cyan mode. |
| `buttonTextColor` | `string` | Not set | Custom text color, primarily useful in cyan mode. |
| Remaining button props | `ButtonProps` | Not applicable | Supports normal button behavior, refs, event handlers, and accessibility attributes. |

### Mode Resolution

The component first derives mode flags, then selects a shared button variant, utility classes, icon colors, and optional inline styles.

- `outline` keeps the outline variant and uses the default OpenFrame yellow and white icon colors.
- `yellow` uses the accent variant with an OpenFrame accent background and black-and-white logo contrast.
- `pink` and `purple` use the Flamingo pink accent treatment.
- `cyan` uses the Flamingo cyan treatment. Supplied background or text colors override the corresponding inline values.
- Every mode renders a yellow `Beta` status badge on the right.

```mermaid
flowchart TD
    Start["Button Props"] --> Mode{{"Which Mode?"}}
    Mode -->|"outline"| Outline["Outline Variant"]
    Mode -->|"yellow"| Yellow["Yellow Accent"]
    Mode -->|"pink or purple"| Pink["Pink Accent"]
    Mode -->|"cyan"| Cyan["Cyan Accent And Optional Custom Colors"]
    Outline --> Render["Shared Button With Logo And Beta Badge"]
    Yellow --> Render
    Pink --> Render
    Cyan --> Render
    Render --> LoadingCheck{{"Loading?"}}
    LoadingCheck -->|"No"| LogoRender["Render OpenFrame Logo"]
    LoadingCheck -->|"Yes"| LoadingRender["Render Loading State Without Left Logo"]
```

The forwarded ref targets the underlying HTML button through the shared `Button`. Consumers can therefore integrate the component with focus management, menus, or analytics without reaching into implementation details.

## Status Filter Component

`StatusFilterComponent` is a reusable filter row for status values and other single-select facets. Although its default label is `Status`, the `label` and `showAll` props allow the same markup and interaction model to represent facets such as discipline, level, or a view selector.

### Props And Selection Rules

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `selectedStatus` | `string` | Required | The selected value. The special value `all` selects the built-in All button. |
| `onStatusChange` | `(status: string) => void` | Required | Called when an enabled option is selected. |
| `statusOptions` | `StatusOption[]` | Required | Provides `value` and `label` pairs. Options with value `all` are omitted because All is rendered separately. |
| `showCount` | `boolean` | `false` | Adds an item count at the end of the row. |
| `count` | `number` | `0` | Count displayed when `showCount` is enabled. |
| `disabledValues` | `string[]` | `[]` | Keeps matching buttons visible but non-clickable, including `all`. |
| `label` | `string` | `Status` | Row label displayed next to the filter icon. |
| `showAll` | `boolean` | `true` | Controls whether the All clear-selection button is rendered. |
| `loading` | `boolean` | `false` | Forces the loading representation. |
| `countsPending` | `boolean` | `false` | Shows count-width skeleton bars while real option labels remain visible. |
| `className` | `string` | `''` | Adds classes to the row container. |

### Loading Behavior

The component checks both `useLoadingScope()` and its explicit `loading` prop. When either is active, it renders `StatusFilterComponentSkeleton` instead of interactive controls.

There are two useful loading modes:

1. If option labels are not available, the skeleton renders three interactive-sized pill skeletons by default.
2. If labels are already known but counts are pending, it renders the actual labels and places a two-character-width skeleton beside each label. This preserves wrapping and row width more accurately than generic placeholders.

The skeleton is marked `aria-hidden` and `inert`, so loading controls cannot receive accidental interaction or create misleading screen-reader affordances.

### Selection And Accessibility

- The selected option uses the accent button variant; other options use the outline variant.
- Disabled values remain visible, which lets a dashboard communicate the full status vocabulary while enforcing viewer-specific restrictions.
- The All option is filtered out of `statusOptions` and rendered exactly once by the component.
- The component invokes the callback with the raw option value, leaving URL synchronization, query management, and data fetching to the consumer.

## Subtitles Editor

`SubtitlesEditor` is the single SRT-editing surface for subtitle content. It was extracted so a main video's `srt_content` and a highlight reel's `highlight_srt_content` can use the same label, helper text, textarea treatment, AI badge, and disabled behavior.

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `subtitles` | `string` | Not set | Current SRT text. An empty value is rendered as an empty textarea when editing is enabled. |
| `onSubtitlesChange` | `(value: string) => void` | Not set | Receives the full textarea value after each edit. |
| `label` | `string` | `Subtitles (SRT)` | Label associated with the textarea. |
| `helperText` | `string` | Transcription guidance | Explanatory text below the label. |
| `placeholder` | `string` | SRT example | Example SRT structure shown when no content exists. |
| `minHeight` | `number` | `200` | Minimum height in pixels for the editor frame and textarea. |
| `isAIGenerated` | `boolean` | `false` | Enables the AI Generated badge when subtitle content exists. |
| `disabled` | `boolean` | `false` | Disables editing. |
| `id` | `string` | `subtitles` | DOM id shared by the label and textarea. Must be unique when multiple editors are mounted. |
| `className` | `string` | `''` | Adds classes to the outer wrapper. |

### Render Contract

The component returns nothing when both `subtitles` and `onSubtitlesChange` are absent. This preserves the prior inline-editor convention: a caller can omit the entire subtitle surface when there is neither content to show nor an editing callback.

When rendered, the component provides:

- A label connected to the textarea through `htmlFor` and `id`.
- Optional AI Generated metadata only when the flag is enabled and content is present.
- Helper text explaining the SRT field.
- A bordered card with a monospace-style code treatment and preserved line height.
- A controlled textarea whose value is normalized to an empty string when no subtitle content is provided.
- Automatic disabling when the caller explicitly disables the field or does not provide an edit callback.

The editor does not parse, validate, normalize, or serialize SRT. It treats subtitle content as opaque text and delegates format validation to the consuming workflow.

## Ticket Status Config List

`TicketStatusConfigList` is a generic, reorderable list for configuration rows such as ticket statuses or AI quick actions. Its generic type only requires an `id: string`; the caller controls row content through `renderRow`.

### Props And Generic Contract

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `items` | `T[]`, where `T extends { id: string }` | Required | Items rendered in DOM order. The id is used as the React key. |
| `onReorder` | `(oldIndex: number, newIndex: number) => void` | Required | Receives the source and destination indexes after a reorder. |
| `renderRow` | `(item: T, args: SortableRowRenderArgs) => ReactNode` | Required | Renders each item and receives drag, touch, and active-drag state. |
| `getItemLabel` | `(index: number) => string \| undefined` | Not set | Supplies accessible labels for the live region and touch move controls. |
| `loading` | `boolean` | `false` | Marks the list as loading. An empty list renders skeleton rows. |
| `skeletonRows` | `number` | `4` | Number of skeleton rows when loading without items. |
| `className` | `string` | Not set | Adds classes to the list container. |

`SortableRowRenderArgs` contains:

- `dragHandleProps`, including the ref and keyboard path for the sortable grip.
- `isDragging`, which lets a row adjust its visual stacking or styling.
- `moveButtons`, which is non-null when drag and drop is unavailable, such as on touch or narrow viewports.

### Reordering Model

The list uses `SortableList` and `useSortableItem` for desktop drag and drop and keyboard interaction. On touch-capable or narrow layouts where HTML5 drag events are unavailable, it supplies a `SortableMoveButtons` pair instead. A consumer should render either the grip props or the move buttons in the row's reorder-control location, never both.

The list's reorder operation is DOM-order based. Item ids are React keys only, so duplicate ids do not change how indexes are calculated during a reorder, although consumers should still provide stable unique ids for predictable React reconciliation.

```mermaid
flowchart TD
    Input["Items And Render Callback"] --> LoadingCheck{{"Loading And Empty?"}}
    LoadingCheck -->|"Yes"| Skeleton["Inert Sortable Skeleton Rows"]
    LoadingCheck -->|"No"| Rows["Render Rows In DOM Order"]
    Rows --> Capability{{"Drag And Drop Available?"}}
    Capability -->|"Yes"| Grip["Render Keyboard And Pointer Drag Grip"]
    Capability -->|"No"| Moves["Render Touch Up And Down Buttons"]
    Grip --> Reorder["Sortable List Emits Old And New Index"]
    Moves --> Reorder
    Reorder --> Consumer["Consumer Updates Items"]
```

### Loading Behavior

Loading is true when either the explicit `loading` prop or `useLoadingScope()` is active. If loading is active and `items` is empty, the component renders an inert `SortableList` with four loading rows by default. It still draws the row's expected reorder affordance shape so the loaded and loading layouts remain aligned, but uses a no-op reorder callback and prevents interaction with `inert` and `aria-hidden`.

If loading is active while items already exist, the existing rows continue to render. This supports incremental reads without replacing known content with placeholders.

### Row Rendering Guidance

A row renderer should pass the provided `dragHandleProps` to the grip element and render `moveButtons` when it is non-null. It should use `isDragging` for any row-specific visual treatment beyond the list's own stacking behavior. If labels are available, `getItemLabel` should return the status name or another concise row identity so keyboard and touch announcements are meaningful.

## Integration Patterns

### Controlled Status Filter

```typescript
const [status, setStatus] = useState('all');

<StatusFilterComponent
  selectedStatus={status}
  onStatusChange={setStatus}
  statusOptions={statusOptions}
  showCount
  count={totalCount}
/>
```

The component does not fetch filtered results. The parent can use `onStatusChange` to update local state, search parameters, or a query key.

### Editable Subtitle Field

```typescript
<SubtitlesEditor
  id="main-video-subtitles"
  subtitles={srtContent}
  onSubtitlesChange={setSrtContent}
  isAIGenerated={generatedByAi}
/>
```

When rendering both a main-video editor and a highlight editor on one page, provide distinct ids.

### Reorderable Configuration Rows

```typescript
<TicketStatusConfigList
  items={statuses}
  getItemLabel={index => statuses[index]?.name}
  onReorder={(oldIndex, newIndex) => moveStatus(oldIndex, newIndex)}
  renderRow={(item, args) => (
    <TicketStatusRow item={item} {...args} />
  )}
/>
```

The row component remains responsible for status-specific fields such as name, color, and persistence controls. The list supplies only ordering mechanics and loading composition.

## Design And Maintenance Considerations

- Keep these components controlled. Do not add hidden data fetching or persistence to feature primitives.
- Preserve the shared loading geometry when extending filters or configuration rows; skeleton dimensions are intentionally tied to loaded controls.
- Keep `id` values unique for multiple subtitle editors so labels and assistive technology relationships remain correct.
- Treat `disabledValues` as a visibility-preserving permission or availability mechanism, not as a filter that removes options.
- When adding a new Start With OpenFrame mode, update both the visual treatment and icon contrast rules.
- When changing sortable behavior, test pointer, keyboard, touch, loading, and narrow-viewport paths because the component intentionally has separate reorder affordances.

## Related Published Surface

The module is distributed as part of `@flamingo-stack/openframe-frontend-core`. The ecosystem metadata identifies OpenFrame OSS Frontend as a downstream consumer of that package and OpenFrame OSS Tenant as a downstream consumer of multiple Maven and Cargo artifacts from this repository. Changes to exported props or component behavior should therefore be treated as public API changes and reviewed for compatibility.
