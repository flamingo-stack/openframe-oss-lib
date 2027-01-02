# Ui Data Table

## Purpose

The Ui Data Table module is the reusable table system in the `@flamingo-stack/openframe-frontend-core` package. It combines TanStack Table state with OpenFrame visual primitives to render responsive card tables and dense grid tables.

The module is responsible for presentation and table interaction, while the consuming screen owns domain data, server requests, pagination state, sorting semantics, filtering semantics, and row actions. This separation allows the same table surface to support server-driven lists, client-side lists, lazy row trees, infinite scrolling, and accessible keyboard interaction.

## Scope And Responsibilities

The module provides:

- A typed `DataTable` root and `useDataTable` adapter around TanStack Table.
- Card and grid layouts with shared column metadata.
- Loading, skeleton, empty, and reserved-height states.
- Column sorting, filtering, date filtering, counts, ranges, and pagination presentation.
- Bulk selection actions that replace the grid header without changing its height.
- Grid column pinning, resizing, auto-fit, visibility, reordering, and browser persistence.
- Expandable row trees and expandable sub-row content.
- Infinite loading with correctly spaced load-more skeleton rows and stalled-fetch recovery.
- Sticky headers and toolbars, horizontal scroll synchronization, scroll-edge gradients, and focus visibility.
- Accessible row links, row click handling, control-click suppression, live status announcements, and keyboard resize controls.

The module does not fetch data, decide business authorization, define an API query, or select a server-side sorting or filtering implementation.

## Architecture Overview

`useDataTable` creates the TanStack table instance and installs stable row-model factories. `DataTable` provides the table and layout contexts. Layout-specific components consume that context and coordinate through small external stores for grid preferences, scroll state, and infinite-loading placeholders.

```mermaid
flowchart TD
    Consumer["Screen or Feature"] --> Hook["useDataTable"]
    Hook --> TanStack["TanStack Table"]
    Consumer --> Root["DataTable Root"]
    Root --> Context["Table and Layout Contexts"]
    Context --> Header["Header"]
    Context --> Body["Body"]
    Context --> Meta["Meta and Pagination"]
    Context --> Footer["Infinite Footer"]
    Header --> GridHeader["Grid Header"]
    Header --> CardHeader["Cards Header"]
    Body --> GridBody["Grid Rows"]
    Body --> CardBody["Card Rows"]
    GridHeader --> Prefs["Grid Preferences Store"]
    GridBody --> Scroll["Grid Scroll Controller"]
    Footer --> LoadMore["Load-More Store"]
    Body --> LoadMore
```

## Component Boundaries

| Area | Main components | Responsibility |
| --- | --- | --- |
| Table setup | `useDataTable`, `DataTableRoot` | Create the table, select row-model behavior, and expose table state to descendants. |
| Headers | `DataTableHeader`, `DataTableSortButton`, `DataTableSortStatus` | Render column labels, sort controls, filters, hints, date controls, bulk actions, and sticky behavior. |
| Rows | `DataTableBody`, `DataTableRow`, `DataTableGridRow` | Render loaded rows, links, click behavior, sub-rows, tree expanders, skeletons, and active-row state. |
| Grid geometry | `data-table-grid`, `data-table-grid-resize` | Calculate column order, widths, pinning, CSS geometry variables, scroll edges, and resize behavior. |
| Preferences | `data-table-grid-prefs`, `data-table-grid-settings-prefs` | Store hidden columns, shown default-hidden columns, order, and widths. |
| Loading | `DataTableEmpty`, `DataTableLoadMoreStore`, `DataTableInfiniteFooter` | Coordinate initial loading, empty results, next-page loading, and stalled infinite requests. |
| Table metadata | `DataTableMeta`, `DataTableMetaRow`, `DataTableRowCount`, `DataTablePageRange` | Display counts, ranges, pagination, and toolbar actions above the table. |
| Filters | `DataTableColumnFilter`, `DataTableDateFilterHeader`, `types.ts` | Adapt column metadata into filter dropdowns and date filter controls. |
| Hierarchies | `data-table-row-tree` | Add lazy child rows, indentation, expansion state, and expand-all behavior. |
| Layout pinning | `DataTableFrame`, `DataTablePinning` | Coordinate sticky toolbars and header offsets. |

