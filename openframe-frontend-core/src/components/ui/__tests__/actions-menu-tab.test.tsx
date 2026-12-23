/**
 * Tab and Shift+Tab on an open menu close it and move the focus on from its button, to the control after or before it
 * (WAI-ARIA APG, "Menu Button"). Radix cancels Tab inside a menu, so without this a keyboard user is stuck until Escape.
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ActionsMenuDropdown, type ActionsMenuItem } from '../actions-menu';
import { Drawer, DrawerContent, DrawerTitle } from '../drawer';
import { DropdownButton } from '../dropdown-button';
import { ModalV2, ModalV2Content } from '../modal-v2';

const ITEMS: ActionsMenuItem[] = [
  { id: 'edit', label: 'Edit Statuses', onClick: () => undefined },
  { id: 'export', label: 'Export', onClick: () => undefined },
];

function Menu({
  onCloseAutoFocus,
  items = ITEMS,
}: {
  onCloseAutoFocus?: (event: Event) => void;
  items?: ActionsMenuItem[];
}) {
  return (
    <ActionsMenuDropdown triggerAriaLabel="More actions" onCloseAutoFocus={onCloseAutoFocus} groups={[{ items }]} />
  );
}

function Page({ children, after = <button type="button">After</button> }: { children: ReactNode; after?: ReactNode }) {
  return (
    <>
      <button type="button">Before</button>
      {children}
      {after}
    </>
  );
}

/** A host that keeps the menu open on a close request, and closes it only from its own button. */
function StubbornHost() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <ActionsMenuDropdown
        triggerAriaLabel="More actions"
        open={open}
        onOpenChange={next => {
          if (next) setOpen(true);
        }}
        onCloseAutoFocus={event => event.preventDefault()}
        groups={[{ items: ITEMS }]}
      />
      <button type="button" onClick={() => setOpen(false)}>
        Close from host
      </button>
    </>
  );
}

const trigger = (name = 'More actions') => screen.getByRole('button', { name });

async function openMenu(name = 'More actions') {
  const button = trigger(name);
  button.focus();
  fireEvent.keyDown(button, { key: 'Enter' });
  await screen.findByRole('menu');
  const [first] = await screen.findAllByRole('menuitem');
  if (!first) throw new Error('the menu has no rows');
  await waitFor(() => expect(first).toHaveFocus());
  return first;
}

async function tab(from: HTMLElement, shiftKey = false) {
  fireEvent.keyDown(from, { key: 'Tab', shiftKey });
  await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
}

beforeEach(() => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 100, 200, 48));
});
afterEach(() => vi.restoreAllMocks());

