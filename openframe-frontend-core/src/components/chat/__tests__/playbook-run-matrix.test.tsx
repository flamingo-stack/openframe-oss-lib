/**
 * Every way a playbook run can go, told by the events a server sends, through the chat's own reducer, and read off the
 * page after each one. A step is one letter (see `MARK`) with what ran under it: `W(find,read) . .`. `| x` is a row that is
 * in no step. Whatever a scenario is about, the rules in `rulesHold` hold after every event.
 */
import { render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { type ChatMessage, isToolPart } from '../../../chat-protocol/chat-message';
import type { PlaybookStepState } from '../../../chat-protocol/playbook';
import { withEarlierPage } from '../../../chat-protocol/playbook-run';
import type { UiChunk } from '../../../chat-protocol/ui-chunks';
import { ChatMessageList } from '../chat-message-list';
import { type ChatStreamReducer, createChatStreamReducer } from '../stream/chat-stream-reducer';

class QuietObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
}
beforeEach(() => {
  vi.stubGlobal('IntersectionObserver', QuietObserver);
  vi.stubGlobal('ResizeObserver', QuietObserver);
  vi.stubGlobal('CSS', { escape: (value: string) => value });
  Element.prototype.scrollIntoView = () => {};
});
afterEach(() => vi.unstubAllGlobals());

const STEP_TEXTS = ['Find', 'Check', 'Fix'];
const MARK: ReadonlyArray<[RegExp, string]> = [
  [/Waits for approval/, 'A'],
  [/Waits for an answer/, '?'],
  [/Not finished/, 'U'],
  [/Stopped/, 'S'],
  [/Failed/, 'F'],
  [/Explained/, 'E'],
];
const ICON: Record<string, string> = { 'Working on it': 'W', 'To do': '.', Done: 'D' };

type Event = (reducer: ChatStreamReducer) => void;
const send =
  (...chunks: UiChunk[]): Event =>
  reducer =>
    reducer.apply({ chunks });

const says =
  (text: string): Event =>
  reducer =>
    void reducer.pushOptimisticSend(text);
const begins = send({ type: 'start' });
const ends = send({ type: 'finish', finishReason: 'stop' });
const isStopped = send({ type: 'abort' });
const breaks = send({ type: 'error', errorText: 'The connection was lost' });
const plan = (...states: PlaybookStepState[]): Event =>
  send({
    type: 'data-playbook-steps',
    id: 'run-1',
    data: {
      ref: '/opensec',
      title: 'The run',
      runId: 'run-1',
      playbookId: 'p',
      version: 1,
      steps: states.map((state, index) => ({ text: STEP_TEXTS[index], state })),
    },
  });
const callOf = (id: string): UiChunk => ({
  type: 'tool-input-available',
  toolCallId: id,
  toolName: id,
  title: id,
  input: { of: id },
  dynamic: true,
});
const runs = (id: string): Event => send(callOf(id));
// What a call came to is stored with the call, so no page of history begins between the two.
const answers = (id: string): Event =>
  send(callOf(id), { type: 'tool-output-available', toolCallId: id, output: 'ok' });
const failsAt = (id: string): Event => send(callOf(id), { type: 'tool-output-error', toolCallId: id, errorText: 'no' });
const asksApproval = (id: string): Event =>
  send(callOf(id), { type: 'tool-approval-request', toolCallId: id, approvalId: `ok-${id}` });
let textIds = 0;
const writes = (text: string): Event => {
  const id = `t${++textIds}`;
  return send({ type: 'text-start', id }, { type: 'text-delta', id, delta: text }, { type: 'text-end', id });
};

const isBusy = (reducer: ChatStreamReducer) => reducer.state.streamingPhase !== 'idle';
const rowNames = (messages: readonly ChatMessage[]) =>
  messages.flatMap(({ parts }) => parts.filter(isToolPart).map(({ toolCallId }) => toolCallId));

/** The ids of the calls filed under a step: a folded step does not draw its rows. */
const filedUnder = (messages: readonly ChatMessage[], step: number) =>
  messages.flatMap(({ parts }) =>
    parts.filter(isToolPart).flatMap(part => (part.toolMetadata?.playbookStep?.step === step ? [part.toolCallId] : [])),
  );

