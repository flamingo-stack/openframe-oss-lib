/* oxlint-disable testing-library/no-node-access -- A markdown table on a phone: the contract is the two role-less
 * boxes around it (the frame that clips, the scroller that fades), which no `screen` query reaches, so the test
 * walks up from the table. */
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SimpleMarkdownRenderer } from '../markdown/simple-markdown-renderer';

const TABLE = ['| Tool | Runs in | Best for |', '|---|---|---|', '| Jira | Cloud | Teams |'].join('\n');

/** jsdom lays nothing out: a scroller of `client` px holding `content` px, as a phone gives a three-column table. */
function sizeBoxes(client: number, content: number) {
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(client);
  vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(content);
}

function boxAround(element: HTMLElement): HTMLElement {
  const box = element.parentElement;
  if (!box) throw new Error('the table has no box around it');
  return box;
}

function renderTable() {
  render(<SimpleMarkdownRenderer content={TABLE} />);
  const table = screen.getByRole('table');
  const scroller = boxAround(table);
  return { table, scroller, frame: boxAround(scroller) };
}

afterEach(() => vi.restoreAllMocks());

describe('markdown table on a phone', () => {
  it('sizes columns to their content and gives every cell a minimum width below md', () => {
    const { table } = renderTable();
    expect(table.className).toContain('table-auto');
    expect(table.className).not.toContain('table-fixed');
    const cells = [...screen.getAllByRole('columnheader'), ...screen.getAllByRole('cell')];
    expect(cells).toHaveLength(6);
    for (const cell of cells) {
      expect(cell.className).toContain('min-w-[140px]');
      expect(cell.className).toContain('md:min-w-0');
    }
  });

  it('scrolls inside a frame that clips the cells to its rounded corners', () => {
    const { scroller, frame } = renderTable();
    expect(scroller.className).toContain('overflow-x-auto');
    expect(frame.className).toContain('overflow-hidden');
    expect(frame.className).toContain('rounded-lg');
  });

  it('fades only the edge that hides more columns', () => {
    sizeBoxes(341, 420);
    const { scroller } = renderTable();
    expect(scroller.style.maskImage).toContain('calc(100% - 40px)');
    expect(scroller.style.maskImage).not.toContain('transparent 0');

    scroller.scrollLeft = 79;
    fireEvent.scroll(scroller);
    expect(scroller.style.maskImage).toContain('transparent 0');
    expect(scroller.style.maskImage).not.toContain('calc(100% - 40px)');
  });

  it('draws no fade when the table fits', () => {
    sizeBoxes(341, 341);
    expect(renderTable().scroller.style.maskImage).toBe('');
  });
});
