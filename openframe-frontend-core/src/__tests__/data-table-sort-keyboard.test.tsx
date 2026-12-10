import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { DataTable, type ColumnDef, type DataTableSortState } from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * A sortable header is reachable and usable from the keyboard in both layouts (CU-17tkuw6d8n8): its label is a
 * button (Tab stops on it, Enter and Space press it), a press sorts once, the button says the sort state, a status
 * line announces a change, and the mouse sorts as it did. A column's hint and the sort arrows keep their places.
 */

interface Invoice {
  id: string;
  invoice: string;
  amount: number;
  due: string;
  status: string;
  when: string;
}

const INVOICES: Invoice[] = [
  { id: 'a', invoice: 'INV-1', amount: 10, due: '2026-12-01', status: 'paid', when: '2026-11-01' },
  { id: 'b', invoice: 'INV-2', amount: 20, due: '2026-12-02', status: 'open', when: '2026-11-02' },
];

const STATUS_OPTIONS = [{ id: 'paid', label: 'Paid', value: 'paid' }];

type Layout = 'grid' | 'cards';

function Table({
  layout,
  sort = null,
  onSortChange = vi.fn(),
  loading = false,
}: {
  layout: Layout;
  sort?: DataTableSortState | null;
  onSortChange?: (columnId: string) => void;
  loading?: boolean;
}) {
  const columns: ColumnDef<Invoice>[] = [
    { id: 'invoice', accessorKey: 'invoice', header: 'Invoice', size: 160 },
    { id: 'amount', accessorKey: 'amount', header: 'Amount', size: 160, meta: { sortable: true } },
    {
      id: 'due',
      accessorKey: 'due',
      header: 'Due date',
      size: 200,
      meta: { sortable: true, hint: 'When the invoice must be paid.' },
    },
    {
      id: 'status',
      accessorKey: 'status',
      header: 'Status',
      size: 160,
      // A filter header is the column's one control, even when the column also says it sorts.
      meta: { filter: { options: STATUS_OPTIONS }, sortable: true },
    },
    ...(layout === 'grid'
      ? [
          {
            id: 'when',
            accessorKey: 'when',
            header: 'Created',
            size: 200,
            meta: {
              dateFilter: { sortDirection: 'desc' as const, range: undefined, onApply: vi.fn() },
              sortable: true,
            },
          } satisfies ColumnDef<Invoice>,
        ]
      : []),
  ];
  const table = useDataTable<Invoice>({ data: loading ? [] : INVOICES, columns, getRowId: invoice => invoice.id });
  return (
    <DataTable table={table} layout={layout}>
      <DataTable.Header sort={sort} onSortChange={onSortChange} loading={loading} />
      <DataTable.Body<Invoice> loading={loading} skeletonRows={2} />
    </DataTable>
  );
}

/** Every sort button: a button whose name ends in a sort state. */
const sortButtons = () => screen.queryAllByRole('button', { name: /, (sort|sorted ascending|sorted descending)$/ });
/** The sort arrows' size, which both layouts give the glyph (the hint's own glyph is smaller). */
const ARROWS_SIZE_CLASS = 'h-4 w-4';
const amountButton = () => screen.getByRole('button', { name: /^Amount/ });
const status = () => screen.getByRole('status');

