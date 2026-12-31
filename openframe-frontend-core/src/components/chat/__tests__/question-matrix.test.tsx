/**
 * Every way an answer can hold a question, told by the entries OpenFrame's agent sends: read off the page once the answer is
 * over, and again as the stored chat a reload opens. In a picture, `?Which` is a question that can be answered, `!Which` one
 * that is locked, `[look]` a tool's finished row, and `...` the thread saying that it works.
 */
import { fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { ChatMessageList } from '../chat-message-list';
import { createChatStreamReducer } from '../stream/chat-stream-reducer';
import type { HistoricalMessage } from '../types';
import { processHistoricalMessages } from '../utils/process-historical-messages';

class QuietObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
}
const picked = vi.fn();
beforeEach(() => {
  vi.stubGlobal('IntersectionObserver', QuietObserver);
  vi.stubGlobal('ResizeObserver', QuietObserver);
  vi.stubGlobal('CSS', { escape: (value: string) => value });
  Element.prototype.scrollIntoView = () => {};
  picked.mockReset();
});
afterEach(() => vi.unstubAllGlobals());

type Entry = Record<string, unknown>;
type Turn = string | readonly Entry[];

const text = (said: string): Entry => ({ type: 'TEXT', text: said });
const tool = (name: string, toolFunction: string, success: boolean, result: string): Entry[] => [
  { type: 'EXECUTING_TOOL', toolExecutionRequestId: name, toolFunction, title: name, parameters: {} },
  { type: 'EXECUTED_TOOL', toolExecutionRequestId: name, toolFunction, title: name, parameters: {}, success, result },
];
const looks = tool('look', 'searchMachines', true, 'found');
const card = (question: string, ...labels: string[]): Entry => ({
  type: 'ASK',
  question,
  options: labels.map(label => ({ label })),
});
/** `askUser`: its call, the question, its result. */
const asks = (question: string, ...labels: string[]): Entry[] => {
  const [executing, executed] = tool(`ask ${question}`, 'askUser', true, 'Shown.');
  return [executing, card(question, ...labels), executed];
};
const refused = tool('ask refused', 'askUser', false, 'Two options are the same');
const WHICH = asks('Which customer', 'All', 'One');

const NAMES = ['Which customer', 'Which site', 'ask', 'look', 'Hello.', 'One moment.', 'Thanks.'];

function picture(messages: ChatMessage[], busy: boolean) {
  const { container, unmount } = render(
    <ChatMessageList messages={messages} assistantType="mingo" isTyping={busy} actions={{ selectAsk: picked }} />,
  );
  const page = container.textContent ?? '';
  const seen = NAMES.flatMap(name => {
    const at = page.indexOf(name);
    if (at === -1) return [];
    const question = screen.queryByRole('group', { name });
    if (question) {
      const open = within(question)
        .getAllByRole('button')
        .some(option => !(option as HTMLButtonElement).disabled && /^\d\./.test(option.textContent ?? ''));
      return [{ at, says: `${open ? '?' : '!'}${name.split(' ')[1]}` }];
    }
    const row = screen.queryAllByRole('button').some(({ textContent }) => textContent?.startsWith(name));
    return [{ at, says: row ? `[${name}]` : name }];
  });
  const works = screen.queryByText('Working on the answer') ? [{ at: page.length, says: '...' }] : [];
  unmount();
  return [...seen, ...works]
    .sort((a, b) => a.at - b.at)
    .map(({ says }) => says)
    .join(' ');
}

function live(turns: readonly Turn[]) {
  const reducer = createChatStreamReducer();
  const decoder = createMingoDecoder();
  let sequence = 0;
  const hear = (raw: Entry) => reducer.apply({ chunks: decoder.decode({ ...raw, streamSeq: ++sequence }).chunks });
  for (const turn of turns) {
    if (typeof turn === 'string') reducer.pushOptimisticSend(turn);
    else [{ type: 'MESSAGE_START' }, ...turn, { type: 'MESSAGE_END' }].forEach(hear);
  }
  return reducer.state.messages;
}

