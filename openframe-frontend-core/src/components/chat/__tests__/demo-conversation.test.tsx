import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ChatPart } from '../../../chat-protocol/chat-message';
import type { DemoConversationData } from '../../../types/demo-conversation';
import { LoadingScope } from '../../ui/loading-scope';
import { DemoConversation } from '../demo-conversation';
import { DemoConversationPlayer } from '../demo-conversation-player';
import { demoConversationFrames, demoConversationThread } from '../utils/demo-conversation-script';

let motion: { reduced: boolean };
vi.mock('../../../hooks/ui/use-in-view', () => ({ useInView: () => ({ ref: () => undefined, inView: true }) }));

const CONVERSATION: DemoConversationData = {
  id: 'one',
  request: 'Fix it tonight',
  reply: 'Checking every computer now.',
  run: {
    title: 'Fix a security story',
    steps: [
      { text: 'Find every server', waitsForOk: false },
      { text: 'Update them', waitsForOk: true },
      { text: 'Check each one again', waitsForOk: false },
    ],
  },
  approval: { question: 'Update 2 servers?', approvedBy: 'IT lead' },
  outcome: 'Both are updated.',
};
const ASKER = { name: 'Office manager' };

/** The answer as each frame shows it, in one line: "text | steps:done,waiting,todo | asks". */
function told(conversation: DemoConversationData): string[] {
  const say = (part: ChatPart): string => {
    if (part.type === 'text') return part.text.trim();
    if (part.type === 'data-playbook-steps') return `steps:${part.data.steps.map(step => step.state).join(',')}`;
    return part.type === 'dynamic-tool' ? part.state : part.type;
  };
  const lines = demoConversationFrames(conversation, { asker: ASKER }).map(frame =>
    (frame.messages.find(message => message.role === 'assistant')?.parts ?? []).map(say).join(' | '),
  );
  return lines.filter((line, i) => line !== lines[i - 1]);
}

describe('demoConversationFrames', () => {
  it('starts with the request alone, then types, then streams the answer word by word', () => {
    const frames = demoConversationFrames(CONVERSATION, { asker: ASKER });
    expect(frames[0].messages.map(message => message.role)).toEqual(['user']);
    expect(frames[1]).toMatchObject({ phase: 'thinking', typing: true });
    expect(told(CONVERSATION).slice(0, 5)).toEqual([
      '',
      'Checking',
      'Checking every',
      'Checking every computer',
      'Checking every computer now.',
    ]);
  });
  it('moves ONE step card in place, asks once, and goes on only after the yes', () => {
    const answer = 'Checking every computer now.';
    expect(told(CONVERSATION).filter(line => line.includes('steps'))).toEqual([
      `${answer} | steps:doing,todo,todo`,
      `${answer} | steps:done,waiting,todo`,
      `${answer} | steps:done,waiting,todo | approval-requested`,
      `${answer} | steps:done,waiting,todo | approval-responded`,
      `${answer} | steps:done,doing,todo | approval-responded`,
      `${answer} | steps:done,done,doing | approval-responded`,
      `${answer} | steps:done,done,done | approval-responded`,
      `${answer} | steps:done,done,done | approval-responded | Both`,
      `${answer} | steps:done,done,done | approval-responded | Both are`,
      `${answer} | steps:done,done,done | approval-responded | Both are updated.`,
    ]);
  });
  it('opens before anyone asks, says what it found before its question, and answers what comes after', () => {
    const long: DemoConversationData = {
      ...CONVERSATION,
      greeting: 'Hi, I am Mingo.',
      findings: 'Two need it.',
      approval: { question: 'Update 2 servers?', approvedBy: 'IT lead', approved: 'Thanks.' },
      followUps: [{ request: 'Can I get a summary?', reply: 'Two updated.' }],
    };
    const words = (answer?: 'rejected') =>
      demoConversationThread(long, { answer }).map(message =>
        message.parts.flatMap(part =>
          part.type === 'text' ? [part.text] : part.type === 'dynamic-tool' ? [part.state] : [],
        ),
      );
    expect(words()).toEqual([
      ['Hi, I am Mingo.'],
      ['Fix it tonight'],
      [
        'Checking every computer now.',
        'Two need it.',
        'approval-requested',
        'approval-responded',
        'Thanks.',
        'Both are updated.',
      ],
      ['Can I get a summary?'],
      ['Two updated.'],
    ]);
    // Refused, nothing was changed, so nothing is asked about the change.
    expect(words('rejected')).toHaveLength(3);
  });
  it('leaves the change to do when it is for later', () => {
    expect(told({ ...CONVERSATION, scheduled: true }).slice(-1)[0]).toBe(
      'Checking every computer now. | steps:done,todo,todo | approval-responded | Both are updated.',
    );
  });
});

