/**
 * The composer behaves like a combobox over a text box:
 * - the editor keeps its caret: any focus that is not a click into it (code, a picker or the `/` list closing, Tab)
 *   gets back the caret it had, never the start of the input;
 * - the `/` list shows only while the focus is in the composer, closes when it leaves and opens again when it comes
 *   back; Esc closes it until the draft changes or the focus leaves and returns.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputRef, SlashCommandsProp } from '../types/component.types';

const slashCommands: SlashCommandsProp = {
  fetchCommands: () =>
    Promise.resolve([
      {
        id: 'devices',
        description: 'Device playbooks',
        actions: [],
        label: 'Devices',
        section: { key: 'playbooks', label: 'Playbooks' },
      },
    ]),
};

/** Where the caret is, as an offset into the editor's text. */
function caretOffset(editor: HTMLElement): number | null {
  const sel = window.getSelection();
  const anchor = sel?.anchorNode;
  if (!sel || !anchor || !editor.contains(anchor)) return null;
  const range = document.createRange();
  range.selectNodeContents(editor);
  range.setEnd(anchor, sel.anchorOffset);
  return range.toString().length;
}

const microtask = () => act(() => new Promise<void>(resolve => queueMicrotask(resolve)));

function setup() {
  const ref = createRef<ChatInputRef>();
  render(
    <>
      <ChatInput ref={ref} onSend={vi.fn()} slashCommands={slashCommands} />
      <input aria-label="elsewhere" />
    </>,
  );
  const editor = screen.getByRole('textbox', { name: 'Enter your Request...' });
  return { ref, editor, elsewhere: screen.getByLabelText('elsewhere') };
}

describe('ChatInput caret', () => {
  it('keeps the caret after the command a click picked', async () => {
    const { ref, editor } = setup();
    act(() => editor.focus());
    act(() => ref.current?.setValue('/'));
    const row = await screen.findByRole('menuitem');
    // A real click: the press goes to the row first, then the click.
    const pressed = fireEvent.mouseDown(row);
    fireEvent.click(row);
    expect(pressed).toBe(false); // the list keeps the focus in the input
    await waitFor(() => expect(ref.current?.getValue()).toBe('/devices '));
    await new Promise(resolve => requestAnimationFrame(() => resolve(null)));
    expect(caretOffset(editor)).toBe('/devices '.length);
  });

  it('gives the caret back when the focus returns from elsewhere (Esc on a picker, Tab, code)', async () => {
    const { ref, editor, elsewhere } = setup();
    act(() => ref.current?.setValue('/devices '));
    act(() => elsewhere.focus());
    // The browser puts the caret at the start of a contenteditable focused from code; the editor moves it back.
    act(() => editor.focus());
    await microtask();
    expect(editor).toHaveFocus();
    expect(caretOffset(editor)).toBe('/devices '.length);
  });
});

describe('ChatInput / list (combobox)', () => {
  it('shows only while the focus is in the composer, and again when it comes back', async () => {
    const { ref, editor, elsewhere } = setup();
    act(() => ref.current?.setValue('/de'));
    await screen.findByRole('menuitem');

    act(() => elsewhere.focus());
    expect(screen.queryByRole('menuitem')).toBeNull();

    act(() => editor.focus());
    await screen.findByRole('menuitem');
  });

  it('Esc closes it until the draft changes or the focus leaves and returns', async () => {
    const { ref, editor, elsewhere } = setup();
    act(() => editor.focus());
    act(() => ref.current?.setValue('/de'));
    await screen.findByRole('menuitem');

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(screen.queryByRole('menuitem')).toBeNull();

    act(() => ref.current?.setValue('/dev'));
    await screen.findByRole('menuitem');

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(screen.queryByRole('menuitem')).toBeNull();
    act(() => elsewhere.focus());
    act(() => editor.focus());
    await screen.findByRole('menuitem');
  });
});
