/**
 * Where the focus goes when a ModalV2 closes: back to the control that opened it (WAI-ARIA APG, "Dialog (Modal)"). A
 * dialog opened from a menu's row goes back to the menu's button: the row is gone with its menu (CU-17tkuw6g9pv).
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ActionsMenuDropdown, type ActionsMenuItem } from '../actions-menu';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '../dropdown-menu';
import { ModalV2, ModalV2Footer, ModalV2Header, ModalV2Title } from '../modal-v2';

beforeEach(() => {
  // jsdom has no layout; a zero-sized trigger is detached to Floating UI, which then hides its submenu.
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 100, 200, 48));
  vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(1024);
  vi.spyOn(document.documentElement, 'clientHeight', 'get').mockReturnValue(768);
});
afterEach(() => {
  vi.restoreAllMocks();
});

/** A page with one dialog and whatever opens it. */
function Page({ opener }: { opener: (open: () => void) => ReactNode }) {
  const [open, setOpen] = useState(false);
  const close = () => setOpen(false);
  return (
    <>
      <button type="button">Before</button>
      {opener(() => setOpen(true))}
      <ModalV2 isOpen={open} onClose={close}>
        <ModalV2Header closeOnPhone>
          <ModalV2Title>Archive Resolved Tickets</ModalV2Title>
        </ModalV2Header>
        <ModalV2Footer>
          <button type="button" onClick={close}>
            Cancel
          </button>
        </ModalV2Footer>
      </ModalV2>
    </>
  );
}

const button = (name = 'More actions') => screen.getByRole('button', { name });
const archive = (onClick: () => void): ActionsMenuItem => ({ id: 'archive', label: 'Archive Resolved', onClick });

/** Opens the menu with the keyboard and gives its named row, focused. */
async function openMenu(row: string | RegExp) {
  button().focus();
  fireEvent.keyDown(button(), { key: 'Enter' });
  const item = await screen.findByRole('menuitem', { name: row });
  // The menu gives its first row the focus a frame after it opens. A submenu's row has it before that: without the
  // wait, the frame would take the focus back from the submenu.
  await act(() => new Promise(resolve => requestAnimationFrame(resolve)));
  expect(item).toHaveFocus();
  return item;
}

/** The dialog is open, its menu is gone, and the dialog's focus re-asserts (80/240/500 ms) are over. */
async function dialogSettled() {
  await screen.findByRole('dialog');
  await act(() => new Promise(resolve => setTimeout(resolve, 600)));
  expect(screen.queryByRole('menu')).not.toBeInTheDocument();
  expect(screen.getByRole('dialog')).toHaveFocus();
}

const CLOSINGS: [string, () => void][] = [
  ['Esc', () => fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' })],
  ['Cancel', () => fireEvent.click(button('Cancel'))],
  ['the close button', () => fireEvent.click(button('Close'))],
];

/** Closed and gone: only then does an element that was in the dialog lose the focus to the page. */
async function closeBy(close: () => void) {
  close();
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
}

describe('the focus after a dialog closes', () => {
  it.each(CLOSINGS)('goes to the menu button when a menu row opened it, closed by %s', async (_name, close) => {
    render(
      <Page
        opener={open => <ActionsMenuDropdown triggerAriaLabel="More actions" groups={[{ items: [archive(open)] }]} />}
      />,
    );
    fireEvent.keyDown(await openMenu('Archive Resolved'), { key: 'Enter' });
    await dialogSettled();
    await closeBy(close);
    expect(button()).toHaveFocus();
  });

  it('goes to the menu button when the host keeps the focus off it as the menu closes', async () => {
    render(
      <Page
        opener={open => (
          <ActionsMenuDropdown
            triggerAriaLabel="More actions"
            onCloseAutoFocus={event => event.preventDefault()}
            groups={[{ items: [archive(open)] }]}
          />
        )}
      />,
    );
    fireEvent.keyDown(await openMenu('Archive Resolved'), { key: 'Enter' });
    await dialogSettled();
    await closeBy(() => fireEvent.click(button('Cancel')));
    expect(button()).toHaveFocus();
  });

  it("goes to the root menu's button when a submenu row opened it", async () => {
    render(
      <Page
        opener={open => (
          <ActionsMenuDropdown
            triggerAriaLabel="More actions"
            groups={[{ items: [{ id: 'resolved', label: 'Resolved', type: 'submenu', submenu: [archive(open)] }] }]}
          />
        )}
      />,
    );
    fireEvent.keyDown(await openMenu('Resolved'), { key: 'ArrowRight' });
    const row = await screen.findByRole('menuitem', { name: 'Archive Resolved' });
    await waitFor(() => expect(row).toHaveFocus());
    fireEvent.keyDown(row, { key: 'Enter' });
    await dialogSettled();
    await closeBy(() => fireEvent.click(button('Cancel')));
    expect(button()).toHaveFocus();
  });

  it("goes to the menu button when a Radix menu's own item opened it", async () => {
    render(
      <Page
        opener={open => (
          <DropdownMenu>
            <DropdownMenuTrigger>More actions</DropdownMenuTrigger>
            <DropdownMenuContent>
              <DropdownMenuItem onSelect={open}>Archive Resolved</DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        )}
      />,
    );
    fireEvent.keyDown(await openMenu('Archive Resolved'), { key: 'Enter' });
    await dialogSettled();
    await closeBy(() => fireEvent.click(button('Cancel')));
    expect(button()).toHaveFocus();
  });

  it('goes to the plain button that opened it', async () => {
    render(
      <Page
        opener={open => (
          <button type="button" onClick={open}>
            Add Rule
          </button>
        )}
      />,
    );
    button('Add Rule').focus();
    fireEvent.click(button('Add Rule'));
    await dialogSettled();
    await closeBy(() => fireEvent.click(button('Cancel')));
    expect(button('Add Rule')).toHaveFocus();
  });

  it('goes to the focused element of a menu that is labelled by something other than its button', async () => {
    render(
      <Page
        opener={open => (
          <>
            <h2 id="sheet-title">Ticket actions</h2>
            <div role="menu" aria-labelledby="sheet-title">
              <button type="button" role="menuitem" onClick={open}>
                Archive Resolved
              </button>
            </div>
          </>
        )}
      />,
    );
    const row = screen.getByRole('menuitem', { name: 'Archive Resolved' });
    row.focus();
    fireEvent.click(row);
    await screen.findByRole('dialog');
    await closeBy(() => fireEvent.click(button('Cancel')));
    expect(row).toHaveFocus();
  });

  // React gives an `autoFocus` field the focus as it mounts: what opened the dialog has to be known before that.
  it.each([
    ['stays on the page while it is closed', true],
    ['is mounted only while it is open', false],
  ])('goes to the button that opened it when a field of its own takes the focus and it %s', async (_name, kept) => {
    function RenamePage() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>
            Rename
          </button>
          {(kept || open) && (
            <ModalV2 isOpen={open} onClose={() => setOpen(false)}>
              <ModalV2Header>
                <ModalV2Title>Rename Chat</ModalV2Title>
              </ModalV2Header>
              <input aria-label="Name" autoFocus />
            </ModalV2>
          )}
        </>
      );
    }
    render(<RenamePage />);
    button('Rename').focus();
    fireEvent.click(button('Rename'));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveFocus();
    await closeBy(() => fireEvent.keyDown(screen.getByRole('textbox', { name: 'Name' }), { key: 'Escape' }));
    expect(button('Rename')).toHaveFocus();
  });
});
