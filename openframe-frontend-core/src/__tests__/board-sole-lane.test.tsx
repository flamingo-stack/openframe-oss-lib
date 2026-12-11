import { render } from '@testing-library/react';
import { renderToString } from 'react-dom/server';
import { afterEach, describe, expect, it } from 'vitest';
import { Board } from '../components/features/board/board';
import type { BoardColumnDef } from '../components/features/board/types';

/**
 * A board of one lane draws it at the board's width, on every board: a lane's 400px is room for its neighbours, and the
 * touch board's peek gutter shows the next lane, so with no neighbour both are blank space beside a narrowed lane
 * (the OpenFrame page's Help desk card, CU-17tkuw6dd03). A board of several lanes keeps them as they are.
 */

// The board picks its kind from this query: `true` the drag board, `false` the touch board.
function answerMediaQueries(matches: boolean) {
  const original = window.matchMedia;
  window.matchMedia = (query: string): MediaQueryList => ({
    matches,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  });
  return () => {
    window.matchMedia = original;
  };
}

// jsdom has no ResizeObserver; the drag board's custom scrollbar measures with one.
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
window.ResizeObserver = window.ResizeObserver ?? ResizeObserverStub;

const ticket = (id: string) => ({ id, title: `Ticket ${id}`, ticketNumber: `#${id}`, status: 'ACTIVE' });

const ACTIVE: BoardColumnDef = { id: 'ACTIVE', label: 'Active', color: '#5ea62e', tickets: ['a1', 'a2'].map(ticket) };
const RESOLVED: BoardColumnDef = { id: 'RESOLVED', label: 'Resolved', color: '#888888', tickets: [] };

const LANE_WIDTH = 'w-[400px]';
const PEEK_WIDTH = 'w-[min(400px,calc(100%_-_2*var(--spacing-system-mf)))]';

/** The lanes' class lists: the lane's root is the element that animates its width. */
function laneClasses(root: ParentNode): string[][] {
  return [...root.querySelectorAll('[class*="transition-[width]"]')].map(lane => [...lane.classList]);
}

let restore: (() => void) | null = null;
afterEach(() => {
  restore?.();
  restore = null;
});

describe('Board with one lane', () => {
  it.each([
    ['drag', true],
    ['touch', false],
  ])('the %s board draws it at the board width', (_kind, matches) => {
    restore = answerMediaQueries(matches);
    const { container } = render(<Board columns={[ACTIVE]} onChange={() => {}} />);
    const [lane, ...rest] = laneClasses(container);

    expect(rest).toHaveLength(0);
    expect(lane).toContain('w-full');
    expect(lane).not.toContain(LANE_WIDTH);
    expect(lane).not.toContain(PEEK_WIDTH);
  });

  it.each([
    ['drag', true],
    ['touch', false],
  ])('the %s board keeps it a strip while it is folded', (_kind, matches) => {
    restore = answerMediaQueries(matches);
    const { container } = render(<Board columns={[ACTIVE]} onChange={() => {}} initialCollapsed={{ ACTIVE: true }} />);
    const [lane] = laneClasses(container);

    expect(lane).toContain('w-14');
    expect(lane).not.toContain('w-full');
  });

  it("the board before hydration (the server's HTML) draws it at the board width too", () => {
    const html = renderToString(<Board columns={[ACTIVE]} onChange={() => {}} />);
    const [lane] = laneClasses(new DOMParser().parseFromString(html, 'text/html').body);

    expect(lane).toContain('w-full');
    expect(lane).not.toContain(LANE_WIDTH);
  });
});

describe('Board with several lanes', () => {
  it.each([
    ['drag', true, LANE_WIDTH],
    ['touch', false, PEEK_WIDTH],
  ])('the %s board keeps each lane at its own width', (_kind, matches, width) => {
    restore = answerMediaQueries(matches);
    const { container } = render(<Board columns={[ACTIVE, RESOLVED]} onChange={() => {}} />);
    const lanes = laneClasses(container);

    expect(lanes).toHaveLength(2);
    for (const lane of lanes) {
      expect(lane).toContain(width);
      expect(lane).not.toContain('w-full');
    }
  });
});
