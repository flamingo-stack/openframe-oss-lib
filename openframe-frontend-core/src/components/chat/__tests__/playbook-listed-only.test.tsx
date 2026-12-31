import { renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { type PlaybookStepState, parsePlaybookInputs, parsePlaybookSteps } from '../../../chat-protocol/playbook';
import { useThreadPlaybooks } from '../hooks/use-thread-playbooks';

const runOf = (state: PlaybookStepState, listedOnly?: boolean, runId = 'run-1') => ({
  ref: '/patch',
  title: 'Patch',
  runId,
  playbookId: 'p1',
  version: 1,
  ...(listedOnly ? { listedOnly } : {}),
  steps: [{ text: 'Ask', state }],
});
const answer = (data: ReturnType<typeof runOf>): ChatMessage => ({
  id: data.runId,
  role: 'assistant',
  parts: [{ type: 'data-playbook-steps', id: data.runId, data }],
});
const listedOnlyOf = (...messages: ChatMessage[]) =>
  renderHook(() => useThreadPlaybooks(messages, false)).result.current.listedOnly;

describe('a playbook that takes only the answers it lists', () => {
  it('says so of its run and its form, and one that does not says nothing', () => {
    expect(parsePlaybookSteps(runOf('waiting', true))?.listedOnly).toBe(true);
    expect(parsePlaybookSteps(runOf('waiting'))).not.toHaveProperty('listedOnly');
    const field = {
      name: 'when',
      question: 'When?',
      kind: 'choice',
      required: true,
      options: [{ value: 'Now', label: 'Now' }],
    };
    const form = (listed: object) =>
      parsePlaybookInputs({ ref: '/patch', title: 'Patch', fields: [{ ...field, ...listed }] });
    expect(form({ listedOnly: true })?.fields[0].listedOnly).toBe(true);
    expect(form({})?.fields[0]).not.toHaveProperty('listedOnly');
  });

  it.each([
    ['no playbook', [], false],
    ['a run that takes own words', [answer(runOf('waiting'))], false],
    ['a strict run that waits', [answer(runOf('waiting', true))], true],
    ['a strict run that is over', [answer(runOf('done', true))], false],
    [
      'a newer run that takes own words',
      [answer(runOf('waiting', true)), answer(runOf('waiting', false, 'run-2'))],
      false,
    ],
  ])('%s', (_, messages, expected) => {
    expect(listedOnlyOf(...messages)).toBe(expected);
  });
});
