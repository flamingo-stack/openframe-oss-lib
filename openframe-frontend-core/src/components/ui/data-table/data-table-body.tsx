'use client';

import { Fragment, useSyncExternalStore, type ReactNode } from 'react';
import { useIsomorphicLayoutEffect } from '../../../hooks/ui/use-isomorphic-layout-effect';
import { cn } from '../../../utils/cn';
import { LoadingFallback } from '../../loading/loading-fallback';
import { LoadingRegion } from '../../loading/loading-region';
import { LoadingItems, useLoadingScope } from '../loading-scope';
import type { NoDataProps } from '../no-data';
import { useDataTableContext } from './data-table';
import { DataTableEmpty } from './data-table-empty';
import { useDataTableRowsPinned } from './data-table-frame';
import { scrollFocusedIntoView, useDataTableLayout } from './data-table-grid';
import { DataTableGridBody } from './data-table-grid-body';
import { useDataTableLoadMoreStore } from './data-table-load-more';
import { PlaceholderRows, ReservedEmptyState } from './data-table-reserved-rows';
import { DataTableRow } from './data-table-row';
import { ROW_STACK_CLASSES } from './data-table-row-classes';
import { pendingChildRows, pendingChildRowsTotal } from './data-table-row-tree';
import { TABLE_PINNED_FOCUS_CLASS } from './pin-classes';
import { DATA_TABLE_SKELETON_ROWS, dataTablePageSize } from './utils';

export interface DataTableBodyProps<T = unknown> {
  /** Show skeleton rows while `loading` is true and data is empty. */
  loading?: boolean;
  /**
   * While loading, the table holds placeholder rows (the host gives `useDataTable` one full page of them) and the body
   * draws them with their REAL cells in a loading scope: every part of a cell draws its own loading form, so the
   * loading row is the loaded row's own layout. Without it a loading row is one bar per column.
   */
  loadingCells?: boolean;
  /** @deprecated Use `emptyState` instead. Legacy single-line message; mapped to the empty state's title. */
  emptyMessage?: string;
  /** Props for the empty state (NoData) shown when there are no rows. Overrides `emptyMessage`. */
  emptyState?: NoDataProps;
  /**
   * Skeleton rows while loading: ONE FULL PAGE. Default the table's page size (`state.pagination.pageSize`), else
   * `minRows`, else `DATA_TABLE_SKELETON_ROWS` (a typical count for an unpaged table).
   */
  skeletonRows?: number;
  /**
   * The loading state announces itself (`LoadingRegion`: aria-busy plus one "Loading results" status).
   * `false` when the table sits inside a loading region of its own (a page skeleton). Default `true`.
   */
  loadingRegion?: boolean;
  className?: string;
  /**
   * Per-row class name. Prefer `useCallback` for function form to avoid
   * breaking `React.memo` on rows.
   *
   * The STRING form also lands on every skeleton row this body draws — the
   * loading state and the infinite footer's load-more rows. It is where tables
   * put their row spacing (`mb-1` is the common one), and a skeleton without it
   * stacks at a tighter pitch than the rows it stands in for: 4px per row,
   * accumulating, so row 20 of a loading table sat 80px above where it loaded.
   * The function form has no item to be called with and is skipped there.
   */
  rowClassName?: string | ((item: T, index: number) => string);
  /**
   * The id (`getRowId`) of the row whose details are open beside the table, a drawer for instance: that row is filled
   * and marked `aria-current` until the host clears it. Grid and card rows alike.
   */
  activeRowId?: string | null;
  /** Dense row height. */
  compact?: boolean;
  /**
   * REPLACES the design row height for THIS table's rows, its pad rows and its
   * skeleton alike — one number, so they cannot disagree.
   *
   * It is also the ONLY way to a taller row. There used to be an `autoHeight`
   * flag that let a row grow with its content; it was removed because a row
   * whose height depends on its data cannot be stood in for — every skeleton
   * and pad row is a guess, and the list jumps by the error on every load. Fit
   * the content to the row instead (`TruncateText lines={n}` keeps the rest in
   * a tooltip), or state a taller row here.
   *
   * Why a prop and not a className: `minRows` promises a stable table height,
   * but its pad rows and the skeleton were hard-coded to the design height
   * while the table's real rows were taller. A table
   * with 112px rows padded a short page with 78px placeholders and came up
   * 34px per missing row too short — on a 15-row page with 5 results, 340px of
   * jump against every other page. Appending a height through `rowClassName`
   * cannot fix it either: tailwind-merge drops the plain `h-[66px]` but keeps
   * the `content-md:h-[78px]` beside it, so the override holds on a phone and loses on
   * a desktop. Pass it here and every row slot in the table agrees.
   *
   * Responsive values belong in the string itself, e.g. `'h-[200px] content-md:h-[112px]'`.
   */
  rowHeightClassName?: string;
  /**
   * Click anywhere on a row (except elements with `data-no-row-click`). Prefer
   * `useCallback` to avoid breaking `React.memo` on rows.
   */
  onRowClick?: (item: T) => void;
  /**
   * Turn each row into a `next/link` to the returned URL. Ignored if
   * `onRowClick` is set. Prefer `useCallback` for the same reason.
   */
  rowHref?: (item: T) => string | null | undefined;
  /**
   * Keep table height stable by padding with invisible rows when data is short.
   * Typically set to the same value as `skeletonRows`. Pass `0` to disable.
   * In the grid layout nothing is drawn for them: the bordered block ends at its last row (or at the empty state's
   * own height) and the missing height is room under it. A fixed-height grid table (`maxHeight`) reserves nothing.
   */
  minRows?: number;
  /**
   * Render expandable content below a row, inside the same card. Return a node to
   * attach it (the cells row gains a bottom divider), or null/undefined for none.
   * Interactive content inside must carry `data-no-row-click`.
   */
  renderSubRow?: (item: T) => ReactNode;
  /**
   * While loading (`loadingCells`), call `renderSubRow` for each placeholder row too, so a host whose typical row has
   * a sub-row draws its loading form below every loading row. Off by default: a host's sub-row may read the row.
   */
  loadingSubRows?: boolean;
}