## Rendering Lifecycle

A normal table follows this sequence:

1. The consumer prepares stable `data`, `columns`, row identity, and controlled state.
2. `useDataTable` creates or updates the TanStack table instance.
3. `DataTableRoot` provides the table, selected layout, and load-more channel.
4. The header reads visible columns and renders controls from column metadata.
5. The body reads the row model and chooses loading, empty, card, or grid output.
6. A grid root computes geometry and exposes scroll, preferences, and settings contexts.
7. Pagination or infinite loading updates the consumer's state, causing the row model and visual slots to update.

```mermaid
sequenceDiagram
    participant Screen
    participant Hook as useDataTable
    participant Root as DataTable Root
    participant Header
    participant Body
    participant Backend

    Screen->>Hook: Provide data, columns, and table state
    Hook->>Root: Return a reactive table handle
    Root->>Header: Provide table context
    Root->>Body: Provide table and load-more contexts
    Header->>Body: Share column metadata and layout rules
    Body-->>Screen: Render rows, skeletons, or empty state
    Screen->>Backend: Request sort, filter, or next page
    Backend-->>Screen: Return updated data and state
    Screen->>Hook: Publish stable state references
    Hook-->>Body: Rebuild visible row model
```

## Table Setup With `useDataTable`

`UseDataTableOptions` extends TanStack's table options and adds three OpenFrame-specific controls:

- `clientSideSorting`: installs TanStack's sorted row model. The default is server-driven sorting.
- `clientSideFiltering`: installs TanStack's filtered row model. The default is server-driven filtering.
- `rowTree`: enables controlled, lazily loaded child rows.

The hook always installs a stable core row-model factory. It also republishes a fresh proxy handle on every render. TanStack keeps its table instance mutable and stable, but the fresh handle ensures React's compiler and context consumers observe new rows and state.

### Reference Stability

Consumers should memoize `data`, `columns`, sorting arrays, filter arrays, pagination objects, and other state sub-fields that TanStack compares by reference. Change callbacks may remain inline because they are invoked rather than compared.

```typescript
const data = useMemo(() => rows.map(toTableRow), [rows]);
const columns = useMemo<ColumnDef<Row>[]>(() => buildColumns(), []);
const getRowId = useCallback((row: Row) => row.id, []);
const sorting = useMemo(() => [{ id: sortKey, desc: sortDesc }], [sortKey, sortDesc]);

const table = useDataTable({
  data,
  columns,
  getRowId,
  state: { sorting },
  onSortingChange: handleSortingChange,
});
```

## Layouts

### Cards Layout

Cards are the default. Each row is a separate responsive card with desktop and mobile shells. Column metadata controls width, alignment, responsive hiding, and cell classes. Below the desktop breakpoint, the table can keep only actionable headers, such as filterable or sortable columns.

Card rows support:

- `onClick` or `rowHref` interaction.
- `compact` rows.
- Explicit `rowHeightClassName` applied consistently to real rows, skeletons, and pad rows.
- `renderSubRow` content below the cell row.
- Active-row styling through `activeRowId`.
- Expandable tree rows.

### Grid Layout

Grid layout is a single 48px-row table at every width. It has column dividers, horizontal scrolling, pinned action columns, and a desktop-only pinned left block consisting of the selection column and first data column when sufficient window and content width are available.

Grid geometry is represented by CSS variables. Resizing changes the relevant variable without rebuilding every row. The final data column grows into free width when possible. If only selection and action columns exist, a filler column prevents an empty layout.

```mermaid
flowchart LR
    Select["Selection Column"] --> First["First Data Column"]
    First --> Data["Remaining Data Columns"]
    Data --> Actions["Pinned Action Columns"]
    Actions --> Settings["Optional Settings Gear"]
    Resize["Resize Handle"] --> Geometry["Grid CSS Variables"]
    Geometry --> Select
    Geometry --> First
    Geometry --> Data
    Geometry --> Actions
```

### Fixed-Height Grid Tables

`maxHeight` turns a grid into its own vertical and horizontal scroll viewport. The header, body, and infinite footer share the viewport, while table metadata remains above it. `maxHeight: 'fill'` measures the remaining space beneath the table's top and updates when the page, dock, action bar, or content above the table changes.

