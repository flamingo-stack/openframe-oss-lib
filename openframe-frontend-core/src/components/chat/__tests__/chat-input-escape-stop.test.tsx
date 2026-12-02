/**
 * Esc in `ChatInput` stops a streaming reply as the Stop button does: only while Stop is armed (`sending` with
 * `onStop`), once, without touching the draft, not while an IME composition ends, and only after an open `/` list or
 * `@` query has taken its own Esc. It claims the key (`defaultPrevented`) so a host's document-level Esc (the Mingo
 * sheet closing) skips it, and leaves the key alone when nothing streams.
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ChatInput } from '../chat-input';
import type { ChatInputProps, ChatInputRef, SlashCommandsProp } from '../types/component.types';

const DRAFT = 'half a thought';

function setup(props: Partial<ChatInputProps> = {}, draft = DRAFT) {
  const ref = createRef<ChatInputRef>();
  render(<ChatInput ref={ref} onSend={vi.fn()} {...props} />);
  act(() => {
    ref.current?.setValue(draft);
  });
  return { ref, editor: screen.getByRole('textbox') };
}

const cleanups: (() => void)[] = [];
afterEach(() => {
  for (const fn of cleanups.splice(0)) fn();
});

/** What a document-level Esc listener (the Mingo sheet's) sees: whether the key was taken. */
function watchDocumentEsc() {
  const prevented: boolean[] = [];
  const listener = (e: KeyboardEvent) => {
    if (e.key === 'Escape') prevented.push(e.defaultPrevented);
  };
  document.addEventListener('keydown', listener);
  cleanups.push(() => document.removeEventListener('keydown', listener));
  return prevented;
}

describe('ChatInput Esc stops a streaming reply', () => {
  it('stops it once and keeps the draft', () => {
    const onStop = vi.fn();
    const { ref, editor } = setup({ sending: true, onStop });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).toHaveBeenCalledTimes(1);
    expect(ref.current?.getValue()).toBe(DRAFT);
    expect(editor).toHaveTextContent(DRAFT);
  });

  it('does nothing when no reply streams', () => {
    const onStop = vi.fn();
    const { editor } = setup({ sending: false, onStop });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).not.toHaveBeenCalled();
  });

  it('does nothing while sending without a stop (Fae compacting)', () => {
    const { ref, editor } = setup({ sending: true });
    expect(() => fireEvent.keyDown(editor, { key: 'Escape' })).not.toThrow();
    expect(ref.current?.getValue()).toBe(DRAFT);
  });

  it('asks once while the first stop is still on its way, as the button does', () => {
    const onStop = vi.fn(() => new Promise<void>(() => {}));
    const { editor } = setup({ sending: true, onStop });
    fireEvent.keyDown(editor, { key: 'Escape' });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: 'Stop generation' })).toBeDisabled();
  });

  it('leaves the Esc that ends an IME composition alone', () => {
    const onStop = vi.fn();
    const { editor } = setup({ sending: true, onStop });

    fireEvent.compositionStart(editor);
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).not.toHaveBeenCalled();
    fireEvent.compositionEnd(editor);

    fireEvent.keyDown(editor, { key: 'Escape', isComposing: true });
    expect(onStop).not.toHaveBeenCalled();

    // WebKit fires compositionend before that keydown, so 229 is all that is left of the composition there.
    fireEvent.keyDown(editor, { key: 'Escape', keyCode: 229 });
    expect(onStop).not.toHaveBeenCalled();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).toHaveBeenCalledTimes(1);
  });

  it('lets an open / list take the first Esc', async () => {
    const onStop = vi.fn();
    const slashCommands: SlashCommandsProp = {
      fetchCommands: vi.fn().mockResolvedValue([{ id: 'tickets', description: 'My tickets', actions: [] }]),
    };
    const { editor } = setup({ sending: true, onStop, slashCommands }, '/');
    expect(await screen.findByRole('menu')).toBeInTheDocument();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(onStop).not.toHaveBeenCalled();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).toHaveBeenCalledTimes(1);
  });

  it('lets an open @ query take the first Esc', () => {
    const onStop = vi.fn();
    const { ref, editor } = setup({ sending: true, onStop, onMentionQueryChange: vi.fn() }, 'ask @mac');

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(ref.current?.getValue()).toBe('ask ');
    expect(onStop).not.toHaveBeenCalled();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onStop).toHaveBeenCalledTimes(1);
  });

  it('claims the key while it stops a reply, and leaves it to the host otherwise', () => {
    const prevented = watchDocumentEsc();
    const { editor } = setup({ sending: true, onStop: vi.fn() });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(prevented).toEqual([true]);
  });

  it('leaves an idle Esc to the host, so the Mingo sheet still closes on it', () => {
    const prevented = watchDocumentEsc();
    const { editor } = setup({ sending: false, onStop: vi.fn() });
    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(prevented).toEqual([false]);
  });
});
