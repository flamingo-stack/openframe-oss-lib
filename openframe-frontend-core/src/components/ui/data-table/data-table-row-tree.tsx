'use client';

import type { ExpandedState, Row, Table, TableOptions, Updater } from '@tanstack/react-table';
import { getExpandedRowModel } from '@tanstack/react-table';
import type React from 'react';
import { cn } from '../../../utils/cn';
import { Chevron01RightIcon, Chevrons04VrIcon, Chevrons05VrIcon } from '../../icons-v2-generated';
import { Button } from '../button';

/**
 * Rows that open to show their children (a parent design doc and its phases), as ONE table feature: a chevron on each
 * row that has children, child rows indented under their row, and an Expand all / Collapse all control in the first
 * column's header. The HOST loads the children, lazily: it reads `expanded` and asks the server for the children of
 * the opened rows only. A row whose children are still being read draws loading rows under it.
 *
 * Pass it to `useDataTable({ rowTree })`; the grid layout draws it.
 */
export interface DataTableRowTree<T> {
  /** Whether the row has children to show (a chevron is drawn). */
  canExpand: (row: T) => boolean;
  /**
   * EVERY child of an opened row, as read; `undefined` while they are being read. The table draws them all, so a
   * host whose server pages a row's children reads every page before handing them over.
   */
  children: (row: T) => readonly T[] | undefined;
  /**
   * How many children the row has (what the host already knows of it): the loading rows drawn while they are read,
   * one per child, so the table is the same height before and after they arrive.
   */
  loadingCount: (row: T) => number;
  /** The opened rows, by row id (`getRowId`). */
  expanded: ReadonlySet<string>;
  onExpandedChange: (expanded: ReadonlySet<string>) => void;
  /** What a row's children are called in the controls' accessible names ("phases"). Default "rows". */
  childrenLabel?: string;
  /** What a row is called in its chevron's accessible name. Default: none. */
  rowLabel?: (row: T) => string;
}

/** Where a table built with a tree keeps it: an option of its own, read back from `table.options`. */
const ROW_TREE_OPTION = '__dataTableRowTree';

/** The tree a table was built with (`useDataTable({ rowTree })`), or null. */
export function rowTreeOf<T>(table: Table<T>): DataTableRowTree<T> | null {
  return (
    ((table.options as unknown as Record<string, unknown>)[ROW_TREE_OPTION] as DataTableRowTree<T> | undefined) ?? null
  );
}

/** The table option that carries the tree (spread into `useReactTable`'s options). */
export function rowTreeOption<T>(tree: DataTableRowTree<T> | undefined): Record<string, unknown> {
  return tree ? { [ROW_TREE_OPTION]: tree } : {};
}

const expandedRowModelFactory = getExpandedRowModel<unknown>();

/** The TanStack options a tree adds: children as sub-rows, the expanded row model and the controlled expansion. */
export function rowTreeTableOptions<T>(
  tree: DataTableRowTree<T>,
  expandedState: Record<string, boolean>,
  currentTable: () => Table<T> | null,
): Pick<TableOptions<T>, 'getSubRows' | 'getRowCanExpand' | 'getExpandedRowModel' | 'onExpandedChange'> {
  return {
    getSubRows: row => (tree.canExpand(row) ? (tree.children(row) as T[] | undefined) : undefined),
    getRowCanExpand: row => tree.canExpand(row.original),
    getExpandedRowModel: expandedRowModelFactory as TableOptions<T>['getExpandedRowModel'],
    onExpandedChange: (updater: Updater<ExpandedState>) => {
      const next = typeof updater === 'function' ? updater(expandedState) : updater;
      if (next === true) {
        // Expand all: every row on the page that has children.
        const table = currentTable();
        const ids = table
          ? table
              .getCoreRowModel()
              .flatRows.filter(r => r.getCanExpand())
              .map(r => r.id)
          : [];
        tree.onExpandedChange(new Set(ids));
        return;
      }
      tree.onExpandedChange(new Set(Object.keys(next).filter(id => next[id])));
    },
  };
}

