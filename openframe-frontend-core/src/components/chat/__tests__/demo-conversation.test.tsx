import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { DemoConversationData, DemoConversationPhase } from '../../../types/demo-conversation';
import { DemoConversation, demoConversationSteps } from '../demo-conversation';

const CONVERSATION: DemoConversationData = {
  id: 'one',
  request: 'Fix it tonight',
  reply: 'Checking every computer now.',
  run: {
    title: 'Fix a security story',
    steps: [
      { text: 'Find every server', waitsForOk: false },
      { text: 'Check each version', waitsForOk: false },
      { text: 'Update them', waitsForOk: true },
    ],
  },
  approval: { question: 'Update 2 servers?', approvedBy: 'IT lead' },
  outcome: 'Both are updated.',
};
const states = (phase: DemoConversationPhase, scheduled = false) =>
  demoConversationSteps({ run: CONVERSATION.run, scheduled }, phase).map(step => step.state);
const draw = (props: Partial<React.ComponentProps<typeof DemoConversation>> = {}) => (
  <DemoConversation
    conversation={CONVERSATION}
    agent={{ slug: 'mingo', name: 'Mingo' }}
    asker={{ name: 'Office manager' }}
    {...props}
  />
);

describe('demoConversationSteps', () => {
  it('runs the checks, waits once, then finishes', () => {
    expect(states('answered')).toEqual(['done', 'doing', 'todo']);
    expect(states('asking')).toEqual(['done', 'done', 'waiting']);
    expect(states('settled')).toEqual(['done', 'done', 'done']);
    expect(states('closed')).toEqual(['done', 'done', 'done']);
  });
  it('runs what comes after the question only once somebody said yes', () => {
    const run = {
      title: 'Install an app',
      steps: [
        { text: 'Install it', waitsForOk: true },
        { text: 'Confirm it works', waitsForOk: false },
      ],
    };
    const at = (phase: DemoConversationPhase, scheduled = false) =>
      demoConversationSteps({ run, scheduled }, phase).map(step => step.state);
    expect(at('answered')).toEqual(['todo', 'todo']);
    expect(at('asking')).toEqual(['waiting', 'todo']);
    expect(at('settled')).toEqual(['done', 'doing']);
    expect(at('closed')).toEqual(['done', 'done']);
    expect(at('closed', true)).toEqual(['todo', 'todo']);
  });
  it('leaves the change to do when it is for later', () => {
    expect(states('closed', true)).toEqual(['done', 'done', 'todo']);
  });
});

describe('DemoConversation', () => {
  it('makes room for the question in a small window: the steps show only while they run', () => {
    const { rerender } = render(draw({ compact: true, phase: 'answered' }));
    expect(screen.getByText('Check each version')).toBeInTheDocument();
    rerender(draw({ compact: true, phase: 'asking' }));
    expect(screen.queryByText('Check each version')).not.toBeInTheDocument();
    expect(screen.getByText('Update 2 servers?')).toBeInTheDocument();
    rerender(draw({ phase: 'asking' }));
    expect(screen.getByText('Check each version')).toBeInTheDocument();
  });

  it('arrives in order: the request, the answer with its steps, the question, the last word', () => {
    const { rerender } = render(draw({ phase: 'asked' }));
    expect(screen.getByText('Fix it tonight')).toBeInTheDocument();
    expect(screen.queryByText('Checking every computer now.')).not.toBeInTheDocument();
    rerender(draw({ phase: 'answered' }));
    expect(screen.getByText('Find every server')).toBeInTheDocument();
    expect(screen.queryByText('Update 2 servers?')).not.toBeInTheDocument();
    rerender(draw({ phase: 'asking' }));
    expect(screen.getByText('Update 2 servers?')).toBeInTheDocument();
    expect(screen.queryByText('Both are updated.')).not.toBeInTheDocument();
    rerender(draw());
    expect(screen.getByText('Both are updated.')).toBeInTheDocument();
    expect(screen.getByText(/by IT lead/)).toBeInTheDocument();
  });

  it('hands the yes to the surface that plays it', () => {
    const onApprove = vi.fn();
    render(draw({ phase: 'asking', onApprove }));
    fireEvent.click(screen.getByRole('button', { name: /approve/i }));
    expect(onApprove).toHaveBeenCalledOnce();
  });

  it('asks nobody when nothing waits', () => {
    render(draw({ conversation: { ...CONVERSATION, approval: null } }));
    expect(screen.queryByText('Update 2 servers?')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /approve/i })).not.toBeInTheDocument();
  });

  it('shows what was done as one box when the run has no steps', () => {
    render(
      draw({
        conversation: { ...CONVERSATION, run: null, approval: null },
        done: { title: 'Printer', label: 'Fixed' },
      }),
    );
    expect(screen.getByText('Printer')).toBeInTheDocument();
    expect(screen.getByText('Fixed')).toBeInTheDocument();
  });
});
