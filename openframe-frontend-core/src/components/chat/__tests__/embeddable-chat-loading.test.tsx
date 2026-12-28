import { act, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const heard: Array<{ type: string; detail: unknown }> = [];
/** The chats that attached their listeners. A chat is on the page a moment before it is one of them. */
const listeningChats = { count: 0 };

// The chat, reduced to what its loading relies on: once mounted it listens for
// the open events, then asks for the open that was sent before it was listening.
vi.mock('../embeddable-chat', async () => {
  const { forwardRef, useEffect } = await import('react');
  const { chatListensForAskAiOpens } = await import('../utils/ask-ai-events');
  return {
    EmbeddableChat: forwardRef<unknown, { activeAgentSlug?: string }>(function Chat({ activeAgentSlug }, _ref) {
      useEffect(() => {
        const onOpen = (event: Event) => heard.push({ type: event.type, detail: (event as CustomEvent).detail });
        window.addEventListener('ask-ai:open', onOpen);
        window.addEventListener('ask-ai:open-with-ref', onOpen);
        return () => {
          window.removeEventListener('ask-ai:open', onOpen);
          window.removeEventListener('ask-ai:open-with-ref', onOpen);
        };
      }, []);
      useEffect(() => {
        const stop = chatListensForAskAiOpens();
        listeningChats.count += 1;
        return stop;
      }, []);
      return <div data-testid="chat">{activeAgentSlug}</div>;
    }),
  };
});

import { EmbeddableChat } from '../index';
import { ASK_AI_TRIGGER_ATTRIBUTE, holdAskAiOpens } from '../utils/ask-ai-events';

/** A pointer reaching an element that opens the chat: the visitor's intent. */
function pointAtATrigger() {
  const trigger = document.createElement('button');
  trigger.setAttribute(ASK_AI_TRIGGER_ATTRIBUTE, '');
  document.body.appendChild(trigger);
  act(() => {
    trigger.dispatchEvent(new Event('pointerover', { bubbles: true }));
  });
  trigger.remove();
}

/** The chat is on the page and hears opens. */
async function chatIsListening() {
  await screen.findByTestId('chat');
  await waitFor(() => expect(listeningChats.count).toBe(1));
}

describe('EmbeddableChat, loaded on its own', () => {
  beforeEach(() => {
    heard.length = 0;
    listeningChats.count = 0;
  });
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('loads nothing until the visitor shows they want the chat', async () => {
    render(<EmbeddableChat activeAgentSlug="fae" />);
    await act(async () => {
      await new Promise(resolve => setTimeout(resolve, 50));
    });
    expect(screen.queryByTestId('chat')).toBeNull();
  });

  it('is the one chat: on intent the barrel draws the chat itself, with the props it was given', async () => {
    render(<EmbeddableChat activeAgentSlug="fae" />);
    pointAtATrigger();
    expect((await screen.findByTestId('chat')).textContent).toBe('fae');
  });

  it('loads at once when an open is sent', async () => {
    render(<EmbeddableChat />);
    act(() => {
      window.dispatchEvent(new CustomEvent('ask-ai:open', { detail: { source: 'flamingo' } }));
    });
    expect(await screen.findByTestId('chat')).toBeTruthy();
  });

  it('delivers an open that was sent before the chat had loaded', async () => {
    const detail = { source: 'flamingo', prompt: 'How do I start?' };
    // No chat is listening: the open is held, then delivered to the next chat that mounts.
    holdAskAiOpens();
    act(() => {
      window.dispatchEvent(new CustomEvent('ask-ai:open', { detail }));
    });
    expect(heard).toEqual([]);
    render(<EmbeddableChat />);
    await chatIsListening();
    expect(heard).toEqual([{ type: 'ask-ai:open', detail }]);
  });

  it("loads the host's stylesheet when, and only when, the chat starts loading", async () => {
    const loadStyles = vi.fn();
    render(<EmbeddableChat loadStyles={loadStyles} />);
    await act(async () => {
      await new Promise(resolve => setTimeout(resolve, 50));
    });
    expect(loadStyles).not.toHaveBeenCalled();
    pointAtATrigger();
    await screen.findByTestId('chat');
    expect(loadStyles).toHaveBeenCalledTimes(1);
  });

  it('hears an open sent once it is listening exactly once', async () => {
    render(<EmbeddableChat />);
    pointAtATrigger();
    await chatIsListening();
    const detail = { source: 'flamingo' };
    act(() => {
      window.dispatchEvent(new CustomEvent('ask-ai:open-with-ref', { detail }));
    });
    expect(heard).toEqual([{ type: 'ask-ai:open-with-ref', detail }]);
  });
});
