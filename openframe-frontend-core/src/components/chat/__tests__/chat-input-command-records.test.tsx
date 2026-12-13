/**
 * A command that takes a record offers its records while one is typed after it. Nothing is picked for the person: Enter
 * sends what is typed unless a row is highlighted.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputRef, SlashCommandSummary, SlashCommandsProp } from '../types/component.types';

const command = (over: Partial<SlashCommandSummary>): SlashCommandSummary => ({
  id: 'release-email',
  label: 'Release email',
  description: 'Write the email',
  actions: [],
  ...over,
});

function setup(row: SlashCommandSummary, draft: string) {
  const searchRecords = vi.fn(() =>
    Promise.resolve([
      { value: 'v1.9.0', label: 'Version 1.9' },
      { value: 'v1.8.0', label: 'Version 1.8' },
    ]),
  );
  const slashCommands: SlashCommandsProp = { fetchCommands: () => Promise.resolve([row]), searchRecords };
  const onSend = vi.fn();
  const ref = createRef<ChatInputRef>();
  render(<ChatInput ref={ref} onSend={onSend} slashCommands={slashCommands} />);
  act(() => {
    ref.current?.setValue(draft);
  });
  return { ref, onSend, searchRecords, editor: screen.getByRole('textbox') };
}

describe('ChatInput: the record after a command', () => {
  it('writes the highlighted record after the command', async () => {
    const { ref, editor, onSend, searchRecords } = setup(
      command({ recordType: 'release', recordSource: 'product-releases' }),
      '/release-email 1.9',
    );
    expect(await screen.findByRole('menu', { name: 'Choose a release' })).toBeInTheDocument();
    expect(searchRecords).toHaveBeenCalledWith(
      expect.objectContaining({ id: 'release-email' }),
      '1.9',
      expect.any(AbortSignal),
    );
    fireEvent.keyDown(editor, { key: 'ArrowDown' });
    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(ref.current?.getValue()).toBe('/release-email v1.9.0');
    expect(onSend).not.toHaveBeenCalled();
    expect(screen.queryByRole('menu')).toBeNull();
  });

  it('sends what is typed when no row is highlighted', async () => {
    const { editor, onSend } = setup(command({ recordSource: 'product-releases' }), '/release-email v2');
    await screen.findByRole('menu');
    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(onSend).toHaveBeenCalledTimes(1);
    expect(onSend.mock.calls[0][0]).toBe('/release-email v2');
  });

  it('closes on Esc and keeps the draft', async () => {
    const { ref, editor } = setup(command({ recordSource: 'product-releases' }), '/release-email v2');
    await screen.findByRole('menu');
    fireEvent.keyDown(editor, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('menu')).toBeNull());
    expect(ref.current?.getValue()).toBe('/release-email v2');
  });

  it('searches nothing for a command that takes no record', async () => {
    const { searchRecords } = setup(command({}), '/release-email v2');
    await new Promise(resolve => setTimeout(resolve, 400));
    expect(searchRecords).not.toHaveBeenCalled();
    expect(screen.queryByRole('menu')).toBeNull();
  });
});
