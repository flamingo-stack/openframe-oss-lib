import { render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { ProductScreenFrame } from '../components/ui/product-screen-frame';

/**
 * A product screen is never shrunk until it cannot be read: the frame falls to the simpler layout first (production,
 * 2026-12-28: the hero's device table was drawn with 6px text from a 480px window, and three jobs at half their size on
 * a 1280px laptop).
 */
const clientWidth = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'clientWidth');

/** The frame at a width, in a window whose body text is `bodyText`: which layout it shows and at what scale. */
function shown(width: number, bodyText = '1.125rem') {
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', { configurable: true, get: () => width });
  const { unmount } = render(
    <>
      {/* On every element: jsdom inherits no custom property. */}
      <style>{`* { --font-size-h4-body: ${bodyText}; font-size: 16px }`}</style>
      <ProductScreenFrame
        label="Devices"
        height={440}
        layouts={[
          { width: 1400, children: <p>full</p> },
          { width: 1024, children: <p>simple</p> },
        ]}
      />
    </>,
  );
  const texts = ['full', 'simple'].filter(text => screen.queryByText(text));
  const scale = Number(screen.getByRole('img', { name: 'Devices' }).style.getPropertyValue('--product-screen-scale'));
  unmount();
  return { texts, scale };
}

describe('the frame of a product screen', () => {
  afterEach(() => {
    if (clientWidth) Object.defineProperty(HTMLElement.prototype, 'clientWidth', clientWidth);
  });

  it('shows the full screen while its body text is 10px or more', () => {
    expect(shown(1600)).toEqual({ texts: ['full'], scale: 1 });
    expect(shown(778)).toEqual({ texts: ['full'], scale: 778 / 1400 });
  });

  it('then the simpler one, scaled, and then unscaled', () => {
    expect(shown(777)).toEqual({ texts: ['simple'], scale: 777 / 1024 });
    expect(shown(569)).toEqual({ texts: ['simple'], scale: 569 / 1024 });
    expect(shown(568)).toEqual({ texts: ['simple'], scale: 1 });
  });

  it('shrinks a screen less where the window has a phone’s smaller text', () => {
    expect(shown(900, '0.875rem').texts).toEqual(['simple']);
    expect(shown(719, '0.875rem').scale).toBe(1);
  });

  it('never draws the last layout unscaled where a table would be cut', () => {
    expect(shown(720, '0.875rem').scale).toBe(720 / 1024);
  });
});
