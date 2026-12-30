'use client';

import { flexRender, type Header } from '@tanstack/react-table';
import { useIsomorphicLayoutEffect } from '../../../hooks/ui/use-isomorphic-layout-effect';
import { cn } from '../../../utils/cn';
import { Arrow01DownIcon, Arrow01UpIcon, SwitchVrIcon } from '../../icons-v2-generated';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { Checkbox } from '../checkbox';
import { InfoHint } from '../info-hint';
import { useLoadingScope } from '../loading-scope';
import { useDataTableContext } from './data-table';
import { DataTableBulkBar, type DataTableBulkActions } from './data-table-bulk-bar';
import { DataTableColumnFilter } from './data-table-column-filter';
import { DataTableDateFilterHeader } from './data-table-date-filter';
import {
  GRID_PIN_LEFT_VAR,
  GRID_PIN_RIGHT_VAR,
  GRID_ROW_CLASS,
  GRID_SCROLLER_CLASS,
  GridGradient,
  gridCellClass,
  gridCellStyle,
  scrollFocusedIntoView,
  useGridScroll,
  useGridScrollElements,
  type GridColumn,
  type GridLayout,
} from './data-table-grid';
import { GRID_CHECKBOX_CLASS, GRID_CHECKBOX_INDICATOR_CLASS } from './data-table-grid-columns';
import { GridResizeHandle } from './data-table-grid-resize';
import { GridSettingsHeaderCell } from './data-table-grid-settings';
import type { DataTableSortState } from './data-table-header';
import { DataTableExpandAllToggle } from './data-table-row-tree';
import { DataTableSortButton } from './data-table-sort-button';
import { DataTableSortStatus } from './data-table-sort-status';
import type { DataTableSortDirection } from './types';
import { columnFilterKey, getColumnFilterValueByKey } from './utils';

type AnyHeader = Header<unknown, unknown>;

interface DataTableGridHeaderProps {
  layout: GridLayout;
  className?: string;
  stickyHeader?: boolean;
  stickyHeaderOffset?: string;
  sort: DataTableSortState | null;
  onSortChange?: (columnId: string) => void;
  /** The table is loading: the header names no column (see `DataTableHeaderProps.loading`). */
  loading?: boolean;
  /** The bulk selection's bar, drawn in this row while something is selected (see `DataTableHeaderProps.bulk`). */
  bulk?: DataTableBulkActions;
}

/**
 * The grid layout's header row (the design's `table/header-cell` and the header forms of `table/utility-cell`), at
 * every width.
 *
 * In page mode it is its own viewport, sticky to the page and kept at the body's horizontal position; in fixed-height
 * mode it is a sticky row inside the table's one viewport.
 */
export function DataTableGridHeader({
  layout,
  className,
  stickyHeader,
  stickyHeaderOffset,
  sort,
  onSortChange,
  loading: loadingProp,
  bulk,
}: DataTableGridHeaderProps) {
  const table = useDataTableContext();
  const scroll = useGridScroll();
  // The body's own switch: a page's loading scope, or the host's read.
  const inScope = useLoadingScope();
  const loading = inScope || loadingProp === true;
  const { headerViewportRef, onHeaderWheel, onHeaderScroll } = useGridScrollElements();
  const headerGroup = table.getHeaderGroups()[0];
  const drawn = headerGroup != null;
  // Tells the body a header is drawn: an empty body keeps the columns' width under it only (`controller.header`).
  const { controller } = scroll;
  useIsomorphicLayoutEffect(() => {
    if (!drawn) return undefined;
    controller.header.set(true);
    return () => controller.header.set(false);
  }, [controller, drawn]);
  if (!headerGroup) return null;

  // While rows are selected the bar takes the header row's place after the select column, at the row's height.
  const selectColumn = layout.columns.find(c => c.kind === 'select');
  const bar =
    bulk && bulk.count > 0 && !loading ? (
      <DataTableBulkBar bulk={bulk} left={selectColumn ? selectColumn.size : 0} />
    ) : null;
  const headers = new Map<string, AnyHeader>(headerGroup.headers.map(header => [header.column.id, header]));
  // Says a new sort out loud; mounted with the header (and kept through its loading bars), so the region is there first.
  const sortedHeader = sort ? headers.get(sort.id) : undefined;
  const sortStatus = onSortChange ? (
    <DataTableSortStatus sort={sort} label={sortedHeader ? resolveHeaderLabel(sortedHeader) : null} />
  ) : null;
  // The first data column's header leads with Expand all / Collapse all when the table's rows open (`rowTree`).
  const firstDataId = layout.columns.find(column => column.kind === 'data')?.id;
  const row = (
    <div className={GRID_ROW_CLASS}>
      {layout.columns.map(column => (
        <GridHeaderCell
          key={column.id}
          column={column}
          header={headers.get(column.id)}
          sort={sort}
          onSortChange={onSortChange}
          loading={loading}
          leading={column.id === firstDataId}
        />
      ))}
    </div>
  );

  if (scroll.mode === 'fixed') {
    return (
      // Over everything that scrolls under it, the rows' sub-rows included (the layers: `GRID_SUB_ROW_CLASS`).
      <div data-grid-header className={cn('sticky top-0 z-[5] w-max min-w-full', className)}>
        {row}
        {bar}
        {sortStatus}
      </div>
    );
  }

  return (
    <div
      data-grid-header
      className={cn(
        // `peer`: the grid body after it drops its own top edge and corners (see `DataTableBody`).
        'peer/gridheader',
        // A square page-coloured backing: no row shows behind the header's round corners while it is stuck.
        stickyHeader && `sticky z-10 bg-ods-bg ${stickyHeaderOffset ?? 'top-0'}`,
        className,
      )}
    >
      <div className="relative overflow-hidden rounded-t-md border border-b-0 border-ods-border">
        <div
          ref={headerViewportRef}
          data-grid-scroller
          className={cn('overflow-hidden', GRID_SCROLLER_CLASS)}
          onWheel={onHeaderWheel}
          onScroll={onHeaderScroll}
          onFocus={scrollFocusedIntoView}
        >
          {row}
        </div>
        <GridGradient edge="left" offset={GRID_PIN_LEFT_VAR} />
        <GridGradient edge="right" offset={GRID_PIN_RIGHT_VAR} />
        {bar}
        {sortStatus}
      </div>
    </div>
  );
}

