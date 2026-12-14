/**
 * The "Close this ticket?" dialog keeps the resolution note for a retry when the close fails, the way the
 * reply composer keeps its draft. It drops the note after a successful close, and when the failed close
 * already posted it (`onResolutionPosted`): a retry would post it a second time.
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import type { TicketDetailDrawerProps } from '../ticket-detail-drawer';
import { TicketReplyComposer } from '../ticket-reply-composer';
import type { TicketData } from '../types';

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
const REF = { id: TICKET.id, external_id: TICKET.external_id };

function setup(onClose: TicketDetailDrawerProps['onClose']) {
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
}

/** CLOSE TICKET in the composer's toolbar opens the dialog. */
function openDialog() {
  fireEvent.click(screen.getByRole('button', { name: 'Close ticket' }));
  return screen.getByRole('alertdialog');
}

const noteField = (dialog: HTMLElement) => within(dialog).getByPlaceholderText('Resolution (optional)');

async function closeWithNote(note: string) {
  const dialog = openDialog();
  fireEvent.change(noteField(dialog), { target: { value: note } });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Close ticket' }));
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
}

describe('the close dialog’s resolution note', () => {
  it('stays for the retry when the close fails, and the retry sends it', async () => {
    const onClose = vi.fn<TicketDetailDrawerProps['onClose']>().mockResolvedValue(false);
    setup(onClose);

    await closeWithNote(NOTE);

    const dialog = openDialog();
    expect(noteField(dialog)).toHaveProperty('value', NOTE);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Close ticket' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(2));
    expect(onClose).toHaveBeenNthCalledWith(1, REF, NOTE, expect.anything());
    expect(onClose).toHaveBeenNthCalledWith(2, REF, NOTE, expect.anything());
  });

  it('is cleared when the failed close already posted it', async () => {
    const onClose = vi.fn<TicketDetailDrawerProps['onClose']>((_ticket, _resolution, options) => {
      options?.onResolutionPosted?.();
      return Promise.resolve(false);
    });
    setup(onClose);

    await closeWithNote(NOTE);

    expect(noteField(openDialog())).toHaveProperty('value', '');
  });

  it('is cleared after a successful close', async () => {
    setup(vi.fn<TicketDetailDrawerProps['onClose']>().mockResolvedValue(true));

    await closeWithNote(NOTE);

    expect(noteField(openDialog())).toHaveProperty('value', '');
  });

  it('stays after Cancel', () => {
    setup(vi.fn<TicketDetailDrawerProps['onClose']>().mockResolvedValue(true));

    const dialog = openDialog();
    fireEvent.change(noteField(dialog), { target: { value: NOTE } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    expect(noteField(openDialog())).toHaveProperty('value', NOTE);
  });
});
