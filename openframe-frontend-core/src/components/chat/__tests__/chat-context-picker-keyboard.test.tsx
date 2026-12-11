/**
 * The composer's `+` menu from the keyboard (CU-17tkuw6eddf): Enter, Space or ↓ on the `+` opens it with focus on
 * its first row (↑: the last), a mouse click does too and a tap does not; ↓ / ↑ move between the rows of a level and
 * wrap, Home / End jump; Esc goes back one level and on the first one closes the menu, taken so the panel around the
 * chat stays; a close from inside puts focus back on the `+`.
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useMemo, useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatComposerPlusMenu, ChatContextPicker } from '../chat-context-picker';
import { ContextItemsList } from '../context-items-list';
import type { ChatContextItem, ChatContextPickerConfig } from '../types/context-item.types';

const ITEMS: ChatContextItem[] = [
  { type: 'DEVICE', id: 'd1', label: 'ELK-PROD-01' },
  { type: 'DEVICE', id: 'd2', label: 'ELK-PROD-02' },
  { type: 'DEVICE', id: 'd3', label: 'ELK-PROD-03' },
];

function Harness({
  initialOpen = false,
  mentionQuery = null,
  selected = [],
  maxItems,
  onUploadFile,
}: {
  initialOpen?: boolean;
  mentionQuery?: string | null;
  selected?: ChatContextItem[];
  maxItems?: number;
  onUploadFile?: () => void;
}) {
  const [open, setOpen] = useState(initialOpen);
  const config = useMemo<ChatContextPickerConfig>(
    () => ({
      entityTypes: [
        { type: 'DEVICE', label: 'Device', marker: 'device' },
        { type: 'SCRIPT', label: 'Script', marker: 'script' },
      ],
      maxItems,
      // As the composer wires it: the menu closes, then the file dialog opens.
      onUploadFile: () => {
        setOpen(false);
        onUploadFile?.();
      },
      renderItems: ({ selectedKeys, onToggle, atLimit }) => (
        <ContextItemsList items={ITEMS} selectedKeys={selectedKeys} onToggle={onToggle} atLimit={atLimit} />
      ),
    }),
    [maxItems, onUploadFile],
  );
  return (
    <div>
      <div data-editor="" tabIndex={-1} data-testid="composer">
        message
      </div>
      <button type="button" data-testid="outside">
        outside
      </button>
      <ChatComposerPlusMenu
        open={open}
        onToggle={() => setOpen(o => !o)}
        dropdown={
          <ChatContextPicker
            open={open}
            config={config}
            selectedItems={selected}
            onToggleItem={() => {}}
            onClose={() => setOpen(false)}
            mentionQuery={mentionQuery}
          />
        }
      />
    </div>
  );
}

const plus = () => screen.getByRole('button', { name: 'Add context' });
const row = (name: string) => screen.getByRole('menuitem', { name });
const option = (name: string) => screen.getByRole('option', { name });
/** A key on `target` (the element that has focus); false when a handler took it (`preventDefault`). */
const press = (target: HTMLElement, key: string) => fireEvent.keyDown(target, { key });

/** Enter or Space on the focused `+`: the browser clicks it with no pointer (`detail` 0). */
function openFromKeyboard() {
  plus().focus();
  fireEvent.click(plus(), { detail: 0 });
}