interface GridHeaderCellProps {
  column: GridColumn;
  header: AnyHeader | undefined;
  sort: DataTableSortState | null;
  onSortChange?: (columnId: string) => void;
  loading: boolean;
  leading?: boolean;
}

/** The header label: one line, never cut (the column's minimum width is its header's width). */
const GRID_HEADER_LABEL_CLASS = 'whitespace-nowrap text-h5';

function GridHeaderCell({ column, header, sort, onSortChange, loading, leading }: GridHeaderCellProps) {
  const table = useDataTableContext();
  const box = gridCellClass(column, 'header');
  const style = gridCellStyle(column);

  if (column.kind === 'select') {
    return (
      <div className={box} style={style}>
        <Checkbox
          aria-label="Select all rows"
          className={GRID_CHECKBOX_CLASS}
          boxClassName={GRID_CHECKBOX_CLASS}
          indicatorClassName={GRID_CHECKBOX_INDICATOR_CLASS}
          // Checked only when every loaded row is selected: the design draws no partial state.
          checked={table.getIsAllRowsSelected()}
          onCheckedChange={checked => table.toggleAllRowsSelected(checked)}
        />
      </div>
    );
  }
  if (column.settings) return <GridSettingsHeaderCell column={column} />;
  if (column.kind !== 'data' || !header || header.isPlaceholder) {
    return <div className={box} style={style} />;
  }

  // A loading table names no column: this may not be the column that ends up here (a column behind a flag still being
  // read, the viewer's saved order), so the cell is a bar in the label's place, with no control.
  if (loading) {
    return (
      <div className={box} style={style} data-grid-header-cell data-grid-header-loading>
        <span className={cn(GRID_HEADER_LABEL_CLASS, 'text-ods-text-secondary')}>
          <TextLineSkeleton type="inherit" as="span" className="w-24 max-w-full" />
        </span>
      </div>
    );
  }

  const meta = header.column.columnDef.meta;
  // The date menu is its header's one control (it sorts and filters). A filter and a sort share a header: the label
  // sorts and the funnel beside it opens the filter.
  const dateFilter = meta?.dateFilter;
  const filter = dateFilter ? undefined : meta?.filter;
  const canSort = meta?.sortable === true && !dateFilter;
  const sortDir: DataTableSortDirection = sort?.id === column.id ? (sort.desc ? 'desc' : 'asc') : false;
  const label = resolveHeaderLabel(header);
  const hint = meta?.hint ? <InfoHint label={label}>{meta.hint}</InfoHint> : null;
  // A header that only sorts sorts from anywhere in its cell. Beside a funnel only its label and arrows sort: the
  // funnel, and the filter's panel (a portal, whose clicks still bubble through this cell in React), must not.
  const sortsCell = canSort && !filter;
  const filterTrigger = filter ? (
    <DataTableColumnFilter
      variant={canSort ? 'grid-funnel' : 'grid'}
      column={header.column}
      // The table's fresh handle (`useDataTable`): a filter stored under another key is read through it.
      storedAs={filter.id ? { table, id: filter.id } : undefined}
      title={filter.title}
      options={filter.options}
      extraSections={filter.sections}
      placement={filter.placement}
      pending={filter.pending}
      // Its panel fields (`loadOnOpen`, `loading`, `onOpenChange`, `search`, `single`) go as they are.
      panel={filter}
      label={label}
      align={column.align}
    />
  ) : null;
  // The label turns primary once either of its controls is applied.
  const filtered =
    filter != null &&
    ((getColumnFilterValueByKey(table, columnFilterKey(header.column)) as string[] | undefined)?.length ?? 0) > 0;
  const applied = sortDir !== false || filtered;
  const headerLabel = canSort ? (
    // The label is the keyboard's way to sort; the click handler around it does the sorting for it.
    <DataTableSortButton sorted={sortDir} align={column.align}>
      <GridHeaderLabel header={header} applied={applied} />
    </DataTableSortButton>
  ) : (
    <GridHeaderLabel header={header} applied={applied} />
  );

  return (
    <div
      // Hover changes the cell's fill and nothing else: the label stays grey until its control is applied.
      className={cn(
        box,
        'group/gridhead hover:bg-ods-card',
        // The resize handle is placed against this cell, so the cell is a positioned box at every width. A cell pinned
        // right is `sticky` always; the pinned-left one only on a desktop with room for it (`GRID_LEFT_PIN_CLASS`,
        // which wins there), and on a tablet, a phone and in a narrow content column it is `relative` like the rest.
        column.pin !== 'right' && 'relative',
        sortsCell && 'cursor-pointer select-none',
      )}
      style={style}
      data-grid-header-cell
      data-grid-col={column.id}
      onClick={sortsCell ? () => onSortChange?.(column.id) : undefined}
    >
      {leading && <DataTableExpandAllToggle table={table} />}
      {dateFilter ? (
        <>
          <DataTableDateFilterHeader filter={dateFilter} label={label} align={column.align} />
          {hint}
        </>
      ) : filter && canSort ? (
        <>
          {/* Label, hint, arrows, as a header that only sorts draws them; the hint stops its own clicks. */}
          <div
            className="flex min-w-0 cursor-pointer select-none items-center gap-[var(--spacing-system-xsf)]"
            onClick={() => onSortChange?.(column.id)}
          >
            {headerLabel}
            {hint}
            <SortIcon sorted={sortDir} />
          </div>
          {filterTrigger}
        </>
      ) : filter ? (
        <>
          {filterTrigger}
          {hint}
        </>
      ) : (
        <>
          {headerLabel}
          {hint}
          {canSort && <SortIcon sorted={sortDir} />}
        </>
      )}
      {header.column.getCanResize() && <GridResizeHandle column={header.column} gridColumn={column} label={label} />}
    </div>
  );
}

