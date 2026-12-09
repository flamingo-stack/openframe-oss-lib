# Ui Data Table

The Ui Data Table module is the reusable React and TypeScript table system in `openframe-frontend-core`. It provides a common foundation for card tables and dense, responsive grid tables backed by TanStack Table. The module coordinates row rendering, loading states, filtering, sorting, pagination, infinite loading, selection actions, expandable row trees, column preferences, resizing, and accessible interaction behavior.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its implementation lives under `openframe-frontend-core/src/components/ui/data-table`.

## Purpose and Scope

Ui Data Table separates table mechanics from screen-specific data fetching and presentation:

- `useDataTable` adapts TanStack Table for server-driven or client-side sorting and filtering.
- `DataTableRoot` provides table context, layout context, load-more coordination, and grid geometry.
- `DataTableHeader` and `DataTableBody` render either card or grid layouts.
- Column metadata defines widths, alignment, visibility, filters, sorting, loading behavior, and grid-specific cells.
- Pagination and infinite-loading components expose contracts for cursor- and page-based data sources.
- Row components centralize links, click handling, skeletons, expandable children, and responsive presentation.

The module does not fetch data itself. A host owns the query, URL state, server pagination, selection state, and mutations, then passes the resulting state and callbacks into the table.

## Architecture Overview

```mermaid
flowchart TD
    Host["Feature screen and data query"] --> Hook["useDataTable"]
    Hook --> TanStack["TanStack table instance"]
    TanStack --> Root["DataTableRoot"]
    Root --> Header["Header and column controls"]
    Root --> Body["Body and row rendering"]
    Root --> Meta["Meta row and pagination"]
    Root --> Footer["Infinite footer or cursor footer"]
    Header --> Columns["Column metadata"]
    Body --> Rows["Card rows or grid rows"]
    Rows --> Cells["Cell renderers"]
    Root --> GridState["Grid preferences and scroll state"]
    Footer --> LoadStore["Load-more store"]
    LoadStore --> Body
```

## Module Structure

The module tree is organized around the table lifecycle rather than around individual screens.

| Area | Main responsibility | Representative components |
| --- | --- | --- |
| Table root and hook | Create the table instance and provide contexts | `DataTableProps`, `useDataTable` |
| Column contracts | Describe filters, dates, widths, visibility, and grid cells | `ColumnMeta`, `DataTableFilters` |
| Header controls | Render labels, sort indicators, filters, hints, and bulk actions | `DataTableHeaderProps`, `DataTableColumnFilterProps` |
| Body and rows | Render loading, empty, loaded, linked, and expandable rows | `DataTableBodyProps`, `DataTableRowProps`, `DataTableGridRowProps` |
| Grid runtime | Manage geometry, pinned columns, horizontal scrolling, and gradients | `GridLayout`, `GridScroll`, `GridColumn` |
| Grid preferences | Persist order, hidden columns, and widths | `DataTableSettings`, `GridPrefsStore` |
| Loading and continuation | Coordinate skeleton rows and next-page loading | `DataTableLoadMoreStore`, `DataTableInfiniteFooterProps` |
| Metadata and navigation | Show counts, ranges, and cursor or page controls | `DataTableMetaRowProps`, `DataTablePageRangeProps` |
| Row trees | Lazily expand child rows and preserve loading height | `DataTableRowTree` |

## Rendering Modes

### Cards Layout

`cards` is the default layout. Each row is an independent card-like block. The body chooses a desktop or mobile row shell using responsive classes, hides columns according to `meta.hideAt`, and can make the entire row clickable or linkable.

Use cards when rows need flexible content, a mobile card representation, or a sub-row whose content is part of the card.

### Grid Layout

`grid` renders one bordered block with 48-pixel rows at every width. It supports:

- Fixed column geometry through CSS variables.
- A pinned selection column and first data column on sufficiently wide desktop content.
- Pinned action columns on the right at every width.
- Horizontal scrolling for the remaining columns.
- Sticky headers and optional fixed-height scrolling.
- Column hiding, reordering, and resizing.
- A separate `gridCell` renderer so card and grid representations can differ.

The first data column grows into free width when the table is narrower than its viewport. If there are no data columns, a filler column occupies free width between selection and action columns.

```mermaid
flowchart LR
    Select["Selection column"] --> First["First data column"]
    First --> Data["Scrollable data columns"]
    Data --> Actions["Pinned action columns"]
    Settings["Optional settings gear"] --> Actions
```

