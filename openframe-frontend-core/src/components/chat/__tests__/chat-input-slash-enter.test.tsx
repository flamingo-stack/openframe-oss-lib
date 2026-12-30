/**
 * The `/` list and the keys read one arrangement: when what is typed moves the best match to the top before the next
 * read of the commands answers, Enter takes the row drawn as highlighted.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputRef, SlashCommandSummary, SlashCommandsProp } from '../types/component.types';
import { typeDraft } from './type-draft';

const COMMANDS: SlashCommandSummary[] = [
  {
    id: 'devices',
    description: 'Device playbooks',
    actions: [],
    label: 'Devices',
    section: { key: 'playbooks', label: 'Playbooks' },
  },
  {
    id: 'faqs',
    description: 'Questions people ask',
    actions: [],
    label: 'FAQs',
    section: { key: 'knowledge', label: 'Knowledge base' },
  },
];

describe('ChatInput / list: Enter', () => {
  it('takes the highlighted row when the best match moves before the next read answers', async () => {
    // The first read (for `/`) answers at once; the read for `/f` never does, so the list holds the first answer.
    const fetchCommands = vi.fn((prefix: string) =>
      prefix === '' ? Promise.resolve(COMMANDS) : new Promise<SlashCommandSummary[]>(() => {}),
    );
    const slashCommands: SlashCommandsProp = { fetchCommands };
    const ref = createRef<ChatInputRef>();
    render(<ChatInput ref={ref} onSend={vi.fn()} slashCommands={slashCommands} />);
    const editor = screen.getByRole('textbox', { name: 'Enter your Request...' });
    act(() => editor.focus());
    typeDraft(editor, '/');
    await waitFor(() => expect(screen.getAllByRole('menuitem')).toHaveLength(2));
    expect(screen.getAllByRole('menuitem')[0]).toHaveTextContent('Devices');

    typeDraft(editor, '/f');
    const highlighted = screen.getAllByRole('menuitem').find(row => row.getAttribute('aria-current') === 'true');
    expect(highlighted).toHaveTextContent('FAQs');

    fireEvent.keyDown(editor, { key: 'Enter' });
    await waitFor(() => expect(ref.current?.getValue()).toBe('/faqs '));
  });
});
