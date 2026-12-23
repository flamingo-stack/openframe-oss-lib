// Load ColumnMeta augmentation so consumers get typed `meta`.
import './types';
import { DataTableRoot } from './data-table';
import { DataTableBody } from './data-table-body';
import { DataTableCell } from './data-table-cell';
import { DataTableCursorFooter } from './data-table-cursor-footer';
import { DataTableEmpty } from './data-table-empty';
import { DataTableFrame } from './data-table-frame';
import { DataTableHeader } from './data-table-header';
import { DataTableInfiniteFooter } from './data-table-infinite-footer';
import { DataTableMeta } from './data-table-meta';
import { DataTableMetaRow } from './data-table-meta-row';
import { DataTablePageRange } from './data-table-page-range';
import { DataTablePagination } from './data-table-pagination';
import { DataTableRow } from './data-table-row';
import { DataTableRowCount } from './data-table-row-count';

/**
 * Compound table primitive. Use `useDataTable` to build the table instance,
 * then compose `<DataTable>` + `<DataTable.Header/>` + `<DataTable.Body/>`
 * + `<DataTable.InfiniteFooter/>` as needed. A cursor-paged table puts its pager in the row above it:
 * `<DataTable.Meta pagination={<DataTable.Pagination/>}><DataTable.PageRange/></DataTable.Meta>`.
 *
 * @example
 * const table = useDataTable({ data, columns, ... })
 * <DataTable table={table} className={...}>
 *   <DataTable.Header />  // pins under a `DataTable.Frame`'s toolbar, or where `DataTablePinning` is on
 *   <DataTable.Body loading={isLoading} rowHref={d => `/devices/${d.id}`} />
 *   <DataTable.InfiniteFooter hasNextPage={hasNext} isFetchingNextPage={isLoadingNext} onLoadMore={() => loadNext(50)} />
 * </DataTable>
 */
export const DataTable = Object.assign(DataTableRoot, {
  Header: DataTableHeader,
  Body: DataTableBody,
  Row: DataTableRow,
  Cell: DataTableCell,
  Empty: DataTableEmpty,
  Frame: DataTableFrame,
  InfiniteFooter: DataTableInfiniteFooter,
  CursorFooter: DataTableCursorFooter,
  RowCount: DataTableRowCount,
  Meta: DataTableMeta,
  MetaRow: DataTableMetaRow,
  PageRange: DataTablePageRange,
  Pagination: DataTablePagination,
});

// Also export each piece by name for consumers that prefer named imports.
export {
  DataTableRoot,
  DataTableHeader,
  DataTableBody,
  DataTableRow,
  DataTableCell,
  DataTableEmpty,
  DataTableFrame,
  DataTableInfiniteFooter,
  DataTableCursorFooter,
  DataTableRowCount,
  DataTableMeta,
  DataTableMetaRow,
  DataTablePageRange,
  DataTablePagination,
};

export { useDataTableContext } from './data-table';
export {
  type DataTableMetaRowProps,
  type TableMetaRow,
  type TableMetaRowLayout,
  tableMetaRowLayout,
} from './data-table-meta-row';
export { useDataTable } from './use-data-table';
export { DataTableExpandAllToggle, DataTableRowExpander, rowTreeOf } from './data-table-row-tree';
export type { DataTableRowTree } from './data-table-row-tree';
export {
  DATA_TABLE_ROW_FRAME_CLASS,
  ROW_HEIGHT_DESKTOP,
  ROW_HEIGHT_MOBILE,
  ROW_SHELL_CLASSES,
  ROW_STACK_CLASSES,
} from './data-table-row-classes';
export { alignJustify, dataTableLoadingRows, getHideClasses, multiSelectFilterFn } from './utils';

export type {
  DataTableDateFilter,
  DataTableFilterOption,
  DataTableFilterSection,
  DataTableFilters,
  TailwindBreakpoint,
} from './types';
export { filterSectionValue, splitFilterSectionValues } from './types';
export type { DataTableProps } from './data-table';
export { DATA_TABLE_HEADER_LABEL_CLASS } from './data-table-header';
export type { DataTableHeaderProps, DataTableSortState } from './data-table-header';
export { DataTableBulkBar } from './data-table-bulk-bar';
export type { DataTableBulkAction, DataTableBulkActions } from './data-table-bulk-bar';
export type { DataTableBodyProps } from './data-table-body';
export type { DataTableRowProps } from './data-table-row';
export type { DataTableCellLeading, DataTableCellProps } from './data-table-cell';
export type { DataTableEmptyProps } from './data-table-empty';
export type { DataTableInfiniteFooterProps } from './data-table-infinite-footer';
export type { DataTableCursorFooterProps } from './data-table-cursor-footer';
export type { DataTablePageRangeProps } from './data-table-page-range';
export type { DataTablePaginationProps } from './data-table-pagination';
export type { DataTableRowCountProps } from './data-table-row-count';
export type { DataTableMetaProps } from './data-table-meta';
export type { DataTableLayout } from './data-table-grid';
export {
  actionColumn,
  selectionColumn,
  GRID_ACTION_COLUMN_SIZE,
  GRID_MIN_WIDTH,
  GRID_UTILITY_COLUMN_SIZE,
} from './data-table-grid-columns';
export { gridPrefsStorageKey } from './data-table-grid-prefs';
export type { DataTableSettings } from './data-table-grid-prefs';
export type { UseDataTableOptions } from './use-data-table';

// Re-export commonly needed TanStack Table primitives so consumers don't need
// a second dependency import line.
export {
  flexRender,
  createColumnHelper,
  getCoreRowModel,
  getExpandedRowModel,
  getFacetedRowModel,
  getFacetedUniqueValues,
  getFilteredRowModel,
  getGroupedRowModel,
  getPaginationRowModel,
  getSortedRowModel,
} from '@tanstack/react-table';

export type {
  CellContext,
  Column,
  ColumnDef,
  ColumnFiltersState,
  ColumnHelper,
  ColumnSort,
  HeaderContext,
  OnChangeFn,
  Row,
  RowSelectionState,
  SortingState,
  Table as DataTableInstance,
  TableOptions,
  VisibilityState,
} from '@tanstack/react-table';
export { useDataTableFrame, useDataTableHeaderPinning } from './data-table-frame';
export type { DataTableFrameProps, DataTableFrameToolbarProps } from './data-table-frame';
export { DataTablePinning } from './data-table-pinning';
export type { DataTablePinningProps } from './data-table-pinning';
export { TABLE_PIN_TOP_CLASS, TABLE_PIN_TOP_VAR, TABLE_PIN_UNDER_TOOLBAR_CLASS } from './pin-classes';
