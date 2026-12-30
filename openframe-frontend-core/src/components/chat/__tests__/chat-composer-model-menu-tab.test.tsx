/**
 * Shift+Tab out of the model menu under the message box goes where it goes with no menu open: the message box, or Send
 * when a draft enables it (CU-17tkuw6g7y6). The box is a contenteditable div, whose `tabIndex` reads -1 unless it is set.
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { createRef } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ChatComposer, type ChatComposerProps } from '../chat-composer';
import { ChatInput } from '../chat-input';
import type { ModelMenu } from '../types';
import type { ChatInputRef } from '../types/component.types';

const MODEL_MENU: ModelMenu = {
  groups: [
    {
      items: [
        { id: 'default', label: 'Use Default Model', type: 'radio', checked: true, onClick: () => undefined },
        {
          id: 'anthropic',
          label: 'Anthropic',
          type: 'submenu',
          submenu: [{ id: 'opus', label: 'Claude Opus', type: 'radio', checked: false, onClick: () => undefined }],
        },
      ],
    },
  ],
};

function renderComposer(props: Partial<ChatComposerProps> = {}) {
  const inputRef = createRef<ChatInputRef>();
  render(
    <>
      <button type="button">Before</button>
      <ChatComposer
        inputRef={inputRef}
        onSend={() => undefined}
        onStop={() => undefined}
        sending={false}
        placeholder="Reply to Mingo…"
        model={{ provider: 'ANTHROPIC', modelName: 'Opus', usedTokens: 1, contextWindow: 10, modelMenu: MODEL_MENU }}
        {...props}
      />
    </>,
  );
  return inputRef;
}

async function openModelMenu() {
  const button = screen.getByRole('button', { name: 'Chat model: Opus' });
  button.focus();
  fireEvent.keyDown(button, { key: 'Enter' });
  const row = await screen.findByRole('menuitemradio', { name: 'Use Default Model' });
  await waitFor(() => expect(row).toHaveFocus());
  return row;
}

async function shiftTab(from: HTMLElement) {
  fireEvent.keyDown(from, { key: 'Tab', shiftKey: true });
  await waitFor(() => expect(screen.queryAllByRole('menu')).toHaveLength(0));
}

beforeEach(() => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 600, 200, 24));
  vi.stubGlobal('matchMedia', () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('Shift+Tab out of the model menu', () => {
  it('moves to the empty message box', async () => {
    renderComposer();
    await shiftTab(await openModelMenu());
    expect(screen.getByRole('textbox')).toHaveFocus();
  });

  it('moves to the message box from a submenu, with every level gone', async () => {
    renderComposer();
    await openModelMenu();
    const provider = screen.getByRole('menuitem', { name: 'Anthropic' });
    provider.focus();
    fireEvent.keyDown(provider, { key: 'ArrowRight' });
    const model = await screen.findByRole('menuitemradio', { name: 'Claude Opus' });
    model.focus();
    await shiftTab(model);
    expect(screen.getByRole('textbox')).toHaveFocus();
  });

  it('moves to Send when there is a draft', async () => {
    const inputRef = renderComposer();
    act(() => inputRef.current?.setValue('hello'));
    // A draft set from outside takes the focus a frame later.
    await waitFor(() => expect(screen.getByRole('textbox')).toHaveFocus());
    await shiftTab(await openModelMenu());
    expect(screen.getByRole('button', { name: 'Send message' })).toHaveFocus();
  });
});

describe('ChatInput in the tab order', () => {
  it('is in it while it takes text, and out of it while it is locked', () => {
    const { rerender } = render(<ChatInput onSend={() => undefined} />);
    expect(screen.getByRole('textbox').tabIndex).toBe(0);
    rerender(<ChatInput onSend={() => undefined} disabled />);
    expect(screen.getByRole('textbox').tabIndex).toBe(-1);
  });
});
