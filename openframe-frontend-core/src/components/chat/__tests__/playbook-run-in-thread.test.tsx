import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { ChatMessage, ChatPart, ChatProgressRow } from '../../../chat-protocol/chat-message';
import type { PlaybookStepState } from '../../../chat-protocol/playbook';
import { ChatMessageList } from '../chat-message-list';

/** What the pinned line watches: told by the test whether the step is on screen. */
let sight: ((visible: boolean) => void) | null = null;
class SightObserver {
  constructor(private readonly tell: (entries: Array<{ isIntersecting: boolean }>) => void) {}
  observe(target: Element) {
    if (target.getAttribute('aria-current') === 'step') sight = visible => this.tell([{ isIntersecting: visible }]);
  }
  unobserve() {}
  disconnect() {}
}
class QuietObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
}
const scrolledTo = vi.fn();
beforeEach(() => {
  sight = null;
  vi.stubGlobal('IntersectionObserver', SightObserver);
  vi.stubGlobal('ResizeObserver', QuietObserver);
  vi.stubGlobal('CSS', { escape: (value: string) => value });
  Element.prototype.scrollIntoView = scrolledTo;
  scrolledTo.mockReset();
});
afterEach(() => vi.unstubAllGlobals());

const plan = (...states: PlaybookStepState[]): ChatPart => ({
  type: 'data-playbook-steps',
  id: 'run-1',
  data: {
    ref: '/disk-cleanup',
    title: 'Clean up a disk',
    summary: 'Frees space without touching documents.',
    runId: 'run-1',
    playbookId: 'p',
    version: 1,
    steps: states.map((state, i) => ({ text: ['Measure', 'Clean', 'Check'][i], state })),
  },
});
const call = (id: string, step: number, over: object = {}): ChatPart => ({
  type: 'dynamic-tool',
  toolName: 'run',
  toolCallId: id,
  title: id,
  state: 'output-available',
  input: { command: `cmd ${id}` },
  output: 'ok',
  toolMetadata: { integratedToolType: 'FLEET', playbookStep: { runId: 'run-1', step } },
  ...over,
});
const message = (id: string, parts: ChatPart[], metadata: ChatMessage['metadata'] = {}): ChatMessage => ({
  id,
  role: 'assistant',
  metadata,
  parts,
});
const show = (messages: ChatMessage[], props: object = {}) =>
  render(<ChatMessageList messages={messages} assistantType="mingo" {...props} />);
const steps = () => screen.getAllByRole('listitem');

