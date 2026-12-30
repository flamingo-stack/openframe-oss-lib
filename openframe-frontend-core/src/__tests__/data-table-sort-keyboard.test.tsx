import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { DataTable, type ColumnDef, type DataTableSortState } from '../components/ui/data-table';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * A sortable header is reachable and usable from the keyboard in both layouts (CU-17tkuw6d8n8): its label is a
 * button (Tab stops on it, Enter and Space press it), a press sorts once, the button says the sort state, a status
 * line announces a change, and the mouse sorts as it did. A column's hint and the sort arrows keep their places.
 *
 * A column that filters and sorts draws both in the grid (CU-17tkuw6ggcx): the label sorts, the funnel beside it opens
 * the filter. The card rows still draw its filter alone, and a date header is its one control in both.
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
  statusOptions = STATUS_OPTIONS,
  statusFilter,
}: {
  layout: Layout;
  sort?: DataTableSortState | null;
  onSortChange?: (columnId: string) => void;
  loading?: boolean;
  /** The Status funnel's options; none draws no funnel. */
  statusOptions?: typeof STATUS_OPTIONS;
  /** The Status filter already applied. */
  statusFilter?: string[];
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
      // Filters and sorts: both in the grid, the filter alone in the card rows.
      meta: { filter: { options: statusOptions }, sortable: true },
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
  const table = useDataTable<Invoice>({
    data: loading ? [] : INVOICES,
    columns,
    getRowId: invoice => invoice.id,
    initialState: statusFilter ? { columnFilters: [{ id: 'status', value: statusFilter }] } : undefined,
  });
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

  it('draws no sort button for a column that does not sort, or whose header is a date menu', () => {
    render(<Table layout={layout} />);
    // Amount and Due date in both; Status, which also filters, in the grid only.
    expect(sortButtons()).toHaveLength(layout === 'grid' ? 3 : 2);
    expect(screen.queryByRole('button', { name: /^Invoice/ })).toBeNull();
    expect(sortButtons().some(button => button.textContent?.startsWith('Created'))).toBe(false);
  });
});

describe('DataTable grid header: a column that filters and sorts', () => {
  const statusSort = () => screen.getByRole('button', { name: /^Status, / });
  const statusFunnel = () => screen.getByRole('button', { name: 'Filter by Status' });

  it('draws the label as the sort button and the funnel as a button of its own after the arrows', () => {
    const { container } = render(<Table layout="grid" sort={{ id: 'status', desc: true }} />);
    const sort = statusSort();
    const funnel = statusFunnel();
    expect(sort).toHaveAccessibleName('Status, sorted descending');
    expect(sort).not.toContainElement(funnel);
    expect(funnel).not.toHaveTextContent('Status');
    expect(sort.compareDocumentPosition(funnel) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // The arrows (no role to query them by; accent while sorted) come between the label and the funnel.
    const markup = container.innerHTML;
    const labelAt = markup.indexOf('>Status<');
    const arrowsAt = markup.indexOf(`${ARROWS_SIZE_CLASS} shrink-0 text-ods-accent`, labelAt);
    expect(labelAt).toBeGreaterThan(-1);
    expect(arrowsAt).toBeGreaterThan(labelAt);
    expect(arrowsAt).toBeLessThan(markup.indexOf('aria-label="Filter by Status"', labelAt));
  });

  it('sorts once from the label, and not from the funnel or anything in its panel', () => {
    const onSortChange = vi.fn();
    render(<Table layout="grid" onSortChange={onSortChange} />);
    fireEvent.click(statusSort());
    expect(onSortChange).toHaveBeenCalledTimes(1);
    expect(onSortChange).toHaveBeenCalledWith('status');

    onSortChange.mockClear();
    fireEvent.click(statusFunnel());
    // The panel is open (a portal: its clicks bubble through the header cell in React).
    const option = screen.getByText('Paid');
    fireEvent.click(option);
    fireEvent.click(screen.getByRole('button', { name: /apply/i }));
    expect(onSortChange).not.toHaveBeenCalled();
  });

  it('turns the label primary while either control is applied', () => {
    const label = () => within(statusSort()).getByText('Status');
    const { rerender, unmount } = render(<Table layout="grid" />);
    expect(label()).toHaveClass('text-ods-text-secondary');
    expect(statusFunnel().innerHTML).not.toContain('text-ods-accent');
    rerender(<Table layout="grid" sort={{ id: 'status', desc: false }} />);
    expect(label()).toHaveClass('text-ods-text-primary');
    unmount();
    render(<Table layout="grid" statusFilter={['paid']} />);
    expect(label()).toHaveClass('text-ods-text-primary');
    expect(statusFunnel().innerHTML).toContain('text-ods-accent');
  });

  it('keeps the sort when the filter has nothing to offer, and draws no funnel', () => {
    const onSortChange = vi.fn();
    render(<Table layout="grid" statusOptions={[]} onSortChange={onSortChange} />);
    expect(screen.queryByRole('button', { name: 'Filter by Status' })).toBeNull();
    fireEvent.click(statusSort());
    expect(onSortChange).toHaveBeenCalledWith('status');
  });

  it('draws the filter alone in the card rows', () => {
    render(<Table layout="cards" />);
    expect(screen.queryByRole('button', { name: /^Status, / })).toBeNull();
    expect(statusFunnel()).toHaveTextContent('Status');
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