## Data Flow and State Ownership

The host owns business state. The table owns presentation state and adapters.

| State | Owner | Table behavior |
| --- | --- | --- |
| Rows and columns | Host | Passed to `useDataTable` with stable references |
| Server sorting | Host | Header calls `onSortChange`; table only displays the supplied descriptor |
| Server filtering | Host or TanStack state owner | Column filters are read and written through the table instance |
| Client sorting/filtering | `useDataTable` configuration | Enabled with `clientSideSorting` or `clientSideFiltering` |
| Pagination cursor or page | Host | Passed to metadata or footer components |
| Selected rows | Host | Passed to the bulk bar as a count and actions |
| Grid order, hidden columns, widths | Grid preference store | Kept in memory, and optionally in local storage |
| Loading status | Host and loading scope | Body chooses skeleton, loading cells, empty, or loaded rows |
| Expanded row ids and children | Host | `DataTableRowTree` requests and supplies lazy children |

## Recommended Composition

A typical table is composed in this order:

1. Build a stable TanStack table with `useDataTable`.
2. Put the table in `DataTable` with the desired layout.
3. Render `DataTable.Meta` or `DataTable.MetaRow` above the table when counts, ranges, pagination, or actions are needed.
4. Render `DataTable.Header`.
5. Render `DataTable.Body`.
6. Add `DataTable.InfiniteFooter` or page controls when the data source needs continuation.

```tsx
import { useCallback, useMemo } from 'react';
import { DataTable, useDataTable } from '@flamingo-stack/openframe-frontend-core';

const EMPTY_ROWS: DeviceRow[] = [];

function DevicesTable({ rows, loading, totalCount }: Props) {
  const data = useMemo(() => rows ?? EMPTY_ROWS, [rows]);
  const columns = useMemo(() => createDeviceColumns(), []);
  const sorting = useMemo(() => [{ id: 'name', desc: false }], []);
  const table = useDataTable({
    data,
    columns,
    getRowId: row => row.id,
    state: { sorting },
    manualSorting: true,
  });
  const handleRowClick = useCallback((row: DeviceRow) => openDevice(row.id), []);

  return (
    <DataTable table={table} layout="grid" settings={{ storageKey: 'devices' }}>
      <DataTable.Meta>
        <DataTable.RowCount itemName="device" totalCount={totalCount} loading={loading} />
      </DataTable.Meta>
      <DataTable.Header loading={loading} />
      <DataTable.Body loading={loading} loadingCells rowHref={row => `/devices/${row.id}`} onRowClick={handleRowClick} />
    </DataTable>
  );
}
```

The example uses a route shape only as an illustrative callback value; the table does not define or require application routes.

## Table Root and Contexts

`DataTableProps` requires a TanStack `Table<T>` and accepts `layout`, `maxHeight`, `scrollEndInset`, and optional grid `settings`.

`DataTableRoot` establishes:

- The erased table context, restored to the consumer's row type by `useDataTableContext<T>`.
- A per-table `DataTableLoadMoreStore`.
- The selected layout context.
- For grid tables, scroll, preference, settings, and geometry providers.

Grid tables without `maxHeight` use the page as their vertical scrolling surface while the body remains horizontally scrollable. A numeric or CSS `maxHeight` creates one viewport for the header, body, and footer. The special `fill` value measures available space and prevents the surrounding page from taking over vertical scrolling.

Metadata children are hoisted above a fixed-height grid viewport so counts and pagination do not scroll away with rows.

## TanStack Integration

`UseDataTableOptions` extends TanStack's table options while making the module's default data-source model explicit:

- Sorting is manual unless `clientSideSorting` is enabled.
- Filtering is manual unless `clientSideFiltering` is enabled.
- Core, sorted, and filtered row-model factories are created once at module scope to preserve TanStack memoization.
- A row tree adds sub-row extraction, expanded row modeling, and controlled expansion.
- The hook returns a fresh proxy handle on each render so React's compiler can observe changes to the mutable TanStack table instance.

### Reference Stability

Consumers should memoize `data`, `columns`, and state sub-fields such as `sorting`, `columnFilters`, and `pagination`. Callback handlers may be inline, although stable callbacks are useful when passed into memoized row components.

Avoid creating a new fallback array in render. Use a module-level singleton or memoize the fallback, because TanStack keys row-model caches by reference.

## Column Metadata

