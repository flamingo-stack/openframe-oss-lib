'use client';

import { Fragment, useContext, useState, useSyncExternalStore, type ReactNode } from 'react';
import { useIsomorphicLayoutEffect } from '../../../hooks/ui/use-isomorphic-layout-effect';
import { cn } from '../../../utils/cn';
import { LoadingFallback } from '../../loading/loading-fallback';
import { LoadingRegion } from '../../loading/loading-region';
import { LoadingItems, useLoadingScope } from '../loading-scope';
import { useDataTableContext } from './data-table';
import type { DataTableBodyProps } from './data-table-body';
import { DataTableEmpty } from './data-table-empty';
import { useDataTableRowsPinned } from './data-table-frame';
import {
  GRID_PIN_LEFT_VAR,
  GRID_PIN_RIGHT_VAR,
  gridCellStyle,
  GridGradient,
  GRID_ROW_HEIGHT,
  GRID_SCROLLER_CLASS,
  scrollFocusedIntoView,
  useGridScroll,
  useGridScrollElements,
  type GridLayout,
} from './data-table-grid';
import { useGridStructure } from './data-table-grid-prefs';
import { DataTableGridRow } from './data-table-grid-row';
import { DataTableLoadMoreContext } from './data-table-load-more';
import { pendingChildRows, pendingChildRowsTotal } from './data-table-row-tree';
import { TABLE_FIXED_FOCUS_CLASS, TABLE_PINNED_FOCUS_CLASS } from './pin-classes';
import { useGridEmptyReserve } from './use-grid-empty-reserve';
import { DATA_TABLE_SKELETON_ROWS, dataTablePageSize } from './utils';

/** Server snapshot: no page is loading during a server render. */
const getNoRows = () => 0;

/** Server snapshot: the header tells the body it is drawn from a layout effect, which a server render does not run. */
const getNoHeader = () => false;

/**
 * The rows' stack. The last row drops its bottom divider: the block's own border closes the table there, and the two
 * together would read as a 2px line.
 */
const GRID_STACK_CLASS = '[&>*:last-child>*]:border-b-0';

/** The rows of a long list drawn as they are; the rest come in groups (`GRID_ROW_GROUP_SIZE`). */
const GRID_PLAIN_ROWS = 100;

/**
 * Past `GRID_PLAIN_ROWS` the rows are drawn in groups of this many, and the browser skips a group that is off screen
 * (`content-visibility`). An infinite list keeps every row it has read, and each row is some ten layers (pinned and
 * truncated cells) that WebKit walks on every scrolled frame: 3,000 log lines took 880ms a frame without the groups,
 * 17ms with them. Skipped rows stay in the document: find in page, Tab and a screen reader still reach them.
 * On the group and not on each row, because skipping a row lays its parent out again, all 3,000 children of it.
 */
const GRID_ROW_GROUP_SIZE = 50;

/** As wide as its rows (`w-max`): a group clips what it holds, so one viewport wide it would cut the columns off. */
const GRID_ROW_GROUP_CLASS = 'w-max min-w-full [content-visibility:auto]';

/**
 * The empty state's message: as wide as the VISIBLE table and kept in view while the columns scroll sideways, like a
 * sub-row (`GRID_SUB_ROW_CLASS`): `w-0` adds nothing to its box's `w-max` width, the `min-width` is the viewport's
 * width and never more than the box. No z-index: the scroll gradients lie over it, as they lie over rows.
 */
const GRID_EMPTY_MESSAGE_CLASS = 'sticky left-0 w-0 min-w-[min(100%,var(--dt-viewport-w,100%))]';

/**
 * The body of a grid table, at every width. The same states as the card body, re-laid: loading rows are 48px grid rows,
 * the empty state sits inside the bordered block. `minRows` keeps a short or empty page as tall as a full one without
 * drawing anything for the missing rows: the block ends at its last row (or at the empty state's own height) and the
 * rest is room under it, as the card layout's invisible pad rows are (CU-17tkuw6af0q). A fixed-height table reserves
 * nothing: its height is the host's. `compact`, `rowHeightClassName` and `rowClassName` are card-row options and are
 * not read here.
 */
