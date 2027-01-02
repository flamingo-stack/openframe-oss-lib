# Query Report Table Types

The Query Report Table Types component defines the public TypeScript contracts shared by report-level orchestration and its card, compact, skeleton, and grid renderers.

## Result Row Contract

```typescript
type QueryResultRow = Record<string, string | number | null>;
```

A row is a dynamic record. Keys represent result columns, and values are limited to strings, numbers, or null. The contract makes query results easy to serialize and keeps the base table independent of domain-specific models.

## Report Props

`QueryReportTableProps` configures the complete report:

- `title` optionally supplies the title shown above the table.
- `data` supplies result rows.
- `loading`, `loadingRegion`, `skeletonRows`, and `skeletonColumns` control loading behavior.
- `emptyState` configures the shared no-data state.
- `emptyMessage` is a deprecated compatibility property mapped to the empty-state title.
- `columnWidth` supplies the default fixed starting width.
- `columnOrder` explicitly orders known keys and allows unlisted keys to be appended.
- `showExport`, `exportFilename`, and `onExport` configure CSV export behavior.
- `headerActions` adds controls beside export.
- `variant` chooses `default` or `compact` presentation.
- `layout` chooses card or grid layout for the default variant.
- `className` and `tableClassName` provide styling hooks.

The type contract documents defaults of eight skeleton rows, six skeleton columns, a 160-pixel column width, and enabled export. Applying those defaults is the responsibility of the report-level implementation.

## Renderer Props

`QueryReportTableHeaderProps`, `QueryReportTableRowProps`, and `QueryReportTableSkeletonProps` share the column and width settings used by the report's renderer pieces.

- The header receives the ordered column names and optional variant.
- A row receives one `QueryResultRow`, the ordered columns, and optional variant.
- A skeleton receives row count, column count, width, optional variant, and a `region` flag controlling loading announcement.

These interfaces separate data and layout decisions from the report's orchestration logic and allow the card, compact, and grid presentations to share the same result schema.

## Layout and Variant Semantics

`QueryReportTableVariant` is either `default` or `compact`. The default variant supports `cards` and `grid` layouts. The compact variant is documented as a flat-row presentation and ignores the layout setting.

```mermaid
flowchart LR
    ReportProps["QueryReportTableProps"] --> Variant["default or compact"]
    Variant --> DefaultVariant["default"]
    Variant --> CompactVariant["compact"]
    DefaultVariant --> CardLayout["cards"]
    DefaultVariant --> GridLayout["grid"]
    CompactVariant --> FlatLayout["Flat Rows"]
```

## Compatibility Guidance

New callers should prefer `emptyState` over `emptyMessage`, because the former exposes the shared no-data component's full contract. Existing callers can continue using `emptyMessage` while migrating.

Column ordering should be resolved before passing props to the grid renderer. A consumer that changes the order must update the supplied `columns` array consistently with any header or card-row renderer so all presentations describe the same result schema.

## Source

`openframe-frontend-core/src/components/ui/query-report-table/types.ts`
