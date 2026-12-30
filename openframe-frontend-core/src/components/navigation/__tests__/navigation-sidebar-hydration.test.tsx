/**
 * The rail's width through hydration. The server cannot read the user's collapse, so its HTML
 * is the expanded rail and the host seeds the right width into a CSS var before paint. The
 * hydrating commit renders the server's answer: if it wrote that width onto the rail, the rail
 * would be the server's width for the rest of the task, and a neighbour measuring its row in
 * that commit (the work area's chat column) would keep the wrong width for a frame.
 */

import { act, within } from '@testing-library/react';
import { useSyncExternalStore } from 'react';
import { hydrateRoot, type Root } from 'react-dom/client';
import { renderToString } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { NavigationSidebarConfig, NavigationSidebarItem } from '../../../types/navigation';
import { NavigationSidebar } from '../navigation-sidebar';

const END_WIDTH_VAR = '--of-navigation-sidebar-end-width';
const WIDTH_VAR = '--of-navigation-sidebar-width';
const icon = <svg />;
const items: NavigationSidebarItem[] = [
  { id: 'fleet', label: 'Fleet', icon, children: [{ id: 'devices', label: 'Devices', icon, path: '/devices' }] },
  { id: 'settings', label: 'Settings', icon, path: '/settings', section: 'secondary' },
];

function desktop() {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    query =>
      ({
        matches: query === '(min-width: 800px)' || query === '(min-width: 1280px)',
        media: query,
        onchange: null,
        addEventListener: () => undefined,
        removeEventListener: () => undefined,
        addListener: () => undefined,
        removeListener: () => undefined,
        dispatchEvent: () => false,
      }) as MediaQueryList,
  );
}

const subscribeToNothing = () => () => {};
const collapsedHere = () => true;
const expandedOnServer = () => false;

/** A host that controls the collapse, as the app does: expanded on the server, collapsed in this browser. */
function ControllingHost() {
  const collapsed = useSyncExternalStore(subscribeToNothing, collapsedHere, expandedOnServer);
  return (
    <NavigationSidebar
      config={{
        variant: 'sectioned',
        side: 'right',
        expandedWidth: 200,
        items,
        collapsed,
        onCollapsedChange: () => {},
      }}
    />
  );
}

const uncontrolled: NavigationSidebarConfig = { variant: 'sectioned', expandedWidth: 200, items };

/** Hydrates the server HTML of `element` and returns every value written to `widthVar` on the rail. */
function hydrateAndRecord(element: React.ReactElement, widthVar: string, beforeHydrate?: () => void) {
  const container = document.createElement('div');
  document.body.appendChild(container);
  container.innerHTML = renderToString(element);
  beforeHydrate?.();
  const aside = within(container).getByRole('complementary');
  const writes: string[] = [];
  const setProperty = aside.style.setProperty.bind(aside.style);
  vi.spyOn(aside.style, 'setProperty').mockImplementation((property, value, priority) => {
    if (property === widthVar) writes.push(String(value));
    setProperty(property, value, priority);
  });
  const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
  let root: Root | undefined;
  act(() => {
    root = hydrateRoot(container, element);
  });
  const hydrationErrors = errors.mock.calls.map(call => String(call[0])).filter(message => /hydrat/i.test(message));
  return { aside, writes, hydrationErrors, unmount: () => act(() => root?.unmount()) };
}

beforeEach(() => {
  window.localStorage.clear();
  desktop();
});
afterEach(() => {
  vi.restoreAllMocks();
  document.body.replaceChildren();
});

describe('NavigationSidebar — width through hydration', () => {
  it("never writes a controlling host's server answer onto the rail", () => {
    const { aside, writes, hydrationErrors, unmount } = hydrateAndRecord(<ControllingHost />, END_WIDTH_VAR);
    expect(hydrationErrors).toEqual([]);
    expect(writes).toEqual(['56px']);
    expect(aside.style.getPropertyValue(END_WIDTH_VAR)).toBe('56px');
    unmount();
  });

  it('never writes the server default over a stored collapse', () => {
    const { aside, writes, hydrationErrors, unmount } = hydrateAndRecord(
      <NavigationSidebar config={uncontrolled} />,
      WIDTH_VAR,
      () => window.localStorage.setItem('of.navigationSidebar.minimized', 'true'),
    );
    expect(hydrationErrors).toEqual([]);
    expect(writes).toEqual(['56px']);
    expect(aside.style.getPropertyValue(WIDTH_VAR)).toBe('56px');
    unmount();
  });

  it('publishes the expanded width once hydrated when that is the choice', () => {
    const { aside, writes, unmount } = hydrateAndRecord(<NavigationSidebar config={uncontrolled} />, WIDTH_VAR);
    expect(writes).toEqual(['200px']);
    expect(aside.style.getPropertyValue(WIDTH_VAR)).toBe('200px');
    unmount();
  });
});