describe.each<Layout>(['grid', 'cards'])('DataTable %s header: a sortable column from the keyboard', layout => {
  it('draws the label as a button named by the label first, then the sort state', () => {
    render(<Table layout={layout} />);
    const button = amountButton();
    expect(button.tagName).toBe('BUTTON');
    expect(button).toHaveAttribute('type', 'button');
    expect(button).not.toHaveAttribute('tabindex');
    expect(button).toHaveAccessibleName('Amount, sort');
  });

  it('says the direction the column is sorted in', () => {
    const { rerender } = render(<Table layout={layout} sort={{ id: 'amount', desc: false }} />);
    expect(amountButton()).toHaveAccessibleName('Amount, sorted ascending');
    rerender(<Table layout={layout} sort={{ id: 'amount', desc: true }} />);
    expect(amountButton()).toHaveAccessibleName('Amount, sorted descending');
    // The other sortable column is not the sorted one.
    expect(screen.getByRole('button', { name: /^Due date/ })).toHaveAccessibleName('Due date, sort');
  });

  it('sorts once per press of the button (a click, or Enter / Space on a native button)', () => {
    const onSortChange = vi.fn();
    render(<Table layout={layout} onSortChange={onSortChange} />);
    fireEvent.click(amountButton());
    expect(onSortChange).toHaveBeenCalledTimes(1);
    expect(onSortChange).toHaveBeenCalledWith('amount');
  });

  it('keeps focus on the button once the sort comes back', () => {
    const { rerender } = render(<Table layout={layout} />);
    const button = amountButton();
    button.focus();
    fireEvent.click(button);
    rerender(<Table layout={layout} sort={{ id: 'amount', desc: false }} />);
    expect(amountButton()).toBe(button);
    expect(button).toHaveFocus();
  });

  it('announces a new sort, and nothing on the first render', () => {
    const { rerender } = render(<Table layout={layout} sort={{ id: 'due', desc: true }} />);
    expect(status()).toHaveTextContent('');
    rerender(<Table layout={layout} sort={{ id: 'amount', desc: false }} />);
    expect(status()).toHaveTextContent('Sorted by Amount, ascending');
    rerender(<Table layout={layout} sort={{ id: 'amount', desc: true }} />);
    expect(status()).toHaveTextContent('Sorted by Amount, descending');
    rerender(<Table layout={layout} sort={null} />);
    expect(status()).toHaveTextContent('Sort cleared');
  });

  it('announces a sort on a column with no header drawn without its id', () => {
    const { rerender } = render(<Table layout={layout} />);
    rerender(<Table layout={layout} sort={{ id: 'createdAt', desc: true }} />);
    expect(status()).toHaveTextContent('Sorted descending');
    expect(status()).not.toHaveTextContent('createdAt');
  });

  it('keeps a hinted column in label, hint, arrows order, with the hint its own stop that does not sort', () => {
    const onSortChange = vi.fn();
    const { container } = render(<Table layout={layout} onSortChange={onSortChange} />);
    const sort = screen.getByRole('button', { name: /^Due date/ });
    const hint = screen.getByRole('button', { name: 'About Due date' });
    // Two stops: the hint is beside the sort button, not inside it.
    expect(sort).not.toContainElement(hint);
    expect(sort.compareDocumentPosition(hint) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // The unsorted arrows (no role to query them by) come after the hint and before the next column's label.
    const markup = container.innerHTML;
    const hintAt = markup.indexOf('aria-label="About Due date"');
    const arrowsAt = markup.indexOf(ARROWS_SIZE_CLASS, hintAt);
    expect(hintAt).toBeGreaterThan(markup.indexOf('>Due date<'));
    expect(arrowsAt).toBeGreaterThan(hintAt);
    expect(arrowsAt).toBeLessThan(markup.indexOf('Status', hintAt));
    fireEvent.click(hint);
    expect(onSortChange).not.toHaveBeenCalled();
  });

  it('draws no sort button for a column that does not sort, or whose header is a filter or a date menu', () => {
    render(<Table layout={layout} />);
    expect(sortButtons()).toHaveLength(2);
    expect(screen.queryByRole('button', { name: /^Invoice/ })).toBeNull();
  });
});

describe('DataTable grid header: sort and its neighbours', () => {
  it('draws no sort control while the table loads', () => {
    render(<Table layout="grid" loading />);
    expect(sortButtons()).toHaveLength(0);
  });

  it('a click on a resize handle does not sort', () => {
    const onSortChange = vi.fn();
    render(<Table layout="grid" onSortChange={onSortChange} />);
    fireEvent.click(screen.getByRole('separator', { name: 'Resize Amount column' }));
    expect(onSortChange).not.toHaveBeenCalled();
  });
});
