import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { ChatMessage } from '../../../chat-protocol/chat-message';
import type { ChatPlaybookStepsPart } from '../../../chat-protocol/playbook';
import { PlaybookApprovalBar, waitingStepOf } from '../playbook-approval-bar';

type Step = ChatPlaybookStepsPart['data']['steps'][number];

const answer = (steps: Step[]): ChatMessage => ({
  id: 'a',
  role: 'assistant',
  parts: [
    { type: 'data-playbook-steps', id: 's', data: { ref: '/x', title: 'X', playbookId: 'p', version: 1, steps } },
    { type: 'text', text: 'I found 3 sites.' },
  ],
});
const WAITING: Step[] = [
  { text: 'Find the sites', state: 'done' },
  { text: 'Update them', state: 'waiting', approval: 'user' },
  { text: 'Report', state: 'todo' },
];

describe('waitingStepOf', () => {
  it('finds the step the last answer stopped at', () => {
    expect(waitingStepOf([answer(WAITING)])).toEqual({ number: 2, total: 3, text: 'Update them' });
  });

  it('asks nothing once the person spoke, when the admin answers, or when no step waits', () => {
    const said: ChatMessage = { id: 'u', role: 'user', parts: [{ type: 'text', text: 'ok' }] };
    expect(waitingStepOf([answer(WAITING), said])).toBeNull();
    expect(waitingStepOf([answer([{ text: 'Clean', state: 'waiting', approval: 'admin' }])])).toBeNull();
    expect(waitingStepOf([answer([{ text: 'Clean', state: 'done' }])])).toBeNull();
    expect(waitingStepOf([])).toBeNull();
  });
});

describe('PlaybookApprovalBar', () => {
  it('says what waits, and sends the answer in plain words', () => {
    const onAnswer = vi.fn();
    render(<PlaybookApprovalBar messages={[answer(WAITING)]} actions={{ continuePlaybook: onAnswer }} />);
    expect(screen.getByRole('status')).toHaveTextContent('Step 2 of 3 waits for your OK');
    expect(screen.getByRole('status')).toHaveTextContent('Update them');
    fireEvent.click(screen.getByRole('button', { name: 'Yes, go on' }));
    expect(onAnswer).toHaveBeenLastCalledWith('Yes, go on with step 2.');
    fireEvent.click(screen.getByRole('button', { name: 'Stop here' }));
    expect(onAnswer).toHaveBeenLastCalledWith('Stop here, before step 2.');
  });
});
