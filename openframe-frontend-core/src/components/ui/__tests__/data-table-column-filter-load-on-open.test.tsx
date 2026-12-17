/**
 * A column filter whose options are read when its dropdown opens (`meta.filter.loadOnOpen`, `loading`,
 * `onOpenChange`) and one with a search field over its options (`meta.filter.search`), in both table layouts. A filter
 * that sets none of them is covered as before by the other column filter tests.
 */

import type { Column } from '@tanstack/react-table';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { DataTable, type ColumnDef, type DataTableFilterOption } from '../data-table';
import { DataTableColumnFilter } from '../data-table/data-table-column-filter';
import { useDataTable } from '../data-table/use-data-table';

/** A column holding `value`, with its setter spied on. */
function columnWith(value: string[] | undefined = undefined) {
  const setFilterValue = vi.fn();
  const column = { id: 'action', getFilterValue: () => value, setFilterValue } as unknown as Column<unknown, unknown>;
  return { column, setFilterValue };
}

const ACTIONS: DataTableFilterOption[] = [
  { id: 'ticket.edited', label: 'Ticket edited', value: 'ticket.edited', count: 12 },
  { id: 'ticket.deleted', label: 'Ticket deleted', value: 'ticket.deleted', count: 3 },
  { id: 'user.login', label: 'User logged in', value: 'user.login', count: 1204 },
];

const trigger = () => screen.getByRole('button', { name: 'Filter by Action' });
const panel = () => screen.getByRole('dialog', { name: 'Action' });
/** The loading rows are aria-hidden bars: their polite status says they are there. */
const loadingStatus = () => screen.queryByText('Loading options');
/** The options the open dropdown lists, by label (in `ACTIONS` order, which is the order they are drawn in). */
const optionLabels = () =>
  ACTIONS.map(option => option.label).filter(label =>
    within(panel()).queryByRole('button', { name: new RegExp(`^${label}`) }),
  );

