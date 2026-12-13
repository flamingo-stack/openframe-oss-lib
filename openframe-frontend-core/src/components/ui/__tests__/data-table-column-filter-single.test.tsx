/**
 * A column filter that holds one pick (`meta.filter.single`), in both table layouts: a server that answers for one
 * value gets one, and the open dropdown says so. A filter that does not set it takes several, as before.
 */

import { fireEvent, render, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { DataTable, type ColumnDef } from '../data-table';
import { useDataTable } from '../data-table/use-data-table';

interface Row {
  id: string;
  reason: string;
}

const ROWS: Row[] = [{ id: '1', reason: 'Spam' }];
const REASONS = [
  { id: 'SPAM', label: 'Spam', value: 'SPAM' },
  { id: 'UNKNOWN_SENDER', label: 'Unknown sender', value: 'UNKNOWN_SENDER' },
];
const CONNECTIVITY = {
  id: 'connectivity',
  title: 'Connectivity',
  options: [
    { id: 'ONLINE', label: 'Online', value: 'ONLINE' },
    { id: 'OFFLINE', label: 'Offline', value: 'OFFLINE' },
  ],
};

type ReasonFilter = NonNullable<NonNullable<ColumnDef<Row>['meta']>['filter']>;

/** A table whose REASON column filters by `filter`, with the applied value written out beside it. */
function Host({ layout, filter }: { layout: 'grid' | 'cards'; filter: ReasonFilter }) {
  const [columnFilters, setColumnFilters] = useState<{ id: string; value: unknown }[]>([]);
  const table = useDataTable<Row>({
    data: ROWS,
    columns: [{ id: 'reason', accessorKey: 'reason', header: 'Reason', enableSorting: false, meta: { filter } }],
    getRowId: row => row.id,
    state: { columnFilters },
    onColumnFiltersChange: setColumnFilters,
    manualFiltering: true,
  });
  return (
    <>
      <output>{JSON.stringify(columnFilters)}</output>
      <DataTable table={table} layout={layout}>
        <DataTable.Header />
        <DataTable.Body />
      </DataTable>
    </>
  );
}

const open = () => fireEvent.click(screen.getByRole('button', { name: 'Filter by Reason' }));
const panel = () => screen.getByRole('dialog', { name: 'Reason' });
const pick = (label: string) => fireEvent.click(within(panel()).getByRole('button', { name: label }));
const press = (name: string) => fireEvent.click(within(panel()).getByRole('button', { name }));
const applied = (): unknown => JSON.parse(screen.getByRole('status').textContent ?? '');

describe.each(['grid', 'cards'] as const)('DataTableColumnFilter with single, %s layout', layout => {
  it('replaces the pick with the next one and applies that one alone', () => {
    render(<Host layout={layout} filter={{ options: REASONS, single: true }} />);
    open();
    pick('Spam');
    pick('Unknown sender');
    press('Apply');
    expect(applied()).toEqual([{ id: 'reason', value: ['UNKNOWN_SENDER'] }]);
  });

  it('offers no Select All, and Reset takes the pick back', () => {
    render(<Host layout={layout} filter={{ options: REASONS, single: true }} />);
    open();
    expect(within(panel()).queryByText(/select all/i)).toBeNull();
    pick('Spam');
    press('Apply');
    expect(applied()).toEqual([{ id: 'reason', value: ['SPAM'] }]);

    open();
    press('Reset');
    expect(applied()).toEqual([]);
  });

  it('leaves the extra sections taking several', () => {
    render(<Host layout={layout} filter={{ options: REASONS, single: true, sections: [CONNECTIVITY] }} />);
    open();
    pick('Spam');
    pick('Unknown sender');
    pick('Online');
    pick('Offline');
    press('Apply');
    expect(applied()).toEqual([
      { id: 'reason', value: ['UNKNOWN_SENDER', 'connectivity:ONLINE', 'connectivity:OFFLINE'] },
    ]);
  });

  it('takes several, with Select All, without it', () => {
    render(<Host layout={layout} filter={{ options: REASONS }} />);
    open();
    expect(within(panel()).getByText(/select all/i)).toBeInTheDocument();
    pick('Spam');
    pick('Unknown sender');
    press('Apply');
    expect(applied()).toEqual([{ id: 'reason', value: ['SPAM', 'UNKNOWN_SENDER'] }]);
  });
});
