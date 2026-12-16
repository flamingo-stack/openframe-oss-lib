/**
 * Choosing a command from the `/` list leaves the caret after it (`/devices |`), not at the start of the input.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputRef, SlashCommandsProp } from '../types/component.types';

const slashCommands: SlashCommandsProp = {
  fetchCommands: async () => [
    { id: 'devices', description: 'Device playbooks', actions: [], label: 'Devices', section: 'playbooks' },
  ],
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

describe('ChatInput / list', () => {
  it('keeps the caret after the command a click picked', async () => {
    const ref = createRef<ChatInputRef>();
    render(<ChatInput ref={ref} onSend={vi.fn()} slashCommands={slashCommands} />);
    const editor = screen.getByRole('textbox');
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
});
