/* oxlint-disable testing-library/no-node-access -- The same contract for the Logs card's rows on a phone: Log ID's
 * floor and the status column's width are classes on the row's role-less cell boxes, and the tag's ellipsis on the
 * tag's own box around its label. */
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { LOG_COLUMN_WIDTHS } from '../components/features/logs';
import { WithDemoCast } from '../components/product-demo/__fixtures__/demo-cast';
import LogsScreen from '../components/product-demo/screens/logs';

/**
 * CU-17tkuw6efbw: the product page's Logs card laid each log out in the product's 200px Log ID and 120px status
 * columns. On a phone's card both shrink, and the status column lost the most: at a 320px window it kept 43px for the
 * 70px WARNING tag ("WARN"). jsdom lays nothing out, so this reads the row's flex constraints from the classes that
 * apply below the `sm` window step (the unprefixed ones) and checks what they leave at a phone's card rows.
 */

/**
 * The card row's width for its cells at a 320px window on flamingo.run (measured 2026-12-11): the card's frame is
 * 198px, the Logs page pads it 16px a side and the row insets its cells 16px a side.
 */
const ROW_AT_320 = 132;
/** The same at a 375px window (a 245px frame). */
const ROW_AT_375 = 179;
/** The row's gap between two cells (`ROW_SHELL_CLASSES`, `--spacing-system-mf`). */
const CELL_GAP = 16;
/** The widest status tag on the card at a phone's type (measured): "WARNING", its 54px label and 8px padding a side. */
const WIDEST_TAG = 70;
/** Enough of the log's date to read its start ("10/6…", measured): the least the Log ID cell keeps. */
const LOG_ID_MIN_WIDTH = 40;

const REM = 16;

/** The classes that apply below the `sm` window step: the unprefixed ones. */
const phoneClasses = (element: Element) => [...element.classList].filter(name => !name.includes(':'));

function toPx(value: string, unit: string): number {
  return Number.parseFloat(value) * (unit === 'rem' ? REM : 1);
}

/** A cell's stated `min-width` and `width` below the `sm` step; `null` width when its content sizes it. */
function phoneCell(cell: Element): { floor: number; width: number | null } {
  const result: { floor: number; width: number | null } = { floor: 0, width: null };
  for (const name of phoneClasses(cell)) {
    const floor = /^min-w-\[(\d+(?:\.\d+)?)(px|rem)\]$/.exec(name);
    if (floor) result.floor = toPx(floor[1], floor[2]);
    const width = /^w-\[(\d+(?:\.\d+)?)(px|rem)\]$/.exec(name);
    if (width) result.width = toPx(width[1], width[2]);
  }
  return result;
}

/**
 * The Log ID cell and the status cell of the card row that holds the first WARNING log. The status cell is the
 * column box around the tag; Log ID is the row's first cell (the hidden columns stay in the markup, hidden by class).
 */
function warningRowCells(): { logId: Element; status: Element } {
  const status = screen.getAllByText('WARNING')[0].closest('.flex-col.overflow-hidden');
  const logId = status?.parentElement?.firstElementChild;
  if (!status || !logId || logId === status) throw new Error('no card row holds a WARNING log');
  return { logId, status };
}

/** What a card row of `row` px leaves the Log ID cell beside the widest tag. */
const logIdRoom = (row: number) => row - CELL_GAP - WIDEST_TAG;

describe('a Logs card row on a phone', () => {
  it('keeps the whole status tag beside the Log ID at a 320px and a 375px window', () => {
    render(<LogsScreen compact />, { wrapper: WithDemoCast });
    const { logId, status } = warningRowCells();

    // The status column is its tag's own width, never the product's 120px; Log ID takes the rest.
    expect(phoneCell(status).width).toBeNull();
    expect(phoneCell(logId).width).toBeNull();
    expect(logId).toHaveClass('flex-1');
    // Log ID's floor fits beside the widest tag at both widths, so the tag is whole.
    expect(phoneCell(logId).floor).toBeGreaterThanOrEqual(LOG_ID_MIN_WIDTH);
    expect(phoneCell(logId).floor).toBeLessThanOrEqual(logIdRoom(ROW_AT_320));
    expect(phoneCell(logId).floor).toBeLessThanOrEqual(logIdRoom(ROW_AT_375));
  });

  it("restores the product's widths from the sm step, so a tablet's card is as it was", () => {
    render(<LogsScreen compact />, { wrapper: WithDemoCast });
    const { logId, status } = warningRowCells();

    expect(status).toHaveClass('sm:w-[120px]');
    expect(logId).toHaveClass('sm:w-[200px]', 'sm:flex-initial');
  });

  it('cuts the status tag by its own ellipsis below the floor, never by the row edge', () => {
    render(<LogsScreen compact />, { wrapper: WithDemoCast });
    const tag = screen.getAllByText('WARNING')[0].closest('.inline-flex');

    expect(tag).not.toBeNull();
    expect(tag).toHaveClass('max-w-full');
  });
});

describe("the product's Logs table", () => {
  it('keeps its 200px Log ID and 120px status columns', () => {
    expect(LOG_COLUMN_WIDTHS.logId).toBe('w-[200px]');
    expect(LOG_COLUMN_WIDTHS.status).toBe('w-[120px]');
  });

  it("leaves the grid's status tag as it was", () => {
    render(<LogsScreen />, { wrapper: WithDemoCast });
    const tags = screen.getAllByText('WARNING').map(label => label.closest('.inline-flex'));

    expect(tags.length).toBeGreaterThan(0);
    expect(tags.some(tag => tag?.classList.contains('max-w-full'))).toBe(false);
  });
});