const statesOf = (messages: readonly ChatMessage[]) =>
  messages.flatMap(({ parts }) =>
    parts.flatMap(part => (part.type === 'data-playbook-steps' ? [part.data.steps.map(({ state }) => state)] : [])),
  )[0];

function drawn(messages: ChatMessage[], busy: boolean) {
  const { unmount } = render(<ChatMessageList messages={messages} assistantType="mingo" isTyping={busy} />);
  const run = screen.queryByLabelText('The run');
  const steps = (run ? within(run).queryAllByRole('listitem') : []).map((item, index) => {
    const icon = within(item)
      .queryAllByRole('img')
      .map(mark => ICON[mark.getAttribute('aria-label') ?? ''])
      .find(Boolean);
    const line = item.textContent?.split(STEP_TEXTS[index])[1] ?? '';
    const letter = MARK.find(([words]) => words.test(line))?.[1] ?? icon ?? 'x';
    const rows = filedUnder(messages, index);
    return rows.length > 0 ? `${letter}(${rows.join(',')})` : letter;
  });
  const names = rowNames(messages);
  // Every row is a button that begins with its name; the ones in the plan are taken off.
  const rowsIn = (buttons: HTMLElement[]) =>
    names.filter(name => buttons.some(({ textContent }) => textContent?.startsWith(name)));
  const inRun = new Set(run ? rowsIn(within(run).queryAllByRole('button')) : []);
  const loose = rowsIn(screen.queryAllByRole('button')).filter(name => !inRun.has(name));
  unmount();
  return steps.join(' ') + (loose.length > 0 ? ` | ${loose.join(',')}` : '');
}

/** Where a thread keeps each call and how far its run is, without drawing it. */
const kept = (messages: readonly ChatMessage[]) => ({
  states: statesOf(messages),
  calls: messages.flatMap(({ parts }) =>
    parts
      .filter(isToolPart)
      .map(({ toolCallId, state, toolMetadata }) => [toolCallId, state, toolMetadata?.playbookStep?.step]),
  ),
});

/** What is true of every run after every event. */
function rulesHold(picture: string, messages: readonly ChatMessage[], busy: boolean, told: string) {
  const atWork = (picture.match(/W/g) ?? []).length;
  // More than one only when the assistant itself reports it.
  const reported = (statesOf(messages) ?? []).filter(state => state === 'doing').length;
  expect(atWork, `${told}: two steps at work`).toBeLessThanOrEqual(Math.max(1, reported));
  if (!busy) expect(atWork, `${told}: a step at work while nobody works`).toBe(0);
  const plans = messages.flatMap(({ parts }) => parts.filter(part => part.type === 'data-playbook-steps'));
  expect(plans.length, `${told}: one plan per run`).toBeLessThanOrEqual(1);
  const names = rowNames(messages);
  expect(new Set(names).size, `${told}: a row twice`).toBe(names.length);
}

type Told = readonly [event: Event, picture?: string];
function play(told: readonly Told[]) {
  const reducer = createChatStreamReducer();
  told.forEach(([event, picture], index) => {
    event(reducer);
    const seen = drawn(reducer.state.messages, isBusy(reducer));
    rulesHold(seen, reducer.state.messages, isBusy(reducer), `event ${index + 1}`);
    if (picture !== undefined) expect(seen, `after event ${index + 1}`).toBe(picture);
  });
  return reducer;
}

const ASKED: readonly Told[] = [[says('/opensec glpi')], [begins], [plan('todo', 'todo', 'todo'), 'W . .']];
/** A run whose first step asked the reader something, its answer over. */
const WAITING: readonly Told[] = [
  ...ASKED,
  [plan('doing', 'todo', 'todo'), 'W . .'],
  [runs('find'), 'W(find) . .'],
  [answers('find')],
  [plan('waiting', 'todo', 'todo'), 'W(find) . .'],
  [writes('Which customer?'), 'W(find) . .'],
  [ends, '?(find) . .'],
];

