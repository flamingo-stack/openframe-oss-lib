import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import {
  DataTable,
  selectionColumn,
  type ColumnDef,
  type DataTableBulkActions,
  type RowSelectionState,
} from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * The bulk selection's bar is drawn IN the grid's header row (the row keeps its place and height), only while something
 * is selected, never on a loading header, with its actions and Clear.
 */

interface Item {
  id: string;
  name: string;
}

const COLUMNS: ColumnDef<Item>[] = [
  selectionColumn<Item>(),
  { id: 'name', accessorKey: 'name', header: 'Name', size: 280 },
];

function Grid({ bulk, loading = false }: { bulk?: DataTableBulkActions; loading?: boolean }) {
  const [rowSelection, setRowSelection] = useState<RowSelectionState>({});
  const table = useDataTable<Item>({
    data: loading ? [] : [{ id: 'a', name: 'Alpha' }],
    columns: COLUMNS,
    getRowId: item => item.id,
    enableRowSelection: true,
    state: { rowSelection },
    onRowSelectionChange: setRowSelection,
  });
  return (
    <DataTable table={table} layout="grid">
      <DataTable.Header loading={loading} bulk={bulk} />
      <DataTable.Body<Item> loading={loading} skeletonRows={1} />
    </DataTable>
  );
}

const bulkOf = (count: number, onClick = vi.fn(), onClear = vi.fn()): DataTableBulkActions => ({
  count,
  actions: [{ id: 'decline', label: 'Decline', onClick }],
  onClear,
});

describe('DataTable bulk bar', () => {
  it('draws nothing while nothing is selected, and keeps the column labels', () => {
    render(<Grid bulk={bulkOf(0)} />);
    expect(screen.queryByRole('toolbar')).toBeNull();
    expect(screen.getByText('Name')).toBeTruthy();
  });

  it('draws the bar inside the header row, with the count, the actions and Clear', () => {
    const onClick = vi.fn();
    const onClear = vi.fn();
    const { container } = render(<Grid bulk={bulkOf(3, onClick, onClear)} />);
    expect(screen.getByRole('toolbar', { name: '3 selected' })).toBeTruthy();
    // Inside the header: it takes the row's place, so nothing above or below the table moves.
    const html = container.innerHTML;
    const header = html.slice(html.indexOf('data-grid-header'), html.indexOf('data-grid-body'));
    expect(header).toContain('data-grid-bulk-bar');
    fireEvent.click(screen.getByText('Decline'));
    fireEvent.click(screen.getByText('Clear'));
    expect(onClick).toHaveBeenCalledTimes(1);
    expect(onClear).toHaveBeenCalledTimes(1);
  });

  it('draws no bar on a loading header', () => {
    render(<Grid bulk={bulkOf(2)} loading />);
    expect(screen.queryByRole('toolbar')).toBeNull();
  });
});
