import { describe, expect, it } from 'vitest';
import { createWireState } from '../apply-chunk';
import { applyChunkToMessages } from '../apply-chunk-to-messages';
import { type ChatMessage, parseStoredParts } from '../chat-message';
import { currentPlanOf, plansOf, standingOf, withEarlierPage, withOnePlanPerRun } from '../playbook-run';
import { type UiChunk, readUiChunks } from '../ui-chunks';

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
/** What a client reads of one event a server sent. */
async function chunksOf(event: Record<string, unknown>): Promise<UiChunk[]> {
  const body = new Response(`data: ${JSON.stringify(event)}\n\ndata: [DONE]\n\n`).body;
  const read: UiChunk[] = [];
  if (body) for await (const chunk of readUiChunks(body)) read.push(chunk);
  return read.filter(({ type }) => type === event.type);
}
const call = (id: string): Extract<UiChunk, { type: 'tool-input-available' }> => ({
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

  it('files a call made before a step is reported under the step that comes next', () => {
    const filedWith = (...chunks: UiChunk[]) => callsIn(thread(chunks)[0]);
    expect(filedWith(steps('todo', 'todo'), call('early'), steps('doing', 'todo'), call('a'))).toEqual([
      ['early', 0],
      ['a', 0],
    ]);
    expect(filedWith(steps('done', 'todo'), call('between'), steps('done', 'doing'))).toEqual([['between', 1]]);
    expect(filedWith(steps('explained', 'todo'), call('early'))).toEqual([['early', 1]]);
  });

  it('files a call made after a step said it waits for the reader under that step', () => {
    const [message] = thread([steps('doing', 'todo'), call('a'), steps('waiting', 'todo'), call('late')]);
    expect(callsIn(message)).toEqual([
      ['a', 0],
      ['late', 0],
    ]);
    expect(callsIn(thread([steps('waiting', 'doing'), call('b')])[0])).toEqual([['b', 1]]);
  });

  it("leaves a call for the reader's next question out of a run that still waits", () => {
    const asked = [...thread([steps('waiting', 'todo')]), question('u2', 'What time is it?')];
    const messages = answer(asked, call('clock'));
    expect(callsIn(messages[0])).toEqual([]);
    expect(callsIn(messages[2])).toEqual([['clock', undefined]]);
  });

  it('files nothing under a step to come once the run was stopped', () => {
    expect(callsIn(thread([steps('stopped', 'todo'), call('c')])[0])).toEqual([['c', undefined]]);
  });

  it('is no longer stopped once a later question takes it up again', () => {
    const stopped = thread([steps('doing', 'todo')]).map(message => ({ ...message, metadata: { aborted: true } }));
    const resumed = answer([...stopped, question('u2', 'Go on')], steps('done', 'doing'));
    expect(standingOf(resumed, plansOf(resumed)[0])).toEqual({ current: true, stopped: false });
  });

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

  describe("on a server that names each answer's plan on its own", () => {
    /** The hub's plan, as it streams it and as it stores it: the run is `runId`, the id is the answer's. */
    const planOf = (answerId: string, ...states: string[]): Record<string, unknown> => ({
      ...(steps(...states) as unknown as Record<string, unknown>),
      id: `${answerId}:playbook`,
    });
    const stored = (id: string, plan: Record<string, unknown>, text: string): ChatMessage => ({
      id,
      role: 'assistant',
      parts: parseStoredParts([plan, { type: 'text', text }]),
    });
    const statesIn = (messages: ChatMessage[]) =>
      plansOf(messages).map(({ index, plan }) => [index, ...plan.data.steps.map(({ state }) => state)]);

    it('moves the one plan as the run goes on, live', async () => {
      const asked = [
        question('u1', '/disk-cleanup'),
        stored('a1', planOf('a1', 'waiting', 'todo'), 'Which disk?'),
        question('u2', 'C'),
      ];
      const messages = answer(asked, ...(await chunksOf(planOf('a2', 'done', 'doing'))), call('c1'));
      expect(statesIn(messages)).toEqual([[1, 'done', 'doing']]);
      expect(callsIn(messages[1])).toEqual([['c1', 1]]);
    });

    it('reads one plan back from what it stored, and knows which question went on with it', () => {
      const read = withOnePlanPerRun([
        question('u1', '/disk-cleanup'),
        stored('a1', planOf('a1', 'waiting', 'todo'), 'Which disk?'),
        question('u2', 'C'),
        stored('a2', planOf('a2', 'done', 'done'), 'Freed 4 GB.'),
      ]);
      expect(statesIn(read)).toEqual([[1, 'done', 'done']]);
      expect(read[3].parts).toMatchObject([{ type: 'text', text: 'Freed 4 GB.' }]);
      expect(read[2].metadata?.playbookRun).toBe('run-1');
    });

    it('does not take an answer about something else for the run, though the plan comes with it', async () => {
      const left = [
        question('u1', '/disk-cleanup'),
        stored('a1', planOf('a1', 'doing', 'todo'), 'Measuring.'),
        question('u2', 'What time is it?'),
      ];
      const messages = answer(left, ...(await chunksOf(planOf('a2', 'doing', 'todo'))), call('clock'));
      expect(statesIn(messages)).toHaveLength(1);
      expect(currentPlanOf(messages)).toBeUndefined();
      expect(callsIn(messages[1])).toEqual([]);
    });
  });

  it('joins two pages of a history that cut a run, its commands with it', () => {
    const older = thread([steps('doing', 'todo'), call('a')]);
    const newer = thread([steps('done', 'doing'), call('b')]).map(message => ({ ...message, id: `n-${message.id}` }));
    const joined = withOnePlanPerRun([...older, question('u2', 'Go on'), ...newer]);
    expect(joined).toHaveLength(2);
    expect(callsIn(joined[0])).toEqual([
      ['a', 0],
      ['b', 1],
    ]);
  });

  describe('when a page of history ends inside a step', () => {
    const later = (...turns: UiChunk[][]) => thread(...turns).map(message => ({ ...message, id: `n-${message.id}` }));
    const earlier = () => thread([steps('doing', 'todo'), call('a')]);

    it('joins a pending approval to its result across a page boundary without replaying the call', () => {
      const first = thread([
        steps('doing', 'todo'),
        call('a'),
        { type: 'tool-approval-request', toolCallId: 'a', approvalId: 'gate' },
      ]);
      const last = later([
        { ...call('a'), input: {} },
        { type: 'tool-output-available', toolCallId: 'a', output: 'finished' },
        steps('done', 'doing'),
      ]);
      const joined = withEarlierPage(first, last, null);
      expect(callsIn(joined[0])).toEqual([['a', 0]]);
      expect(joined[0].parts[1]).toMatchObject({
        state: 'output-available',
        approval: { id: 'gate', approved: true },
        input: { command: 'a' },
        output: 'finished',
      });
    });

    it('keeps calls after an unchanged plan with the newer unrelated question', () => {
      const newer = [question('u2', 'What time?'), ...later([steps('doing', 'todo'), call('clock')])];
      const joined = withEarlierPage(earlier(), newer, null);
      expect(callsIn(joined[0])).toEqual([['a', 0]]);
      expect(callsIn(joined[2])).toEqual([['clock', undefined]]);
      expect(currentPlanOf(joined)).toBeUndefined();
    });

    it('files what the step went on to run under it, before what the next one ran', () => {
      const joined = withEarlierPage(
        earlier(),
        later([call('b')], [call('c'), steps('done', 'doing'), call('d')]),
        null,
      );
      expect(joined).toHaveLength(1);
      expect(callsIn(joined[0])).toEqual([
        ['a', 0],
        ['b', 0],
        ['c', 0],
        ['d', 1],
      ]);
    });

    it('leaves out what came after another question, and after a run that has no step under way', () => {
      const asked = [question('u2', 'What time is it?'), ...later([call('clock')])];
      expect(callsIn(withEarlierPage(earlier(), asked, null)[2])).toEqual([['clock', undefined]]);
      const ended = thread([steps('done', 'done')]);
      expect(callsIn(withEarlierPage(ended, later([call('clock')]), null)[1])).toEqual([['clock', undefined]]);
    });

    it('files calls made before the first report under the first step', () => {
      const joined = withEarlierPage(thread([steps('todo', 'todo')]), later([call('early')]), null);
      expect(joined).toHaveLength(1);
      expect(callsIn(joined[0])).toEqual([['early', 0]]);
    });

    it('keeps the answer still being written, though its calls moved', () => {
      const joined = withEarlierPage(earlier(), later([call('b')]), 'n-m1');
      expect(joined.map(({ id, parts }) => [id, parts.length])).toEqual([
        ['m1', 3],
        ['n-m1', 0],
      ]);
    });
  });

  it('leaves a thread with no run twice as it is', () => {
    const messages = thread([steps('doing', 'todo'), call('a')]);
    expect(withOnePlanPerRun(messages)).toBe(messages);
  });
});
