/**
 * A send made while a dialog is being created goes into that dialog (CU-17tkuw69k15): a launcher (the Mingo button next
 * to Add Policy) creates its dialog over a round trip, and a message typed and sent before it opens used to create a
 * second dialog, or to land in the one that was open. Where the new dialog starts with a message, the send is refused
 * instead: the server takes no other until that one is answered.
 */

import { act, renderHook } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { textOfParts } from '../../../../chat-protocol/chat-message';
import type { ChatMessage } from '../../../../chat-protocol/chat-message';
import type { HistoricalMessage } from '../../types';
import type { ChatHistoryBackend, ChatLiveTailOptions, ChatLiveTailTransport } from '../chat-transport';
import { useChatEngine } from '../use-chat-engine';

const STARTER = 'What do you want to monitor?';

const history = (id: string, text: string, lastChunkStreamSeq?: number): HistoricalMessage[] => [
  {
    id,
    createdAt: '2026-11-24T09:00:00Z',
    owner: { type: 'ASSISTANT' },
    ...(lastChunkStreamSeq === undefined ? {} : { lastChunkStreamSeq }),
    parts: [{ type: 'TEXT', text }],
  },
];

/**
 * Every promise settled, and nothing committed yet inside `act`: a waiting send goes on before React renders the created
 * dialog, as in a browser.
 */
const nextTask = () => new Promise<void>(resolve => setTimeout(resolve, 0));

/** An engine whose creates settle when the test says so, and whose tail subscribes to each dialog as it opens. */
function setup() {
  const creates: Array<{ succeed: (dialogId: string) => void; fail: () => void }> = [];
  const createDialog = vi.fn(
    () =>
      new Promise<{ dialogId: string }>((resolve, reject) => {
        creates.push({ succeed: dialogId => resolve({ dialogId }), fail: () => reject(new Error('refused')) });
      }),
  );
  const publish = vi.fn<ChatLiveTailTransport['publish']>();
  const tail: { current: ChatLiveTailOptions | null } = { current: null };
  const transport: ChatLiveTailTransport = {
    replays: true,
    useLiveTail: options => {
      tail.current = options;
    },
    publish,
  };
  const backend: ChatHistoryBackend = {
    fetchDialogs: () => Promise.resolve({ dialogs: [], nextCursor: null }),
    fetchDialogMessages: ({ dialogId }) =>
      Promise.resolve({
        messages: dialogId.startsWith('old') ? history('o1', 'earlier answer', 7) : history('g1', STARTER),
        nextCursor: null,
      }),
    createDialog,
  };
  const { result } = renderHook(() => useChatEngine({ transport, history: backend }));
  /** Lets the reads and the commits settle, then subscribes the tail to the dialog on screen. */
  const settle = async () => {
    await act(async () => {
      await nextTask();
    });
    await act(async () => {
      tail.current?.onSubscribed?.();
      await nextTask();
    });
  };
  const open = async (id: string) => {
    act(() => result.current.selectDialog(id));
    await settle();
  };
  const succeed = async (index: number, dialogId: string) => {
    await act(async () => {
      creates[index]?.succeed(dialogId);
      await nextTask();
    });
    await settle();
  };
  const fail = async (index: number) => {
    await act(async () => {
      creates[index]?.fail();
      await nextTask();
    });
    await settle();
  };
  return { result, createDialog, publish, settle, open, succeed, fail };
}

const thread = (messages: ChatMessage[]) => messages.map(message => [message.role, textOfParts(message.parts)]);
const published = (publish: ReturnType<typeof setup>['publish']) =>
  publish.mock.calls.map(([text, options]) => [text, options.dialogId]);

