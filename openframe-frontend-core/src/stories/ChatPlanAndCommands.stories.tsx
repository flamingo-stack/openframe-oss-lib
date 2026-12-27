import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import type { ChatMessage, ChatPart } from '../chat-protocol/chat-message';
import type { PlaybookStepState } from '../chat-protocol/playbook';
import { ChatMessageList } from '../components/chat/chat-message-list';

/** A playbook's run and the lines of work of a thread, as `ChatMessageList` draws them. Sample data. */
const meta: Meta = { title: 'Chat/PlanAndCommands', parameters: { layout: 'fullscreen' } };
export default meta;
type Story = StoryObj;

const STEPS = [
  'Find devices with a stuck print queue',
  'Check the Print Spooler service',
  'Restart Print Spooler on those devices',
  'Check that printing works',
];
const plan = (...states: PlaybookStepState[]): ChatPart => ({
  type: 'data-playbook-steps',
  id: 'run',
  data: {
    ref: '/devices fix-print-queues',
    title: 'Fix stuck print queues',
    summary:
      'Finds devices where print jobs are stuck, restarts the print service on them and checks that printing works.',
    runId: 'run',
    playbookId: 'p',
    version: 1,
    steps: STEPS.map((text, i) => ({ text, state: states[i] ?? 'todo' })),
  },
});
const T0 = Date.parse('2026-12-26T15:00:00Z');
const call = (id: string, title: string, command: string, over: object = {}, step?: number, seconds = 3): ChatPart =>
  ({
    type: 'dynamic-tool',
    toolName: 'runCommand',
    toolCallId: id,
    title,
    state: 'output-available',
    input: { command },
    output: 'Name    Status\n----    ------\nSpooler StopPending',
    toolMetadata: {
      integratedToolType: 'MESHCENTRAL',
      started: true,
      startedAt: new Date(T0).toISOString(),
      endedAt: new Date(T0 + seconds * 1000).toISOString(),
      ...(step !== undefined ? { playbookStep: { runId: 'run', step } } : {}),
    },
    ...over,
  }) as ChatPart;
const FAILED = { state: 'output-error', output: undefined, errorText: 'No answer from the device in 180 s' };
const thought: ChatPart = {
  type: 'reasoning',
  text: 'A stuck queue shows as jobs older than ten minutes. One live query over every device is quicker than a command on each.',
};
const text = (value: string): ChatPart => ({ type: 'text', text: value });
const user = (value: string, playbookCommand?: string): ChatMessage => ({
  id: `u-${value}`,
  role: 'user',
  metadata: { createdAt: new Date(T0).toISOString(), ...(playbookCommand ? { playbookCommand } : {}) },
  parts: [text(value)],
});
const mingo = (id: string, parts: ChatPart[], metadata: ChatMessage['metadata'] = {}): ChatMessage => ({
  id,
  role: 'assistant',
  metadata: { createdAt: new Date(T0).toISOString(), ...metadata },
  parts,
});
const ACTIONS = { approve: () => {}, reject: () => {} };
const Thread = ({
  messages,
  ...props
}: {
  messages: ChatMessage[];
  isTyping?: boolean;
  approvalVariant?: 'client';
}) => (
  <div className="flex h-screen flex-col bg-ods-bg">
    <ChatMessageList messages={messages} assistantType="mingo" autoScroll={false} actions={ACTIONS} {...props} />
  </div>
);
const ask = user('Fix stuck print queues', '/devices fix-print-queues');
const RUNNING_CALL = { state: 'input-available', output: undefined };
const waiting = (id: string, title: string, command: string, step: number): ChatPart =>
  ({
    type: 'dynamic-tool',
    toolName: 'runCommand',
    toolCallId: id,
    title,
    state: 'approval-requested',
    input: { command },
    approval: {
      id,
      requestReason: 'Clears the hung service. Anything printing now starts again.',
      descriptor: { approvalType: 'ADMIN', batchId: 'b', proposedArguments: { command, devices: '4' } },
    },
    toolMetadata: {
      integratedToolType: 'MESHCENTRAL',
      toolExplanation: 'Clears the hung service. Anything printing now starts again.',
      playbookStep: { runId: 'run', step },
    },
  }) as ChatPart;