describe('ActionsMenu Tab', () => {
  it('Tab closes the menu and moves to the control after the button', async () => {
    render(
      <Page>
        <Menu />
      </Page>,
    );
    const row = await openMenu();
    const focusTrigger = vi.spyOn(trigger(), 'focus');
    await tab(row);
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
    expect(focusTrigger).not.toHaveBeenCalled();
  });

  it('Shift+Tab closes the menu and moves to the control before the button', async () => {
    render(
      <Page>
        <Menu />
      </Page>,
    );
    await tab(await openMenu(), true);
    expect(screen.getByRole('button', { name: 'Before' })).toHaveFocus();
  });

  it('moves on even when the host prevents the focus on close', async () => {
    const hostCloseFocus = vi.fn((event: Event) => event.preventDefault());
    render(
      <Page>
        <Menu onCloseAutoFocus={hostCloseFocus} />
      </Page>,
    );
    await tab(await openMenu());
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
    expect(hostCloseFocus).not.toHaveBeenCalled();
  });

  it('moves on from a DropdownButton whose host prevents the focus on close (the modal recipe)', async () => {
    render(
      <Page>
        <DropdownButton label="Add" ariaLabel="Add" items={ITEMS} onCloseAutoFocus={event => event.preventDefault()} />
      </Page>,
    );
    await tab(await openMenu('Add'));
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
  });

  it('skips a disabled, hidden or inert control', async () => {
    render(
      <Page>
        <Menu />
        <button type="button" disabled>
          Disabled
        </button>
        <button type="button" tabIndex={-1}>
          Untabbable
        </button>
        <div inert>
          <button type="button">Inert</button>
        </div>
        <button type="button" hidden>
          Hidden
        </button>
      </Page>,
    );
    await tab(await openMenu());
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
  });

  it('gives the focus back to the button when no control follows it', async () => {
    render(
      <Page after={null}>
        <Menu />
      </Page>,
    );
    await tab(await openMenu());
    expect(trigger()).toHaveFocus();
  });

  it('closes every level from an open submenu', async () => {
    render(
      <Page>
        <Menu
          items={[
            {
              id: 'move',
              label: 'Move to',
              type: 'submenu',
              submenu: [{ id: 'done', label: 'Done', onClick: () => undefined }],
            },
          ]}
        />
      </Page>,
    );
    const row = await openMenu();
    fireEvent.keyDown(row, { key: 'ArrowRight' });
    const subRow = await screen.findByRole('menuitem', { name: 'Done' });
    subRow.focus();
    fireEvent.keyDown(subRow, { key: 'Tab' });
    await waitFor(() => expect(screen.queryAllByRole('menu')).toHaveLength(0));
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
  });

  it('closes the model menu from a model when its notes do not overflow', async () => {
    render(
      <Page>
        <Menu
          items={[
            {
              id: 'openai',
              label: 'OpenAI',
              type: 'submenu',
              footer: 'Retention note',
              submenu: [{ id: 'gpt', label: 'GPT-5.5', type: 'radio', checked: true, onClick: () => undefined }],
            },
          ]}
        />
      </Page>,
    );
    const row = await openMenu();
    fireEvent.keyDown(row, { key: 'ArrowRight' });
    const model = await screen.findByRole('menuitemradio', { name: 'GPT-5.5' });
    model.focus();
    fireEvent.keyDown(model, { key: 'Tab' });
    await waitFor(() => expect(screen.queryAllByRole('menu')).toHaveLength(0));
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
  });

  it('stays inside a modal and wraps around when the button is its last control', async () => {
    render(
      <>
        <button type="button">Page</button>
        <ModalV2 isOpen onClose={() => undefined}>
          <ModalV2Content>
            <button type="button">First in modal</button>
            <Menu />
          </ModalV2Content>
        </ModalV2>
      </>,
    );
    // The modal's own focus re-asserts after it opens (80/240/500 ms) settle first.
    await new Promise(resolve => setTimeout(resolve, 600));
    const row = await openMenu();
    await tab(row);
    expect(screen.getByRole('button', { name: 'First in modal' })).toHaveFocus();
  });

  it('leaves no Tab target behind when the host keeps the menu open', async () => {
    render(
      <Page>
        <StubbornHost />
      </Page>,
    );
    const row = await openMenu();
    fireEvent.keyDown(row, { key: 'Tab' });
    await new Promise(resolve => requestAnimationFrame(resolve));
    await new Promise(resolve => requestAnimationFrame(resolve));
    expect(screen.getByRole('menu')).toBeInTheDocument();
    // It stays open, so its fade is back for the next close.
    expect(screen.getByRole('menu').style.animation).toBe('');
    fireEvent.click(screen.getByRole('button', { name: 'Close from host' }));
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Close from host' })).not.toHaveFocus();
    expect(screen.getByRole('button', { name: 'After' })).not.toHaveFocus();
  });
});

/**
 * jsdom runs no animations, so a closing menu unmounts at once there. In a browser it stays for its ~150 ms fade, and so
 * does the focus on its rows: the next key used to land in the closing menu (CU-17tkuw6g7yg). Here a menu has an enter and
 * an exit animation, unless its own style turns them off; the exit one ends only when a test says so (`endFade`).
 */
function fadeMenus() {
  const realStyle = window.getComputedStyle.bind(window);
  vi.spyOn(window, 'getComputedStyle').mockImplementation((element, pseudo) => {
    const style = realStyle(element, pseudo);
    if (!(element instanceof HTMLElement) || element.getAttribute('role') !== 'menu') return style;
    return new Proxy(style, {
      get(target, key) {
        if (key === 'animationName') {
          if (element.style.animation === 'none') return 'none';
          return element.dataset.state === 'closed' ? 'exit' : 'enter';
        }
        const value: unknown = Reflect.get(target, key, target);
        return typeof value === 'function'
          ? (...args: unknown[]): unknown => Reflect.apply(value, target, args)
          : value;
      },
    });
  });
}