`scrollEndInset` reserves space at the bottom for content that floats over the page end.

## Column Metadata

The `ColumnMeta` augmentation is the primary contract between a consumer's TanStack column definition and the UI table.

| Metadata | Effect |
| --- | --- |
| `width` | Sets card or header width and the grid's designed width. |
| `align` | Aligns header and cell content left, center, or right. |
| `hideAt` | Hides a column at specified content breakpoints. |
| `alwaysShowHeader` | Keeps a header visible below the desktop breakpoint for custom controls. |
| `filter` | Adds a column filter funnel and dropdown configuration. |
| `dateFilter` | Adds a grid-only calendar, range, and sort control. |
| `sortable` | Adds an accessible sort button and direction indicator. |
| `cellClassName`, `headerClassName` | Adds styling to the corresponding wrappers. |
| `hint` | Adds an explanatory information hint beside the header. |
| `headerLoading` | Shows a header skeleton without removing the header's geometry. |
| `gridCell` | Supplies grid-specific cell rendering. |
| `gridSecondLine` | Makes grid loading rows reserve a second text line. |
| `gridKind` | Marks selection and action columns for grid placement and pinning. |
| `defaultHidden` | Hides a grid data column until the viewer enables it in settings. |
| `label` | Supplies the settings menu's human-readable column name. |

Cards use the regular column cell renderer. Grid rows prefer `meta.gridCell` and otherwise use the regular cell renderer clipped to one line.

## Headers, Sorting, And Accessibility

`DataTableHeader` owns presentation, not sort state. The consumer passes the current `sort` descriptor and handles `onSortChange`. The header renders ascending, descending, or unsorted icons. `DataTableSortButton` makes the visible label keyboard reachable, and `DataTableSortStatus` announces changes through a status region.

A sortable column is shown below the desktop breakpoint because its control remains useful even when the data cell is hidden. The visibility decision is computed from metadata and emitted as CSS classes so server rendering and the first client paint agree.

Headers can be pinned explicitly, through `DataTableFrame`, or by the app-level `DataTablePinning` default. `DataTableFrame.Toolbar` measures its own height and supplies the offset used by headers below it.

## Filtering And Date Controls

### Column Filters

`DataTableColumnFilter` adapts TanStack column filter state to the shared filter dropdown. It supports:

- Checkbox or single-value selection.
- Multiple sections in one dropdown.
- Options loaded when the dropdown opens.
- Pending and loading states.
- Search within the column's options.
- A filter stored under a key different from the displayed column's id.
- Card, grid, and funnel-only trigger variants.

Extra section values are encoded as `sectionId:value`. `splitFilterSectionValues` separates those values before the consumer submits them to its query layer.

A filter with no available options does not render a misleading interactive control. A pending filter retains its funnel so the header does not shift when options arrive.

### Date Filters

`DataTableDateFilterHeader` combines a date range and sort direction in one grid header control. `isDateFilterApplied` marks the control active when a range exists or the direction differs from the default. Applying or resetting the menu delegates to the consumer through `DataTableDateFilter.onApply`.

## Grid Preferences And Settings

When `settings` is provided on a grid table, the last action column or a generated settings column exposes the settings menu. `DataTableSettings` can provide:

- `storageKey` for browser persistence.
- `autoRefresh` state and callback.
- `resetToDefault` support.

`GridColumnPrefs` stores column order, hidden ids, shown default-hidden ids, and resized widths. The storage record is versioned and validated before use. The storage key is namespaced as `ods-data-table:<storageKey>`.

The settings helpers preserve several invariants:

- A column with `enableHiding: false` cannot be hidden.
- The table never applies a layout that hides every data column.
- New columns not present in an old saved order are inserted near their designed location.
- A default-hidden column that the viewer shows is remembered separately from ordinary visibility.
- Reset returns order, widths, and visibility to the designed layout.

Updates during a resize drag can remain in memory and persist once the drag ends. `useGridPref` lets header and body subscribe only to the preference slice they render, avoiding row renders for width-only changes.

## Grid Resizing

`GridResizeHandle` is a keyboard and pointer separator on each resizable data column.