The module augments TanStack `ColumnMeta` with table-specific contracts.

| Metadata | Effect |
| --- | --- |
| `width` | Sets the column width or flex behavior |
| `align` | Aligns header and cell content left, center, or right |
| `hideAt` | Hides a column at one or more responsive breakpoints |
| `alwaysShowHeader` | Keeps a custom interactive header visible below `lg` |
| `filter` | Adds a filter trigger and keeps the header actionable on narrow screens |
| `dateFilter` | Adds the grid date range and sort menu |
| `sortable` | Displays a sort indicator and invokes the consumer callback |
| `cellClassName` and `headerClassName` | Adds presentation classes to the corresponding wrappers |
| `hint` | Adds a shared information hint beside the header label |
| `headerLoading` | Replaces the header label with a skeleton bar |
| `gridCell` | Supplies a grid-specific cell renderer |
| `gridSecondLine` | Makes grid loading rows reserve a second text line |
| `gridKind` | Marks selection or action columns in the grid |
| `label` | Supplies the settings menu's sentence-case column name |

## Headers, Sorting, and Filtering

`DataTableHeader` has separate card and grid implementations. It renders labels, optional hints, filters, date controls, sort indicators, and bulk actions without owning the underlying query state.

### Sort State

`DataTableSortState` is a single descriptor with `id` and `desc`. The header displays the direction supplied by the host. A sortable header calls `onSortChange(columnId)`; the host decides whether the next state is ascending, descending, or unsorted and whether the change becomes a server query or a client-side TanStack sort.

### Column Filters

`DataTableColumnFilter` maps a column's filter value to `FiltersDropdown`. It supports:

- A filter key different from the displayed column id through `storedAs`.
- Multiple option groups in one dropdown.
- Pending options, which retain the funnel's space while options load.
- Empty groups, which are omitted instead of producing an unusable control.
- Active filter styling and reset behavior.

Extra section values are encoded as `<section id>:<value>` using `filterSectionValue`. Hosts can decode them with `splitFilterSectionValues`. Facet counts should be self-excluding: calculate a facet using all active filters except that facet's own field.

### Date Filters

`DataTableDateFilterHeader` is a grid-only header control. `isDateFilterApplied` treats a non-default sort direction or a selected range as active. The menu owns the draft range and sort direction and commits both through `DataTableDateFilter.onApply`.

## Body, Loading, and Empty States

`DataTableBody` selects the card or grid body based on layout. It supports:

- Generic skeleton rows when loading with no rows.
- Real row cells rendered inside a loading scope with `loadingCells`.
- Empty states using `DataTableEmpty` or custom `NoDataProps`.
- Stable height through `minRows`.
- A shared `rowHeightClassName` applied to loaded rows, padding rows, and skeletons.
- Per-row class names, compact mode, row clicks, links, and sub-rows.
- Loading rows for pending expandable children.
- Load-more rows inserted into the body's own spacing container.

`DataTableEmpty` defaults to a search icon, “No results found,” and “Try adjusting your search or filters.” Every `NoData` field can be overridden.

### Loading Invariants

The body treats loading as either a loading scope or the explicit `loading` prop. When no rows exist, it draws a full page of generic skeleton rows. When rows exist and `loadingCells` is enabled, it keeps the loaded row structure and lets each cell render its own loading representation.

Set `rowHeightClassName` when the design requires a non-default height. This is the only supported way to make loaded rows, padding rows, and skeleton rows agree. Avoid data-dependent automatic heights because they cannot be represented by stable placeholders.

## Row Interaction and Links

`DataTableRow` and `DataTableGridRow` centralize interaction rules:

- `onClick` makes a row actionable.
- `href` makes the row a link when `onClick` is absent.
- A row with a sub-row links only its cells, leaving the sub-row outside the link.
- Controls that must not activate the row carry `data-no-row-click`.
- Portaled menu and tooltip clicks are ignored when their DOM target is outside the row.
- Grid action cells normalize button sizing and mark themselves as non-row-click areas.
- Rows are memoized; stable callback and function-form class-name references improve performance.

The interaction protocol is especially important for rows that are both navigable and contain selection checkboxes or action menus.

## Grid Geometry, Scrolling, and Resizing

`buildGridLayout` transforms visible TanStack columns into ordered grid columns. Selection columns are first and pinned left, action columns are last and pinned right, and data columns receive the saved order and visibility preferences.

