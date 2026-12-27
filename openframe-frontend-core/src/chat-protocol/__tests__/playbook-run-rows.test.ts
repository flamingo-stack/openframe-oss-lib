import { describe, expect, it } from 'vitest';
import { applyChunkToMessages, createWireState } from '../apply-chunk';
import type { ChatMessage } from '../chat-message';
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
});
