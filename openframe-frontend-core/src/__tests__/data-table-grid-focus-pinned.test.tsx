import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DataTable, type ColumnDef } from '../components/ui/data-table';
import { GRID_ROOT_CLASS, GRID_SCROLLER_CLASS } from '../components/ui/data-table/data-table-grid';
import { useDataTable } from '../components/ui/data-table/use-data-table';

/**
 * A focused control in a grid table is never left under a pinned column (CU-17tkuw6e46m, WCAG 2.2 2.4.11): every
 * horizontal scroller of the grid keeps the pinned blocks and their edge shades out of the area focus scrolls into,
 * and a keyboard resize brings its handle back into view after the column grows. jsdom has no layout, so the scroll
 * itself is checked in a browser; here, that the scrollers carry the padding and can read the pin widths.
 */

interface Invoice {
  id: string;
  invoice: string;
  amount: number;
}

const INVOICES: Invoice[] = [
  { id: 'a', invoice: 'INV-1', amount: 10 },
  { id: 'b', invoice: 'INV-2', amount: 20 },
];

function Table({ maxHeight }: { maxHeight?: number }) {
  const columns: ColumnDef<Invoice>[] = [
    { id: 'invoice', accessorKey: 'invoice', header: 'Invoice', size: 160 },
    { id: 'amount', accessorKey: 'amount', header: 'Amount', size: 160, meta: { sortable: true } },
  ];
  const table = useDataTable<Invoice>({ data: INVOICES, columns, getRowId: invoice => invoice.id });
  return (
    <DataTable table={table} layout="grid" settings={{}} maxHeight={maxHeight}>
      <DataTable.Header sort={null} onSortChange={vi.fn()} />
      <DataTable.Body<Invoice> />
    </DataTable>
  );
}

/** The grid's scrollers, all of them, and those under a given ancestor (by selector). */
function scrollers(container: HTMLElement, under = ''): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(`${under} [data-grid-scroller]`.trim()));
}

/** The pin width the grid's root states (`--dt-pin-r`), which the scrollers' padding reads. */
function rootPinRight(container: HTMLElement): string {
  return container.querySelector<HTMLElement>('[data-grid-root]')?.style.getPropertyValue('--dt-pin-r') ?? '';
}

/** The left and right edge shades: as wide as the root's `--dt-edge-shade`, the width the padding leaves for them. */
function sideShades(container: HTMLElement): HTMLElement[] {
  return Array.from(
    container.querySelectorAll<HTMLElement>('[data-grid-gradient="left"], [data-grid-gradient="right"]'),
  );
}

function expectPadded(scroller: HTMLElement) {
  expect(scroller).toHaveClass(...GRID_SCROLLER_CLASS.split(' '));
}

describe('grid table: focus is never left under a pinned column', () => {
  it('pads the header and body scrollers by the pins in page mode', () => {
    const { container } = render(<Table />);
    const found = scrollers(container);
    expect(found).toHaveLength(2);
    expect(scrollers(container, '[data-grid-header]')).toHaveLength(1);
    // The padding reads the pin widths, which the grid's root sets: every scroller sits under it.
    expect(scrollers(container, '[data-grid-root]')).toHaveLength(2);
    expect(rootPinRight(container)).not.toBe('');
    for (const scroller of found) expectPadded(scroller);
    expect(sideShades(container).length).toBeGreaterThan(0);
    for (const shade of sideShades(container)) expect(shade).toHaveClass('w-[var(--dt-edge-shade)]');
  });

  it('pads the one scroller of a fixed-height table', () => {
    const { container } = render(<Table maxHeight={300} />);
    const found = scrollers(container);
    expect(found).toHaveLength(1);
    expect(scrollers(container, '[data-grid-root]')).toHaveLength(1);
    expect(rootPinRight(container)).not.toBe('');
    for (const scroller of found) expectPadded(scroller);
  });

  it('leaves room for the edge shade beside each pin', () => {
    expect(GRID_SCROLLER_CLASS).toContain('var(--dt-pin-l)');
    expect(GRID_SCROLLER_CLASS).toContain('var(--dt-pin-r)');
    expect(GRID_SCROLLER_CLASS).toContain('var(--dt-edge-shade)');
    // One width for the shade and the padding beside the pins: the root states it, the gradient reads it.
    expect(GRID_ROOT_CLASS).toContain('[--dt-edge-shade:');
  });
});

