# Moving a table to the grid layout

`<DataTable layout="grid">` draws one bordered table of 48px one-line rows, with pinned columns, column resize and
(with `settings`) a gear menu whose column layout is kept in the browser. It is the table at every width: a grid
table has no card form. The action columns are pinned right everywhere; the checkbox column and the first data column
are pinned left on a desktop with room for them (the window's `lg` step, 1280px, and at least 720px of content: the
content area's `md` step), and scroll with the other columns on a tablet, on a phone and in a desktop's narrow content
column. A table's `cell` renderers stay for the hosts that still ask for cards. Focus never stops under a pinned
column or its edge shade: every scroller of the grid carries `GRID_SCROLLER_CLASS`, so the browser scrolls a focused
header control or cell control clear of the pins. A new scroller inside the grid needs the same class.

The layout is opt-in. A table that does not ask for it renders its card rows exactly as before.

## Before a table switches

Go through its column definitions:

| What | Why |
|---|---|
| `size` on every data column (px) | The grid lays columns out by `column.getSize()`. Without it a column is TanStack's default 150px. The `meta.width` classes are for card rows only. |
| `minSize` where the cell holds more than text | A column cannot be resized below it. The default is 120 (text). Use `GRID_MIN_WIDTH.icon` (148) for an icon and text, `GRID_MIN_WIDTH.media` (160) for a picture or an avatar and text. |
| `meta.gridCell` | The cell's form in the grid, a `DataTable.Cell`: a first line (leading icon / picture / avatar, text, tag, trailing mark) and, with `secondary`, a second line under it (a detail, a time, an email, a reason); the column then states `meta.gridSecondLine`. Both lines fit the 48px row (`text-h4` over `text-h6`, 44px). When the column is narrow the text and the second line are each cut with an ellipsis; a tag never is. Never hand-build two lines in a cell (`flex-col`): the hub's `check-grid-tables` refuses it. `tone="secondary"` mutes the text of a row whose subject is gone. `cell` stays the card form. A column without `gridCell` draws `cell` clipped to one line. |
| `meta.gridSecondLine` where the cells have a second line | The loading rows draw a second, shorter bar under the first in that column, so the column has the same shape loading and loaded. |
| Badges and controls sized for the row | A status in a cell is a small tag (`Tag size="stamp"`, `StatusBadge variant="button"`: 18-20px). Nothing goes under a tag: a value that belongs to it (a score, "1 hour ago") is the cell's `secondary`, drawn beside the tag on its line. A select in a cell is `SelectTrigger density="cell"` and a field `Input density="cell"` (32px, the smaller type, borderless until hovered); a button is `size="small"`. |
| Row actions as action columns | One 56px column per action, pinned right, never hidden, not in the gear menu. Use `actionColumn({ id, cell })`. If the same columns also serve a cards table that hides the action from `md` (`hideAt: 'md'`), keep the column by hand instead: `size: GRID_ACTION_COLUMN_SIZE` and `meta: { gridKind: 'action', hideAt: 'md', ... }`. `actionColumn()` sets no `hideAt`, so it would add the action to that cards table. |
| `selectionColumn()` first, only with a bulk action | The checkbox column: pinned left, selection in the table's `rowSelection` state. A cards table does not draw it. |
| `meta.dateFilter` on a column that sorts and filters by date | The header draws the label and a calendar and opens the date menu (a sort direction and a range, committed on Apply); a set range or a direction that is not the list's own shows as applied. Pass the applied `sortDirection` and `range` and an `onApply`, and give the column a text `header`: a control passed as the header node is drawn as it is, with a card header's look. The cards layout does not read `meta.dateFilter`. |
| `meta.label` in sentence case | The column's name in the gear menu ("Last login"). Without it the menu shows the header text, or the column id when the header is a node. |
| `loading` on `DataTable.Header` | Pass it what the body gets. A loading table names no column: each data header cell is a bar with no control, because the columns a loading table draws are not always the ones it loads with (a column behind a flag still being read, the viewer's saved order). A table that loads by a page loading scope needs nothing. |
| `settings.storageKey`, unique per table | Names the saved layout (hidden columns, order, widths) in the browser's storage. Two tables with one key share a layout. `settings={{}}` gives the gear with nothing kept. |

A column with no `meta.gridKind` is a data column: it can be resized, hidden and reordered, and the LAST data column
takes the free width. An `open` or `actions` column left as a data column is therefore not pinned, shows up in the
gear menu and stretches.

A data column with `enableHiding: false` stays in the table: its row in the gear menu cannot hide it, and a stored
layout that hides it is not applied to it. It can still be moved. Only the column's own flag counts (`gridCanHide`):
the table-level TanStack option does not change the grid.

A data column with `meta.defaultHidden` starts hidden: the gear menu lists it unticked, and once the viewer shows it the
choice is kept with the layout (`shown` in the stored layout). `enableHiding: false` wins over it. With
`settings.resetToDefault` the gear menu ends with "Reset to default" (a table without it has no such row): it removes
the kept layout, so order, widths and visibility (hidden-by-default columns included) are the design's again; a column
the reset hides loses its filter, as one hidden from its row does.

## Switching

Through the web app's `LiveTable`:

```tsx
<LiveTable table={table} pageSize={PAGE_SIZE} layout="grid" settings={{ storageKey: 'employees-users' }} />
```

Through a feature table of this library (`FeatureTableLayoutProps`):

```tsx
<PoliciesTable rows={rows} layout="grid" tableSettings={{ storageKey: 'policies' }} />
```

With `DataTable` directly, the results count goes in `<DataTable.Meta>`, a direct child of `<DataTable>`:

```tsx
<DataTable table={table} layout="grid" settings={{ storageKey: 'my-table' }}>
  <DataTable.Meta>
    <DataTable.RowCount itemName="device" totalCount={totalCount} />
  </DataTable.Meta>
  <DataTable.Header loading={loading} />
  <DataTable.Body loading={loading} loadingCells />
</DataTable>
```

A cursor-paged table puts its pager in the same row (the design's meta row): the page's range in place of the count,
`<DataTable.Pagination>` (First from page 3, Previous, Next) and the auto-refresh picker after a divider. The row is
outside the table's scroll viewport, so the pager never scrolls with the rows or the columns; below 720px of content
the pager takes its own line under the range.

```tsx
const footer = pager.footerProps(data.list.pageInfo); // useCursorPager
<DataTable table={table} layout="grid">
  <DataTable.Meta
    pagination={<DataTable.Pagination pager={footer} loading={isPending} />}
    actions={<AutoRefreshControl {...refresh} />}
  >
    <DataTable.PageRange itemName="device" rangeStart={footer.rangeStart} totalCount={totalCount} />
  </DataTable.Meta>
  <DataTable.Header />
  <DataTable.Body />
</DataTable>
```

## What the grid does not read

- `DataTable.Body`: `rowClassName`, `rowHeightClassName`, `compact`. Rows are 48px and touch.
- `meta.width` and `meta.hideAt`. A column a cards table hides below `lg` shows at every width in the grid; the viewer
  hides columns in the gear menu instead.
- `DataTable.Header`'s `rightSlot`. The count sits above the table in `DataTable.Meta`.
- `stickyHeader` and `stickyHeaderOffset` once `maxHeight` is set: the header is sticky inside the table's own viewport.
- Sort and `meta.filter` on a column with `meta.dateFilter`: the header draws the date menu, which owns both.
- Sort on a column that also has a filter: the header draws the filter.

## Sub-rows

`DataTable.Body`'s `renderSubRow` draws a block under a row. In the grid that block is as wide as the VISIBLE table,
not as its own content or the columns: a long line in it wraps and adds nothing to the table's scroll width, and where
the columns are wider than the screen (a tablet, a phone) it is one screen wide and stays in view while the cells
scroll sideways. The host gives it no width of its own (no `w-0 min-w-full` wrapper); content the host forbids to wrap
is cut at the table's edge.

## Height

A list table states no height: it is as tall as the rows of its page plus the header, and the page scrolls. This is what
every table of the OpenFrame web app does.

- No `maxHeight` (the default): the page scrolls, the header sticks at `stickyHeaderOffset`, only the body scrolls
  sideways. The sideways scrollbar is at the table's bottom edge, so on a long page it is in view only at the end.
- A length, for a table in a box of a fixed size (`360`, `'60vh'`): the table is its own scroll viewport, both ways.
- `'fill'`: the table takes the height the page leaves under its top, so the table scrolls and the page does not. It
  measures to the end of the nearest scrolling ancestor, less the bottom paddings in between. So: nothing below the
  table, one `fill` table per scrolling container, and not inside an embedded section that is itself part of a longer
  page.

## Feature tables: wired, not ready

These take `layout`, `tableMaxHeight` and `tableSettings` and pass them on. Their columns are still card-only, so each
needs the checklist above before a host asks it for the grid:

| Table | Still to do |
|---|---|
| `KnowledgeBaseTableBody` | `size` / `minSize`, `gridCell` for the name cell (icon, name, status, summary), `open` and the host's `actionsColumn` as action columns |

`ScriptsTable`, `ScriptSchedulesTable` and `ScriptExecutionsTable` are ready. Their layout is data
(`features/scripts/scripts-table-columns.ts`: per column a `size`, a `minSize`, a `label`, and `gridKind: 'action'` on
the row menu and the open button), read through `scriptsColumnSize()` and `scriptsColumnMeta()`; the one-line cells are
the `...GridCell` components beside the card cells (`script-cells.tsx`, `execution-cells.tsx`). A host that builds its
own columns on that layout (the web app's live Scripts tables) reads the same two helpers and cells.

`DevicesTableBody` (`features/devices/devices-table-columns.tsx`) is the worked example: every column has a `size`, a
`minSize` and a `gridCell`, its open column is kept by hand, and it adds `selectionColumn()` itself when the host
passes `selectable` (off by default: the devices list has no bulk action yet).

`DeviceSelector` is ready. Its device and customer cells are the devices list's (`DeviceNameGridCell` without the
unread mark, `OrganizationGridCell`); the time a card row prints under the name ("Last Online: 5m ago") is the
status tag's second line, and the customer's contact line is not drawn. Its add / remove column is an action column kept by
hand, with a grid form of its own: a bare icon button (a plus, the accent check for a device that is in, the trash on
the Selected tab), each named for a screen reader ("Add <device>"), and the reason a device cannot be added as the
control's tooltip, since a 56px cell has no room for the text a card row prints beside the button. The picker keeps
its own card (the tabs and the search row) around the table; "Add All Devices" or the device count sits above the
table in `DataTable.Meta`. Its Device column (which cannot be hidden) is pinned by the shared rule, like every other
grid table's first column: it scrolls away in a narrow content column, on a tablet and on a phone, while the add /
remove column stays pinned right, so the button's tooltip names the device ("Add <device>", then the reason when it
cannot be added). A touch screen opens no tooltip and a tap would apply at once, so a finger confirms: the first tap on
the button shows its tooltip and applies nothing, a second tap on the same button applies (a second tap within 350 ms of
the first is a double tap's ghost and is ignored). One button is armed at a time; a tap outside, Escape, a tab switch, a
search, filter or page change, "Add All" / "Remove N", a criteria change or the row leaving the list clears it without
applying. While armed, the button's `aria-describedby` names the bubble and a polite live region says "Tap again to add
<device>". A mouse, a pen and the keyboard apply at once; a disabled row's tap shows the reason. The bubble is
`FloatingTooltip` with `open` / `onOpenChange` controlled by the picker and `mouseOnly` hover, so a tap's compatibility
`mouseenter` does not open it on its own.

`PoliciesTable` and `LogsTableView` are ready too. Both draw a card row's two lines as a cell's two lines
(`GridTextWithDetailCell`, which is `DataTable.Cell` with `secondary`): the subject (a policy's name, a log's time, a
device) on the first line and its detail (the description, the log id, the customer) under it. `LogsTableView`
draws its Log ID header as the date header from its `dateFilter` prop, and takes the host's copy button in its grid
form (`<LogCopyIconButton grid />`).

`TenantsTableView` (`features/cloud-tenants`, both variants) is ready too: its one-line cells are in
`tenant-grid-cells.tsx`, and its open column is kept by hand because the card table hides it below `md` in one variant.

## Tables whose columns are the data's

`TestRunResults` (`ui/test-run.tsx`) and `QueryReportTable` (`ui/query-report-table/`) take `layout` too. Their
columns are the keys of the rows they are given, so the grid form has no settings gear and keeps no layout: a column
per key at the card rows' width (176px for a test run, `columnWidth` for a report), resizable for the session, each
cell the value on one line with a dash for none. While rows are read they draw the grid's own loading form on unnamed
columns. Both keep their own empty state outside the grid, and the report keeps its title bar and export above it;
the report's scrollbar track and edge fades are the card rows' only, since the grid scrolls inside itself. A compact
report (`variant="compact"`) ignores `layout`.