The layout writes column widths, offsets, pinned-block widths, and the active resize guide to CSS variables on the grid root. Cells consume those variables, so resizing changes geometry without re-rendering every row.

`GridResizeHandle` supports:

- Pointer dragging with one write per animation frame.
- Double-click auto-fit against the header and up to 200 loaded rows.
- Arrow-key changes in 16-pixel steps.
- Minimum widths from column configuration, header content, and the widest visible tag.
- A maximum share of 40 percent for the pinned first data column.
- Persistence only after a drag ends.

`GridScrollController` keeps header and body horizontal positions synchronized in page mode, tracks scroll edges, measures the viewport for sub-row width, and drives edge gradients. Fixed mode additionally tracks vertical edges.

## Grid Preferences and Settings

`DataTableSettings` enables a settings gear and optionally names the table with `storageKey`. The preference store records:

- `order`: data column ids in viewer order.
- `hidden`: data column ids hidden by the viewer.
- `sizing`: resized widths in pixels.

Stored values are versioned and validated before use. Unknown column ids are ignored, newly added columns are inserted according to designed order, and a layout that hides every current data column is rejected in favor of the designed layout. Columns with `enableHiding: false` cannot be hidden.

The storage key is namespaced as `ods-data-table:<storageKey>`. Without a storage key, preferences last only for the table instance.

## Bulk Selection

`DataTableBulkActions` is intentionally screen-owned because selection can span pages. The host supplies the selected count, actions, optional note, and clear callback. `DataTableBulkBar` places the toolbar in the grid header at the header row's height, preventing the first selection from shifting the page.

Each action has an id, label, callback, optional icon, and disabled state. Use `disabled` when an action is unavailable for the current selection or viewer.

## Pagination and Infinite Loading

### Metadata Row

`DataTableMeta` and `DataTableMetaRow` place counts, page ranges, pagination, and actions above the table. On narrow screens, the range and actions stay on the first line and pagination moves below them. `tableMetaRowLayout` suppresses a pager for an empty first page while retaining navigation for an empty later page.

`DataTableRowCount` renders a count from the current row model or an explicit server total. `DataTablePageRange` renders ranges such as “21–40 of 340 results” and shows a skeleton while the first page is loading.

### Cursor Footer

`DataTableCursorFooter` is retained for compatibility. New paged tables should place pagination in the metadata row using the table's pagination components. The footer delegates to `CursorPagination` and supplies the current row count by default.

### Infinite Footer

`DataTableInfiniteFooter` observes a sentinel near the actual vertical scroll parent. It requests the next page within `rootMargin`, displays a screen-reader status, and asks the body to draw the next page's skeleton rows.

The footer detects a stalled request when a completed fetch changes neither the visible row tail nor the supplied `loadedCount`. It then parks automatic observation and shows a `Load more` button instead of repeatedly calling the API. Pass `loadedCount` when client-side filtering can cause a fetched page to add no visible rows.

`DataTableLoadMoreStore` is the sibling-to-sibling channel between the footer and body. The footer announces the number of loading rows; the body renders those rows inside its own gap and row-class container so placeholders have the same pitch as real rows.

## Expandable Row Trees

`DataTableRowTree` supports lazy children:

- `canExpand` determines whether a row gets a chevron.
- `children` returns loaded children or `undefined` while they are being fetched.
- `loadingCount` determines how many placeholder child rows appear while loading.
- `expanded` and `onExpandedChange` keep expansion controlled by the host.
- `childrenLabel` and `rowLabel` improve accessible names.

`rowTreeTableOptions` adapts the tree to TanStack's sub-row and expanded-row APIs. `DataTableRowExpander` indents children by 24 pixels per level. The header can provide an expand-all or collapse-all control. Pending child rows count toward `minRows`, preserving the table's height during lazy loading.

## Accessibility and Responsive Behavior

The module includes several accessibility guarantees:

- Loading regions announce “Loading results” once, while infinite loading exposes “Loading more results” through a status element.
- Bulk actions use a toolbar with an accessible selected count.
- Resize handles use separator semantics, orientation, current value, keyboard controls, and an accessible column label.
- Date filter buttons retain the visible column label in their accessible name.
- Filter triggers expose “Filter by” plus their title.
- Expand and collapse controls describe the child type and optional row label.
- Decorative skeletons and gradients are hidden from assistive technology.

