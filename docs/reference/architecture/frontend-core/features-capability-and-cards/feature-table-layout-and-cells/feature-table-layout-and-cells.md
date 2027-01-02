# Feature Table Layout And Cells

The Feature Table Layout And Cells module provides the small feature-layer adapter used when a feature table needs to render through the shared `DataTable` component. It standardizes two concerns:

- translating feature-table layout options into the subset of `DataTable` props that applies to the selected layout;
- rendering the common two-line subject-and-detail cell used by grid rows.

The module is intentionally thin. It does not own table data, column definitions, sorting, filtering, pagination, row actions, or persistence. Those behaviors remain in `DataTable` and in each host feature's column definitions.

## Module Scope

The module contains two source files:

| Source file | Responsibility |
| --- | --- |
| [`feature-table-layout.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/feature-table-layout.ts) | Defines layout inputs, maps grid-only options to `DataTable` props, and detects whether a slot has renderable content. |
| [`feature-table-grid-cells.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/feature-table-grid-cells.tsx) | Defines the shared action-button class, the two-line cell prop contract, and the adapter that renders `DataTable.Cell`. |

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its public surface is consumed by the OpenFrame frontend and by feature components inside the library.

## Architecture Overview

Feature tables choose a presentation layout, while the shared table remains responsible for rendering and interaction. The adapter keeps grid-specific settings from leaking into card tables.

```mermaid
flowchart TD
    HostTable["Feature table host"] --> LayoutAdapter["Feature Table Layout adapter"]
    HostTable --> ColumnDefinitions["Column definitions"]
    LayoutAdapter --> LayoutProps["DataTable layout props"]
    ColumnDefinitions --> GridCells["Grid cell renderers"]
    GridCells --> CellAdapter["GridTextWithDetailCell"]
    LayoutProps --> DataTable["Shared DataTable"]
    CellAdapter --> DataTableCell["DataTable.Cell"]
    DataTable --> RenderedTable["Cards or grid table"]
```

### Responsibilities and Boundaries

| Concern | Owned by this module | Owned elsewhere |
| --- | --- | --- |
| Defaulting the layout to cards | Yes |  |
| Passing grid height and settings | Yes, only for grid layout | `DataTable` interprets the values |
| Deciding which columns are grid-ready | No | Host column definitions |
| Rendering table rows and headers | No | `DataTable` |
| Rendering a subject and optional detail | Yes, through `DataTable.Cell` | Shared cell styling and truncation |
| Table data, loading, filtering, and pagination | No | Host feature and `DataTable` |

## Layout Contract

`FeatureTableLayoutProps` defines the feature-level inputs:

- `layout?: DataTableLayout` selects the table presentation. The default is `cards`.
- `tableMaxHeight?: number | string` supplies the grid table height. It is intended for a scrollable grid when the page provides a bounded area.
- `tableSettings?: DataTableSettings` supplies the table settings model, including the column menu and saved column layout.

The `dataTableLayoutProps` function converts those inputs into `DataTable` props:

```typescript
const props = dataTableLayoutProps({
  layout: 'grid',
  tableMaxHeight: 'calc(100vh - 220px)',
  tableSettings,
});
```

For a grid layout, the result contains `layout`, `maxHeight`, and `settings`. For the default card layout, the result contains only `layout`. This deliberate omission prevents grid-only height and settings from changing card behavior.

```mermaid
flowchart TD
    Input["FeatureTableLayoutProps"] --> Select{{"Is layout grid?"}}
    Select -->|"Yes"| GridResult["Return layout, maxHeight, and settings"]
    Select -->|"No"| CardResult["Return layout only"]
    GridResult --> DataTable["DataTable"]
    CardResult --> DataTable
```

### Grid Layout Expectations

Selecting `grid` changes the table's presentation but does not make arbitrary columns grid-compatible. The source contract places that responsibility on column definitions. A host requesting grid mode should therefore verify that its columns provide the required grid metadata, such as a size, a one-line `meta.gridCell`, and suitable action columns.

The `tableMaxHeight` value is passed through unchanged as `DataTable`'s `maxHeight`. A value such as `fill` is supported by the underlying table contract when the table should consume the available page height and scroll internally. The layout adapter does not calculate viewport dimensions or perform scrolling itself.

`tableSettings` is likewise passed through unchanged in grid mode. The adapter does not merge, validate, or persist column settings; those responsibilities belong to the shared table and its settings implementation.

## Grid Cell Contract

`GridTextWithDetailCellProps` models a two-line cell:

- `text: string` is the primary subject, such as a name or timestamp;
- `detail?: string` is the secondary line, such as a description or identifier.

