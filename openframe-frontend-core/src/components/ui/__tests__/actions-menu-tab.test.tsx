/**
 * Tab and Shift+Tab on an open menu close it and move the focus on from its button, to the control after or before it
 * (WAI-ARIA APG, "Menu Button"). Radix cancels Tab inside a menu, so without this a keyboard user is stuck until Escape.
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ActionsMenuDropdown, type ActionsMenuItem } from '../actions-menu';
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
    fireEvent.click(screen.getByRole('button', { name: 'Close from host' }));
    await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Close from host' })).not.toHaveFocus();
    expect(screen.getByRole('button', { name: 'After' })).not.toHaveFocus();
  });
});