- Pointer dragging updates one column at a time and batches writes per animation frame.
- Double-click auto-fits against the header and up to 200 loaded cells.
- Arrow keys change the width by 16 pixels.
- The minimum respects the column's configured minimum, natural header width, and the widest tag.
- The pinned first data column is capped at 40 percent of the root width.
- The handle exposes `role="separator"`, orientation, current value, and an accessible label.

## Row Rendering And Interaction

`DataTableRow` and `DataTableGridRow` are memoized. Consumers should stabilize callback props such as `onClick`, `rowHref`, and function-form `rowClassName` for long lists.

### Row Click Protocol

Interactive descendants that must not activate the row need a `data-no-row-click` marker. The row also ignores clicks from portalled descendants that are outside its physical DOM subtree. In link mode, control clicks are cancelled after the control's own React handlers run, preserving button behavior while preventing navigation.

`rowHref` creates a real link for the row when `onRowClick` is absent. This preserves browser link behavior such as open-in-new-tab, middle-click, focus, and visited styling.

### Cells

`DataTableCell` is a compact cell renderer with:

- Icon, image, or avatar leading content.
- Primary and secondary text.
- Primary or secondary tone.
- Status tags, hidden-tag aggregation, and trailing marks.
- Tooltip-backed truncation.
- `hugText` behavior that gives adjacent tags predictable space.

Tags and leading marks are kept visible while text yields first. A secondary line changes its placement depending on whether primary text exists.

### Sub-Rows

`renderSubRow` attaches expandable content below a row. Grid sub-rows remain as wide as the visible viewport and stay in view while columns scroll horizontally. Interactive sub-row content must use `data-no-row-click` where it should not activate the row.

## Lazy Row Trees

`DataTableRowTree` adds controlled expansion for rows whose children are loaded on demand. The host supplies:

- `canExpand` to identify parents.
- `children`, which is `undefined` while a child request is pending.
- `loadingCount` to reserve the expected child slots.
- An expanded id set and change callback.
- Optional accessible labels.

`useDataTable` integrates the tree with TanStack's sub-row and expanded row models. The first cell renders a depth-based chevron. The first header can render Expand all or Collapse all. While children are loading, skeleton rows occupy their expected positions to avoid a layout jump.

## Loading, Empty, And Stable Heights

`DataTableBody` has distinct loading paths:

1. Existing rows plus `loadingCells`: real row cells render their own loading forms.
2. No existing rows: generic skeleton rows render for a full page-sized slot.
3. No rows and not loading: `DataTableEmpty` renders the shared no-results state.
4. Loaded rows: real rows, pending child rows, load-more rows, and pad rows render together.

`rowHeightClassName` is the single source of truth for row slot height. It applies to loaded rows, skeletons, placeholders, and child loading rows. `minRows` reserves stable space for short and empty results. This prevents pagination and surrounding controls from moving when filters change or when a page has fewer rows than expected.

`DataTableEmpty` defaults to a search icon, “No results found,” and “Try adjusting your search or filters,” but accepts all `NoData` overrides.

## Infinite Loading

`DataTableInfiniteFooter` places an intersection sentinel after the body. It finds the nearest actually scrolling ancestor and defaults to a root margin equal to one scroller height below the fold.

The footer and body communicate through `DataTableLoadMoreStore`:

- The footer announces the number of requested skeleton rows.
- The body draws those rows inside its own spacing and row-height container.
- The footer draws fallback skeletons only when there is no body with rows to continue.
- A fetch that adds no progress parks the observer and displays a `Load more` button.
- Passing `loadedCount` is important when client-side narrowing means a newly fetched page can contain no visible rows.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Fetching: Sentinel enters lead area
    Fetching --> Idle: Rows added
    Fetching --> Stalled: No progress
    Stalled --> Fetching: Viewer selects Load more
    Stalled --> Idle: Data or tail changes
    Idle --> Complete: No next page
    Complete --> [*]
