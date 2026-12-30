import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { BoardColumnHeader } from '../components/features/board/board-column-header';
import type { BoardColumnDef } from '../components/features/board/types';
import { LoadingWhen } from '../components/ui/loading-scope';

const LANE: BoardColumnDef = { id: 'ACTIVE', label: 'Active', color: '#5ea62e', tickets: [] };
const TICKETS = ['a1', 'a2'].map(id => ({ id, title: `Ticket ${id}`, ticketNumber: `#${id}`, status: 'ACTIVE' }));

/** The header's count as drawn: its digits, or `bar` for a count still being read. */
function countIn(header: ParentNode): string {
  const digits = (header.textContent ?? '').replace(/\D/g, '');
  return header.querySelector('[aria-hidden="true"].text-h5') ? `bar${digits}` : digits;
}

function countOf(column: BoardColumnDef, collapsed: boolean): string {
  const { container, unmount } = render(<BoardColumnHeader column={column} collapsed={collapsed} />);
  const count = countIn(container);
  unmount();
  return count;
}

describe.each([
  ['open', false],
  ['collapsed', true],
])('the ticket count of a lane drawn %s', (_state, collapsed) => {
  it('is a bar while the lane is read, with no total or with the 0 a host seeds it with', () => {
    expect(countOf({ ...LANE, isLoading: true }, collapsed)).toBe('bar');
    expect(countOf({ ...LANE, isLoading: true, total: 0 }, collapsed)).toBe('bar');
  });

  it('is a bar in a page’s loading form, whose lane does not say it loads', () => {
    const { container } = render(
      <LoadingWhen loading>
        <BoardColumnHeader column={LANE} collapsed={collapsed} />
      </LoadingWhen>,
    );
    expect(countIn(container)).toBe('bar');
  });

  it('keeps a total known before the lane answers', () => {
    expect(countOf({ ...LANE, isLoading: true, total: 12 }, collapsed)).toBe('12');
  });

  it('is the total, the tickets drawn without one, and 0 in an empty lane', () => {
    expect(countOf({ ...LANE, tickets: TICKETS, total: 25 }, collapsed)).toBe('25');
    expect(countOf({ ...LANE, tickets: TICKETS }, collapsed)).toBe('2');
    expect(countOf({ ...LANE, total: 0 }, collapsed)).toBe('0');
  });
});