describe('useChatEngine: a send while a dialog is being created', () => {
  it("goes into the launcher's dialog, under its starter message, and creates no other", async () => {
    const { result, createDialog, publish, succeed } = setup();
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    expect(result.current.isCreatingDialog).toBe(true);
    expect(result.current.isFirstTurnPending).toBe(false);
    let sent: Promise<boolean | void> | undefined;
    act(() => {
      sent = result.current.sendMessage('disk below 10%');
    });
    await succeed(0, 'intent1');

    await expect(sent).resolves.toBe(true);
    expect(createDialog).toHaveBeenCalledTimes(1);
    expect(published(publish)).toEqual([['disk below 10%', 'intent1']]);
    expect(result.current.activeDialogId).toBe('intent1');
    expect(result.current.isCreatingDialog).toBe(false);
    expect(thread(result.current.messages).slice(0, 2)).toEqual([
      ['assistant', STARTER],
      ['user', 'disk below 10%'],
    ]);
  });

  it('goes into it from a dialog that was open too, which stays as it was', async () => {
    const { result, publish, open, succeed } = setup();
    await open('old1');
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    act(() => void result.current.sendMessage('disk below 10%'));
    expect(thread(result.current.messages)).toEqual([['assistant', 'earlier answer']]);
    await succeed(0, 'intent1');

    expect(published(publish)).toEqual([['disk below 10%', 'intent1']]);
    await open('old1');
    expect(thread(result.current.messages)).toEqual([['assistant', 'earlier answer']]);
  });

  it.each<[string, (chat: ReturnType<typeof useChatEngine>) => unknown, string[]]>([
    ['a first send', chat => chat.sendMessage('one'), ['one']],
    ["a launcher's own prompt", chat => chat.startNewDialog({ prompt: 'one' }), ['one']],
    ['a named dialog, whose host sends next', chat => chat.startNewDialog({ title: 'Check this file' }), []],
  ])('is refused while %s is creating one: the server answers that message first', async (_name, start, sent) => {
    const { result, createDialog, publish, succeed } = setup();
    act(() => void start(result.current));
    expect(result.current.isFirstTurnPending).toBe(true);
    let second: boolean | void | undefined;
    await act(async () => {
      second = await result.current.sendMessage('two');
    });
    expect(second).toBe(false);
    await succeed(0, 'new1');

    expect(result.current.isFirstTurnPending).toBe(false);
    expect(createDialog).toHaveBeenCalledTimes(1);
    expect(published(publish)).toEqual(sent.map(text => [text, 'new1']));
    expect(thread(result.current.messages).filter(([role]) => role === 'user')).toEqual(
      sent.map(text => ['user', text]),
    );
  });

  it('a dialog opened while a first message creates another takes sends of its own', async () => {
    const { result, publish, open, succeed } = setup();
    act(() => void result.current.startNewDialog({ prompt: 'one' }));
    await open('old1');
    expect(result.current.isFirstTurnPending).toBe(false);
    act(() => void result.current.sendMessage('for this one'));
    await succeed(0, 'new1');
    expect(published(publish)).toEqual([
      ['for this one', 'old1'],
      ['one', 'new1'],
    ]);
  });

  it.each([
    ['no dialog open', null],
    ['another dialog open', 'old1'],
  ])('is refused when the create fails, %s: nothing is published, the next send is on its own', async (_name, from) => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
    const { result, createDialog, publish, settle, open, succeed, fail } = setup();
    if (from) await open(from);
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    let sent: Promise<boolean | void> | undefined;
    act(() => {
      sent = result.current.sendMessage('disk below 10%');
    });
    await fail(0);

    await expect(sent).resolves.toBe(false);
    expect(publish).not.toHaveBeenCalled();
    expect(result.current.activeDialogId).toBe(from);
    expect(result.current.isCreatingDialog).toBe(false);

    act(() => void result.current.sendMessage('again'));
    if (from) await settle();
    else await succeed(1, 'new2');
    expect(createDialog).toHaveBeenCalledTimes(from ? 1 : 2);
    expect(published(publish)).toEqual([['again', from ?? 'new2']]);
    consoleError.mockRestore();
  });

  it('a send from another dialog opened meanwhile goes into that one', async () => {
    const { result, publish, open, succeed } = setup();
    await open('old1');
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    await open('old2');
    act(() => void result.current.sendMessage('for the second one'));
    await succeed(0, 'intent1');
    expect(published(publish)).toEqual([['for the second one', 'old2']]);
  });

  it('one create ending does not end another begun from a new chat meanwhile', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
    const { result, createDialog, publish, open, succeed, fail } = setup();
    await open('old1');
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    act(() => result.current.selectDialog(null));
    act(() => void result.current.sendMessage('one'));
    await fail(0);

    expect(result.current.isCreatingDialog).toBe(true);
    expect(result.current.isFirstTurnPending).toBe(true);
    await act(async () => {
      await expect(result.current.sendMessage('two')).resolves.toBe(false);
    });
    await succeed(1, 'new1');
    expect(result.current.isCreatingDialog).toBe(false);
    expect(createDialog).toHaveBeenCalledTimes(2);
    expect(published(publish)).toEqual([['one', 'new1']]);
    consoleError.mockRestore();
  });

  it('once it has opened, a send from the new-chat surface creates its own dialog again', async () => {
    const { result, publish, succeed } = setup();
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    await succeed(0, 'intent1');
    act(() => result.current.selectDialog(null));
    act(() => void result.current.sendMessage('something else'));
    await succeed(1, 'new2');
    expect(published(publish)).toEqual([['something else', 'new2']]);
  });

  it('an answer to a card stays in the dialog that asked', async () => {
    const { result, publish, open, succeed } = setup();
    await open('old1');
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    act(() => result.current.actions.selectAsk?.('Windows only'));
    await succeed(0, 'intent1');
    expect(published(publish)).toEqual([['Windows only', 'old1']]);
    expect(publish.mock.calls[0]?.[1]).not.toHaveProperty('inOpenDialog');
  });

  it("a playbook form's answer stays in the dialog it sits in, with its playbook", async () => {
    const { result, publish, open, succeed } = setup();
    const playbook = { ref: '/disk-cleanup', inputs: { scope: 'all devices' } };
    await open('old1');
    act(() => void result.current.startNewDialog({ intent: 'CREATE_POLICY' }));
    act(() => result.current.actions.continuePlaybook?.('Start', playbook));
    await succeed(0, 'intent1');
    expect(published(publish)).toEqual([['Start', 'old1']]);
    expect(publish.mock.calls[0]?.[1]).toMatchObject({ playbook });
    expect(publish.mock.calls[0]?.[1]).not.toHaveProperty('inOpenDialog');
  });
});