/** Server snapshot: no page is loading during a server render. */
const getNoRows = () => 0;

/**
 * Renders skeleton / empty state / rows based on table context state. Place
 * inside `<DataTable>`. Rows use `React.memo` for performance — memoize
 * `onRowClick` / `rowHref` / `rowClassName` (if function) with `useCallback`
 * in the consumer to get the full benefit.
 */
export function DataTableBody<T = unknown>(props: DataTableBodyProps<T>) {
  const layout = useDataTableLayout();
  if (layout !== 'grid') return <DataTableCardsBody {...props} />;
  // A grid table is the grid at every width: it has no card form.
  return <DataTableGridBody {...props} />;
}

function DataTableCardsBody<T = unknown>({
  loading: loadingProp,
  loadingCells = false,
  emptyMessage,
  emptyState,
  skeletonRows: skeletonRowsProp,
  loadingRegion = true,
  className,
  rowClassName,
  activeRowId,
  compact,
  rowHeightClassName,
  onRowClick,
  rowHref,
  minRows,
  renderSubRow,
  loadingSubRows = false,
}: DataTableBodyProps<T>) {
  const table = useDataTableContext<T>();
  const skeletonRows =
    skeletonRowsProp ?? dataTablePageSize(table) ?? (minRows && minRows > 0 ? minRows : DATA_TABLE_SKELETON_ROWS);
  const rowsPinned = useDataTableRowsPinned();
  // In a page's loading state the body is loading: its rows are the row skeletons.
  const inScope = useLoadingScope();
  const loading = inScope || loadingProp;
  const rows = table.getRowModel().rows;
  const hasRows = rows.length > 0;

  // Load-more skeleton rows requested by `<DataTable.InfiniteFooter>`. Drawn
  // HERE, inside the rows' own container, so they take this body's gap and row
  // classes by construction — see `data-table-load-more.ts`. Only a body that
  // has rows to continue takes them over; an empty or loading one leaves the
  // footer drawing its own, as before.
  /* oxlint-disable-next-line flamingo/no-whole-store-subscription -- `useDataTableLoadMoreStore` reads a store
   * object from React context. It is no zustand subscription, so there is no selector to pass. */
  const loadMore = useDataTableLoadMoreStore();
  // The next page the footer is reading: its page size, drawn as that many loading rows.
  const loadMorePageSize = useSyncExternalStore(loadMore.subscribe, loadMore.getSkeletonRows, getNoRows);
  useIsomorphicLayoutEffect(() => (hasRows ? loadMore.registerRowsBody() : undefined), [loadMore, hasRows]);

  const skeletonRowClassName = typeof rowClassName === 'string' ? rowClassName : undefined;

  if (loading && loadingCells && hasRows) {
    return (
      <LoadingFallback
        label="Loading results"
        status={loadingRegion && !inScope}
        className={cn(ROW_STACK_CLASSES, className)}
      >
        {rows.map((row, index) => (
          <DataTableRow<T>
            key={row.id}
            row={row}
            drawsCells
            compact={compact}
            rowHeightClassName={rowHeightClassName}
            className={typeof rowClassName === 'function' ? rowClassName(row.original, index) : rowClassName}
            // Opted in (`loadingSubRows`): a loading row carries what its host draws below a typical row (an approval
            // block), in its loading form.
            subRow={loadingSubRows ? renderSubRow?.(row.original) : undefined}
            data-loading-item
          />
        ))}
      </LoadingFallback>
    );
  }

  if (loading && !hasRows) {
    return (
      <LoadingRegion
        label="Loading results"
        // The page's loading region announces a loading state once.
        announce={loadingRegion && !inScope}
        className={cn(ROW_STACK_CLASSES, className)}
      >
        <LoadingItems count={skeletonRows}>
          {index => (
            <DataTableRow
              row={null}
              loadingIndex={index}
              compact={compact}
              className={skeletonRowClassName}
              rowHeightClassName={rowHeightClassName}
              data-loading-item
            />
          )}
        </LoadingItems>
      </LoadingRegion>
    );
  }

  if (!hasRows) {
    const empty = emptyState ? (
      <DataTableEmpty {...emptyState} />
    ) : emptyMessage != null ? (
      <DataTableEmpty title={emptyMessage} description={undefined} />
    ) : (
      <DataTableEmpty />
    );

    // `minRows` promises a STABLE table height. An empty board is exactly when
    // a collapsing table is most visible — the pagination and everything under
    // it jump up the moment a filter matches nothing — so reserve the same row
    // slots here and float the empty state at their top.
    if (minRows) {
      return (
        <ReservedEmptyState
          count={minRows}
          gapClassName={cn('gap-[var(--spacing-system-xsf)]', className)}
          rowHeightClassName={rowHeightClassName}
        >
          {empty}
        </ReservedEmptyState>
      );
    }

    return <div className={cn(ROW_STACK_CLASSES, className)}>{empty}</div>;
  }

  // Load-more rows and an opened row's loading rows (`rowTree`) are row slots too, so they count against `minRows`.
  const padCount = minRows
    ? Math.max(0, minRows - rows.length - loadMorePageSize - pendingChildRowsTotal(table, rows))
    : 0;

  return (
    <div
      className={cn(ROW_STACK_CLASSES, rowsPinned && TABLE_PINNED_FOCUS_CLASS, className)}
      onFocus={rowsPinned ? scrollFocusedIntoView : undefined}
    >
      {rows.map((row, index) => {
        const item = row.original;
        const href = rowHref?.(item) ?? undefined;
        const cls = typeof rowClassName === 'function' ? rowClassName(item, index) : rowClassName;
        // An opened row whose children are still read: loading rows under it (`rowTree`).
        const pending = pendingChildRows(table, row);
        return (
          <Fragment key={row.id}>
            <DataTableRow<T>
              row={row}
              onClick={onRowClick}
              href={href}
              compact={compact}
              rowHeightClassName={rowHeightClassName}
              className={cls}
              active={activeRowId != null && row.id === activeRowId}
              expanded={row.getIsExpanded()}
              subRow={renderSubRow?.(item)}
              data-loading-item
            />
            {pending > 0 && (
              <LoadingItems count={pending}>
                {i => (
                  <DataTableRow
                    row={null}
                    loadingIndex={i}
                    compact={compact}
                    className={skeletonRowClassName}
                    rowHeightClassName={rowHeightClassName}
                    data-loading-item
                  />
                )}
              </LoadingItems>
            )}
          </Fragment>
        );
      })}
      {loadMorePageSize > 0 && (
        <LoadingItems count={loadMorePageSize}>
          {index => (
            <DataTableRow
              row={null}
              loadingIndex={index}
              compact={compact}
              className={skeletonRowClassName}
              rowHeightClassName={rowHeightClassName}
              data-loading-item
            />
          )}
        </LoadingItems>
      )}
      {padCount > 0 && <PlaceholderRows count={padCount} rowHeightClassName={rowHeightClassName} />}
    </div>
  );
}
