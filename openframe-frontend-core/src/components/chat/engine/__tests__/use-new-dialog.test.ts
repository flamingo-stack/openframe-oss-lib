import { act, renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { textOfParts } from '../../../../chat-protocol/chat-message';
import type { UiChunk } from '../../../../chat-protocol/ui-chunks';
import type { ChatStreamTransport } from '../chat-transport';
import { useChatEngine } from '../use-chat-engine';

/** A stream whose next chunk comes when the test says so, and which ignores its abort, as a slow network would. */
function slowStream() {
  const waiting: ((chunk: UiChunk | null) => void)[] = [];
  const queued: (UiChunk | null)[] = [];
  const signals: AbortSignal[] = [];
  const push = (chunk: UiChunk | null) => {
    const next = waiting.shift();
    if (next) next(chunk);
    else queued.push(chunk);
  };
  const transport: ChatStreamTransport = {
    kind: 'stream',
    openTurn: (_turn, signal) => {
      signals.push(signal);
      return Promise.resolve(
        (async function* () {
          for (;;) {
            const chunk = queued.length > 0 ? queued.shift() : await new Promise<UiChunk | null>(r => waiting.push(r));
            if (!chunk) return;
            yield chunk;
          }
        })(),
      );
    },
  };
  return { transport, push, signals };
}

describe('clearing a chat whose open dialog is its host’s', () => {
  it('stops the answer being written, so none of it comes back into the cleared thread', async () => {
    const { transport, push, signals } = slowStream();
    const { result } = renderHook(() => useChatEngine({ transport, dialogId: 'd-1' }));
    let sending!: Promise<unknown>;
    await act(async () => {
      sending = result.current.sendMessage('How long does setup take?');
      push({ type: 'start', messageId: 'a1' });
      push({ type: 'text-start', id: 't1' });
      push({ type: 'text-delta', id: 't1', delta: 'About ' });
      await new Promise(resolve => setTimeout(resolve, 0));
    });
    expect(result.current.messages.map(m => textOfParts(m.parts))).toContain('How long does setup take?');

    act(() => result.current.clearMessages());
    expect(signals[0]?.aborted).toBe(true);
    expect(result.current.messages).toEqual([]);

    await act(async () => {
      push({ type: 'text-delta', id: 't1', delta: 'an hour' });
      push(null);
      await sending;
    });
    expect(result.current.messages).toEqual([]);
  });

  it('starts no dialog of its own', async () => {
    const { transport, signals } = slowStream();
    const { result } = renderHook(() => useChatEngine({ transport, dialogId: 'd-1' }));
    await act(async () => {
      expect(await result.current.startNewDialog({ prompt: 'How long does setup take?' })).toBeNull();
    });
    expect(signals).toEqual([]);
    expect(result.current.messages).toEqual([]);
  });
});