describe('ChatComposerPlusMenu + ChatContextPicker from the keyboard', () => {
  it('Enter on the + opens the menu with focus on its first row; ↓ / ↑ wrap, Home / End jump', () => {
    render(<Harness />);
    openFromKeyboard();
    expect(row('Upload File')).toHaveFocus();

    press(row('Upload File'), 'ArrowDown');
    expect(row('Assign Item')).toHaveFocus();
    press(row('Assign Item'), 'ArrowDown');
    expect(row('Upload File')).toHaveFocus();
    press(row('Upload File'), 'ArrowUp');
    expect(row('Assign Item')).toHaveFocus();
    press(row('Assign Item'), 'Home');
    expect(row('Upload File')).toHaveFocus();
    press(row('Upload File'), 'End');
    expect(row('Assign Item')).toHaveFocus();
  });

  it('↓ on the + opens it on the first row, ↑ on the last; ↓ on the + of an open menu reaches its rows', () => {
    render(<Harness />);
    plus().focus();
    expect(press(plus(), 'ArrowUp')).toBe(false);
    expect(row('Assign Item')).toHaveFocus();

    fireEvent.click(plus(), { detail: 0 }); // closes
    expect(screen.queryByRole('dialog')).toBeNull();
    plus().focus();
    press(plus(), 'ArrowDown');
    expect(row('Upload File')).toHaveFocus();

    plus().focus();
    press(plus(), 'ArrowDown');
    expect(row('Upload File')).toHaveFocus();
  });

  it('a mouse click focuses the first row; a tap leaves focus in the message box', () => {
    const { unmount } = render(<Harness />);
    fireEvent.pointerDown(plus(), { pointerType: 'mouse' });
    fireEvent.click(plus(), { detail: 1 });
    expect(row('Upload File')).toHaveFocus();
    unmount();

    render(<Harness />);
    screen.getByTestId('composer').focus();
    fireEvent.pointerDown(plus(), { pointerType: 'touch' });
    fireEvent.click(plus(), { detail: 1 });
    expect(screen.getByRole('dialog')).toBeTruthy();
    expect(screen.getByTestId('composer')).toHaveFocus();
  });

  it('Esc on the + closes the open menu and is taken; on a closed menu it is left to the host', () => {
    render(<Harness />);
    openFromKeyboard();
    plus().focus();
    expect(press(plus(), 'Escape')).toBe(false);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(plus()).toHaveFocus();

    expect(press(plus(), 'Escape')).toBe(true);
  });

  it('Esc inside the first level closes the menu, is taken, and puts focus on the +', () => {
    render(<Harness />);
    openFromKeyboard();
    press(row('Upload File'), 'ArrowDown');
    expect(press(row('Assign Item'), 'Escape')).toBe(false);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(plus()).toHaveFocus();
  });

  it('Assign Item focuses the first type; Esc goes back one level, then closes', () => {
    render(<Harness />);
    openFromKeyboard();
    fireEvent.click(row('Assign Item'));
    expect(row('Device')).toHaveFocus();

    // Back is a row of the level too: ↑ from the first type reaches it, ↑ again wraps to the last type.
    const back = screen.getByRole('button', { name: 'Back' });
    press(row('Device'), 'ArrowUp');
    expect(back).toHaveFocus();
    press(back, 'ArrowUp');
    expect(row('Script')).toHaveFocus();

    expect(press(row('Script'), 'Escape')).toBe(false);
    expect(row('Upload File')).toHaveFocus();
    press(row('Upload File'), 'Escape');
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(plus()).toHaveFocus();
  });

  it('a type focuses its search; ↓ reaches the first item, ↑ returns to the search; Esc goes back to the types', async () => {
    render(<Harness />);
    openFromKeyboard();
    fireEvent.click(row('Assign Item'));
    fireEvent.click(row('Device'));
    const search = screen.getByPlaceholderText('Search for Device');
    await waitFor(() => expect(search).toHaveFocus());

    press(search, 'ArrowDown');
    expect(option('ELK-PROD-01')).toHaveFocus();
    press(option('ELK-PROD-01'), 'ArrowUp');
    expect(search).toHaveFocus();
    // Home / End stay caret keys in the search field.
    expect(press(search, 'Home')).toBe(true);
    expect(press(search, 'End')).toBe(true);
    expect(search).toHaveFocus();

    expect(press(search, 'Escape')).toBe(false);
    expect(screen.queryByPlaceholderText('Search for Device')).toBeNull();
    expect(row('Device')).toHaveFocus();
  });

  it('skips the items it cannot take at the selection limit', async () => {
    render(<Harness selected={[ITEMS[0]]} maxItems={1} />);
    openFromKeyboard();
    fireEvent.click(row('Assign Item'));
    fireEvent.click(row('Device'));
    const search = screen.getByPlaceholderText('Search for Device');
    await waitFor(() => expect(search).toHaveFocus());

    press(search, 'ArrowDown');
    expect(option('ELK-PROD-01')).toHaveFocus();
    press(option('ELK-PROD-01'), 'ArrowDown'); // 02 and 03 are disabled: wraps to Back
    expect(screen.getByRole('button', { name: 'Back' })).toHaveFocus();
  });

  it('Upload File closes the menu and leaves focus on the +', () => {
    const onUploadFile = vi.fn();
    render(<Harness onUploadFile={onUploadFile} />);
    openFromKeyboard();
    row('Upload File').focus(); // a click focuses the row it lands on
    fireEvent.click(row('Upload File'));
    expect(onUploadFile).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(plus()).toHaveFocus();
  });

  it('an outside click closes the menu and moves no focus', () => {
    render(<Harness />);
    openFromKeyboard();
    const outside = screen.getByTestId('outside');
    outside.focus();
    fireEvent.mouseDown(outside);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(outside).toHaveFocus();
  });

  it('opened by the @ filter, the picker leaves focus in the message box', () => {
    render(<Harness mentionQuery="" />);
    screen.getByTestId('composer').focus();
    fireEvent.click(plus(), { detail: 1 }); // the host opening it; no keyboard ask reaches an @ open
    expect(screen.getByRole('menu', { name: 'Context types' })).toBeTruthy();
    expect(screen.getByTestId('composer')).toHaveFocus();
  });
});
