/**
 * Mingo Memory in the chat: the rules an answer followed (`APPLIED_RULES`, `Message.appliedMingoRules`), the standing
 * approvals a call allows (`allowedApprovalRuleScopes` → Approve's menu → `ruleScope`), and the host's editor inside an
 * approval card (its input sent with Approve).
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useEffect } from 'react';
import { describe, expect, it, vi } from 'vitest';

import type { ChatAppliedRule, ChatAppliedSessionNote } from '../../../chat-protocol/applied-rules';
import { createWireState } from '../../../chat-protocol/apply-chunk';
import { applyChunkToMessages } from '../../../chat-protocol/apply-chunk-to-messages';
import { isToolPart, type ChatMessage } from '../../../chat-protocol/chat-message';
import { createMingoDecoder } from '../../../chat-protocol/message-decoder';
import { mingoMessagesQuery } from '../../../chat-protocol/mingo-graphql';
import { AppliedRulesNote } from '../applied-rules-note';
import { ApprovalBatchMessage } from '../approval-batch-message';
import { ChatHostExtensionsProvider, type ApprovalInputEditorProps } from '../chat-host-extensions';
import { ToolExecutionDisplay } from '../tool-execution-display';
import type { ApprovalBatchData, HistoricalMessage, PendingToolCallData } from '../types';
import { processHistoricalMessages } from '../utils/process-historical-messages';
import { approvalBatchViewOf } from '../utils/tool-part-display';

const RULE: ChatAppliedRule = {
  id: 'rule-1',
  revisionId: 'rev-3',
  text: 'Patch Northwind servers only on Sundays.',
  scope: { kind: 'CUSTOMER', organizations: [{ id: 'org-1', name: 'Northwind' }] },
};

const RULE_SNAPSHOT = {
  entry: { id: RULE.id, text: 'Patch Northwind servers only on Tuesdays.' },
  revision: { id: RULE.revisionId, text: RULE.text, scope: RULE.scope },
};

const SESSION_NOTE: ChatAppliedSessionNote = {
  id: 'note-1',
  revisionId: 'note-rev-1',
  text: 'The Juniper handoff is waiting on a validation report.',
};

const SESSION_NOTE_SNAPSHOT = {
  entry: { id: SESSION_NOTE.id },
  revision: { id: SESSION_NOTE.revisionId, text: SESSION_NOTE.text },
};

function liveThread(chunks: unknown[]): ChatMessage[] {
  const decoder = createMingoDecoder();
  const wire = createWireState();
  let messages: ChatMessage[] = [];
  for (const raw of chunks) {
    for (const chunk of decoder.decode(raw).chunks) messages = applyChunkToMessages(messages, chunk, wire);
  }
  return messages;
}

describe('the rules an answer followed', () => {
  it('rides the live answer as its message id, after the text it is about', () => {
    const [message] = liveThread([
      { type: 'MESSAGE_START', streamSeq: 1 },
      { type: 'TEXT', text: 'Scheduled for Sunday.', streamSeq: 2 },
      { type: 'APPLIED_RULES', messageId: 'TWVzc2FnZTpt', streamSeq: 3 },
      { type: 'MESSAGE_END', streamSeq: 4 },
    ]);
    expect(message?.parts[message.parts.length - 1]).toEqual({
      type: 'data-applied-rules',
      id: 'TWVzc2FnZTpt',
      data: { messageId: 'TWVzc2FnZTpt' },
    });
  });

  it('delivers authorized snapshots to the earlier answer by its persisted content sequence', () => {
    const decoder = createMingoDecoder();
    const [chunk] = decoder.decode({
      type: 'APPLIED_RULES',
      messageId: 'old',
      lastChunkStreamSeq: 20,
      appliedMingoRules: [RULE_SNAPSHOT],
      appliedMingoSessionNotes: [SESSION_NOTE_SNAPSHOT, { entry: { id: 'malformed' } }],
      streamSeq: 52,
    }).chunks;
    if (!chunk) throw new Error('Expected applied rules chunk');
    const messages: ChatMessage[] = [
      {
        id: 'stream-8',
        role: 'assistant',
        metadata: { streamSeq: 20 },
        parts: [{ type: 'text', text: 'First answer' }],
      },
      {
        id: 'stream-28',
        role: 'assistant',
        metadata: { streamSeq: 50 },
        parts: [{ type: 'text', text: 'Second answer' }],
      },
    ];
    const wire = createWireState();
    const updated = applyChunkToMessages(messages, chunk, wire);
    expect(updated[1]).toBe(messages[1]);
    expect(updated[0]?.parts[1]).toEqual({
      type: 'data-applied-rules',
      id: 'old',
      data: { messageId: 'old', lastChunkStreamSeq: 20, rules: [RULE], sessionNotes: [SESSION_NOTE] },
    });
    expect(applyChunkToMessages(updated, chunk, wire)).toEqual(updated);
    expect(applyChunkToMessages(messages.slice(1), chunk, wire)).toEqual(messages.slice(1));
  });

  it('does not request snapshots again when the stream carried them', () => {
    const load = vi.fn(() => Promise.resolve([RULE]));
    render(
      <ChatHostExtensionsProvider value={{ appliedRules: { load } }}>
        <AppliedRulesNote messageId="m-1" rules={[RULE]} />
      </ChatHostExtensionsProvider>,
    );
    expect(screen.getByRole('button', { name: /Followed 1 saved rule/ })).toBeInTheDocument();
    expect(load).not.toHaveBeenCalled();
  });

  it('rides a history row with the rules themselves, and a malformed rule is left out', () => {
    const row: HistoricalMessage = {
      id: 'TWVzc2FnZTpt',
      createdAt: '2026-12-10T10:00:00Z',
      owner: { type: 'ASSISTANT' },
      parts: [{ type: 'TEXT', text: 'Scheduled for Sunday.' }],
      appliedMingoRules: [RULE_SNAPSHOT, { id: 'broken' }],
    };
    const { messages } = processHistoricalMessages([row]);
    expect(messages[0]?.parts[messages[0].parts.length - 1]).toEqual({
      type: 'data-applied-rules',
      id: 'TWVzc2FnZTpt',
      data: { messageId: 'TWVzc2FnZTpt', rules: [RULE] },
    });
  });

  it('is asked of the history only when the host says the backend has it', () => {
    expect(mingoMessagesQuery()).not.toContain('appliedMingoRules');
    expect(mingoMessagesQuery({ appliedRules: true })).toContain('appliedMingoRules');
    expect(mingoMessagesQuery({ appliedRules: true })).not.toContain('appliedMingoSessionNotes');
    expect(mingoMessagesQuery({ appliedRules: true, appliedSessionNotes: true })).toContain('appliedMingoSessionNotes');
    expect(mingoMessagesQuery()).not.toContain('allowedApprovalRuleScopes');
    expect(mingoMessagesQuery({ approvalRuleScopes: true })).toContain('allowedApprovalRuleScopes');
    expect(mingoMessagesQuery({ approvalRuleScopes: true })).not.toContain('approvalRuleCustomerId');
  });

  it('restores a session note in the answer history even when no rule was applied', () => {
    const row: HistoricalMessage = {
      id: 'TWVzc2FnZTpt',
      createdAt: '2026-12-10T10:00:00Z',
      owner: { type: 'ASSISTANT' },
      parts: [{ type: 'TEXT', text: 'Waiting on the validation report.' }],
      appliedMingoSessionNotes: [SESSION_NOTE_SNAPSHOT],
    };
    const { messages } = processHistoricalMessages([row]);
    const [message] = messages;
    expect(message?.parts.find(part => part.type === 'data-applied-rules')).toEqual({
      type: 'data-applied-rules',
      id: row.id,
      data: { messageId: row.id, rules: [], sessionNotes: [SESSION_NOTE] },
    });
  });

  it('renders separate host actions for the rule and the temporary note under the answer', () => {
    const onOpen = vi.fn();
    const load = vi.fn(() => Promise.resolve([RULE]));
    const onEdit = vi.fn<(rule: ChatAppliedRule) => void>();
    const onKeep = vi.fn<(note: ChatAppliedSessionNote) => void>();
    render(
      <ChatHostExtensionsProvider
        value={{
          appliedRules: {
            load,
            onOpen,
            renderRuleActions: rule => (
              <button type="button" onClick={() => onEdit(rule)}>
                Edit
              </button>
            ),
            renderSessionNoteActions: note => (
              <button type="button" onClick={() => onKeep(note)}>
                Keep
              </button>
            ),
          },
        }}
      >
        <AppliedRulesNote messageId="m-1" rules={[RULE]} sessionNotes={[SESSION_NOTE]} />
      </ChatHostExtensionsProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Memory used in this answer' }));
    expect(screen.getByText('This chat only · Note')).toBeInTheDocument();
    expect(screen.getByText(SESSION_NOTE.text)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Edit' }));
    fireEvent.click(screen.getByRole('button', { name: 'Keep' }));
    expect(onEdit).toHaveBeenCalledWith(RULE);
    expect(onKeep).toHaveBeenCalledWith(SESSION_NOTE);
    expect(onOpen).not.toHaveBeenCalled();
    expect(load).not.toHaveBeenCalled();
  });

  it('draws a live answer from the host, and opens a rule on a click', async () => {
    const load = vi.fn(() => Promise.resolve([RULE]));
    const onOpen = vi.fn();
    render(
      <ChatHostExtensionsProvider
        value={{ appliedRules: { load, onOpen, scopeLabel: rule => rule.scope.organizations[0]?.name ?? '' } }}
      >
        <AppliedRulesNote messageId="m-1" />
      </ChatHostExtensionsProvider>,
    );
    const toggle = await screen.findByRole('button', { name: /Followed 1 saved rule/ });
    expect(load).toHaveBeenCalledWith('m-1');
    fireEvent.click(toggle);
    expect(screen.getByText('Northwind')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: RULE.text }));
    expect(onOpen).toHaveBeenCalledWith(RULE);
  });

  it("draws the host's layer as a node, and a short rule from the start of its line", () => {
    render(
      <ChatHostExtensionsProvider
        value={{ appliedRules: { onOpen: vi.fn(), scopeLabel: () => <span data-testid="layer">Northwind</span> } }}
      >
        <AppliedRulesNote messageId="m-1" rules={[{ ...RULE, text: 'Short.' }]} />
      </ChatHostExtensionsProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: /Followed 1 saved rule/ }));
    expect(screen.getByTestId('layer')).toHaveTextContent('Northwind');
    expect(screen.getByRole('button', { name: 'Short.' })).toHaveClass('self-start', 'justify-start');
  });

  it('draws nothing with no rules to show', () => {
    const { container } = render(<AppliedRulesNote messageId="m-1" rules={[]} />);
    expect(container).toBeEmptyDOMElement();
  });
});

const call = (overrides: Partial<PendingToolCallData> = {}): PendingToolCallData => ({
  toolExecutionRequestId: 'call-1',
  toolName: 'restartService',
  toolTitle: 'Restart service',
  requiresApproval: true,
  approvalType: 'ADMIN',
  toolCallArguments: { service: 'spooler' },
  ...overrides,
});

const batch = (calls: PendingToolCallData[]): ApprovalBatchData => ({
  approvalRequestId: 'req-1',
  approvalType: 'ADMIN',
  toolCalls: calls,
});

function openApproveMenu() {
  fireEvent.pointerDown(screen.getByRole('button', { name: 'More ways to approve' }), {
    button: 0,
    pointerType: 'mouse',
  });
}

describe('standing approvals', () => {
  it('ride a live approval call into the card', () => {
    const messages = liveThread([
      {
        type: 'APPROVAL_REQUEST',
        approvalRequestId: 'req-1',
        approvalType: 'ADMIN',
        toolCalls: [
          {
            toolExecutionRequestId: 'call-1',
            toolName: 'restartService',
            requiresApproval: true,
            allowedApprovalRuleScopes: ['SESSION', 'ALWAYS', 'NEVER'],
          },
        ],
      },
    ]);
    const parts = messages.flatMap(message => message.parts.filter(isToolPart));
    expect(approvalBatchViewOf(parts).data.toolCalls[0]).toMatchObject({
      allowedApprovalRuleScopes: ['SESSION', 'ALWAYS'],
    });
  });

  it('turn Approve into Approve once, or from its menu for this chat or always', async () => {
    const onApprove = vi.fn();
    render(
      <ApprovalBatchMessage
        data={batch([call({ allowedApprovalRuleScopes: ['SESSION', 'ALWAYS'] })])}
        onApprove={onApprove}
        onReject={vi.fn()}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Approve' }));
    expect(onApprove).toHaveBeenLastCalledWith('req-1', undefined);
    // The card is busy until the answer settles.
    await waitFor(() => expect(screen.getByRole('button', { name: 'Approve' })).toBeEnabled());

    openApproveMenu();
    fireEvent.click(screen.getByRole('menuitem', { name: 'Always approve' }));
    expect(onApprove).toHaveBeenLastCalledWith('req-1', { ruleScope: 'ALWAYS' });
  });

  it('read a record link Mingo cites in its reason as its words, not the raw link', () => {
    render(
      <ApprovalBatchMessage
        data={batch([
          call({
            toolExplanation: 'Body starts with the line per [Saved Rule](record://memoryRule/rev-3).',
          }),
        ])}
        onApprove={vi.fn()}
        onReject={vi.fn()}
      />,
    );
    expect(screen.getByText('Body starts with the line per Saved Rule.')).toBeInTheDocument();
    expect(screen.queryByText(/record:\/\//)).not.toBeInTheDocument();
  });

  it('offer only what every gated call of the batch allows', () => {
    render(
      <ApprovalBatchMessage
        data={batch([
          call({ allowedApprovalRuleScopes: ['SESSION', 'ALWAYS'] }),
          call({ toolExecutionRequestId: 'call-2', allowedApprovalRuleScopes: ['SESSION'] }),
        ])}
        onApprove={vi.fn()}
        onReject={vi.fn()}
      />,
    );
    openApproveMenu();
    expect(screen.getByRole('menuitem', { name: 'Approve for this chat' })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /Always approve/ })).toBeNull();
  });

  it('are not offered when no call allows one', () => {
    render(<ApprovalBatchMessage data={batch([call()])} onApprove={vi.fn()} onReject={vi.fn()} />);
    expect(screen.queryByRole('button', { name: 'More ways to approve' })).toBeNull();
  });

  it('say how long an approved answer stands, from the live result', () => {
    const messages = liveThread([
      {
        type: 'APPROVAL_REQUEST',
        approvalRequestId: 'req-1',
        approvalType: 'ADMIN',
        toolCalls: [{ toolExecutionRequestId: 'call-1', toolName: 'restartService', requiresApproval: true }],
      },
      { type: 'APPROVAL_RESULT', approvalRequestId: 'req-1', approved: true, displayName: 'Ann', ruleScope: 'SESSION' },
    ]);
    const view = approvalBatchViewOf(messages.flatMap(message => message.parts.filter(isToolPart)));
    expect(view).toMatchObject({ status: 'approved', resolvedByName: 'Ann', approvedRuleScope: 'SESSION' });
    render(
      <ApprovalBatchMessage
        data={view.data}
        status={view.status}
        resolvedByName={view.resolvedByName}
        approvedRuleScope={view.approvedRuleScope}
      />,
    );
    expect(screen.getByRole('status')).toHaveTextContent(/Approved\s*by Ann\s*for this chat/);
  });

  it('keep the scope of a stored answer whose status is known from elsewhere', () => {
    const { messages } = processHistoricalMessages(
      [
        {
          id: 'm-1',
          dialogId: 'd-1',
          chatType: 'ADMIN_AI_CHAT',
          createdAt: '2026-12-01T10:00:00Z',
          owner: { type: 'ASSISTANT' },
          parts: [
            {
              type: 'APPROVAL_REQUEST',
              approvalRequestId: 'req-1',
              approvalType: 'ADMIN',
              toolCalls: [{ toolExecutionRequestId: 'call-1', toolName: 'restartService', requiresApproval: true }],
            },
            { type: 'APPROVAL_RESULT', approvalRequestId: 'req-1', approved: true, ruleScope: 'ALWAYS' },
          ],
        },
      ] as unknown as HistoricalMessage[],
      { approvalStatuses: { 'req-1': 'approved' } },
    );
    const view = approvalBatchViewOf(messages.flatMap(message => message.parts.filter(isToolPart)));
    expect(view.approvedRuleScope).toBe('ALWAYS');
  });

  it('ask the history for the scope only with the standing approvals capability', () => {
    expect(mingoMessagesQuery({ approvalRuleScopes: true })).toMatch(/resolvedByName\s+ruleScope/);
    expect(mingoMessagesQuery()).not.toMatch(/\bruleScope\b/);
  });
});

describe('Forget approval after execution', () => {
  const entries = [
    { factId: 'fact-1', revisionId: 'revision-1', suggested: true },
    { factId: 'fact-2', revisionId: 'revision-2', suggested: true },
  ];
  const result = JSON.stringify({ forgottenCount: 1, text: 'The approved memory entry was forgotten.' });
  const parts = [
    {
      type: 'APPROVAL_REQUEST',
      approvalRequestId: 'request-1',
      approvalType: 'ADMIN',
      toolCalls: [
        {
          toolExecutionRequestId: 'call-1',
          toolName: 'forgetConversationMemory',
          requiresApproval: true,
          toolCallArguments: { entries },
        },
      ],
    },
    { type: 'APPROVAL_RESULT', approvalRequestId: 'request-1', approved: true },
    {
      type: 'EXECUTING_TOOL',
      toolExecutionRequestId: 'call-1',
      toolFunction: 'forgetConversationMemory',
      parameters: { entries: '[{factId=fact-1, revisionId=revision-1}, {factId=fact-2, revisionId=revision-2}]' },
    },
    {
      type: 'EXECUTED_TOOL',
      toolExecutionRequestId: 'call-1',
      toolFunction: 'forgetConversationMemory',
      success: true,
      result,
    },
  ];

  it.each([
    { path: 'live stream', messages: () => liveThread(parts) },
    {
      path: 'reloaded history',
      messages: () =>
        processHistoricalMessages([
          {
            id: 'm-1',
            createdAt: '2026-12-17T20:23:25.000Z',
            owner: { type: 'ASSISTANT' },
            parts,
          } as HistoricalMessage,
        ]).messages,
    },
  ])('preserves both proposed entries and the actual result in the $path', ({ messages }) => {
    const view = approvalBatchViewOf(messages().flatMap(message => message.parts.filter(isToolPart)));
    expect(view.data.toolCalls[0]?.toolCallArguments).toEqual({ entries });
    expect(view.data.executions?.['call-1']).toMatchObject({ status: 'done', success: true, result });
  });
});

describe("the host's words for a tool call", () => {
  const toolCall = {
    handles: (toolName: string) => toolName === 'rememberConversationMemoryRule',
    summary: () => 'Keep a rule: Patch on Sundays',
    details: () => <p>Who recalls it: Workspace</p>,
  };

  it('replace the raw arguments and result of an approval row', () => {
    render(
      <ChatHostExtensionsProvider value={{ toolCall }}>
        <ApprovalBatchMessage
          data={{
            ...batch([
              call({
                toolName: 'rememberConversationMemoryRule',
                toolCallArguments: { text: 'Patch on Sundays', sourcePassageHash: 'abc123' },
              }),
            ]),
            executions: { 'call-1': { status: 'done', success: true, result: '{"factId":"f-1"}' } },
          }}
          status="approved"
        />
      </ChatHostExtensionsProvider>,
    );
    const row = screen.getByRole('button', { name: /Keep a rule: Patch on Sundays/ });
    fireEvent.click(row);
    expect(screen.getByText('Who recalls it: Workspace')).toBeInTheDocument();
    expect(screen.queryByText(/abc123/)).toBeNull();
    expect(screen.queryByText(/factId/)).toBeNull();
  });

  it('replace the raw arguments and result of a tool run', () => {
    render(
      <ChatHostExtensionsProvider value={{ toolCall }}>
        <ToolExecutionDisplay
          message={{
            type: 'EXECUTED_TOOL',
            integratedToolType: '',
            toolFunction: 'rememberConversationMemoryRule',
            toolTitle: 'Remember a rule',
            toolExecutionRequestId: 'run-1',
            parameters: { sourcePassageHash: 'abc123' },
            result: '{"factId":"f-1"}',
            success: true,
          }}
          assistantType="mingo"
        />
      </ChatHostExtensionsProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: /Keep a rule: Patch on Sundays/ }));
    expect(screen.getByText('Who recalls it: Workspace')).toBeInTheDocument();
    expect(screen.queryByText(/abc123/)).toBeNull();
  });

  it('leave a tool the host does not know as it was', () => {
    render(
      <ChatHostExtensionsProvider value={{ toolCall }}>
        <ApprovalBatchMessage data={batch([call()])} onApprove={vi.fn()} onReject={vi.fn()} />
      </ChatHostExtensionsProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: /Restart service/ }));
    expect(screen.getByText('spooler')).toBeInTheDocument();
  });
});

/** A host editor that is ready once its box is ticked, and sends the facts it ticked. */
function ForgetPicker({ onChange, disabled }: ApprovalInputEditorProps) {
  useEffect(() => onChange({ ready: false }), [onChange]);
  return (
    <label>
      <input
        type="checkbox"
        disabled={disabled}
        onChange={event =>
          onChange(
            event.target.checked ? { ready: true, input: { forget: { entryIds: ['note-1'] } } } : { ready: false },
          )
        }
      />
      Forget note-1
    </label>
  );
}

