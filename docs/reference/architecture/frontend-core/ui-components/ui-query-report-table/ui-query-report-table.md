# Ui Query Report Table

The Ui Query Report Table module is a reusable React and TypeScript presentation layer for tabular query results. It defines the public data and rendering contracts for a report, and provides a grid implementation that adapts dynamic result columns to the shared `DataTable` system.

The module is part of the `frontend-core` library and is located under `src/components/ui/query-report-table`. Its input model is intentionally small: each result row is a record whose values are strings, numbers, or null values. Column names are inferred from result keys by the parent report component, while the grid component receives the final ordered column list explicitly.

## Scope and Responsibilities

The module is responsible for:

- Describing query-result rows and report configuration through TypeScript interfaces.
- Supporting optional titles, export actions, empty states, loading states, column ordering, and visual variants.
- Providing a grid-table implementation for one-line, horizontally scrollable report rows.
- Rendering nullish cell values as a dash so missing values have a stable visual representation.
- Building non-sortable TanStack Table column definitions from dynamic query fields.
- Delegating table layout, headers, body rendering, skeleton rows, and loading-region behavior to the shared `DataTable` components.

It does not define query execution, result fetching, CSV serialization, server-side filtering, or domain-specific cell renderers. Those concerns belong to the report consumer or the shared table infrastructure.

## Architecture Overview

The module has two complementary layers:

1. **Contract layer** — `types.ts` defines the row shape, report-level options, and props for the report header, row, and skeleton building blocks.
2. **Grid layer** — `query-report-table-grid.tsx` converts ordered field names into TanStack column definitions and renders them through `DataTable` with the grid layout.

```mermaid
flowchart TD
    Consumer["Report Consumer"] --> ReportProps["QueryReportTableProps"]
    ReportProps --> ResultRows["QueryResultRow[]"]
    ResultRows --> ColumnDerivation["Column Derivation and Ordering"]
    ColumnDerivation --> GridProps["QueryReportTableGridProps"]
    GridProps --> ColumnDefs["TanStack Column Definitions"]
    ColumnDefs --> UseDataTable["useDataTable"]
    UseDataTable --> DataTable["Shared DataTable"]
    DataTable --> Header["DataTable.Header"]
    DataTable --> Body["DataTable.Body"]
    Body --> GridRows["One-Line Grid Rows"]
```

The supplied components show the grid branch of the report. The report-level options describe both the default card presentation and the grid presentation, but the orchestration component that selects between those presentations is outside the supplied core components.

## Component Responsibilities

| Component or type | Responsibility |
| --- | --- |
| `QueryResultRow` | Represents one result row as a string-keyed record with string, number, or null values. |
| `QueryReportTableProps` | Configures the complete report, including data, title, loading, empty state, export behavior, layout, and styling. |
| `QueryReportTableHeaderProps` | Carries the ordered columns and presentation settings needed by a report header. |
| `QueryReportTableRowProps` | Carries one result row and the column presentation settings needed by a row renderer. |
| `QueryReportTableSkeletonProps` | Carries skeleton dimensions and loading-region behavior for loading presentations. |
| `QueryReportTableGridProps` | Configures the dynamic grid implementation with data, ordered columns, widths, loading settings, and class names. |
| `QueryReportTableGrid` | Builds non-sortable grid columns, creates the table model, and renders the shared table header and body. |

Detailed component documentation is available in [Query Report Table Grid](ui-query-report-table/query_report_table_grid/query_report_table_grid.md) and [Query Report Table Types](ui-query-report-table/query_report_table_types/query_report_table_types.md). These are the only child documents generated for the Ui Query Report Table module.

## Data Model and Column Semantics

`QueryResultRow` is defined as:

```typescript
type QueryResultRow = Record<string, string | number | null>;
```

A report therefore supports heterogeneous fields while keeping cell values serializable and predictable. The grid does not inspect or transform values beyond converting them to display text:

- `null` and `undefined` render as `-`.
- Strings render unchanged.
- Numbers render through `String(value)`.

The grid receives `columns: string[]` rather than deriving them itself. This makes column order an explicit contract and allows the parent report to apply its `columnOrder` policy: explicitly listed keys come first and unlisted keys are appended. The supplied grid component preserves the order of the received array.

## Rendering and Loading Flow

```mermaid
sequenceDiagram
    participant Consumer as "Report Consumer"
    participant Grid as "QueryReportTableGrid"
    participant Hook as "useDataTable"
    participant Table as "DataTable"

    Consumer->>Grid: Provide rows, columns, widths, and loading state
    Grid->>Grid: Build column definitions with useMemo
    Grid->>Hook: Create non-sortable table model
    Hook-->>Grid: Return table handle
    Grid->>Table: Render grid layout with table handle
    Table->>Table: Render header and body
    alt Loading
        Table->>Table: Show skeleton rows and placeholder columns
    else Ready
        Table->>Table: Render ordered result columns and rows
    end
```