Responsive card headers keep interactive columns visible below `lg`, including filterable, sortable, and explicitly opted-in headers. Grid tables remain grids at every width and use scrolling rather than switching into card rows.

## Performance Guidance

For long or frequently updated tables:

- Memoize `data`, `columns`, and state arrays.
- Use stable `getRowId` and row callbacks.
- Prefer `gridCell` to avoid forcing a card-oriented cell into a dense grid.
- Keep column metadata objects stable where practical.
- Use `rowHeightClassName` instead of content-dependent row height.
- Let grid resizing update CSS variables rather than rebuilding row structure.
- Pass `loadedCount` to infinite loading when visible rows are narrowed client-side.

## Component Reference

### Root and Hook

- `DataTableProps` — table root inputs, layout, fixed-height behavior, and grid settings.
- `UseDataTableOptions` — TanStack options plus client-side sorting/filtering and row-tree support.
- `useDataTableContext` and `useOptionalDataTableContext` — required and optional table access.

### Headers and Cells

- `DataTableHeaderProps` and `DataTableSortState` — header rendering and consumer-owned sorting.
- `DataTableColumnFilterProps` and `DataTableColumnFilterStore` — filter dropdown integration.
- `DataTableDateFilterHeaderProps` — grid date filtering.
- `DataTableCellProps` — leading icon/image/avatar, text, tags, secondary text, truncation, and trailing marks.
- `DataTableBulkAction` and `DataTableBulkActions` — screen-owned batch operations.

### Body and Rows

- `DataTableBodyProps` — loading, empty, row interaction, stable height, and sub-row behavior.
- `DataTableRowProps` — card rows and row links.
- `DataTableGridRowProps` — grid rows and grid-specific cells.
- `DataTableEmptyProps` — no-results customization.
- `DataTableRowTree` — lazy expandable children.

### Grid Runtime

- `GridColumn`, `GridLayout`, and `GridLayoutOptions` — column geometry.
- `GridScroll`, `GridScrollController`, and `ValueStore` — scroll synchronization and external state.
- `ResizeLimits` — column resize bounds.
- `DataTableSettings`, `GridColumnPrefs`, `GridPrefsStore`, and `StoredPrefs` — persisted viewer preferences.

### Loading and Navigation

- `DataTableInfiniteFooterProps` — sentinel-driven continuation.
- `DataTableCursorFooterProps` — legacy cursor footer.
- `DataTableLoadMoreStore` — footer/body skeleton coordination.
- `DataTableMetaProps` and `DataTableMetaRowProps` — count, range, pager, and actions.
- `DataTablePageRangeProps` and `DataTableRowCountProps` — count and range text.

## Troubleshooting

### The Table Rebuilds on Every Render

Check that `data`, `columns`, `sorting`, `columnFilters`, and pagination state are reference-stable. Fresh fallback arrays and inline state arrays invalidate TanStack row-model caches.

### The Infinite Footer Requests Pages in a Loop

Confirm that the actual vertical scroll parent is being used and pass `loadedCount` when loaded rows are filtered client-side. A fetch that adds no visible row intentionally parks the observer and exposes `Load more`.

### Skeleton Rows Do Not Match Loaded Rows

Use `loadingCells` when the loaded cell structure matters, pass a string `rowClassName` for skeleton spacing, and set `rowHeightClassName` when the design row height differs from the default.

### A Row Action Navigates the Row

Put `data-no-row-click` on the action's containing element. This applies to selection cells, buttons, menus, and controls inside linked rows.

### A Grid Column Does Not Fit

Set a meaningful `minSize` and `meta.width`, ensure tags are not forced below their natural width, and use the resize handle's double-click auto-fit. Remember that the first pinned data column is capped at 40 percent of the grid width.

### A Saved Layout Looks Stale

Use a unique `storageKey` per table design. The store ignores unknown ids and invalid versioned data, while columns that cannot be hidden always reappear.

## Design Invariants

The module's central invariants are:

1. The host owns data, query state, selection, navigation, and mutations.
2. Loading placeholders use the same row spacing and height as loaded rows.
3. Grid geometry is shared by header, body, skeletons, and sub-rows.
4. Interactive controls never accidentally trigger row clicks or row links.
5. Responsive visibility is derived from column metadata so headers and cells do not drift.
6. Pagination controls stay outside fixed grid scroll viewports.
7. Infinite loading stops when a request makes no measurable progress.
8. Persisted preferences are validated and reconciled against the current column model.