/**
 * A key on whatever has the focus, then, unless it was cancelled, what the browser does with it: Tab moves the focus to
 * the next control on the page (the rows of a menu still on it come last, as in the DOM), Enter clicks a button. Nothing
 * is awaited, so two presses in a row have no gap between them.
 */
function press(key: 'Tab' | 'Enter' | 'Escape', shiftKey = false) {
  // `hidden`: with no layout, the popper takes a submenu for one whose row scrolled away and hides it.
  const stops = [...screen.getAllByRole('button'), ...screen.queryAllByRole('menuitem', { hidden: true })];
  const from = stops.find(stop => stop.matches(':focus'));
  if (!from) throw new Error('the focus is on no control');
  if (!fireEvent.keyDown(from, { key, shiftKey })) return;
  if (key === 'Enter') fireEvent.click(from);
  if (key === 'Tab') stops[stops.indexOf(from) + (shiftKey ? -1 : 1)]?.focus();
}

async function endFade(menu: HTMLElement) {
  fireEvent(menu, Object.assign(new Event('animationend', { bubbles: true }), { animationName: 'exit' }));
  await waitFor(() => expect(menu).not.toBeInTheDocument());
}

const TWO_AFTER = (
  <>
    <button type="button">After</button>
    <button type="button">Second after</button>
  </>
);