describe('DemoConversation', () => {
  beforeEach(() => {
    motion = { reduced: false };
    vi.useFakeTimers();
    vi.stubGlobal('matchMedia', (query: string) => ({
      matches: motion.reduced && query.includes('reduce'),
      media: query,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      addListener: () => undefined,
      removeListener: () => undefined,
    }));
    // The thread watches whether the step at work is in sight; here it always is.
    vi.stubGlobal(
      'IntersectionObserver',
      class {
        observe = () => undefined;
        disconnect = () => undefined;
      },
    );
    vi.stubGlobal('CSS', { escape: (value: string) => value });
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });
  const play = (ms: number) => {
    // One timer schedules the next, so the clock moves in small steps, as a browser's does.
    for (let at = 0; at < ms; at += 50) act(() => void vi.advanceTimersByTime(50));
  };
  const draw = (props: Partial<React.ComponentProps<typeof DemoConversationPlayer>> = {}) => (
    <DemoConversationPlayer conversation={CONVERSATION} agent="mingo" asker={ASKER} {...props} />
  );

  it('plays: the request first, the steps while they run, the question, then the last word', () => {
    render(draw());
    expect(screen.getByText('Fix it tonight')).toBeInTheDocument();
    expect(screen.queryByText('Find every server')).not.toBeInTheDocument();
    play(2500);
    expect(screen.getByText('Find every server')).toBeInTheDocument();
    expect(screen.queryByText('Update 2 servers?')).not.toBeInTheDocument();
    play(2000);
    // Asked inside the step that needs the yes, as the product asks.
    const step = screen.getByRole('listitem', { current: 'step' });
    expect(within(step).getByText('Update them')).toBeInTheDocument();
    expect(within(step).getByText('Update 2 servers?')).toBeInTheDocument();
    play(12_000);
    expect(screen.getByText('Both are updated.')).toBeInTheDocument();
  });
  it('goes on at once when the visitor approves', () => {
    render(draw());
    play(4500);
    fireEvent.click(screen.getByRole('button', { name: /approve/i }));
    play(200);
    expect(screen.queryByRole('button', { name: /approve/i })).not.toBeInTheDocument();
  });
  it('stops the step and changes nothing when the visitor says no', () => {
    render(draw());
    play(4500);
    fireEvent.click(screen.getByRole('button', { name: /reject/i }));
    play(5000);
    expect(screen.getByText('OK, I did not change anything.')).toBeInTheDocument();
    expect(screen.queryByText('Both are updated.')).not.toBeInTheDocument();
  });
  it('hands over once it has finished, or stays to be read', () => {
    const next = vi.fn();
    const { unmount } = render(draw({ onFinished: next }));
    play(25_000);
    expect(next).toHaveBeenCalledTimes(1);
    unmount();
    render(draw({ onFinished: null }));
    play(40_000);
    expect(screen.getByText('Both are updated.')).toBeInTheDocument();
  });
  it('is the finished conversation under reduced motion', () => {
    motion.reduced = true;
    render(draw());
    act(() => void vi.advanceTimersByTime(50));
    expect(screen.getByText('Both are updated.')).toBeInTheDocument();
  });
  it('draws no words while it is read', () => {
    render(
      <LoadingScope>
        <DemoConversation conversation={CONVERSATION} agent="mingo" asker={ASKER} />
      </LoadingScope>,
    );
    expect(screen.queryByText('Fix it tonight')).not.toBeInTheDocument();
  });
});
