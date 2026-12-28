import { describe, expect, it } from 'vitest';
import type { ChatPart } from '../../../../chat-protocol/chat-message';
import { activityLayoutOf, foldLabelOf } from '../activity-layout';

const plan: ChatPart = {
  type: 'data-playbook-steps',
  id: 'run',
  data: {
    ref: '/x',
    title: 'X',
    playbookId: 'p',
    version: 1,
    steps: [
      { text: 'A', state: 'done' },
      { text: 'B', state: 'doing' },
    ],
  },
};
const text = (value: string): ChatPart => ({ type: 'text', text: value });
const thought: ChatPart = { type: 'reasoning', text: 'hm' };
const call = (id: string, over: Partial<ChatPart> & { step?: number } = {}): ChatPart => {
  const { step, ...rest } = over;
  return {
    type: 'dynamic-tool',
    toolName: 'run',
    toolCallId: id,
    title: `Title ${id}`,
    state: 'output-available',
    input: {},
    output: 'ok',
    toolMetadata: {
      integratedToolType: 'FLEET',
      ...(step !== undefined ? { playbookStep: { runId: 'run', step } } : {}),
    },
    ...rest,
  } as ChatPart;
};
const failed = { state: 'output-error', errorText: 'no', output: undefined } as unknown as Partial<ChatPart>;

describe('where a message draws its work', () => {
  it('keeps a call on its own row when the wire sends a null step', () => {
    const unassigned = Object.assign(call('unassigned'), { toolMetadata: { playbookStep: null } });
    const layout = activityLayoutOf([plan, unassigned], false);
    expect(layout.steps.size).toBe(0);
    expect(layout.placed.size).toBe(0);
  });

  it('puts a call, and the thought that led to it, under its step; text stays where it is', () => {
    const parts = [plan, thought, call('a', { step: 0 }), text('Found it.'), call('b', { step: 1 }), thought];
    const { steps, placed } = activityLayoutOf(parts, true);
    expect([...(steps.get(0) ?? [])]).toEqual([
      [0, [1, 2]],
      [1, [4]],
    ]);
    expect([...placed]).toEqual([1, 2, 4]);
  });

  it('leaves a call where it ran when its plan is in an earlier message', () => {
    const { steps, placed } = activityLayoutOf([call('a', { step: 0 }), text('Done')], false);
    expect(steps.size + placed.size).toBe(0);
  });

  it('folds three or more finished lines once the answer is written, by the name of the first, and counts what failed', () => {
    const parts = [thought, call('a'), call('b', failed), call('c'), text('Answer')];
    expect(activityLayoutOf(parts, true).folds.size).toBe(0);
    const fold = activityLayoutOf(parts, false).folds.get(0);
    expect(fold).toMatchObject({ indexes: [0, 1, 2, 3], failed: 1 });
    expect(fold && foldLabelOf(fold)).toBe('Title a and 2 more');
  });

  it.each([
    ['its explanation', { toolMetadata: { toolExplanation: 'Checking the disk' } }, 'Checking the disk and 2 more'],
    ['the first line of what it ran', { input: { script: '\ndf -h\nrm -rf /tmp/x' } }, 'df -h and 2 more'],
  ])('names a fold whose first call has no title by %s, as its row does', (_name, over, label) => {
    const untitled = call('a', { title: undefined, ...over });
    const fold = activityLayoutOf([untitled, call('b'), call('c')], false).folds.get(0);
    expect(fold && foldLabelOf(fold)).toBe(label);
  });

  it('never folds text, an approval or a run still going', () => {
    const approved = call('ok', { approval: { id: 'ok', approved: true } });
    const running = call('r', { state: 'input-available', output: undefined } as unknown as Partial<ChatPart>);
    expect(
      activityLayoutOf([call('a'), call('b'), approved, call('c'), text('x'), call('d'), running], false).folds.size,
    ).toBe(0);
  });
});
