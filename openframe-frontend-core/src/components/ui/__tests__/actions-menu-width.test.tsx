/* oxlint-disable testing-library/no-node-access -- A menu stops at the room its popup has: the contract is the width
 * class on the menu's own frame, a role-less box under the menu's role, which jsdom does not lay out and no `screen`
 * query reaches. */
/**
 * A menu is as wide as its longest line, up to the room its popup has; then the text wraps (CU-17tkuw6hvhr). jsdom has no
 * layout: the tests read the room Radix gives the popup, and the class that holds the menu to it.
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useState, type ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ActionsMenu, ActionsMenuDropdown, type ActionsMenuGroup } from '../actions-menu';
import { CollisionBoundaryContext } from '../portal-container';

const HINT = 'On new tickets, nobody is suggested as the requester for this device.';
const GROUPS: ActionsMenuGroup[] = [{ items: [{ id: 'shared', label: 'Mark as Shared', description: HINT }] }];
const ROOM = 'max-w-[var(--radix-popper-available-width)]';

function stubWindow(width: number, height: number) {
  vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(width);
  vi.spyOn(document.documentElement, 'clientHeight', 'get').mockReturnValue(height);
  vi.spyOn(document.documentElement, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 0, width, height));
  vi.stubGlobal('matchMedia', () => ({
    matches: width >= 800,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  }));
}

const panelRect = () => new DOMRect(20, 40, 320, 500);

/** A panel that keeps its menus inside itself, as the chat's drawer does: 320 by 500. */
function Panel({ children }: { children: ReactNode }) {
  const [panel, setPanel] = useState<HTMLElement | null>(null);
  const measured = (element: HTMLElement | null) => {
    if (element) {
      Object.defineProperties(element, {
        clientWidth: { value: 320 },
        clientHeight: { value: 500 },
        getBoundingClientRect: { value: panelRect },
      });
    }
    setPanel(element);
  };
  return (
    <div ref={measured}>
      <CollisionBoundaryContext.Provider value={panel}>{children}</CollisionBoundaryContext.Provider>
    </div>
  );
}

async function openMenu() {
  fireEvent.pointerDown(screen.getByRole('button', { name: 'More actions' }), { button: 0, pointerType: 'mouse' });
  return screen.findByRole('menu');
}

async function room(menu: HTMLElement, side: 'width' | 'height') {
  const read = () => menu.parentElement?.style.getPropertyValue(`--radix-popper-available-${side}`);
  await waitFor(() => expect(read()).toBeTruthy());
  return read();
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('ActionsMenu width', () => {
  it('leaves 16px at both sides of a phone screen', async () => {
    stubWindow(375, 812);
    render(<ActionsMenuDropdown groups={GROUPS} />);
    expect(await room(await openMenu(), 'width')).toBe('343px');
  });

  it('has the whole window from the tablet step up, as before', async () => {
    stubWindow(800, 1180);
    render(<ActionsMenuDropdown groups={GROUPS} />);
    expect(await room(await openMenu(), 'width')).toBe('800px');
  });

  it.each([
    ['a phone', 375, 812],
    ['a desktop', 1280, 812],
  ])('keeps the 8px of a panel on %s, above and below too', async (_, width, height) => {
    stubWindow(width, height);
    render(
      <Panel>
        <ActionsMenuDropdown groups={GROUPS} />
      </Panel>,
    );
    const menu = await openMenu();
    expect(await room(menu, 'width')).toBe('304px');
    expect(await room(menu, 'height')).toBe('484px');
  });

  it.each([
    ['the plain menu', false],
    ['the menu whose rows scroll in the frame', true],
  ])('holds %s to that room', async (_, scrollFade) => {
    render(<ActionsMenuDropdown groups={GROUPS} scrollFade={scrollFade} />);
    expect((await openMenu()).firstElementChild).toHaveClass(ROOM, 'min-w-[256px]');
  });

  it("lets a caller's own width win", () => {
    const { container } = render(<ActionsMenu groups={GROUPS} className="max-w-xs" />);
    expect(container.firstElementChild).toHaveClass('max-w-xs');
    expect(container.firstElementChild).not.toHaveClass(ROOM);
  });

  it('wraps a label and a hint with no spaces', () => {
    render(<ActionsMenu groups={GROUPS} />);
    const row = within(screen.getByRole('menuitem'));
    expect(row.getByText('Mark as Shared')).toHaveClass('[overflow-wrap:anywhere]');
    expect(row.getByText(HINT)).toHaveClass('[overflow-wrap:anywhere]');
  });
});