function GridHeaderLabel({ header, applied }: { header: AnyHeader; applied: boolean }) {
  const headerDef = header.column.columnDef.header;
  const tone = applied ? 'text-ods-text-primary' : 'text-ods-text-secondary';
  // The label is read data (whose list the table is): its bar in the label's own box and type step.
  if (header.column.columnDef.meta?.headerLoading) {
    return (
      <span className={cn(GRID_HEADER_LABEL_CLASS, tone)}>
        <TextLineSkeleton type="inherit" as="span" className="w-24 max-w-full" />
      </span>
    );
  }
  if (headerDef === undefined) return null;
  if (typeof headerDef === 'string') return <span className={cn(GRID_HEADER_LABEL_CLASS, tone)}>{headerDef}</span>;
  // Render-function or node: the caller styles it.
  return <>{flexRender(headerDef, header.getContext())}</>;
}

function SortIcon({ sorted }: { sorted: false | 'asc' | 'desc' }) {
  if (sorted === 'asc') return <Arrow01UpIcon className="h-4 w-4 shrink-0 text-ods-accent" />;
  if (sorted === 'desc') return <Arrow01DownIcon className="h-4 w-4 shrink-0 text-ods-accent" />;
  return <SwitchVrIcon className="h-4 w-4 shrink-0 text-ods-text-secondary" />;
}

function resolveHeaderLabel(header: AnyHeader): string {
  const headerDef = header.column.columnDef.header;
  return typeof headerDef === 'string' ? headerDef : header.column.id;
}
