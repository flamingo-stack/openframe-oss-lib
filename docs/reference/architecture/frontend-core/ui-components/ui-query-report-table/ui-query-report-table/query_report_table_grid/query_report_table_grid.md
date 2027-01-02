# Query Report Table Grid

The Query Report Table Grid component is the grid-layout renderer for the Ui Query Report Table module. It adapts dynamic query fields to the shared TanStack Table and `DataTable` infrastructure without adding sorting or domain-specific formatting.

## Responsibilities

`QueryReportTableGrid` accepts `QueryReportTableGridProps` and performs four steps:

1. Builds column definitions from the ordered `columns` array.
2. Creates placeholder columns when `loading` is true.
3. Creates a table model with `useDataTable` and index-based row identifiers.
4. Renders `DataTable.Header` and `DataTable.Body` inside a grid-layout `DataTable` shell.

## Props

| Prop | Meaning |
| --- | --- |
| `data` | Loaded query rows. The component passes an empty array to the table model while loading. |
| `columns` | Final ordered field names used as headers and accessors. |
| `columnWidth` | Starting width in pixels for every column. |
| `loading` | Selects placeholder columns and loading rendering. |
| `loadingRegion` | Controls whether the body announces the loading region. |
| `skeletonRows` | Number of loading rows requested from the shared body. |
| `skeletonColumns` | Number of unnamed placeholder columns while fields are unavailable. |
| `className` | Styling hook forwarded to `DataTable`. |

## Column Construction

Loaded columns are created with a memoized `ColumnDef<QueryResultRow>[]` array. Each field receives:

- An `id` equal to the field name.
- An accessor that reads the same key from a row.
- A header equal to the field name.
- Sorting disabled.
- `columnWidth` as its starting size.
- A minimum size equal to the smaller of `columnWidth` and `GRID_MIN_WIDTH.text`.
- `meta.gridCell`, which renders the original value as a single line.

Loading columns instead receive generated identifiers such as `loading-0`, blank headers, disabled sorting, and the configured starting width. They have no accessor because the table receives no data during loading.

## Cell Values

The local `reportText` conversion renders `null` and `undefined` as `-`. All other supported values are converted with `String(value)`. This keeps grid cells aligned with the report's card-row convention while avoiding assumptions about dates, links, or domain objects.

## Rendering Flow

```mermaid
flowchart TD
    Props["Grid Props"] --> LoadingCheck{"Loading?"}
    LoadingCheck -->|"Yes"| Placeholders["Create Skeleton Columns"]
    LoadingCheck -->|"No"| LoadedColumns["Create Ordered Result Columns"]
    Placeholders --> TableHook["useDataTable with Empty Data"]
    LoadedColumns --> TableHook
    TableHook --> Shell["DataTable layout grid"]
    Shell --> Header["DataTable.Header"]
    Shell --> Body["DataTable.Body"]
```

The component deliberately delegates skeleton rendering, header presentation, row rendering, and grid interaction behavior to the shared table system. It only supplies the dynamic report schema and values.

## Sorting and Identity

Sorting is disabled at both column and table levels. The result order is therefore the order delivered by the query/report layer. Rows use their array index as the table row identifier because the component has no required domain identifier in `QueryResultRow`.

Index-based identity is appropriate for display-only query results, but it means consumers should not treat row IDs as stable identifiers after refreshes, insertions, or reorderings.

## Loading Accessibility

`loadingRegion` is forwarded to `DataTable.Body`. Set it to `false` when an ancestor already announces the loading state, preventing redundant announcements. The default report contract documents announcement behavior as enabled.

## Source

`openframe-frontend-core/src/components/ui/query-report-table/query-report-table-grid.tsx`
