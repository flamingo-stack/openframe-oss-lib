import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import { DataTable, type ColumnDef } from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/** A page added to an infinite list draws its own rows only: the rows already read are not drawn again. */

interface Item {
  id: string;
  name: string;
}

let drawn: string[] = [];

const nameColumns = (prefix: string): ColumnDef<Item>[] => [
  {
    id: 'name',
    accessorFn: item => `${prefix}${item.name}`,
    header: 'Name',
    size: 280,
    cell: ({ row, getValue }) => {
      drawn.push(row.id);
      return getValue<string>();
    },
  },
];

const COLUMNS = nameColumns('');
const ITEMS: Item[] = Array.from({ length: 6 }, (_, index) => ({ id: `r${index}`, name: `Row ${index}` }));
const rowId = (item: Item) => item.id;

function Table({ data, columns = COLUMNS }: { data: Item[]; columns?: ColumnDef<Item>[] }) {
  const table = useDataTable<Item>({ data, columns, getRowId: rowId });
  return (
    <DataTable table={table} layout="grid">
      <DataTable.Header />
      <DataTable.Body<Item> />
    </DataTable>
  );
}

const drawnRows = () => [...new Set(drawn)];

describe('rows that did not change', () => {
  beforeEach(() => {
    drawn = [];
  });

  it('are not drawn again when a page is added', () => {
    const { rerender } = render(<Table data={ITEMS.slice(0, 4)} />);
    drawn = [];
    rerender(<Table data={ITEMS.slice()} />);
    expect(drawnRows()).toEqual(['r4', 'r5']);
    expect(screen.getAllByText(/^Row \d$/).map(cell => cell.textContent)).toEqual(ITEMS.map(item => item.name));
  });

  it('leave a changed item to draw, alone', () => {
    const { rerender } = render(<Table data={ITEMS} />);
    drawn = [];
    rerender(<Table data={ITEMS.map(item => (item.id === 'r2' ? { ...item, name: 'Renamed' } : item))} />);
    expect(drawnRows()).toEqual(['r2']);
    expect(screen.getByText('Renamed')).toBeInTheDocument();
  });

  it('follow their item when rows are removed or put first', () => {
    const { rerender } = render(<Table data={ITEMS.slice(1, 4)} />);
    rerender(<Table data={ITEMS.slice(0, 3)} />);
    expect(screen.getAllByText(/^Row \d$/).map(cell => cell.textContent)).toEqual(['Row 0', 'Row 1', 'Row 2']);
  });

  it('read their values again under new columns, new data arriving with them', () => {
    const { rerender } = render(<Table data={ITEMS.slice(0, 2)} />);
    rerender(<Table data={ITEMS.slice(0, 3)} columns={nameColumns('New ')} />);
    expect(screen.getAllByText(/^New Row \d$/)).toHaveLength(3);
  });

  it('draw a column added over the same data, and drop one taken away', () => {
    const withAction: ColumnDef<Item>[] = [
      ...COLUMNS,
      { id: 'action', header: 'Action', size: 100, cell: ({ row }) => `Open ${row.original.name}` },
    ];
    const { rerender } = render(<Table data={ITEMS} />);
    rerender(<Table data={ITEMS} columns={withAction} />);
    expect(screen.getAllByText(/^Open Row \d$/)).toHaveLength(ITEMS.length);
    rerender(<Table data={ITEMS} />);
    expect(screen.queryByText(/^Open Row \d$/)).toBeNull();
  });
});
