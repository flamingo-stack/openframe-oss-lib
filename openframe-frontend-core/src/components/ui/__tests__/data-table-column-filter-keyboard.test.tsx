/**
 * The column filter's trigger is a real button in both table layouts, so Tab reaches it and Enter or Space opens it
 * (CU-17tkuw69x1n). With nothing to choose from it stays the plain header label: no control, no tab stop.
 */

import type { Column } from '@tanstack/react-table';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { DataTableColumnFilter } from '../data-table/data-table-column-filter';

function column() {
  return { id: 'status', getFilterValue: () => undefined, setFilterValue: vi.fn() } as unknown as Column<
    unknown,
    unknown
  >;
}

const OPTIONS = [
  { id: 'PAID', label: 'Paid', value: 'PAID' },
  { id: 'OPEN', label: 'Open', value: 'OPEN' },
];

describe.each(['grid', 'cards'] as const)('DataTableColumnFilter trigger, %s layout', variant => {
  it('is a button that opens the filter and takes focus back when it closes', () => {
    render(<DataTableColumnFilter variant={variant} column={column()} label="Status" options={OPTIONS} />);
    const trigger = screen.getByRole('button', { name: 'Filter by Status' });
    expect(trigger.tagName).toBe('BUTTON');
    expect(trigger).toHaveAttribute('type', 'button');
    expect(trigger).toHaveAttribute('aria-expanded', 'false');

    fireEvent.click(trigger);
    expect(screen.getByRole('dialog', { name: 'Status' })).toBeInTheDocument();
    expect(trigger).toHaveAttribute('aria-expanded', 'true');

    fireEvent.keyDown(screen.getByRole('button', { name: /Paid/ }), { key: 'Escape' });
    expect(trigger).toHaveFocus();
  });

  it('names its dialog by the filter title', () => {
    render(
      <DataTableColumnFilter variant={variant} column={column()} label="Device" title="Management" options={OPTIONS} />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Filter by Management' }));
    expect(screen.getByRole('dialog', { name: 'Management' })).toBeInTheDocument();
  });

  it('is no control when there is nothing to choose from', () => {
    render(<DataTableColumnFilter variant={variant} column={column()} label="Status" options={[]} />);
    expect(screen.queryByRole('button')).toBeNull();
    expect(screen.getByText('Status')).toBeInTheDocument();
  });
});
