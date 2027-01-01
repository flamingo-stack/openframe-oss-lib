/* oxlint-disable testing-library/no-node-access -- A page drawn only in the browser loads the complete stylesheet:
 * the contract is the <link> RouteStyle appends to <head>, outside anything it renders, which no `screen` query
 * reaches. */
import { render } from '@testing-library/react';
import { createElement } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('next/navigation', () => ({ usePathname: () => '/missing' }));

const FULL_URL = '/_next/static/next-styles/full-b3.css';
/** The complete sheet's links in the document head, where the component appends them (outside what it renders). */
const fullLinks = () =>
  [...document.head.getElementsByTagName('link')].filter(link => link.hasAttribute('data-next-styles-full'));

/**
 * `RouteStyle` drawn in the browser, as Next draws a page it did not render on the server (a 404's error shell). The
 * server part hands it the complete sheet's address as a prop: page data, never code in the browser bundle.
 */
async function renderInBrowser(build = 'b3') {
  vi.resetModules();
  const { RouteStyle } = await import('../../scripts/route-styles-client.mjs');
  return render(createElement(RouteStyle, { build, complete: false, fullUrl: FULL_URL }));
}

describe('RouteStyle: a page the server did not render', () => {
  beforeEach(() => {
    document.head.innerHTML = '';
  });

  it('loads the complete sheet itself, once', async () => {
    const view = await renderInBrowser();
    expect(fullLinks().map(link => link.getAttribute('href'))).toEqual([FULL_URL]);
    view.rerender(createElement('div'));
    expect(fullLinks()).toHaveLength(1);
  });

  it('leaves it to the loader when the server wrote the rules', async () => {
    const style = document.createElement('style');
    style.setAttribute('data-href', 'next-styles:b3');
    style.textContent = '.p-2{padding:.5rem}';
    document.head.appendChild(style);
    await renderInBrowser();
    expect(fullLinks()).toHaveLength(0);
  });

  it.each(['/*next-styles:complete*/', '/*next-styles:route*/'])(
    'loads the complete sheet when the server left the placeholder %s unfilled',
    async placeholder => {
      const style = document.createElement('style');
      style.setAttribute('data-href', 'next-styles:b3');
      style.textContent = placeholder;
      document.head.appendChild(style);
      await renderInBrowser();
      expect(fullLinks().map(link => link.getAttribute('href'))).toEqual([FULL_URL]);
    },
  );

  it('adds no second copy when the loader already started it', async () => {
    const link = document.createElement('link');
    link.setAttribute('data-next-styles-full', '');
    link.href = FULL_URL;
    document.head.appendChild(link);
    await renderInBrowser();
    expect(fullLinks()).toHaveLength(1);
  });

  it('asks for the live build’s sheet once when its own is gone', async () => {
    await renderInBrowser();
    const [link] = fullLinks();
    link.dispatchEvent(new Event('error'));
    expect(link.getAttribute('href')).toBe('/_next/static/next-styles/full.css?from=b3');
    link.dispatchEvent(new Event('error'));
    expect(link.getAttribute('href')).toBe('/_next/static/next-styles/full.css?from=b3');
  });
});
