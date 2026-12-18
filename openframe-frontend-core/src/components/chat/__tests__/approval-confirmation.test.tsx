/**
 * A call the server marks with `confirmationNames` (Mingo's wipe of a Windows PC) is approved only with one of those
 * names typed: the card draws the field, keeps Approve off until the name matches as the server checks it (spaces
 * around it ignored, case kept), and sends the typed name as the approval's `confirmation`. The notification tile does
 * the same; its one-line row, with no room for the field, only rejects.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { ChatMessage, ChatPart } from '../../../chat-protocol/chat-message';
import { ApprovalRequestNotificationTile } from '../../features/notifications/approval-request-notification-tile';
import { MINGO_APPROVAL_REQUEST_TYPE, type Notification } from '../../features/notifications/types';
import { ApprovalBatchMessage } from '../approval-batch-message';
import { confirmationNamesOf } from '../approval-confirmation';
import { ChatMessageList } from '../chat-message-list';
import type { ApprovalBatchData } from '../types';

const NAMES = ['Reception PC', 'NW-LT-012'];
const WIPE_ARGS = { machineId: 'm-12', confirmationNames: NAMES, confirmation: null };

const batch = (toolCallArguments: Record<string, unknown>): ApprovalBatchData => ({
  approvalRequestId: 'req-1',
  approvalType: 'ADMIN',
  toolCalls: [
    {
      toolExecutionRequestId: 'te-1',
      toolName: 'wipeWindowsDevice',
      toolTitle: 'Wipe Reception PC',
      requiresApproval: true,
      toolCallArguments,
    },
  ],
});

const approveButton = () => screen.getByRole('button', { name: 'Approve' });
const nameField = () => screen.getByLabelText('Type Reception PC to approve');
const type = (value: string) => fireEvent.change(nameField(), { target: { value } });

describe('confirmationNamesOf', () => {
  it('reads the names the server listed, once each and trimmed, and nothing from an ordinary call', () => {
    expect(
      confirmationNamesOf([
        { toolCallArguments: { confirmationNames: [' Reception PC ', 'NW-LT-012', 'NW-LT-012', '', 7] } },
        { toolCallArguments: { command: 'ipconfig' } },
        { toolCallArguments: null },
      ]),
    ).toEqual(NAMES);
    expect(confirmationNamesOf([{ toolCallArguments: { confirmationNames: 'Reception PC' } }])).toEqual([]);
  });
});

describe('the approval card of a call that asks for a name', () => {
  it('keeps Approve off until one of the names is typed, and sends the name typed', async () => {
    const onApprove = vi.fn();
    render(<ApprovalBatchMessage data={batch(WIPE_ARGS)} onApprove={onApprove} onReject={vi.fn()} />);

    expect(approveButton()).toBeDisabled();
    type('reception pc');
    expect(approveButton()).toBeDisabled();
    type('  NW-LT-012 ');
    expect(approveButton()).toBeEnabled();
    fireEvent.click(approveButton());

    await vi.waitFor(() => expect(onApprove).toHaveBeenCalledWith('req-1', { confirmation: 'NW-LT-012' }));
  });

  it('draws the names as the field, never as argument rows, and rejects with no name', () => {
    const onReject = vi.fn();
    render(<ApprovalBatchMessage data={batch(WIPE_ARGS)} onApprove={vi.fn()} onReject={onReject} />);
    fireEvent.click(screen.getByRole('button', { name: /Wipe Reception PC/ }));

    expect(screen.getByText('machineId:')).toBeInTheDocument();
    expect(screen.queryByText('confirmationNames:')).toBeNull();
    expect(screen.queryByText('confirmation:')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Reject' }));
    expect(onReject).toHaveBeenCalledWith('req-1');
  });

  it('draws no field once answered', () => {
    render(<ApprovalBatchMessage data={batch(WIPE_ARGS)} status="approved" onApprove={vi.fn()} onReject={vi.fn()} />);
    expect(screen.queryByLabelText('Type Reception PC to approve')).toBeNull();
  });

  it('asks nothing of an ordinary call, and approves it with no options', async () => {
    const onApprove = vi.fn();
    render(<ApprovalBatchMessage data={batch({ command: 'ipconfig' })} onApprove={onApprove} onReject={vi.fn()} />);

    expect(screen.queryByRole('textbox')).toBeNull();
    fireEvent.click(approveButton());
    await vi.waitFor(() => expect(onApprove).toHaveBeenCalledWith('req-1', undefined));
  });

  it('hands the typed name from a chat message to the thread’s approve', async () => {
    const approve = vi.fn();
    const card: ChatPart = {
      type: 'dynamic-tool',
      toolName: 'wipeWindowsDevice',
      toolCallId: 'te-1',
      title: 'Wipe Reception PC',
      state: 'approval-requested',
      input: WIPE_ARGS,
      approval: { id: 'te-1', descriptor: { approvalType: 'ADMIN', batchId: 'req-1' } },
    };
    const messages: ChatMessage[] = [
      { id: 'a1', role: 'assistant', metadata: { author: { name: 'Mingo' } }, parts: [card] },
    ];
    render(<ChatMessageList dialogId="d" messages={messages} actions={{ approve, reject: vi.fn() }} />);

    type('Reception PC');
    fireEvent.click(approveButton());

    await vi.waitFor(() => expect(approve).toHaveBeenCalledWith('req-1', { confirmation: 'Reception PC' }));
  });
});

describe('the approval tile of a call that asks for a name', () => {
  const notification: Notification = {
    id: 'n-1',
    title: 'Wipe Reception PC',
    createdAt: Date.now() - 60_000,
    read: true,
    meta: {
      notificationType: MINGO_APPROVAL_REQUEST_TYPE,
      approvalRequestId: 'req-1',
      approvalType: 'ADMIN',
      toolCalls: [{ toolName: 'wipeWindowsDevice', toolTitle: 'Wipe Reception PC', toolCallArguments: WIPE_ARGS }],
    },
  };

  it('asks for the name before Approve, and sends it', async () => {
    const onApprove = vi.fn();
    render(<ApprovalRequestNotificationTile notification={notification} onApprove={onApprove} onReject={vi.fn()} />);

    expect(approveButton()).toBeDisabled();
    type('Reception PC');
    fireEvent.click(approveButton());

    await vi.waitFor(() => expect(onApprove).toHaveBeenCalledWith('req-1', { confirmation: 'Reception PC' }));
  });

  it('approves an ordinary call with the request id alone', async () => {
    const onApprove = vi.fn();
    const ordinary: Notification = {
      ...notification,
      meta: {
        ...notification.meta,
        toolCalls: [{ toolName: 'runCommand', toolCallArguments: { command: 'ipconfig' } }],
      },
    };
    render(<ApprovalRequestNotificationTile notification={ordinary} onApprove={onApprove} onReject={vi.fn()} />);

    expect(screen.queryByRole('textbox')).toBeNull();
    fireEvent.click(approveButton());

    await vi.waitFor(() => expect(onApprove).toHaveBeenCalledTimes(1));
    expect(onApprove.mock.calls[0]).toEqual(['req-1']);
  });

  it('only rejects in the one-line row', () => {
    render(
      <ApprovalRequestNotificationTile
        notification={notification}
        presentation="row"
        onApprove={vi.fn()}
        onReject={vi.fn()}
      />,
    );
    expect(screen.queryByRole('button', { name: 'Approve' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Reject' })).toBeInTheDocument();
  });
});