describe('grid table: a keyboard resize keeps its handle in view', () => {
  const original = Element.prototype.scrollIntoView;
  let scrollIntoView: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    scrollIntoView = vi.fn();
    Element.prototype.scrollIntoView = scrollIntoView as unknown as typeof Element.prototype.scrollIntoView;
  });
  afterEach(() => {
    Element.prototype.scrollIntoView = original;
  });

  it.each(['ArrowRight', 'ArrowLeft'])('scrolls the handle into view after %s', async key => {
    render(<Table />);
    const handle = screen.getByRole('separator', { name: 'Resize Amount column' });
    handle.focus();
    fireEvent.keyDown(handle, { key });
    await waitFor(() => expect(scrollIntoView).toHaveBeenCalled());
    expect(scrollIntoView.mock.contexts[scrollIntoView.mock.contexts.length - 1]).toBe(handle);
    expect(scrollIntoView).toHaveBeenLastCalledWith({ block: 'nearest', inline: 'nearest' });
  });

  it('does not scroll on other keys', async () => {
    render(<Table />);
    const handle = screen.getByRole('separator', { name: 'Resize Amount column' });
    fireEvent.keyDown(handle, { key: 'Enter' });
    await new Promise(resolve => setTimeout(resolve, 50));
    expect(scrollIntoView).not.toHaveBeenCalled();
  });
});

describe('grid table: a control the keyboard focuses comes fully into view', () => {
  const originalScroll = Element.prototype.scrollIntoView;
  const originalMatches = Element.prototype.matches;
  let scrollIntoView: ReturnType<typeof vi.fn>;
  let focusVisible = true;

  beforeEach(() => {
    scrollIntoView = vi.fn();
    Element.prototype.scrollIntoView = scrollIntoView as unknown as typeof Element.prototype.scrollIntoView;
    // jsdom has no input modality: the test says whether a focus is the keyboard's (`:focus-visible`).
    const matches = function (this: Element, selector: string) {
      return selector === ':focus-visible' ? focusVisible : originalMatches.call(this, selector);
    };
    Element.prototype.matches = matches as typeof Element.prototype.matches;
  });
  afterEach(() => {
    Element.prototype.scrollIntoView = originalScroll;
    Element.prototype.matches = originalMatches;
  });

  it.each([undefined, 300])('scrolls a header control to the nearest edge (maxHeight %s)', maxHeight => {
    focusVisible = true;
    render(<Table maxHeight={maxHeight} />);
    const sort = screen.getByRole('button', { name: /^Amount, sort/ });
    act(() => sort.focus());
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest', inline: 'nearest' });
    expect(scrollIntoView.mock.contexts[scrollIntoView.mock.contexts.length - 1]).toBe(sort);
  });

  it('leaves the table where it is for a mouse focus', () => {
    focusVisible = false;
    render(<Table />);
    act(() => screen.getByRole('button', { name: /^Amount, sort/ }).focus());
    expect(scrollIntoView).not.toHaveBeenCalled();
  });
});

describe('grid table: no scrollIntoView (an environment without layout)', () => {
  const original = Element.prototype.scrollIntoView;
  const originalMatches = Element.prototype.matches;

  beforeEach(() => {
    // jsdom has none: hosts' tests focus controls inside a grid with it missing.
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    const matches = function (this: Element, selector: string) {
      return selector === ':focus-visible' ? true : originalMatches.call(this, selector);
    };
    Element.prototype.matches = matches as typeof Element.prototype.matches;
  });
  afterEach(() => {
    Element.prototype.scrollIntoView = original;
    Element.prototype.matches = originalMatches;
  });

  it('focuses a header control and resizes from the keyboard without throwing', async () => {
    const errors: unknown[] = [];
    const onError = (event: ErrorEvent) => errors.push(event.error);
    window.addEventListener('error', onError);
    render(<Table />);
    act(() => screen.getByRole('button', { name: /^Amount, sort/ }).focus());
    const handle = screen.getByRole('separator', { name: 'Resize Amount column' });
    act(() => handle.focus());
    fireEvent.keyDown(handle, { key: 'ArrowRight' });
    await new Promise(resolve => setTimeout(resolve, 50));
    window.removeEventListener('error', onError);
    expect(errors).toEqual([]);
  });
});