const SCENARIOS: Record<string, readonly Told[]> = {
  'a run from start to finish': [
    ...ASKED,
    [plan('doing', 'todo', 'todo'), 'W . .'],
    [runs('a'), 'W(a) . .'],
    [answers('a'), 'W(a) . .'],
    [plan('done', 'doing', 'todo'), 'D(a) W .'],
    [runs('b'), 'D(a) W(b) .'],
    [answers('b')],
    [plan('done', 'done', 'doing'), 'D(a) D(b) W'],
    [plan('done', 'done', 'done'), 'D(a) D(b) D'],
    [writes('All fine.'), 'D(a) D(b) D'],
    [ends, 'D(a) D(b) D'],
  ],
  'tools before the first step is reported': [
    ...ASKED,
    [runs('early'), 'W(early) . .'],
    [answers('early'), 'W(early) . .'],
    [plan('doing', 'todo', 'todo'), 'W(early) . .'],
    [runs('a'), 'W(early,a) . .'],
  ],
  'one step done and the next not reported yet': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [plan('done', 'todo', 'todo'), 'D W .'],
    [writes('Now the versions.'), 'D W .'],
    [runs('b'), 'D W(b) .'],
    [plan('done', 'doing', 'todo'), 'D W(b) .'],
    [ends, 'D U(b) .'],
  ],
  'a step that waits while the assistant is still at work': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [plan('waiting', 'todo', 'todo'), 'W . .'],
    [runs('late'), 'W(late) . .'],
    [answers('late'), 'W(late) . .'],
    [writes('Which customer?'), 'W(late) . .'],
    [ends, '?(late) . .'],
  ],
  'a reply in words: the plan is at work from the reply to the end': [
    ...WAITING,
    [says('all of them'), 'W(find) . .'],
    [begins, 'W(find) . .'],
    [plan('doing', 'todo', 'todo'), 'W(find) . .'],
    [runs('b'), 'W(find,b) . .'],
    [answers('b'), 'W(find,b) . .'],
    [plan('done', 'todo', 'todo'), 'D(find,b) W .'],
    [plan('done', 'waiting', 'todo'), 'D(find,b) W .'],
    [writes('Found 22 devices. Which should I check?'), 'D(find,b) W .'],
    [ends, 'D(find,b) ? .'],
  ],
  'tools after the reply, before the plan moves': [
    ...WAITING,
    [says('all')],
    [begins, 'W(find) . .'],
    [runs('lookup')],
    [answers('lookup')],
    [plan('doing', 'todo', 'todo'), 'W(find,lookup) . .'],
    [runs('b'), 'W(find,lookup,b) . .'],
    [ends, 'U(find,lookup,b) . .'],
  ],
  'a reply that is not understood, then one that is': [
    ...WAITING,
    [says('a;;'), 'W(find) . .'],
    [begins],
    [writes('I did not understand that.'), 'W(find) . .'],
    [ends, '?(find) . .'],
    [says('all'), 'W(find) . .'],
    [begins],
    [plan('doing', 'todo', 'todo'), 'W(find) . .'],
    [runs('b'), 'W(find,b) . .'],
    [plan('waiting', 'todo', 'todo'), 'W(find,b) . .'],
    [ends, '?(find,b) . .'],
  ],
  'a question about something else while the run waits': [
    ...WAITING,
    [says('What time is it?')],
    [begins],
    [answers('clock')],
    [writes('Ten past nine.')],
    [ends, '?(find) . . | clock'],
  ],
  'an action that waits for an OK': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [asksApproval('update'), 'A(update) . .'],
    [ends, 'A(update) . .'],
  ],
  'a tool that fails, and the run going on': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [runs('a')],
    [failsAt('a'), 'W(a) . .'],
    [runs('b'), 'W(a,b) . .'],
    [plan('failed', 'doing', 'todo'), 'F(a,b) W .'],
    [ends, 'F(a,b) U .'],
  ],
  'a step that failed, and the assistant saying so': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [plan('failed', 'todo', 'todo'), 'F . .'],
    [writes('I could not reach the server.'), 'F . .'],
    [ends, 'F . .'],
  ],
  'a run stopped by the reader': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [runs('a')],
    [plan('stopped', 'todo', 'todo'), 'S(a) . .'],
    [isStopped, 'S(a) . .'],
    [says('Go on'), 'S(a) . .'],
    [begins],
    [plan('doing', 'todo', 'todo'), 'W(a) . .'],
    [ends, 'U(a) . .'],
  ],
  'a run the reader ended in words': [
    ...WAITING,
    [says('Stop')],
    [begins],
    [plan('stopped', 'stopped', 'stopped'), 'S(find) S S'],
    [writes('Stopped.'), 'S(find) S S'],
    [ends, 'S(find) S S'],
  ],
  'a connection lost while a step waits': [...ASKED, [plan('waiting', 'todo', 'todo'), 'W . .'], [breaks, '? . .']],
  'steps this chat only explains': [
    [says('/opensec')],
    [begins],
    [plan('explained', 'todo', 'todo'), 'E W .'],
    [runs('a'), 'E W(a) .'],
    [plan('explained', 'done', 'explained'), 'E D(a) E'],
    [ends, 'E D(a) E'],
  ],
  'everything only explained': [
    [says('/opensec')],
    [begins],
    [plan('explained', 'explained', 'explained'), 'E E E'],
    [writes('Do this.'), 'E E E'],
    [ends, 'E E E'],
  ],
  'a call that comes twice': [
    ...ASKED,
    [plan('doing', 'todo', 'todo')],
    [runs('a')],
    [plan('done', 'doing', 'todo')],
    [runs('a'), 'D(a) W .'],
    [answers('a'), 'D(a) W .'],
  ],
  'a tool after the last step': [
    ...ASKED,
    [plan('done', 'done', 'done'), 'D D D'],
    [runs('cards'), 'D D D | cards'],
    [ends, 'D D D | cards'],
  ],
};

