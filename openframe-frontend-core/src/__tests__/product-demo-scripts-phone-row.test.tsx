/* oxlint-disable testing-library/no-node-access -- The same contract for the Scripts card's run rows on a phone: the
 * device floor and the status column's width are classes on the row's role-less cell boxes, and the tag's ellipsis
 * on the box around its label. */
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { EXECUTIONS_TABLE_COLUMNS } from '../components/features/scripts';
import { DEMO_CAST, WithDemoCast } from '../components/product-demo/__fixtures__/demo-cast';
import { resolveProductDemoCast } from '../components/product-demo/cast';
import { buildScriptsFixture } from '../components/product-demo/fixtures/scripts';
import ScriptsScreen from '../components/product-demo/screens/scripts';

/**
 * CU-17tkuw6dd2d: the product page's Scripts card laid each run out as the device (`flex-1`, a zero basis) beside the
 * product's 120px status column. On a phone's card the row has about 200px, so the device kept 32px: its 24px icon,
 * a 4px gap and 4px of name. jsdom lays nothing out, so this reads the row's flex constraints from the classes that
 * apply below the `sm` window step (the unprefixed ones) and checks what they leave the device at a phone's card rows.
 */

/** What a card row takes from its width before its cells: its inset (`--spacing-system-mf`, 16px a side). */
const ROW_INSET = 2 * 16;
/** The row's gap between two cells (`ROW_SHELL_CLASSES`, `--spacing-system-mf`). */
const CELL_GAP = 16;
/**
 * The card row at a 375px window on the product page: the carousel's card is 86% of the page's width less its 24px
 * padding a side, and the card's frame and screen take 54px of it.
 */
const PAGE_CARD_ROW = 227;
/** The Storybook story's card row at a 375px window: the story pads the carousel 40px a side, so its row is narrower. */
const STORY_CARD_ROW = 200;
/** The widest status tag the card draws, measured at a phone's type: "Completed", its label and padding. */
const WIDEST_TAG = 89;
/** The device's 24px icon, its 4px gap and about four characters of the name: the least a device cell keeps. */
const DEVICE_MIN_WIDTH = 24 + 4 + 40;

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

const FIXTURE = buildScriptsFixture(resolveProductDemoCast('scripts', DEMO_CAST));
const FIRST_RUN = FIXTURE.executions[0];

/** The device cell and the status cell of the card row that holds the first run's device. */
function firstRowCells(): { device: Element; status: Element } {
  const name = screen.getAllByText(FIRST_RUN.machineName)[0];
  const row = [...document.querySelectorAll('.flex')].find(
    element => element.children.length === 2 && element.firstElementChild?.contains(name),
  );
  if (!row?.firstElementChild || !row.lastElementChild) throw new Error('no card row holds the first run');
  return { device: row.firstElementChild, status: row.lastElementChild };
}

/** What a card row of `row` px leaves the device beside the widest tag. */
const deviceRoom = (row: number) => row - ROW_INSET - CELL_GAP - WIDEST_TAG;

describe('a Scripts card row on a phone', () => {
  it("keeps room for the device beside the whole status tag on the product page's card", () => {
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });
    const { device, status } = firstRowCells();

    // The status column is its tag's own width, never the product's 120px.
    expect(phoneCell(status).width).toBeNull();
    expect(phoneCell(device).floor).toBeGreaterThanOrEqual(DEVICE_MIN_WIDTH);
    // The device's floor fits beside the widest tag, so the tag is whole and nothing is pushed past the row's edge.
    expect(phoneCell(device).floor).toBeLessThanOrEqual(deviceRoom(PAGE_CARD_ROW));
  });

  it('keeps the device its floor in a narrower row, where the tag gives way', () => {
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });
    const { device } = firstRowCells();

    // The story's row is too narrow for the floor beside a whole "Completed": the floor holds, the tag is cut.
    expect(deviceRoom(STORY_CARD_ROW)).toBeLessThan(phoneCell(device).floor);
    expect(phoneCell(device).floor).toBeGreaterThanOrEqual(DEVICE_MIN_WIDTH);
  });

  it("restores the product's 120px status column from the sm step, so a tablet's card is as it was", () => {
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });

    expect(firstRowCells().status).toHaveClass('sm:w-[120px]');
  });

  it('cuts the status tag by its own ellipsis below the floor, never by the row edge', () => {
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });
    const tag = screen.getAllByText('Running')[0].closest('.inline-flex');

    expect(tag).not.toBeNull();
    expect(tag).toHaveClass('max-w-full');
  });

  it("stacks a failed run's reason under its tag below the sm step, so the column is not tag and reason side by side", () => {
    // QA, 2026-12-14: #3402 put the reason beside the tag in one wrapping line. A content-sized column then claimed
    // the tag, the gap and "Timed out" side by side (about 107px), wrapped the reason under the tag anyway, and left
    // "SAM-T14" its 72px floor ("SAM…"). jsdom answers no `:has()`, so this checks the classes and the cell they reach.
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });
    const reason = screen.getByText('Timed out');
    const status = [...document.querySelectorAll('.flex')].find(
      element => element.children.length === 2 && element.lastElementChild?.contains(reason),
    )?.lastElementChild;

    expect(status).toBeDefined();
    // The selector's target: the cell that holds the reason as its own child.
    expect(reason).toHaveAttribute('data-part', 'reason');
    expect(reason.parentElement?.tagName).toBe('DIV');
    expect(status).toContainElement(reason.parentElement);
    expect(status).toHaveClass(
      '[&_div:has(>[data-part=reason])]:flex-col',
      '[&_div:has(>[data-part=reason])]:items-start',
    );
    // From the sm step the 120px column holds the product's layout again: the reason beside the tag when it fits.
    expect(status).toHaveClass(
      'sm:[&_div:has(>[data-part=reason])]:flex-row',
      'sm:[&_div:has(>[data-part=reason])]:items-center',
    );
  });

  it('keeps the customer under the device on all four runs', () => {
    render(<ScriptsScreen compact />, { wrapper: WithDemoCast });
    const runs = FIXTURE.executions.slice(0, 4);

    expect(runs.map(run => screen.getAllByText(run.machineName).length > 0)).toEqual([true, true, true, true]);
    expect(runs.map(run => screen.getAllByText(run.organization ?? '').length > 0)).toEqual([true, true, true, true]);
  });
});

describe("the product's Execution History", () => {
  it('keeps its 120px status column', () => {
    const status = EXECUTIONS_TABLE_COLUMNS.find(column => column.id === 'status');

    expect(status?.width).toBe('w-[120px]');
  });
});
