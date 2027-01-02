# Ui Filter Checkbox Group List Modal Pill

## Overview

The Ui Filter Checkbox Group List Modal Pill module provides reusable React and TypeScript building blocks for selecting, presenting, and applying filters. It covers four complementary interaction surfaces:

- Checkbox rows for individual facet options.
- Grouped checkbox sections with optional search and loading states.
- A reusable listbox-style selection list for compact filter lists.
- A modal that drafts filter, tag, sort, and date selections before applying them.
- A horizontally constrained pill row for fast, inline filtering.

The module is part of the `@flamingo-stack/openframe-frontend-core` package published by the OpenFrame OSS Library. Its components are client-side components and are designed to preserve layout stability while facet data, counts, and filter options load.

## Module Contents

| Component | Source | Primary Responsibility |
| --- | --- | --- |
| `FilterCheckboxItem` | [`filter-checkbox-item.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/filter-checkbox-item.tsx) | Renders one selectable facet row with an optional count and loading skeleton. |
| `FilterGroupSection` | [`filter-group-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/filter-group-section.tsx) | Composes a titled facet group, search input, option list, loading rows, and empty states. |
| `FilterList` and `FilterListItem` | [`filter-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/filter-list.tsx) | Provides a generic single- or multi-select list with keyboard interaction. |
| `FilterModal` | [`filter-modal.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/filter-modal.tsx) | Coordinates draft filters, tags, sorting, date ranges, loading, reset, and apply actions. |
| `FilterPillRow` | [`filter-pill-row.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/filter-pill-row.tsx) | Presents inline filter choices as a stable, horizontally scrolling row of pills. |

## Architecture Overview

The module separates option presentation from state orchestration. `FilterCheckboxItem`, `FilterListItem`, and the pill row are presentation-oriented controls. `FilterGroupSection` adds group-level search and loading behavior. `FilterModal` owns draft state and composes the higher-level controls with sorting, tags, and date filtering.

```mermaid
flowchart TD
    Consumer["Page Or Feature"] --> PillRow["FilterPillRow"]
    Consumer --> Modal["FilterModal"]
    Consumer --> List["FilterList"]
    Modal --> GroupSection["FilterGroupSection"]
    GroupSection --> CheckboxItem["FilterCheckboxItem"]
    List --> ListItem["FilterListItem"]
    Modal --> Sort["Sort Controls"]
    Modal --> Tags["Tag Key Value Filter"]
    Modal --> Dates["Date Filter Panel"]
    Modal --> Loading["Loading Scope"]
    GroupSection --> Search["Filter Option Search"]
```

## Shared Data Model

The modal and grouped controls use string identifiers so that selected values can be passed directly to table or query filtering code.

- `FilterModalOption` contains an `id`, display `label`, and optional numeric `count`.
- `FilterGroup` contains an `id`, `title`, and its options. It can also opt into loading on open, asynchronous loading, and search.
- `FilterModalProps` receives `filterGroups`, the current `DataTableFilters`, and an `onFilterChange` callback.
- `FilterList` uses item objects with `id`, `title`, optional `meta`, optional disabled state, and optional caller-owned `data`.
- `FilterPillRowOption` uses a `value`, display `label`, optional count, and optional icon.

The components keep selection state controlled at their public boundaries. The modal is an intentional exception internally: it creates a draft from the incoming selection and commits that draft only when the user applies it.

## Checkbox Rows And Grouped Facets

### Filter Checkbox Item

`FilterCheckboxItem` renders a full-width row backed by Radix Checkbox. The whole row toggles the option, while the checkbox stops propagation so that direct checkbox interaction does not trigger a second toggle. Its `checked` value and `onChange` callback make it controlled.

Important behavior includes:

- `label` accepts plain text or richer React content.
- `ariaLabel` supplies an accessible name when the label is not a string.
- `count` is rendered with locale-aware formatting and changes the row padding so the count has a stable visual position.
- `disabled` prevents toggling and communicates a pending state through wait-cursor and reduced opacity styling.
- A loading scope replaces the live row with a skeleton while preserving the row's approximate dimensions.
- `data-loading-item` markers are propagated for list-level loading coordination.

### Filter Group Section

`FilterGroupSection` turns one `FilterGroup` into a titled section. It intentionally skips groups that have no options and are not configured with `loadOnOpen`; this avoids displaying unusable empty controls.

When search is enabled, the section keeps the query supplied by its parent and uses the shared filter-search helpers. Selected options remain visible while searching, which prevents an already selected value from disappearing from the draft merely because it no longer matches the query. The section reports either `No matches` or `No options` when appropriate.

```mermaid
flowchart LR
    Group["Filter Group"] --> Decision{{"Search Enabled?"}}
    Decision -->|"Yes"| Query["Apply Group Search"]
    Decision -->|"No"| All["Use All Options"]
    Query --> Rows["Render Checkbox Rows"]
    All --> Rows
    Group --> LoadingDecision{{"Loading?"}}
    LoadingDecision -->|"Yes"| Skeleton["Render Loading Rows"]
    LoadingDecision -->|"No"| Rows
    Rows --> Toggle["Report Option Toggle"]
```

## Generic Filter Lists

`FilterListItem` provides a more compact alternative to facet rows. It exposes a title, optional metadata values, selected styling, disabled styling, and an optional toggle callback. The row behaves as a button-like control with `Enter` and `Space` keyboard support, `aria-pressed`, and `aria-disabled` attributes.

`FilterList` manages the selected identifier array and supports two selection modes:

- In multiple mode, selecting appends an identifier and clearing removes it.
- In single mode, selecting replaces the array with one identifier and clearing produces an empty array.

The list renders with `role="listbox"` and sets `aria-multiselectable` to match the mode. This makes it suitable for reusable selection panels where the caller owns the selected values and receives the updated array through `onChange`.

## Filter Modal

`FilterModal` is the orchestration layer for a complete filter workflow. It uses `ModalV2` for the shell and combines grouped facets with optional sort columns, tag key-value filtering, and date sorting or range selection.

### Draft And Commit Lifecycle

When opened, the modal seeds its internal draft from `currentFilters`, `selectedTags`, and the configured date filter. Changes made inside the modal update the draft only. `Apply Filters` commits the draft through the relevant callbacks and closes the modal. `Reset Filters` clears ordinary filters and tags, restores the configured default date sort, clears the date range, and closes the modal.

The seed key is based on the content of the incoming filter and tag values rather than object identity. This prevents a parent that recreates equivalent objects on every render from overwriting selections the user is currently making.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Opened: isOpen
    Opened --> Drafting: Seed incoming values
    Drafting --> Drafting: Toggle facet, tag, sort, or date
    Drafting --> Closed: Reset Filters
    Drafting --> Applied: Apply Filters
    Applied --> Closed: Commit callbacks
    Opened --> Closed: onClose
```

### Filter Group Loading

Groups configured with `loadOnOpen` are notified through `onOpenChange` when the sheet opens and closes. The notification is coordinated for all such groups in one pass, allowing a host to batch its data requests. While the modal's `isLoading` flag is true, the modal shows a stable set of loading group rows; once the modal is loaded, individual groups can still show their own loading state through `FilterGroupSection`.

The modal also distinguishes between no usable filter content and content that is still loading. If there are no sort columns, filter groups, tags, or date controls, it renders the configurable empty state rather than a blank body.

### Scrolling And Responsive Layout

The content area is vertically scrollable and uses scroll-fade behavior to indicate content above or below the viewport. The modal uses a wide bottom-sheet-like layout on narrow screens and a constrained dialog width on larger screens. The footer keeps reset and apply actions available after the content scrolls.

## Inline Filter Pills

`FilterPillRow` is intended for frequently used, low-friction filtering beside page content. It keeps the label, options, and optional count on one line. When options exceed the available width, only the option region scrolls horizontally, preserving the row's height and the position of the label and count.

Its loading model supports three cases:

- `loading` or an active loading scope replaces the served row with a skeleton shell.
- `optionsLoading` keeps known static options real and appends loading pill boxes for values still being read.
- `countLoading` preserves the count's space while the count is unavailable.

`FilterPillRowAppearance` supports a bare row, a label hint, and a smaller pill size. A custom `children` value can replace the option pills for controls such as a select or date range; custom content is not placed inside the horizontally scrolling pill collection.

```mermaid
flowchart LR
    Label["Filter Label"] --> Frame["Filter Pill Row Frame"]
    Frame --> Options["Inline Options"]
    Options --> Selected["Selected Value"]
    Options --> Overflow["Horizontal Overflow With Edge Fade"]
    Frame --> Count["Optional Count"]
    LoadingState{{"Options Loading?"}} -->|"Yes"| LoadingPills["Stable Loading Pills"]
    LoadingState -->|"No"| Options
```

## Loading And Layout Stability

Loading behavior is a cross-cutting design concern in this module. The controls use shared loading-scope primitives rather than independently changing their dimensions after data arrives.

- Checkbox rows preserve row structure and optionally preserve the count position.
- Group sections replace option lists with loading rows and retain the group heading.
- The modal uses one content tree for loaded and loading forms where possible, keeping configured sort and date controls real while facet groups load.
- Pill rows reserve space for pending options and counts, preventing content below the filter from jumping.

This approach is especially important for data-table facets, where option counts can arrive after the table shell and where a changing filter-row height would move the table during interaction.

## Accessibility And Interaction Contracts

- Use `ariaLabel` on `FilterCheckboxItem` when a label is not plain text.
- Prefer the built-in keyboard behavior of `FilterListItem`; it supports both `Enter` and `Space`.
- Keep `FilterList` selection controlled through `selectedIds` and `onChange`.
- Treat disabled controls as non-interactive. Disabled checkbox rows do not call `onChange`, and disabled list items are removed from the tab sequence.
- Preserve unique option identifiers within each filter group so React keys and selection membership remain stable.
- Supply meaningful group search placeholders because they become the input's accessible label.
- Keep apply and reset callbacks side-effect-safe: the modal invokes them before closing, and callers should update the source of truth rather than relying on modal-local state.

## Integration Guidance

For inline, immediately committed filtering, use `FilterPillRow`. For grouped facets or a workflow that combines several filter dimensions, use `FilterModal`. Use `FilterList` when the presentation needs metadata and listbox semantics but does not need the modal's search, tag, date, or sort orchestration.

A typical integration follows this flow:

```mermaid
sequenceDiagram
    participant Page as "Page"
    participant Modal as "Filter Modal"
    participant Host as "Filter Data Host"
    Page->>Modal: Open with current filters
    Modal->>Host: Request loadOnOpen groups
    Host-->>Modal: Return options and counts
    Page->>Modal: Toggle options or edit search
    Modal-->>Page: Keep changes in draft
    Page->>Modal: Select Apply Filters
    Modal->>Page: onFilterChange and related callbacks
    Page->>Host: Refresh filtered data
```

## Published Package Context

The module is distributed as part of the `@flamingo-stack/openframe-frontend-core` npm artifact at version `0.0.108` in the OpenFrame OSS Library ecosystem. The library's frontend consumer is the OpenFrame OSS Frontend repository, which consumes a preview package edge according to the repository ecosystem metadata. Public component prop types should therefore be treated as cross-repository API: prefer additive changes, preserve callback semantics, and check downstream usage before removing or renaming a prop.

For repository-level contribution and release information, use the OpenMSP community channels rather than GitHub Issues or Discussions.
