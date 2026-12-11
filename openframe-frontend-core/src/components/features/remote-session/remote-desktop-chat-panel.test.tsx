/**
 * `RemoteDesktopChatPanel`'s `maxLength` reaches its composer: the count past 90% of the limit, the limit in words and
 * no send over it; without it the composer has no limit.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { RemoteDesktopChatPanel } from './remote-desktop-chat-panel';

const LIMIT = 10_000;

function setup(maxLength?: number) {
  const onSend = vi.fn(() => Promise.resolve(true));
  render(
    <RemoteDesktopChatPanel
      messages={[]}
      technician={{ name: 'Alex' }}
      sending={false}
      onSend={onSend}
      maxLength={maxLength}
      variant="side"
    />,
  );
  return { onSend };
}

/** Type the way the browser does: mutate the DOM, then fire `input` so the editor reads it back. */
function type(text: string) {
  const el = screen.getByRole('textbox');
  el.textContent = text;
  fireEvent.input(el);
}

const send = () => screen.getByRole('button', { name: 'Send message' });

describe('RemoteDesktopChatPanel maxLength', () => {
  it('shows the count against the limit past 90% of it', () => {
    setup(LIMIT);
    type('a'.repeat(9_001));
    expect(screen.getByTestId('chat-input-length-note')).toHaveTextContent('9,001 / 10,000');
    expect(send()).toBeEnabled();
  });

  it('sends a message of exactly the limit', () => {
    const { onSend } = setup(LIMIT);
    type('a'.repeat(LIMIT));
    fireEvent.click(send());
    expect(onSend).toHaveBeenCalledWith('a'.repeat(LIMIT));
  });

  it('over the limit says the limit and does not send, by the button or Enter', () => {
    const { onSend } = setup(LIMIT);
    type('a'.repeat(10_500));
    expect(screen.getByRole('status')).toHaveTextContent('Messages can be up to 10,000 characters');
    expect(send()).toBeDisabled();
    fireEvent.keyDown(screen.getByRole('textbox'), { key: 'Enter' });
    expect(onSend).not.toHaveBeenCalled();
  });

  it('without a limit shows no count and sends a long message', () => {
    const { onSend } = setup();
    type('a'.repeat(10_500));
    expect(screen.queryByTestId('chat-input-length-note')).not.toBeInTheDocument();
    fireEvent.click(send());
    expect(onSend).toHaveBeenCalledWith('a'.repeat(10_500));
  });
});