`GridTextWithDetailCell` renders the contract as:

```tsx
<DataTable.Cell text={text} secondary={detail || undefined} />
```

Using `detail || undefined` means an empty detail does not create an empty secondary line. Non-empty details are delegated to `DataTable.Cell`, which owns the shared cell presentation and related behavior such as truncation, tone, tags, leading content, and trailing content.

The adapter intentionally does not duplicate the cell markup. This preserves one source of truth for table-cell styling and keeps card-row and grid-row representations aligned.

## Action Cell Styling

`GRID_ACTION_BUTTON_CLASS` is the shared class for the bare action button inside a grid action cell:

```text
size-10 border-0 md:size-10
```

The grid action cell itself is larger than the button. The class establishes a 40-pixel button footprint, removes the button border, and keeps the medium breakpoint size explicit. The surrounding 56-pixel cell frame is owned by the table or action-cell composition, not by this constant.

## Slot Presence Detection

`hasSlotContent(slot: ReactNode): boolean` identifies whether a host-provided slot has content worth rendering. It returns `false` for:

- `null`;
- `undefined`;
- `false`;
- the empty string.

It returns `true` for other React nodes, including numeric values and React elements. This distinction matters for metadata areas: an empty `DataTable.Meta` can still reserve a row, so a host should use the predicate before rendering a slot that would otherwise create an empty layout region.

The function checks presence rather than visual emptiness. It does not inspect an element's children, measure rendered output, or remove whitespace-only strings.

## Runtime Flow

A typical feature-table render follows this sequence:

```mermaid
sequenceDiagram
    participant Host as "Feature table host"
    participant Adapter as "Layout adapter"
    participant Table as "DataTable"
    participant Cell as "DataTable.Cell"

    Host->>Adapter: Provide layout, height, and settings
    Adapter->>Host: Return layout-specific DataTable props
    Host->>Table: Render table with props and columns
    Host->>Cell: Render GridTextWithDetailCell for a column
    Cell->>Table: Apply shared cell presentation
    Table-->>Host: Render rows in cards or grid layout
```

## Integration Guidance

### Choosing a Layout

Use the default card layout when the feature needs the table's card-oriented presentation. Use `grid` when the host has grid-compatible columns and wants a bounded, row-oriented table at every width.

```tsx
const layoutProps = dataTableLayoutProps({
  layout: isGrid ? 'grid' : 'cards',
  tableMaxHeight: isGrid ? 'fill' : undefined,
  tableSettings: isGrid ? settings : undefined,
});

return <DataTable {...layoutProps} columns={columns} data={rows} />;
```

The example demonstrates the adapter's intended use: the host computes feature state, the adapter filters layout options, and `DataTable` remains the rendering engine.

### Defining a Two-Line Grid Column

A column that has a primary value and a secondary identifier can use the shared cell adapter:

```tsx
{
  id: 'device',
  meta: {
    gridCell: ({ row }) => (
      <GridTextWithDetailCell
        text={row.original.name}
        detail={row.original.deviceId}
      />
    ),
  },
}
```

The exact column type and row accessor remain the responsibility of the host feature. The important contract is that the grid cell supplies a subject and, when useful, a non-empty detail value.

### Handling Optional Slots

Hosts should guard optional metadata or header slots before mounting them:

```tsx
const showMeta = hasSlotContent(metaSlot);

return showMeta ? <DataTable.Meta>{metaSlot}</DataTable.Meta> : null;
```

This avoids reserving layout space for absent content while preserving valid falsy content rules defined by the helper.

## Testing and Maintenance Considerations

The module has a small behavioral surface, but changes can affect every feature table using the shared package. Tests and reviews should cover:

1. the default card result from `dataTableLayoutProps`;
2. grid results containing `maxHeight` and `settings`;
3. card results omitting grid-only values;
4. empty, missing, and non-empty `detail` values in `GridTextWithDetailCell`;
5. all false cases and representative true cases for `hasSlotContent`;
6. the action-button class contract when grid action cells are changed.

When changing the public props or helper behavior, inspect downstream consumers before removing or renaming fields. The package is published as `@flamingo-stack/openframe-frontend-core`, and the ecosystem snapshot identifies OpenFrame OSS Frontend as a consumer.

## Related Shared Components

The module delegates rendering to the shared `DataTable` and `DataTable.Cell` components in the same frontend-core package. Their source locations are:

- [`data-table/index.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/data-table/index.ts)
- [`data-table-cell.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/data-table/data-table-cell.tsx)

For the full table API, column-definition rules, and persistence behavior, consult the `DataTable` component documentation and source rather than duplicating those contracts in this module.
