/* oxlint-disable testing-library/no-node-access, testing-library/no-container -- The Devices screen draws the grid
 * and the phone rows and its frame's content area shows one: the contract is the `content-md:` classes on the box
 * around each form, inside the same inert picture, which jsdom does not apply and no `screen` query reaches. */
import { render } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { WithDemoCast } from '../components/product-demo/__fixtures__/demo-cast';
import DevicesScreen from '../components/product-demo/screens/devices';
import { DevicesScreenView } from '../components/product-demo/screens/devices-view';
import { ProductScreenFrame } from '../components/ui/product-screen-frame';

/**
 * The Devices screen a marketing page shows (the OpenFrame page's hero, the Device inventory card) draws the product's
 * grid table where the picture's layout is at least the content area's `md` step (720px: the scaled hero, the wide
 * panel), and the product's phone rows (device and status) under it (the carousel's cards, the hero on a phone), as
 * the product does (CU-17tkuw6af0q, CU-17tkuw6dd03). Both forms are in the page; the frame's content area picks one
 * with `content-md:`, so the first paint is right before anything is measured.
 */

const clientWidth = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'clientWidth');

/** jsdom lays nothing out: the frame measures `width`, everything else 0. */
function frameWidth(width: number) {
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', {
    configurable: true,
    get(this: HTMLElement) {
      return this.classList.contains('product-screen-frame') ? width : 0;
    },
  });
}

function Picture({ loading = false, compact = false }: { loading?: boolean; compact?: boolean }) {
  return (
    <ProductScreenFrame
      label="Devices"
      height={520}
      layouts={[
        {
          width: 1120,
          from: 480,
          children: loading ? (
            <DevicesScreenView compact={compact} loading />
          ) : (
            <WithDemoCast>
              <DevicesScreen compact={compact} />
            </WithDemoCast>
          ),
        },
      ]}
    />
  );
}

/** Whether `element` is there and an ancestor of it (inside `root`) carries every one of `classes`. */
function shownBy(element: Element | null, root: Element, classes: string[]): boolean {
  for (let node = element?.parentElement; node && node !== root; node = node.parentElement) {
    if (classes.every(name => node.classList.contains(name))) return true;
  }
  return false;
}

/** The two forms the picture draws: the grid table and the card rows outside it. */
function forms(container: HTMLElement) {
  const grid = container.querySelector('[data-grid-root]');
  const cardRows = [...container.querySelectorAll('[data-loading-item]')].filter(
    row => !row.closest('[data-grid-root]'),
  );
  return { grid, cardRows };
}

describe('the Devices product screen', () => {
  afterEach(() => {
    if (clientWidth) Object.defineProperty(HTMLElement.prototype, 'clientWidth', clientWidth);
  });

  describe.each([
    ['the hero', false],
    ['a carousel card (compact)', true],
  ])('in %s', (_where, compact) => {
    it.each([
      ['a phone-wide frame, in the narrow layout', 340],
      ['a tablet-wide frame, scaled', 700],
      ['a frame as wide as the layout, unscaled', 1200],
    ])('draws the grid from the content md step and the card rows under it, in %s', (_frame, width) => {
      frameWidth(width);
      const { container } = render(<Picture compact={compact} />);
      const { grid, cardRows } = forms(container);

      expect(shownBy(grid, container, ['hidden', 'content-md:block'])).toBe(true);
      // The grid's rows are the grid body's.
      expect(container.querySelector('[data-grid-root] [data-grid-body] [data-loading-item]')).not.toBeNull();

      expect(cardRows.length).toBeGreaterThan(0);
      for (const row of cardRows) expect(shownBy(row, container, ['content-md:hidden'])).toBe(true);
    });

    it('draws its loading state in the same two forms', () => {
      frameWidth(700);
      const { container } = render(<Picture compact={compact} loading />);
      const { grid, cardRows } = forms(container);

      expect(shownBy(grid, container, ['hidden', 'content-md:block'])).toBe(true);
      expect(cardRows.length).toBeGreaterThan(0);
      for (const row of cardRows) expect(shownBy(row, container, ['content-md:hidden'])).toBe(true);
    });
  });
});