/** Every row that has children is open (TanStack's own check also counts the rows that have none). */
export function allRowsWithChildrenOpen<T>(table: Table<T>): boolean {
  const opening = table.getCoreRowModel().flatRows.filter(row => row.getCanExpand());
  return opening.length > 0 && opening.every(row => row.getIsExpanded());
}

/**
 * The children the tree holds for the rows it can open, as one list of references: the table's rows are rebuilt from
 * `data`, so a change here (children arriving for an opened row) has to rebuild them too.
 */
export function rowTreeChildRefs<T>(
  tree: DataTableRowTree<T> | undefined,
  data: readonly T[],
): ReadonlyArray<readonly T[] | undefined> {
  if (!tree) return [];
  return data.map(row => (tree.canExpand(row) ? tree.children(row) : undefined));
}

/** How many loading rows the row draws under it: its children are not read yet. */
export function pendingChildRows<T>(table: Table<T>, row: Row<T>): number {
  const tree = rowTreeOf(table);
  if (!tree || !row.getIsExpanded() || !tree.canExpand(row.original)) return 0;
  if (tree.children(row.original) !== undefined) return 0;
  return Math.max(1, tree.loadingCount(row.original));
}

/** Every loading row the table draws for opened rows still being read (the rows a page's padding must count). */
export function pendingChildRowsTotal<T>(table: Table<T>, rows: readonly Row<T>[]): number {
  return rows.reduce((n, row) => n + pendingChildRows(table, row), 0);
}

/** The indent of one level of children. */
const TREE_INDENT_PX = 24;
const TOGGLE_CLASS = 'size-6 shrink-0 p-0 md:size-6';

/**
 * The first column's leading part: the row's chevron (or the chevron's room, so titles line up), indented by the
 * row's depth. A click on the chevron opens or closes the row and never the row's link.
 */
export function DataTableRowExpander<T>({ table, row }: { table: Table<T>; row: Row<T> }) {
  const tree = rowTreeOf(table);
  if (!tree) return null;
  const open = row.getIsExpanded();
  const label = tree.rowLabel?.(row.original);
  const what = tree.childrenLabel ?? 'rows';
  return (
    <span className="flex shrink-0 items-center" style={{ paddingLeft: row.depth * TREE_INDENT_PX }} data-no-row-click>
      {row.getCanExpand() ? (
        <Button
          type="button"
          variant="transparent"
          className={TOGGLE_CLASS}
          aria-expanded={open}
          aria-label={`${open ? 'Hide' : 'Show'} the ${what}${label ? ` of ${label}` : ''}`}
          onClick={(event: React.MouseEvent) => {
            event.preventDefault();
            event.stopPropagation();
            row.toggleExpanded();
          }}
        >
          <Chevron01RightIcon size={16} className={cn('transition-transform', open && 'rotate-90')} />
        </Button>
      ) : (
        <span aria-hidden="true" className="size-6" />
      )}
    </span>
  );
}

/** The first column header's Expand all / Collapse all, when any row on the page has children. */
export function DataTableExpandAllToggle<T>({ table }: { table: Table<T> }) {
  const tree = rowTreeOf(table);
  if (!tree || !table.getCanSomeRowsExpand()) return null;
  const allOpen = allRowsWithChildrenOpen(table);
  const what = tree.childrenLabel ?? 'rows';
  return (
    <Button
      type="button"
      variant="transparent"
      className={TOGGLE_CLASS}
      aria-label={allOpen ? `Collapse all ${what}` : `Expand all ${what}`}
      title={allOpen ? `Collapse all ${what}` : `Expand all ${what}`}
      onClick={(event: React.MouseEvent) => {
        event.stopPropagation();
        if (allOpen) tree.onExpandedChange(new Set());
        else table.toggleAllRowsExpanded(true);
      }}
    >
      {allOpen ? <Chevrons04VrIcon size={16} /> : <Chevrons05VrIcon size={16} />}
    </Button>
  );
}