describe('a playbook run in the thread', () => {
  it('keeps command arguments out of the client view when several calls finish together', () => {
    const calls = ['a', 'b', 'c'].map(id =>
      call(id, 0, {
        title: undefined,
        input: { command: 'private-command-body' },
        toolMetadata: { toolExplanation: 'Checking the device' },
      }),
    );
    show([message('m1', calls)], { approvalVariant: 'client', assistantType: 'fae' });
    expect(screen.queryByText(/private-command-body/)).toBeNull();
    expect(screen.getAllByText('Checking the device')).toHaveLength(3);
  });

  it('shows each command under its step: the step at work is open, a finished one folds and still says what failed', () => {
    const failed = { state: 'output-error', errorText: 'no', output: undefined };
    show([message('m1', [plan('done', 'doing', 'todo'), call('df', 0, failed), call('rm', 1)])], { isTyping: true });
    const [measure, clean, check] = steps();
    const fold = within(measure).getByRole('button', { name: /Measure/ });
    expect(fold).toHaveAttribute('aria-expanded', 'false');
    expect(fold).toHaveTextContent('1 failed');
    expect(within(clean).getByRole('button', { name: /Clean/ })).toHaveAttribute('aria-expanded', 'true');
    expect(within(clean).getByText('rm')).toBeInTheDocument();
    expect(within(check).queryByRole('button')).toBeNull();
    fireEvent.click(fold);
    expect(fold).toHaveAttribute('aria-expanded', 'true');
  });

  it('shows a step as being worked on from its first call, before the assistant reports it', () => {
    const early = [message('m1', [plan('todo', 'todo'), call('Tool discovery', 0)])];
    const { unmount } = show(early, { isTyping: true });
    const [measure, clean] = steps();
    expect(within(measure).getByRole('img', { name: 'Working on it' })).toBeInTheDocument();
    expect(within(measure).getByRole('button', { name: /Measure/ })).toHaveAttribute('aria-expanded', 'true');
    expect(within(measure).getByText('Tool discovery')).toBeInTheDocument();
    expect(screen.getAllByText('Tool discovery')).toHaveLength(1);
    expect(within(clean).getByRole('img', { name: 'To do' })).toBeInTheDocument();
    act(() => sight?.(false));
    expect(screen.getByRole('button', { name: /Step 1 of 2 · Measure/ })).toBeInTheDocument();
    unmount();
    show(early);
    expect(within(steps()[0]).getByText('Not finished')).toBeInTheDocument();
  });

  it.each<[string, PlaybookStepState[], boolean]>([
    ['before the first report', ['todo', 'todo'], false],
    ['between two steps', ['done', 'todo'], false],
    ['on a step that said it waits', ['done', 'waiting'], false],
    ['after a step that failed, when no step is drawn at work', ['failed', 'todo'], true],
    ['once every step is done', ['done', 'done'], true],
  ])('says that the turn works in one place: %s', (_when, states, byTheThread) => {
    show([message('m1', [plan(...states)])], { isTyping: true });
    expect(screen.queryAllByRole('img', { name: 'Working on it' })).toHaveLength(byTheThread ? 0 : 1);
    expect(screen.queryAllByText('Working on the answer')).toHaveLength(byTheThread ? 1 : 0);
  });

  it('still says the stage a turn is at under a plan nothing has moved yet', () => {
    const progress: ChatProgressRow[] = [{ id: 'a', stage: 'searching', sources: ['Tickets'], state: 'running' }];
    show([message('m1', [plan('todo', 'todo')], { progress })], { isTyping: true });
    expect(screen.getByText(/Tickets/)).toBeInTheDocument();
  });

  it('leaves a step the run passed over as it was reported', () => {
    show([message('m1', [plan('done', 'todo', 'doing'), call('df', 1)])], { isTyping: true });
    expect(within(steps()[1]).getByRole('img', { name: 'To do' })).toBeInTheDocument();
    expect(screen.getAllByRole('img', { name: 'Working on it' })).toHaveLength(1);
  });

  it('keeps a step as the reader left it once the run moves on', () => {
    const parts = (...states: PlaybookStepState[]) => [message('m1', [plan(...states), call('df', 0), call('rm', 1)])];
    const { rerender } = show(parts('doing', 'todo'), { isTyping: true });
    const button = () => within(steps()[0]).getByRole('button', { name: /Measure/ });
    fireEvent.click(button());
    fireEvent.click(button());
    rerender(<ChatMessageList messages={parts('done', 'doing')} assistantType="mingo" isTyping />);
    expect(button()).toHaveAttribute('aria-expanded', 'true');
  });

  it('says a step left on "doing" is not finished once nobody works on it, and stopped when it was stopped', () => {
    const { unmount } = show([message('m1', [plan('done', 'doing', 'todo')])]);
    expect(screen.getByText('Not finished')).toBeInTheDocument();
    expect(screen.getByText('Ended at step 2 of 3')).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: 'Working on it' })).toBeNull();
    unmount();
    show([message('m1', [plan('done', 'doing', 'todo')], { aborted: true })]);
    expect(screen.getByText('Stopped')).toBeInTheDocument();
    expect(screen.getByText('Stopped at step 2 of 3')).toBeInTheDocument();
  });

  it('says a step waits for approval while an action in it does, never that it was left unfinished', () => {
    const asked = {
      state: 'approval-requested',
      output: undefined,
      approval: { id: 'rm', descriptor: { approvalType: 'ADMIN', batchId: 'b' } },
    };
    show([message('m1', [plan('done', 'doing', 'todo'), call('rm', 1, asked)])]);
    expect(within(steps()[1]).getByRole('button', { name: /Clean.*Waits for approval/ })).toBeInTheDocument();
    expect(screen.getByText('Step 2 of 3')).toBeInTheDocument();
    expect(screen.queryByText('Not finished')).toBeNull();
    act(() => sight?.(false));
    expect(screen.getByRole('button', { name: /Show the plan/ })).toHaveTextContent('Clean · Waits for approval');
  });

  it('says the step at work under the thread while the plan is out of sight, and goes to it', () => {
    show([message('m1', [plan('done', 'doing', 'todo')])], { isTyping: true });
    const name = /^Clean up a disk: Step 2 of 3 · Clean ?Show the plan$/;
    const pin = () => screen.queryByRole('button', { name });
    expect(pin()).toBeNull();
    act(() => sight?.(false));
    expect(pin()).toHaveTextContent('Step 2 of 3 · Clean');
    fireEvent.click(screen.getByRole('button', { name }));
    expect(scrolledTo).toHaveBeenCalledWith({ block: 'center', behavior: 'smooth' });
    act(() => sight?.(true));
    expect(pin()).toBeNull();
  });

  it('jumps to the step for a reader who asked for reduced motion', () => {
    vi.stubGlobal('matchMedia', (media: string) => ({
      matches: media.includes('reduced-motion'),
      media,
      addEventListener: () => {},
      removeEventListener: () => {},
    }));
    show([message('m1', [plan('done', 'doing', 'todo')])], { isTyping: true });
    act(() => sight?.(false));
    fireEvent.click(screen.getByRole('button', { name: /Show the plan/ }));
    expect(scrolledTo).toHaveBeenCalledWith({ block: 'center', behavior: 'auto' });
  });

  it('watches the first step from the moment the assistant works, though the run was at step 1 before', () => {
    const { rerender } = render(<ChatMessageList dialogId="d" messages={[message('a', [plan('todo', 'todo')])]} />);
    expect(sight).toBeNull();
    rerender(<ChatMessageList dialogId="d" messages={[message('a', [plan('doing', 'todo')])]} isTyping />);
    act(() => sight?.(false));
    expect(screen.getByRole('button', { name: /Step 1 of 2 · Measure/ })).toBeTruthy();
  });

  it("keeps the assistant's reasoning out of the end client's thread, whose turn still says it works", () => {
    const thinking: ChatPart = { type: 'reasoning', text: 'secret thought' };
    show([message('m1', [thinking])], { isTyping: true, approvalVariant: 'client' });
    expect(screen.queryByText('Thinking')).toBeNull();
    expect(document.body.textContent).not.toContain('secret thought');
    expect(screen.getByRole('status')).toBeInTheDocument();
  });

  it('leaves an abandoned run alone while the assistant answers something else', () => {
    const question: ChatMessage = { id: 'u2', role: 'user', parts: [{ type: 'text', text: 'What time is it?' }] };
    show([message('m1', [plan('done', 'doing', 'todo')]), question, message('m3', [])], { isTyping: true });
    expect(within(steps()[1]).getByText('Not finished')).toBeInTheDocument();
    act(() => sight?.(false));
    expect(screen.queryByRole('button', { name: /Show the plan/ })).toBeNull();
  });

  it('says the assistant works on a later question while an approval of an abandoned run still waits', () => {
    const asked = {
      state: 'approval-requested',
      output: undefined,
      approval: { id: 'rm', descriptor: { approvalType: 'ADMIN', batchId: 'b' } },
    };
    const question: ChatMessage = { id: 'u2', role: 'user', parts: [{ type: 'text', text: 'What time is it?' }] };
    const run = message('m1', [plan('done', 'doing', 'todo'), call('rm', 1, asked)]);
    const { unmount } = show([run, question, message('m3', [])], { isTyping: true, typingMessage: 'At work' });
    expect(screen.getByText('At work')).toBeInTheDocument();
    unmount();
    show([run], { isTyping: true, typingMessage: 'At work' });
    expect(screen.queryByText('At work')).toBeNull();
  });

  it('is at work again once the answer to a later question goes on with it', () => {
    const answered: ChatMessage = {
      id: 'u2',
      role: 'user',
      metadata: { playbookRun: 'run-1' },
      parts: [{ type: 'text', text: 'Yes' }],
    };
    show([message('m1', [plan('done', 'doing', 'todo'), call('rm', 1)]), answered, message('m3', [])], {
      isTyping: true,
    });
    expect(within(steps()[1]).getByRole('img', { name: 'Working on it' })).toBeInTheDocument();
    expect(within(steps()[1]).getByText('rm')).toBeInTheDocument();
  });
});