const QUERY = 'SELECT name, status, COUNT(*) AS jobs FROM print_jobs WHERE age_minutes > 10 GROUP BY name;';

/** The first seconds: the plan is known and nothing else is, so the line under it is the dots alone. */
export const Starting: Story = {
  render: () => <Thread isTyping messages={[ask, mingo('m', [plan('todo', 'todo')])]} />,
};

/** Then the line says what the turn is doing, until the plan's first step moves. */
export const Searching: Story = {
  render: () => (
    <Thread
      isTyping
      messages={[
        ask,
        mingo('m', [plan('todo', 'todo')], {
          progress: [
            { id: 's', stage: 'searching', count: 3, sources: ['Website', 'OpenFrame Docs'], state: 'running' },
          ],
        }),
      ]}
    />
  ),
};

/** The second step at work: the first is folded onto its line. */
export const Running: Story = {
  render: () => (
    <Thread
      isTyping
      messages={[
        ask,
        mingo('m', [
          plan('done', 'doing'),
          thought,
          call('q', 'Find print jobs older than 10 minutes', QUERY, {}, 0),
          call('g', 'Get-Service Spooler on 4 devices', 'Get-Service -Name Spooler', RUNNING_CALL, 1),
        ]),
      ]}
    />
  ),
};

/** The approval is the one bordered card, inside the step that needs it. */
export const WaitingForApproval: Story = {
  render: () => (
    <Thread
      messages={[
        ask,
        mingo('m', [
          plan('done', 'done', 'doing'),
          call('q', 'Find print jobs older than 10 minutes', QUERY, {}, 0),
          call('g', 'Get-Service Spooler on 4 devices', 'Get-Service -Name Spooler', {}, 1),
          waiting('r', 'Restart Print Spooler', 'Restart-Service -Name Spooler -Force', 2),
        ]),
      ]}
    />
  ),
};

/** Ended: every step folded, a failure still said, the answer below. */
export const Finished: Story = {
  render: () => (
    <Thread
      messages={[
        ask,
        mingo('m', [
          plan('done', 'done', 'done', 'done'),
          call('q', 'Find print jobs older than 10 minutes', QUERY, {}, 0),
          call('g', 'Get-Service Spooler on 4 devices', 'Get-Service -Name Spooler', {}, 1),
          call('r', 'Restart Print Spooler', 'Restart-Service -Name Spooler -Force', FAILED, 2, 180),
          call('t', 'Print a test page', 'Out-Printer test.txt', {}, 3),
          text(
            'Printing works again on three of the four devices. ACME-LT-042 was offline, so I changed nothing there.',
          ),
        ]),
      ]}
    />
  ),
};

export const Stopped: Story = {
  render: () => (
    <Thread
      messages={[
        ask,
        mingo('m', [plan('done', 'doing'), call('q', 'Find print jobs older than 10 minutes', QUERY, {}, 0)], {
          aborted: true,
        }),
      ]}
    />
  ),
};

/** No playbook: single lines, a fold of several, a failure. */
export const FreeRequest: Story = {
  render: () => (
    <Thread
      messages={[
        user('Why is my laptop slow?'),
        mingo('m1', [
          thought,
          call('a', 'Check free disk space', 'Get-PSDrive C'),
          call('b', 'List the largest folders', 'Get-ChildItem C:/', FAILED, undefined, 180),
          call('c', 'List running processes', 'Get-Process', {}, undefined, 72),
          text('Your disk has 2% free space, which is why it is slow. The Downloads folder holds 48 GB.'),
        ]),
        user('And the memory?'),
        mingo('m2', [call('d', 'Check memory use', 'Get-Counter'), text('Memory is fine: 9 of 16 GB in use.')]),
      ]}
    />
  ),
};

/** The end user's app: what was done and how it went, never the command or the reasoning. */
export const EndUser: Story = {
  render: () => (
    <Thread
      approvalVariant="client"
      messages={[
        user('My printer does not work'),
        mingo('m', [
          thought,
          call('a', 'Get-Service Spooler', 'Get-Service -Name Spooler', {
            toolMetadata: {
              integratedToolType: 'MESHCENTRAL',
              toolExplanation: 'Checked the print service on your computer',
            },
          }),
          text('The print service had stopped. It is running again, so please try to print.'),
        ]),
      ]}
    />
  ),
};