When `loading` is true, the grid creates `skeletonColumns` placeholder definitions, passes an empty data array to `useDataTable`, and asks `DataTable.Header` and `DataTable.Body` to render their loading states. Placeholder columns retain the configured `columnWidth`, so the loading layout approximates the eventual table width even though result columns have not arrived.

When `loading` is false, each ordered column gets an accessor for its key, a visible header equal to that key, a fixed starting size, and a minimum size bounded by the shared text-grid minimum. Sorting is disabled both on individual columns and on the table model because query reports display the order supplied by the result and do not provide a client-side sort contract.

## Public Configuration

`QueryReportTableProps` exposes the report-level behavior:

- `title` optionally displays a title bar.
- `data` supplies result rows.
- `loading`, `loadingRegion`, `skeletonRows`, and `skeletonColumns` control loading presentation. Defaults are documented as loading-region announcement enabled, eight skeleton rows, and six skeleton columns.
- `emptyState` configures the shared no-data presentation. `emptyMessage` remains as a deprecated compatibility option and is mapped to the empty-state title by the parent report.
- `columnWidth` sets the default fixed starting width for columns, documented as 160 pixels.
- `columnOrder` provides explicit ordering while allowing unknown or newly returned keys to be appended.
- `showExport`, `exportFilename`, and `onExport` describe CSV export behavior owned by the report-level implementation.
- `headerActions` adds controls beside export.
- `variant` selects `default` or `compact`. The default uses card rows, while compact uses flat rows with border separators.
- `layout` selects the default card layout or the grid layout. Compact reports ignore this option according to the type contract.
- `className` and `tableClassName` provide styling hooks.

The grid-specific props repeat only the settings needed to render the grid itself: result data, ordered columns, width, loading flags, skeleton dimensions, and a class name.

## Layout Variants

The module distinguishes visual variant from layout:

```mermaid
flowchart LR
    Report["Query Report Table"] --> Variant["Variant"]
    Variant --> Default["default: Card Rows"]
    Variant --> Compact["compact: Flat Rows"]
    Default --> Layout["Layout"]
    Layout --> Cards["cards"]
    Layout --> Grid["grid: Bordered Scrollable Table"]
    Compact --> Flat["Flat Rows with Separators"]
```

The grid implementation is intended for the `default` variant with `layout="grid"`. It renders one bordered table with one line per row, horizontally scrollable within the table surface, and a resizable starting width for each result column through the shared grid table behavior. The report title, export controls, and empty state remain report-level concerns and are intended to be consistent across layouts.

## Integration with Shared Table Infrastructure

The grid imports three shared capabilities:

- `DataTable` supplies the layout-aware table shell plus header and body subcomponents.
- `useDataTable` creates the TanStack Table model used by the shell.
- `GRID_MIN_WIDTH.text` provides the lower bound for loaded text columns.

`useDataTable` is called with the report rows, dynamic column definitions, an index-based row identifier, and sorting disabled. The index-based identifier is suitable for a query result whose rows do not necessarily expose a stable domain identifier, but consumers should avoid relying on row identity across reordered or refreshed result sets.

The grid passes `layout="grid"` to `DataTable` and forwards its optional `className`. Loading-region announcement is passed to `DataTable.Body`, allowing the report to suppress duplicate announcements when it is already nested inside another loading region.

## Cell Rendering Rules

The grid uses a deliberately plain cell renderer. For each loaded column, the cell metadata exposes a `gridCell` function that reads the original row value for that key and applies the report text conversion. This gives the grid a stable one-line representation without introducing domain-specific formatting or unsafe assumptions about the result schema.

Because values are converted with `String`, numbers are displayed using their JavaScript string representation. There is no locale formatting, date formatting, truncation policy, hyperlinking, or custom React content in the supplied implementation. Consumers requiring those behaviors should use a different renderer or transform data before passing it to this module.

## Extension and Maintenance Guidance

When changing this module:

1. Preserve the `QueryResultRow` value contract unless all report consumers can migrate together.
2. Keep column ordering explicit. The grid should consume the ordered list rather than independently deriving a potentially different order.
3. Keep loading columns non-sortable and data-free so placeholder rows cannot leak into the loaded table model.
4. Preserve the dash representation for missing values unless the card and grid presentations are intentionally changed together.
5. Route table behavior through `DataTable` and `useDataTable` instead of duplicating grid state, skeleton, or accessibility behavior.
6. Treat `emptyMessage` as compatibility API; prefer `emptyState` for new callers.
7. Keep `loadingRegion` coordinated with surrounding loading regions to avoid duplicate announcements.

## Source Files

- `openframe-frontend-core/src/components/ui/query-report-table/query-report-table-grid.tsx` — grid implementation and dynamic column construction.
- `openframe-frontend-core/src/components/ui/query-report-table/types.ts` — row, report, header, row, skeleton, and grid prop contracts.
