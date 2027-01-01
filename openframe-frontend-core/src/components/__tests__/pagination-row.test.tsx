/* oxlint-disable testing-library/no-node-access -- The pager's row loading and loaded: the contract is each cell's
 * classes (the widths it is shown at) on the same cells, and the loading row is aria-hidden and inert. */
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Pagination, narrowPaginationSlots, paginationSlots } from '../pagination';

describe('the row of controls', () => {
  /** What fits a 320px phone less its two 16px margins. */
  const NARROW_ROOM = 288;
  const width = (slots: number[], ellipsis: number) =>
    2 * 40 + slots.reduce((sum, slot) => sum + (slot < 0 ? ellipsis : 40), 0) + 8 * (slots.length + 1);

  it('fits a 320px phone on every page of every list, with the first, the current and the last page', () => {
    for (let total = 1; total <= 40; total++) {
      for (let page = 1; page <= total; page++) {
        const narrow = narrowPaginationSlots(page, total);
        expect(width(narrow, 20)).toBeLessThanOrEqual(NARROW_ROOM);
        expect(narrow).toEqual(expect.arrayContaining([1, page, total]));
        // The narrow row's numbers are all in the full one, so one row of links serves both.
        expect(paginationSlots(page, total)).toEqual(expect.arrayContaining(narrow.filter(slot => slot > 0)));
        // The full row, drawn from the content's tablet step up, never grows past nine controls.
        expect(width(paginationSlots(page, total), 40)).toBeLessThanOrEqual(424);
      }
    }
  });

  it('draws each page once, in order, whatever the width', () => {
    render(<Pagination currentPage={3} totalPages={9} onPageChange={() => {}} />);
    const names = screen.getAllByRole('listitem').map(item => item.textContent);
    expect(names).toEqual(['', '1', 'More pages', '2', '3', '4', 'More pages', '9', 'Next page']);
  });

  it('is the same row while it is read: as many controls, shown at the same widths', () => {
    const shapeOf = (root: HTMLElement) =>
      [...root.querySelectorAll('li')].map(item => [item.className, item.textContent?.includes('More pages')]);
    const { container, rerender } = render(<Pagination currentPage={5} totalPages={9} onPageChange={() => {}} />);
    const loaded = shapeOf(container);
    rerender(<Pagination loading currentPage={5} totalPages={9} onPageChange={() => {}} />);
    expect(screen.queryByRole('navigation')).toBeNull();
    expect(shapeOf(container)).toEqual(loaded);
  });
});