describe('every way a playbook run can go', () => {
  it.each(Object.entries(SCENARIOS))('%s', (_name, told) => {
    expect(play(told).state.messages.length).toBeGreaterThan(0);
  });

  it.each(Object.entries(SCENARIOS))('reads the same when it is opened again: %s', (_name, told) => {
    const live = play(told);
    const again = createChatStreamReducer();
    for (const [event] of told) event(again);
    again.initializeWithState([...again.state.messages]);
    expect(drawn(again.state.messages, false)).toBe(drawn(live.state.messages, false));
  });

  it.each(Object.entries(SCENARIOS))('reads the same when a page of history cuts it: %s', (_name, told) => {
    const whole = createChatStreamReducer();
    for (const [event] of told) event(whole);
    const expected = kept(whole.state.messages);
    for (let cut = 1; cut < told.length; cut++) {
      // How a turn ended is stored with it.
      if (told[cut][0] === isStopped) continue;
      const [earlier, later] = [told.slice(0, cut), told.slice(cut)].map((page, pageIndex) => {
        const reducer = createChatStreamReducer();
        for (const [event] of page) event(reducer);
        return reducer.state.messages.map(message => ({ ...message, id: `${pageIndex}-${message.id}` }));
      });
      expect(kept(withEarlierPage(earlier, later, null)), `cut after event ${cut}`).toEqual(expected);
    }
  });
});

const STATES: readonly PlaybookStepState[] = ['todo', 'doing', 'waiting', 'done', 'explained', 'stopped', 'failed'];
const PAIRS = STATES.flatMap(first => STATES.map(second => [first, second] as const));

describe('every pair of step states', () => {
  it.each(PAIRS)('%s, %s: shows the assistant at work while it is, and never after', (first, second) => {
    for (const early of [false, true]) {
      const told: Told[] = [[says('/opensec')], [begins], [plan(first, second)]];
      if (early) told.push([runs('a')]);
      const reducer = play(told);
      const busy = drawn(reducer.state.messages, true);
      const over = [first, second].includes('stopped');
      const active = [first, second].some(state => state === 'doing' || state === 'waiting');
      const failedLast = first === 'failed' && second === 'todo' && !early;
      const goesOn = active || (!over && !failedLast && [first, second].includes('todo'));
      const reported = [first, second].filter(state => state === 'doing').length;
      expect((busy.match(/W/g) ?? []).length, busy).toBe(goesOn ? Math.max(1, reported) : 0);
      ends(reducer);
      expect(drawn(reducer.state.messages, false)).not.toContain('W');
      expect(statesOf(reducer.state.messages)).toEqual([first, second]);
    }
  });
});