export function DataTableGridBody<T = unknown>({
  loading: loadingProp,
  loadingCells = false,
  emptyMessage,
  emptyState,
  skeletonRows: skeletonRowsProp,
  loadingRegion = true,
  className,
  onRowClick,
  rowHref,
  minRows,
  renderSubRow,
  activeRowId,
  loadingSubRows = false,
}: DataTableBodyProps<T>) {
  const table = useDataTableContext<T>();
  const scroll = useGridScroll();
  const { viewportRef, onViewportScroll } = useGridScrollElements();
  const inScope = useLoadingScope();
  const loadMore = useContext(DataTableLoadMoreContext);
  const loadMorePageSize = useSyncExternalStore(loadMore.subscribe, loadMore.getSkeletonRows, getNoRows);
  const headerDrawn = useSyncExternalStore(
    scroll.controller.header.subscribe,
    scroll.controller.header.get,
    getNoHeader,
  );
  const rowsPinned = useDataTableRowsPinned();
  const visibleColumns = table.getVisibleFlatColumns();
  const layout = useGridStructure(visibleColumns);
  const reservedHeight = minRows && minRows > 0 ? minRows * GRID_ROW_HEIGHT : 0;
  // The empty state's box, measured: the room under the block is what the message leaves of a full page.
  const [emptyBox, setEmptyBox] = useState<HTMLDivElement | null>(null);
  const emptyReserve = useGridEmptyReserve(emptyBox, reservedHeight);

  const loading = inScope || loadingProp;
  const rows = table.getRowModel().rows;
  const hasRows = rows.length > 0;
  // A grid table has no card body beside this one, so this body is the one that tells `<DataTable.InfiniteFooter>`
  // its rows continue here. Without it the footer draws its own load-more rows too, as card rows under the grid.
  useIsomorphicLayoutEffect(() => (hasRows ? loadMore.registerRowsBody() : undefined), [loadMore, hasRows]);
  const skeletonRows =
    skeletonRowsProp ?? dataTablePageSize(table) ?? (minRows && minRows > 0 ? minRows : DATA_TABLE_SKELETON_ROWS);

  // The room under the block (page mode only): the missing rows' height, never drawn.
  let reserve = 0;
  let content: ReactNode;
  if (loading && loadingCells && hasRows) {
    content = (
      <LoadingFallback label="Loading results" status={loadingRegion && !inScope} className={GRID_STACK_CLASS}>
        {rows.map(row => (
          <DataTableGridRow<T>
            key={row.id}
            row={row}
            layout={layout}
            drawsCells
            subRow={loadingSubRows ? renderSubRow?.(row.original) : undefined}
            data-loading-item
          />
        ))}
      </LoadingFallback>
    );
  } else if (loading && !hasRows) {
    content = (
      <LoadingRegion label="Loading results" announce={loadingRegion && !inScope} className={GRID_STACK_CLASS}>
        <LoadingItems count={skeletonRows}>
          {() => <DataTableGridRow row={null} layout={layout} data-loading-item />}
        </LoadingItems>
      </LoadingRegion>
    );
  } else if (!hasRows) {
    const empty = emptyState ? (
      <DataTableEmpty {...emptyState} />
    ) : emptyMessage != null ? (
      <DataTableEmpty title={emptyMessage} description={undefined} />
    ) : (
      <DataTableEmpty />
    );
    // The empty state is not a row, but under a header the body stays as wide as the columns: the header scrolls with
    // it (in page mode it is kept at the body's `scrollLeft`), so a body only one viewport wide would leave every header
    // cell past the right edge out of reach, an applied filter included. The zero-height row of the columns gives the
    // box their width; with no header drawn there is nothing to reach and the box stays one viewport wide. The message
    // is one viewport wide and sticky, so it stays in view however far the box scrolls. Both sit in one `w-max` box
    // because a sticky element moves only inside its parent, and a plain block is one viewport wide.
    // The box is the message's own height, the message at its top: centred in a full page of room (twenty rows) it sat
    // below the fold, the lesson the card layout's empty state learned too.
    reserve = emptyReserve;
    content = (
      <div ref={setEmptyBox} data-grid-empty className="w-max min-w-full">
        {headerDrawn && <GridBlankRow layout={layout} />}
        <div className={cn('flex items-center justify-center bg-ods-card', GRID_EMPTY_MESSAGE_CLASS)}>{empty}</div>
      </div>
    );
  } else {
    // Load-more rows are row slots too, so they count against `minRows`.
    // An opened row's loading rows are row slots too: the page is the same height before and after its children arrive.
    const padCount = minRows
      ? Math.max(0, minRows - rows.length - loadMorePageSize - pendingChildRowsTotal(table, rows))
      : 0;
    reserve = padCount * GRID_ROW_HEIGHT;
    const renderRow = (row: (typeof rows)[number]) => {
      const item = row.original;
      // An opened row whose children are still read: loading rows under it (`rowTree`).
      const pending = pendingChildRows(table, row);
      return (
        <Fragment key={row.id}>
          <DataTableGridRow<T>
            row={row}
            layout={layout}
            onClick={onRowClick}
            href={rowHref?.(item) ?? undefined}
            selected={row.getIsSelected()}
            active={activeRowId != null && row.id === activeRowId}
            expanded={row.getIsExpanded()}
            subRow={renderSubRow?.(item)}
            data-loading-item
          />
          {pending > 0 && (
            <LoadingItems count={pending}>
              {() => <DataTableGridRow row={null} layout={layout} data-loading-item />}
            </LoadingItems>
          )}
        </Fragment>
      );
    };
    const groupCount = Math.max(0, Math.ceil((rows.length - GRID_PLAIN_ROWS) / GRID_ROW_GROUP_SIZE));
    content = (
      <div className={GRID_STACK_CLASS}>
        {rows.slice(0, GRID_PLAIN_ROWS).map(renderRow)}
        {Array.from({ length: groupCount }, (_, index) => {
          const start = GRID_PLAIN_ROWS + index * GRID_ROW_GROUP_SIZE;
          const group = rows.slice(start, start + GRID_ROW_GROUP_SIZE);
          const endsTable = index === groupCount - 1 && loadMorePageSize === 0;
          return (
            <div
              key={start}
              data-grid-row-group
              className={cn(GRID_ROW_GROUP_CLASS, endsTable && GRID_STACK_CLASS)}
              // Its height until it is first drawn; `auto` keeps the drawn one after that.
              style={{ containIntrinsicHeight: `auto ${group.length * GRID_ROW_HEIGHT}px` }}
            >
              {group.map(renderRow)}
            </div>
          );
        })}
        {loadMorePageSize > 0 && (
          // One skipped group too, once the rows are grouped: a whole page of loading rows comes and goes per page read.
          <div
            data-grid-loading-group
            className={cn(groupCount > 0 && GRID_ROW_GROUP_CLASS, GRID_STACK_CLASS)}
            style={
              groupCount > 0 ? { containIntrinsicHeight: `auto ${loadMorePageSize * GRID_ROW_HEIGHT}px` } : undefined
            }
          >
            <LoadingItems count={loadMorePageSize}>
              {() => <DataTableGridRow row={null} layout={layout} data-loading-item />}
            </LoadingItems>
          </div>
        )}
      </div>
    );
  }

  if (scroll.mode === 'fixed') {
    // The table's one viewport (the root's) scrolls: the body is just its rows.
    return (
      <div data-grid-body className={cn(TABLE_FIXED_FOCUS_CLASS, className)}>
        {content}
      </div>
    );
  }

  return (
    <div
      data-grid-body
      className={cn(
        'relative overflow-hidden rounded-md border border-ods-border bg-ods-card',
        // Under a grid header the two are one block: the header keeps the top edge and corners.
        'peer-data-[grid-header]/gridheader:rounded-t-none peer-data-[grid-header]/gridheader:border-t-0',
        className,
      )}
      // On the bordered element itself, not a wrapper: the body must stay the header's next sibling (its `peer`).
      style={reserve > 0 ? { marginBottom: reserve } : undefined}
    >
      {/* The horizontal scroller. Not an ancestor of the header, which is sticky to the page. */}
      <div
        ref={viewportRef}
        data-grid-scroller
        className={cn('overflow-x-auto', GRID_SCROLLER_CLASS, rowsPinned && TABLE_PINNED_FOCUS_CLASS)}
        onScroll={onViewportScroll}
        onFocus={scrollFocusedIntoView}
      >
        {/* One stable child: the controller watches its size for rows arriving and leaving. */}
        <div>{content}</div>
      </div>
      <GridGradient edge="left" offset={GRID_PIN_LEFT_VAR} />
      <GridGradient edge="right" offset={GRID_PIN_RIGHT_VAR} />
    </div>
  );
}

/**
 * A zero-high row of the layout's columns, each as wide as its column and taking the free width the same way: it only
 * gives its parent the columns' width (the empty state).
 */
function GridBlankRow({ layout }: { layout: GridLayout }) {
  return (
    <div data-grid-blank-row aria-hidden="true" className="pointer-events-none flex w-max min-w-full">
      {layout.columns.map(column => (
        <div
          key={column.id}
          className={column.kind === 'filler' ? 'flex-1' : column.grow ? 'flex-auto shrink-0' : 'flex-none'}
          style={column.kind === 'filler' ? undefined : { width: gridCellStyle(column)?.width }}
        />
      ))}
    </div>
  );
}