describe.each(['grid', 'cards'] as const)('DataTableColumnFilter with loadOnOpen, %s layout', variant => {
  it('draws a funnel that opens while it has no options yet', () => {
    render(
      <DataTableColumnFilter
        variant={variant}
        column={columnWith().column}
        label="Action"
        options={[]}
        panel={{ loadOnOpen: true }}
      />,
    );
    fireEvent.click(trigger());
    expect(panel()).toBeInTheDocument();
  });

  it('keeps the old empty rules without it: no funnel, and an inert one while pending', () => {
    const { unmount } = render(
      <DataTableColumnFilter variant={variant} column={columnWith().column} label="Action" options={[]} />,
    );
    expect(screen.queryByRole('button')).toBeNull();
    unmount();
    render(
      <DataTableColumnFilter variant={variant} column={columnWith().column} label="Action" options={[]} pending />,
    );
    expect(screen.queryByRole('button')).toBeNull();
    expect(screen.getByText('Action')).toBeInTheDocument();
  });

  it('tells the host once when the dropdown opens and once when it closes, however it closes', () => {
    const onOpenChange = vi.fn();
    render(
      <DataTableColumnFilter
        variant={variant}
        column={columnWith().column}
        label="Action"
        options={ACTIONS}
        panel={{ loadOnOpen: true, onOpenChange }}
      />,
    );
    fireEvent.click(trigger());
    expect(onOpenChange.mock.calls).toEqual([[true]]);
    fireEvent.keyDown(panel(), { key: 'Escape' });
    expect(onOpenChange.mock.calls).toEqual([[true], [false]]);

    fireEvent.click(trigger());
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
    expect(onOpenChange.mock.calls).toEqual([[true], [false], [true], [false]]);

    fireEvent.click(trigger());
    fireEvent.click(trigger());
    expect(onOpenChange.mock.calls).toEqual([[true], [false], [true], [false], [true], [false]]);
  });

  it('tells the host once per change while it passes a new callback every render', () => {
    const calls: boolean[] = [];
    function Host() {
      const [renders, setRenders] = useState(0);
      return (
        <>
          <button type="button" onClick={() => setRenders(renders + 1)}>
            Render again
          </button>
          <DataTableColumnFilter
            variant={variant}
            column={columnWith().column}
            label="Action"
            options={ACTIONS}
            panel={{ loadOnOpen: true, onOpenChange: open => calls.push(open) }}
          />
        </>
      );
    }
    render(<Host />);
    fireEvent.click(trigger());
    fireEvent.click(screen.getByRole('button', { name: 'Render again' }));
    fireEvent.click(screen.getByRole('button', { name: 'Render again' }));
    expect(calls).toEqual([true]);
  });

  it('tells the host the dropdown closed when it goes away open', () => {
    const onOpenChange = vi.fn();
    const { unmount } = render(
      <DataTableColumnFilter
        variant={variant}
        column={columnWith().column}
        label="Action"
        options={ACTIONS}
        panel={{ onOpenChange }}
      />,
    );
    fireEvent.click(trigger());
    unmount();
    expect(onOpenChange.mock.calls).toEqual([[true], [false]]);
  });

  it('draws loading rows while the options are read, then the options with their counts', () => {
    function Host() {
      const [loading, setLoading] = useState(false);
      const [options, setOptions] = useState<DataTableFilterOption[]>([]);
      return (
        <>
          <button
            type="button"
            onClick={() => {
              setOptions(ACTIONS);
              setLoading(false);
            }}
          >
            Answer
          </button>
          <DataTableColumnFilter
            variant={variant}
            column={columnWith().column}
            label="Action"
            options={options}
            panel={{ loadOnOpen: true, loading, onOpenChange: open => open && setLoading(true) }}
          />
        </>
      );
    }
    render(<Host />);
    fireEvent.click(trigger());
    // The host set `loading` from the open callback: the opened dropdown already shows the loading rows.
    expect(loadingStatus()).toBeInTheDocument();
    expect(optionLabels()).toEqual([]);
    expect(within(panel()).queryByRole('button', { name: 'Select All' })).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Answer' }));
    expect(loadingStatus()).toBeNull();
    expect(optionLabels()).toEqual(['Ticket edited', 'Ticket deleted', 'User logged in']);
    expect(within(panel()).getByText('1,204')).toBeInTheDocument();
    expect(within(panel()).getByRole('button', { name: 'Select All' })).toBeInTheDocument();
  });

  it('says there are no options when the read brought none', () => {
    render(
      <DataTableColumnFilter
        variant={variant}
        column={columnWith().column}
        label="Action"
        options={[]}
        panel={{ loadOnOpen: true }}
      />,
    );
    fireEvent.click(trigger());
    expect(within(panel()).getByText('No options')).toBeInTheDocument();
    // Nothing to land on: the panel holds focus, not Reset or Apply.
    expect(panel()).toHaveFocus();
  });

  it('applies a pick made from options that arrived while it was open', () => {
    const { column, setFilterValue } = columnWith();
    const { rerender } = render(
      <DataTableColumnFilter
        variant={variant}
        column={column}
        label="Action"
        options={[]}
        panel={{ loadOnOpen: true, loading: true }}
      />,
    );
    fireEvent.click(trigger());
    rerender(
      <DataTableColumnFilter
        variant={variant}
        column={column}
        label="Action"
        options={ACTIONS}
        panel={{ loadOnOpen: true }}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: /Ticket deleted/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
    expect(setFilterValue).toHaveBeenLastCalledWith(['ticket.deleted']);
  });
});

describe.each(['grid', 'cards'] as const)('DataTableColumnFilter with search, %s layout', variant => {
  function renderSearch(value: string[] | undefined = undefined) {
    const { column, setFilterValue } = columnWith(value);
    render(
      <DataTableColumnFilter
        variant={variant}
        column={column}
        label="Action"
        options={ACTIONS}
        panel={{ search: { placeholder: 'Search actions' } }}
      />,
    );
    fireEvent.click(trigger());
    return { setFilterValue, field: () => screen.getByRole('textbox', { name: 'Search actions' }) };
  }

  it('draws the search field above the options and focuses it on open', () => {
    const { field } = renderSearch();
    expect(field()).toHaveAttribute('placeholder', 'Search actions');
    expect(field()).toHaveFocus();
    const order = field().compareDocumentPosition(screen.getByRole('button', { name: /Ticket edited/ }));
    expect(order & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('shows the options whose label words start with every query word', () => {
    const { field } = renderSearch();
    fireEvent.change(field(), { target: { value: 'edi' } });
    expect(optionLabels()).toEqual(['Ticket edited']);
    fireEvent.change(field(), { target: { value: 'tic ed' } });
    expect(optionLabels()).toEqual(['Ticket edited']);
    fireEvent.change(field(), { target: { value: 'TICKET' } });
    expect(optionLabels()).toEqual(['Ticket edited', 'Ticket deleted']);
  });

  it('says No matches when nothing answers, and keeps a ticked option in sight', () => {
    const { field } = renderSearch(['user.login']);
    fireEvent.change(field(), { target: { value: 'dited' } });
    expect(within(panel()).getByText('No matches')).toBeInTheDocument();
    expect(optionLabels()).toEqual(['User logged in']);
  });

  it('drops the query when the dropdown closes', () => {
    const { field } = renderSearch();
    fireEvent.change(field(), { target: { value: 'edi' } });
    fireEvent.keyDown(panel(), { key: 'Escape' });
    fireEvent.click(trigger());
    expect(field()).toHaveValue('');
    expect(optionLabels()).toEqual(['Ticket edited', 'Ticket deleted', 'User logged in']);
  });

  it('selects all of what the search shows, and leaves the other picks alone', () => {
    const { field, setFilterValue } = renderSearch(['user.login']);
    fireEvent.change(field(), { target: { value: 'tic' } });
    fireEvent.click(within(panel()).getByRole('button', { name: 'Select All' }));
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
    expect(setFilterValue).toHaveBeenLastCalledWith(['user.login', 'ticket.edited', 'ticket.deleted']);
  });
});

interface Row {
  id: string;
  action: string;
}

describe.each(['grid', 'cards'] as const)('meta.filter loadOnOpen and search in the %s header', layout => {
  it('reaches the header’s dropdown: the open callback, the loading rows, the search field', () => {
    const onOpenChange = vi.fn();
    const columns: ColumnDef<Row>[] = [
      {
        id: 'action',
        accessorKey: 'action',
        header: 'Action',
        meta: {
          filter: {
            options: [],
            loadOnOpen: true,
            loading: true,
            onOpenChange,
            search: { placeholder: 'Search actions' },
          },
        },
      },
    ];
    function Table() {
      const table = useDataTable<Row>({
        data: [{ id: 'a', action: 'Ticket edited' }],
        columns,
        getRowId: row => row.id,
      });
      return (
        <DataTable table={table} layout={layout}>
          <DataTable.Header />
          <DataTable.Body<Row> />
        </DataTable>
      );
    }
    render(<Table />);
    fireEvent.click(trigger());
    expect(onOpenChange.mock.calls).toEqual([[true]]);
    expect(loadingStatus()).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Search actions' })).toBeInTheDocument();
    fireEvent.keyDown(panel(), { key: 'Escape' });
    expect(onOpenChange.mock.calls).toEqual([[true], [false]]);
  });
});
