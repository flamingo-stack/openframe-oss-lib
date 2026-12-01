import type { ColumnDef } from '@tanstack/react-table';
import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { DataTable } from '../data-table';
import { pendingChildRows, pendingChildRowsTotal } from '../data-table/data-table-row-tree';
import { useDataTable } from '../data-table/use-data-table';

/**
 * Rows that open (`rowTree`): a chevron on a row with children, the children under it once the host has read them,
 * loading rows while it reads them, and Expand all / Collapse all in the first column's header. The host loads the
 * children of the opened rows only.
 */

interface Doc {
  id: string;
  title: string;
  phases: number;
}

const COLUMNS: ColumnDef<Doc>[] = [{ id: 'title', header: 'TITLE', cell: ({ row }) => row.original.title }];
const PARENTS: Doc[] = [
  { id: 'p1', title: 'Parent one', phases: 2 },
  { id: 'p2', title: 'Parent two', phases: 1 },
  { id: 'solo', title: 'Alone', phases: 0 },
];
const CHILDREN: Record<string, Doc[]> = {
  p1: [
    { id: 'c1', title: 'Phase one', phases: 0 },
    { id: 'c2', title: 'Phase two', phases: 0 },
  ],
  p2: [{ id: 'c3', title: 'Phase three', phases: 0 }],
};

function Host({
  read,
  loaded,
  layout = 'grid',
}: {
  read: (ids: string[]) => void;
  loaded: ReadonlySet<string>;
  layout?: 'grid' | 'cards';
}) {
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(new Set());
  read([...expanded]);
  const table = useDataTable<Doc>({
    data: PARENTS,
    columns: COLUMNS,
    getRowId: (row, _i, parent) => (parent ? `${parent.id}>${row.id}` : row.id),
    rowTree: {
      canExpand: row => row.phases > 0,
      children: row => (loaded.has(row.id) ? CHILDREN[row.id] : undefined),
      loadingCount: row => row.phases,
      expanded,
      onExpandedChange: setExpanded,
      childrenLabel: 'phases',
      rowLabel: row => row.title,
    },
  });
  const rows = table.getRowModel().rows;
  const pending = rows.reduce((n, row) => n + pendingChildRows(table, row), 0);
  return (
    <>
      <span>{`loading rows: ${pending}`}</span>
      {/* The row slots a page pads to its size: the same before and after the children arrive. */}
      <span>{`slots: ${rows.length + pendingChildRowsTotal(table, rows)}`}</span>
      <DataTable table={table} layout={layout}>
        <DataTable.Header />
        <DataTable.Body />
      </DataTable>
    </>
  );
}

describe('rowTree', () => {
  it('opens one row: the host is asked for its children only, loading rows show until they are read', () => {
    const read = vi.fn();
    const { rerender } = render(<Host read={read} loaded={new Set()} />);
    expect(screen.queryByLabelText('Show the phases of Alone')).toBeNull();
    fireEvent.click(screen.getByLabelText('Show the phases of Parent one'));
    expect(read).toHaveBeenLastCalledWith(['p1']);
    expect(screen.getByText('loading rows: 2')).toBeTruthy();
    expect(screen.getByText('slots: 5')).toBeTruthy();
    expect(screen.queryByText('Phase one')).toBeNull();

    rerender(<Host read={read} loaded={new Set(['p1'])} />);
    expect(screen.getByText('Phase one')).toBeTruthy();
    expect(screen.getByText('Phase two')).toBeTruthy();
    expect(screen.queryByText('Phase three')).toBeNull();
    expect(screen.getByText('loading rows: 0')).toBeTruthy();
    expect(screen.getByText('slots: 5')).toBeTruthy();
    expect(screen.getByLabelText('Hide the phases of Parent one').getAttribute('aria-expanded')).toBe('true');
  });

  it('expand all opens every row that has children, collapse all closes them', () => {
    const read = vi.fn();
    render(<Host read={read} loaded={new Set(['p1', 'p2'])} />);
    fireEvent.click(screen.getByLabelText('Expand all phases'));
    expect(read).toHaveBeenLastCalledWith(['p1', 'p2']);
    expect(screen.getByText('Phase three')).toBeTruthy();
    fireEvent.click(screen.getByLabelText('Collapse all phases'));
    expect(read).toHaveBeenLastCalledWith([]);
    expect(screen.queryByText('Phase one')).toBeNull();
  });

  it('cards layout: the same chevron, children and Expand all', () => {
    const read = vi.fn();
    const { rerender } = render(<Host read={read} loaded={new Set()} layout="cards" />);
    fireEvent.click(screen.getByLabelText('Show the phases of Parent two'));
    expect(read).toHaveBeenLastCalledWith(['p2']);
    expect(screen.getByText('loading rows: 1')).toBeTruthy();
    rerender(<Host read={read} loaded={new Set(['p2'])} layout="cards" />);
    expect(screen.getByText('Phase three')).toBeTruthy();
    fireEvent.click(screen.getByLabelText('Expand all phases'));
    expect(read).toHaveBeenLastCalledWith(['p1', 'p2']);
  });

  it('draws no toggle when no row has children', () => {
    function Flat() {
      const table = useDataTable<Doc>({
        data: [PARENTS[2]],
        columns: COLUMNS,
        rowTree: {
          canExpand: () => false,
          children: () => undefined,
          loadingCount: () => 0,
          expanded: new Set(),
          onExpandedChange: () => undefined,
        },
      });
      return (
        <DataTable table={table} layout="grid">
          <DataTable.Header />
          <DataTable.Body />
        </DataTable>
      );
    }
    render(<Flat />);
    expect(screen.queryByLabelText(/Expand all/)).toBeNull();
  });
});