describe('ActionsMenu Tab, a second key right after it', () => {
  beforeEach(fadeMenus);

  it('moves two controls on two quick Tabs', async () => {
    render(
      <Page after={TWO_AFTER}>
        <Menu />
      </Page>,
    );
    await openMenu();
    press('Tab');
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
    press('Tab');
    expect(screen.getByRole('button', { name: 'Second after' })).toHaveFocus();
    // Radix reports the close one task later: the menu must not take the focus back then.
    await new Promise(resolve => setTimeout(resolve, 10));
    expect(screen.getByRole('button', { name: 'Second after' })).toHaveFocus();
  });

  it('moves two controls back on two quick Shift+Tabs', async () => {
    render(
      <>
        <button type="button">Second before</button>
        <Page>
          <Menu />
        </Page>
      </>,
    );
    await openMenu();
    press('Tab', true);
    expect(screen.getByRole('button', { name: 'Before' })).toHaveFocus();
    press('Tab', true);
    expect(screen.getByRole('button', { name: 'Second before' })).toHaveFocus();
  });

  it('gives Enter after Tab to the next control, not to the row of the menu that closed', async () => {
    const onRow = vi.fn();
    const onAfter = vi.fn();
    render(
      <Page
        after={
          <button type="button" onClick={onAfter}>
            After
          </button>
        }
      >
        <Menu items={[{ id: 'edit', label: 'Edit Statuses', onClick: onRow }]} />
      </Page>,
    );
    await openMenu();
    press('Tab');
    press('Enter');
    expect(onRow).not.toHaveBeenCalled();
    expect(onAfter).toHaveBeenCalledOnce();
  });

  it('moves on from a submenu, with every level gone', async () => {
    render(
      <Page after={TWO_AFTER}>
        <Menu
          items={[
            {
              id: 'move',
              label: 'Move to',
              type: 'submenu',
              submenu: [{ id: 'done', label: 'Done', onClick: () => undefined }],
            },
          ]}
        />
      </Page>,
    );
    fireEvent.keyDown(await openMenu(), { key: 'ArrowRight' });
    const subRow = await screen.findByRole('menuitem', { name: 'Done' });
    subRow.focus();
    press('Tab');
    expect(screen.queryAllByRole('menu')).toHaveLength(0);
    press('Tab');
    expect(screen.getByRole('button', { name: 'Second after' })).toHaveFocus();
  });

  it('leaves no row to reach when the button is the last control', async () => {
    render(
      <Page after={null}>
        <Menu />
      </Page>,
    );
    await openMenu();
    press('Tab');
    expect(trigger()).toHaveFocus();
    expect(screen.queryByRole('menuitem')).not.toBeInTheDocument();
  });

  it('moves one control per Tab in a modal and stays in it', async () => {
    // The modal's own Tab trap counts only the controls with an `offsetParent`, which jsdom never has.
    vi.spyOn(HTMLElement.prototype, 'offsetParent', 'get').mockReturnValue(document.body);
    render(
      <>
        <button type="button">Page</button>
        <ModalV2 isOpen onClose={() => undefined}>
          <ModalV2Content>
            <button type="button">First in modal</button>
            <Menu />
            <button type="button">Last in modal</button>
          </ModalV2Content>
        </ModalV2>
      </>,
    );
    // The modal's own focus re-asserts after it opens (80/240/500 ms) settle first.
    await new Promise(resolve => setTimeout(resolve, 600));
    await openMenu();
    const atFirst = vi.spyOn(screen.getByRole('button', { name: 'First in modal' }), 'focus');
    press('Tab');
    expect(screen.getByRole('button', { name: 'Last in modal' })).toHaveFocus();
    expect(atFirst).not.toHaveBeenCalled();
    press('Tab');
    expect(screen.getByRole('button', { name: 'First in modal' })).toHaveFocus();
  });

  it('moves one control per Tab in a drawer and stays in it', async () => {
    render(
      <Drawer open>
        <DrawerContent aria-describedby={undefined}>
          <DrawerTitle hideClose>Panel</DrawerTitle>
          <button type="button">First in drawer</button>
          <Menu />
          <button type="button">Last in drawer</button>
        </DrawerContent>
      </Drawer>,
    );
    await openMenu();
    press('Tab');
    expect(screen.getByRole('button', { name: 'Last in drawer' })).toHaveFocus();
    // The drawer's own Tab trap stands aside while a menu is open and is back one task after it is gone.
    await new Promise(resolve => setTimeout(resolve, 0));
    press('Tab');
    expect(screen.getByRole('button', { name: 'First in drawer' })).toHaveFocus();
  });

  it('keeps the handled Tab from the listeners above the menu', async () => {
    const heard = vi.fn();
    const onKeyDown = (event: KeyboardEvent) => {
      heard(event.key);
    };
    document.addEventListener('keydown', onKeyDown);
    render(
      <Page after={TWO_AFTER}>
        <Menu />
      </Page>,
    );
    await openMenu();
    heard.mockClear();
    press('Tab');
    expect(heard).not.toHaveBeenCalledWith('Tab');
    press('Tab');
    expect(heard).toHaveBeenCalledWith('Tab');
    document.removeEventListener('keydown', onKeyDown);
  });

  it('asks a host that controls the menu to close once', async () => {
    const onOpenChange = vi.fn();
    function Host() {
      const [open, setOpen] = useState(false);
      return (
        <ActionsMenuDropdown
          triggerAriaLabel="More actions"
          open={open}
          onOpenChange={next => {
            onOpenChange(next);
            setOpen(next);
          }}
          groups={[{ items: ITEMS }]}
        />
      );
    }
    render(
      <Page after={TWO_AFTER}>
        <Host />
      </Page>,
    );
    await openMenu();
    onOpenChange.mockClear();
    press('Tab');
    press('Tab');
    expect(onOpenChange.mock.calls).toEqual([[false]]);
    expect(screen.getByRole('button', { name: 'Second after' })).toHaveFocus();
  });

  it('moves the focus when the host closes the menu only after the key press', async () => {
    function LateHost() {
      const [open, setOpen] = useState(false);
      return (
        <ActionsMenuDropdown
          triggerAriaLabel="More actions"
          open={open}
          onOpenChange={next => {
            queueMicrotask(() => {
              setOpen(next);
            });
          }}
          groups={[{ items: ITEMS }]}
        />
      );
    }
    render(
      <Page after={TWO_AFTER}>
        <LateHost />
      </Page>,
    );
    const row = await openMenu();
    press('Tab');
    expect(row).toBeInTheDocument();
    // Without its fade, so nothing has to end it here.
    await waitFor(() => expect(row).not.toBeInTheDocument());
    await waitFor(() => expect(screen.getByRole('button', { name: 'After' })).toHaveFocus());
  });

  it('keeps the fade when Escape closes the menu, with the focus back on the button', async () => {
    render(
      <Page>
        <Menu />
      </Page>,
    );
    await openMenu();
    const menu = screen.getByRole('menu');
    press('Escape');
    expect(menu).toBeInTheDocument();
    expect(menu).toHaveAttribute('data-state', 'closed');
    await endFade(menu);
    await waitFor(() => expect(trigger()).toHaveFocus());
  });
});