```

## Metadata Rows And Pagination

`DataTableMeta` renders the result count or page range above the table, with pagination and actions on the right. On narrow widths, pagination moves to its own line. Grid metadata stays outside the grid scroll viewport.

`DataTableMetaRow` standardizes the host's pager, loading state, range, and actions. `tableMetaRowLayout` decides whether the row is drawn:

- A grid draws its metadata row when the header is present.
- A paged list keeps the pager on later empty pages so the viewer can navigate back.
- An unpaged card table can keep its count in the header instead.

`DataTableRowCount` uses the current row model by default and accepts an explicit total for server pagination. `DataTablePageRange` formats ranges such as “21–40 of 340 results” and renders a skeleton while the first page is loading.

## Scroll, Pinning, And Focus Management

The grid uses a `GridScrollController` with separate header and body viewports in page mode. The header follows the body's horizontal position, and horizontal wheel input over the header moves the body. Fixed-height mode uses one viewport for both axes.

The controller tracks left, right, top, and bottom edge state for gradient visibility. `ResizeObserver` re-measures edge availability and viewport width as rows, columns, or the page change.

Focus handling uses scroll padding derived from pinned blocks and edge shades. Focus-visible controls are brought into view without moving the table for ordinary mouse focus. This keeps filter buttons, resize handles, settings, and row actions clear of pinned columns and gradients.

## Recommended Composition

The exact settings and pagination controls are screen-specific, but the module is designed around the following composition:

```tsx
<DataTable table={table} layout="grid" settings={{ storageKey: 'devices', resetToDefault: true }}>
  <DataTable.Meta>
    <DataTable.RowCount itemName="device" totalCount={totalCount} />
  </DataTable.Meta>
  <DataTable.Frame>
    <DataTable.Frame.Toolbar>{toolbar}</DataTable.Frame.Toolbar>
    <DataTable.Header sort={sort} onSortChange={onSortChange} />
    <DataTable.Body loading={loading} minRows={pageSize} rowHref={getRowHref} />
    <DataTable.InfiniteFooter
      hasNextPage={hasNextPage}
      isFetchingNextPage={isFetchingNextPage}
      onLoadMore={loadMore}
      loadedCount={loadedCount}
    />
  </DataTable.Frame>
</DataTable>
```

The composition above is illustrative: use only the subcomponents exported by the installed package version and keep the consumer's data and query state outside the table.

## Performance Guidance

- Memoize `data`, `columns`, row-model state arrays, and expensive metadata.
- Use `getRowId` for stable row identity.
- Prefer stable callbacks for row interaction and class-name functions.
- Use `gridCell` for a grid-specific compact cell rather than duplicating an entire row.
- Keep filtering and sorting server-driven unless the complete dataset is already local.
- Use `useGridPref` when implementing adjacent grid features so width-only changes do not rebuild rows.
- Pass `loadedCount` to infinite loading when visible rows are narrowed after fetching.
- Use `rowHeightClassName` rather than an ad hoc height class when stable loading and pagination geometry matters.

## Accessibility And Interaction Checklist

- Give sortable columns `meta.sortable` and provide a visible header label.
- Keep the visible label at the start of accessible control names.
- Use `data-no-row-click` on row actions, selection cells, expanders, and interactive sub-row content.
- Preserve keyboard access to filters, sort controls, settings, and resize handles.
- Provide meaningful `label` values for settings-listed columns.
- Use `rowLabel` and `childrenLabel` for understandable tree control names.
- Do not make a filter trigger interactive when it has no options unless it is configured to load options on open.
- Verify that custom cell content does not obscure focus rings or escape the grid's stacking layers.

## Operational Invariants

The following invariants are central to the module's behavior:

1. The consumer owns data and query semantics; the table owns rendering and interaction mechanics.
2. Card and grid layouts share column metadata but may use different renderers.
3. Grid rows are 48 pixels by design, while card row height can be compact or explicitly replaced.
4. Skeletons and pad rows must use the same row-height contract as loaded rows.
5. A saved grid layout cannot hide every data column or a non-hideable column.
6. Row controls must not trigger row navigation or row actions.
7. Infinite loading must stop auto-requesting when a fetch makes no progress.
8. Header and body horizontal positions must remain synchronized in page-mode grids.
9. Sticky offsets must include the surrounding frame toolbar when one exists.
10. Accessible names and live announcements must describe sorting, filtering, selection, loading, and expansion state.

## Package And Consumers

The Ui Data Table implementation is part of the published `@flamingo-stack/openframe-frontend-core` artifact from the OpenFrame OSS Library. The ecosystem records this package at version `0.0.108` in the library repository's publication snapshot. Downstream frontend applications consume the package and supply the domain-specific table definitions, data loading, and routing behavior.
