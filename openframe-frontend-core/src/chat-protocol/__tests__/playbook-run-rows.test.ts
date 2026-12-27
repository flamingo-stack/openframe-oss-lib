import { describe, expect, it } from 'vitest';
import { applyChunkToMessages, createWireState } from '../apply-chunk';
import type { ChatMessage } from '../chat-message';
import { currentPlanOf, plansOf, standingOf } from '../playbook-run';
import type { UiChunk } from '../ui-chunks';

const steps = (...states: string[]): UiChunk => ({
  type: 'data-playbook-steps',
  id: 'run-1',
  data: {
    ref: '/disk-cleanup',
    title: 'Clean up a disk',
    runId: 'run-1',
    playbookId: 'p1',
    version: 1,
    steps: states.map((state, i) => ({ text: `Step ${i + 1}`, state: state as never })),
  },
});
const call = (id: string): UiChunk => ({
  type: 'tool-input-available',
  toolCallId: id,
  toolName: 'runCommand',
  input: { command: id },
  dynamic: true,
});

function thread(...turns: UiChunk[][]): ChatMessage[] {
  let n = 0;
  const wire = createWireState({ newMessageId: () => `m${++n}` });
  let messages: ChatMessage[] = [];
  for (const turn of turns) {
    for (const chunk of [{ type: 'start' } as UiChunk, ...turn, { type: 'finish' } as UiChunk])
      messages = applyChunkToMessages(messages, chunk, wire);
  }
  return messages;
}

describe('a playbook run over several messages', () => {
  it('has one plan: a later message moves the plan where it stands', () => {
    const messages = thread([steps('doing', 'todo')], [steps('done', 'doing')]);
    const plans = messages.flatMap(m => m.parts.filter(p => p.type === 'data-playbook-steps'));
    expect(plans).toHaveLength(1);
    expect(plans[0]).toMatchObject({ data: { steps: [{ state: 'done' }, { state: 'doing' }] } });
  });
  it('is one plan after the person answered a question too', () => {
    const asked = thread([steps('waiting', 'todo')]);
    const answered: ChatMessage[] = [...asked, { id: 'u1', role: 'user', parts: [{ type: 'text', text: 'Yes' }] }];
    const wire = createWireState({ newMessageId: () => 'm2' });
    const messages = [{ type: 'start' } as UiChunk, steps('done', 'doing'), call('c1')].reduce(
      (list, chunk) => applyChunkToMessages(list, chunk, wire),
      answered,
    );
    const plans = messages.map(m => m.parts.filter(p => p.type === 'data-playbook-steps').length);
    expect(plans).toEqual([1, 0, 0]);
  });

  it('files a call under the step that was running when it began, and leaves it there', () => {
    const [message] = thread([
      call('before'),
      steps('doing', 'todo'),
      call('a'),
      steps('done', 'doing'),
      call('b'),
      steps('done', 'done'),
      call('after'),
    ]);
    const filed = message.parts.flatMap(p =>
      p.type === 'dynamic-tool' ? [[p.toolCallId, p.toolMetadata?.playbookStep?.step]] : [],
    );
    expect(filed).toEqual([
      ['before', undefined],
      ['a', 0],
      ['b', 1],
      ['after', undefined],
    ]);
  });

  it('keeps the step of a call whose run chunk comes after its approval, once the run moved on', () => {
    const [message] = thread([steps('doing', 'todo'), call('a'), steps('done', 'doing'), call('a')]);
    expect(message.parts.find(p => p.type === 'dynamic-tool')).toMatchObject({
      toolMetadata: { playbookStep: { runId: 'run-1', step: 0 } },
    });
  });

  const question = (id: string, text: string): ChatMessage => ({ id, role: 'user', parts: [{ type: 'text', text }] });
  /** A later answer over a thread that already holds a run. */
  function answer(messages: ChatMessage[], ...chunks: UiChunk[]): ChatMessage[] {
    const wire = createWireState({ newMessageId: () => `m${messages.length + 1}` });
    return [{ type: 'start' } as UiChunk, ...chunks].reduce(
      (list, chunk) => applyChunkToMessages(list, chunk, wire),
      messages,
    );
  }
  const callsIn = ({ parts }: ChatMessage) =>
    parts.flatMap(p => (p.type === 'dynamic-tool' ? [[p.toolCallId, p.toolMetadata?.playbookStep?.step]] : []));

  it('files what a run does after an answer with its plan, its approval included', () => {
    const asked = [question('u1', '/disk-cleanup'), ...thread([steps('waiting', 'todo')]), question('u2', 'Yes')];
    const messages = answer(
      asked,
      steps('done', 'doing'),
      call('c1'),
      { type: 'tool-approval-request', toolCallId: 'c1', approvalId: 'ok' },
      { type: 'text-start', id: 't1' },
      { type: 'text-delta', id: 't1', delta: 'Done.' },
    );
    expect(callsIn(messages[1])).toEqual([['c1', 1]]);
    expect(messages[1].parts.find(p => p.type === 'dynamic-tool')).toMatchObject({ state: 'approval-requested' });
    expect(messages[3].parts).toMatchObject([{ type: 'text', text: 'Done.' }]);
    expect(messages[2].metadata?.playbookRun).toBe('run-1');
  });

  it("leaves another question's commands out of a run the person walked away from", () => {
    const left = [
      question('u1', '/disk-cleanup'),
      ...thread([steps('doing', 'todo')]),
      question('u2', 'What time is it?'),
    ];
    const messages = answer(left, call('clock'));
    expect(callsIn(messages[1])).toEqual([]);
    expect(callsIn(messages[3])).toEqual([['clock', undefined]]);
    expect(currentPlanOf(messages)).toBeUndefined();
  });

  it('starts a new paragraph after a step report that landed with a plan further up', () => {
    const asked = [question('u1', '/disk-cleanup'), ...thread([steps('waiting', 'todo')]), question('u2', 'Yes')];
    const say = (id: string, delta: string): UiChunk[] => [
      { type: 'text-start', id },
      { type: 'text-delta', id, delta },
      { type: 'text-end', id },
    ];
    const messages = answer(asked, ...say('a', 'Cleaning.'), steps('done', 'doing'), ...say('b', 'Done.'));
    expect(messages[3].parts).toMatchObject([{ type: 'text', text: 'Cleaning.\n\nDone.' }]);
  });

  it('is stopped by the answer that worked on it, never by a later one about something else', () => {
    const run = thread([steps('doing', 'todo')]);
    const aborted = (id: string): ChatMessage => ({ id, role: 'assistant', metadata: { aborted: true }, parts: [] });
    const standing = (messages: ChatMessage[]) => standingOf(messages, plansOf(messages)[0]);
    expect(standing([...run, aborted('m2')])).toEqual({ current: true, stopped: true });
    expect(standing([...run, question('u2', 'Other'), aborted('m3')])).toEqual({ current: false, stopped: false });
  });
});