function stored(turns: readonly Turn[]) {
  const rows = turns.flatMap(turn =>
    (typeof turn === 'string' ? [text(turn)] : turn).map(entry => ({
      owner: typeof turn === 'string' ? { type: 'ADMIN', userId: 'u' } : { type: 'ASSISTANT', model: 'm' },
      parts: [entry],
    })),
  );
  const history = rows.map((row, index) => ({
    ...row,
    id: `row-${index}`,
    chatType: 'ADMIN_AI_CHAT',
    createdAt: new Date(Date.UTC(2027, 0, 1, 0, 0, index)).toISOString(),
    lastChunkStreamSeq: index + 1,
  }));
  return processHistoricalMessages(history as unknown as HistoricalMessage[]).messages;
}

const CHATS: Record<string, [turns: readonly Turn[], drawn: string]> = {
  'a question alone': [['go', WHICH], '?customer'],
  'words, then a question': [['go', [text('Hello.'), ...WHICH]], 'Hello. ?customer'],
  'a look-up, then a question': [['go', [...looks, ...WHICH]], '[look] ?customer'],
  'a question, then a look-up': [['go', [...WHICH, ...looks]], '?customer [look]'],
  'a question, then words': [['go', [...WHICH, text('One moment.')]], '?customer One moment.'],
  'a refused question, then a good one': [['go', [...refused, ...WHICH]], '[ask] ?customer'],
  'a refused question alone keeps its row': [['go', refused], '[ask]'],
  'a second question the agent held back leaves nothing': [
    ['go', [...WHICH, ...tool('ask later', 'askUser', true, 'Not shown.')]],
    '?customer',
  ],
  'answered by a pick': [['go', WHICH, 'All', [text('Thanks.')]], '!customer Thanks.'],
  'answered in other words': [['go', WHICH, 'the big one', [text('Thanks.')]], '!customer Thanks.'],
  'answered, and asked the next one': [['go', WHICH, 'All', asks('Which site', 'North', 'South')], '!customer ?site'],
  'answered, no reply yet': [['go', WHICH, 'All'], '!customer'],
  'an answer with no question': [['go', [text('Hello.')]], 'Hello.'],
};

describe('a question in the thread', () => {
  it.each(Object.entries(CHATS))('%s', (_name, [turns, drawn]) => {
    expect(picture(live(turns), false), 'live').toBe(drawn);
    expect(picture(stored(turns), false), 'reopened').toBe(drawn);
  });

  it('is never drawn twice or lost at any moment of the answer, and the thread works until something shows', () => {
    const reducer = createChatStreamReducer();
    const decoder = createMingoDecoder();
    reducer.pushOptimisticSend('go');
    const pictures = [{ type: 'MESSAGE_START' }, ...looks, ...WHICH, { type: 'MESSAGE_END' }].map((raw, index) => {
      reducer.apply({ chunks: decoder.decode({ ...raw, streamSeq: index + 1 }).chunks });
      return picture(reducer.state.messages, reducer.state.streamingPhase !== 'idle');
    });
    expect(pictures).toEqual([
      '...',
      'look',
      '[look] ...',
      '[look] ...',
      '[look] ?customer',
      '[look] ?customer',
      '[look] ?customer',
    ]);
  });

  it('sends the words of the picked answer', () => {
    render(
      <ChatMessageList
        messages={live(['go', WHICH])}
        assistantType="mingo"
        isTyping={false}
        actions={{ selectAsk: picked }}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: /One/ }));
    expect(picked).toHaveBeenCalledExactlyOnceWith('One');
  });

  it('cannot be answered by someone who only watches the chat', () => {
    render(<ChatMessageList messages={live(['go', WHICH])} assistantType="mingo" isTyping={false} />);
    expect(screen.getByRole('button', { name: /One/ })).toBeDisabled();
  });
});
