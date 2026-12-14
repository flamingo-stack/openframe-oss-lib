/**
 * The "Close this ticket?" dialog keeps the resolution note for a retry after a failed close, the way the reply
 * composer keeps a failed reply, and clears it once the close went through or the note is already in the
 * conversation (CU-17tkuw6edpq).
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import type { TicketDetailDrawerProps } from '../ticket-detail-drawer';
import { TicketReplyComposer } from '../ticket-reply-composer';
import type { TicketCloseResult, TicketData } from '../types';

const TICKET: TicketData = {
  id: 't-1',
  external_id: 'hs-1',
  subject: 'VPN drops',
  preview: null,
  body: null,
  status: 'open',
  pipeline_stage_label: null,
  clickup_task_id: null,
  clickup: null,
  priority: null,
  customer_emails: [],
  customer_company: null,
  customer_name: null,
  assigned_to: null,
  assignedOwner: null,
  hubspot_updated_at: '2026-11-26T10:00:00Z',
};

/** The attachment bag reads its upload endpoint from the runtime; nothing here uploads. */
const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'flamingo',
} as ChatRuntime;

const NOTE = 'Resolution note to keep';

function setup(...results: TicketCloseResult[]) {
  const onClose = vi.fn<TicketDetailDrawerProps['onClose']>();
  for (const result of results) onClose.mockResolvedValueOnce(result);
  render(
    <ChatRuntimeContext.Provider value={RUNTIME}>
      <TicketReplyComposer
        ticket={TICKET}
        busy={false}
        supportSystemDown={false}
        onSendMessage={vi.fn().mockResolvedValue(true)}
        onClose={onClose}
      />
    </ChatRuntimeContext.Provider>,
  );
  return onClose;
}

/** CLOSE TICKET under the composer opens the dialog. */
function openDialog() {
  fireEvent.click(screen.getByRole('button', { name: 'Close ticket' }));
}

/** The note field and the buttons of the open dialog (the composer has its own "Close ticket" button too). */
const note = () =>
  within(screen.getByRole('alertdialog')).getByPlaceholderText<HTMLTextAreaElement>('Resolution (optional)');
const dialogButton = (name: string) => within(screen.getByRole('alertdialog')).getByRole('button', { name });

async function closeWithNote(onClose: ReturnType<typeof setup>, text: string) {
  openDialog();
  fireEvent.change(note(), { target: { value: text } });
  fireEvent.click(dialogButton('Close ticket'));
  await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument());
  await waitFor(() => expect(onClose).toHaveBeenCalled());
}

describe('TicketReplyComposer close note', () => {
  it('keeps the note after a failed close, and the retry sends it', async () => {
    const onClose = setup({ closed: false, noteSent: false }, { closed: true, noteSent: true });
    await closeWithNote(onClose, NOTE);

    openDialog();
    expect(note().value).toBe(NOTE);

    fireEvent.click(dialogButton('Close ticket'));
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(2));
    expect(onClose).toHaveBeenNthCalledWith(1, { id: 't-1', external_id: 'hs-1' }, NOTE);
    expect(onClose).toHaveBeenNthCalledWith(2, { id: 't-1', external_id: 'hs-1' }, NOTE);
  });

  it('clears the note after a successful close', async () => {
    const onClose = setup({ closed: true, noteSent: true });
    await closeWithNote(onClose, NOTE);

    openDialog();
    await waitFor(() => expect(note().value).toBe(''));
  });

  it('clears the note when it was posted but the status change failed', async () => {
    const onClose = setup({ closed: false, noteSent: true });
    await closeWithNote(onClose, NOTE);

    openDialog();
    await waitFor(() => expect(note().value).toBe(''));
  });

  it('keeps the note on Cancel', async () => {
    setup();
    openDialog();
    fireEvent.change(note(), { target: { value: NOTE } });
    fireEvent.click(dialogButton('Cancel'));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument());

    openDialog();
    expect(note().value).toBe(NOTE);
  });
});