describe("the host's editor in an approval card", () => {
  it('holds Approve until it is ready, and its input goes with Approve', async () => {
    const onApprove = vi.fn();
    render(
      <ChatHostExtensionsProvider
        value={{
          approvalInput: {
            handles: c => c.toolName === 'forgetConversationMemory',
            render: props => <ForgetPicker {...props} />,
          },
        }}
      >
        <ApprovalBatchMessage
          data={batch([call({ toolExecutionRequestId: 'forget-call', toolName: 'forgetConversationMemory' })])}
          onApprove={onApprove}
          onReject={vi.fn()}
        />
      </ChatHostExtensionsProvider>,
    );
    const approve = screen.getByRole('button', { name: 'Approve' });
    expect(approve).toBeDisabled();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Forget note-1' }));
    await waitFor(() => expect(approve).toBeEnabled());
    fireEvent.click(approve);
    expect(onApprove).toHaveBeenCalledWith('req-1', {
      toolCallInputs: [{ forget: { toolExecutionRequestId: 'forget-call', entryIds: ['note-1'] } }],
    });
  });

  it('is not drawn for a call the host does not handle', () => {
    render(
      <ChatHostExtensionsProvider value={{ approvalInput: { handles: () => false, render: () => <p>editor</p> } }}>
        <ApprovalBatchMessage data={batch([call()])} onApprove={vi.fn()} onReject={vi.fn()} />
      </ChatHostExtensionsProvider>,
    );
    expect(screen.queryByText('editor')).toBeNull();
    expect(screen.getByRole('button', { name: 'Approve' })).toBeEnabled();
  });
});
