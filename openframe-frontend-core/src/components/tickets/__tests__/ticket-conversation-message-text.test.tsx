/**
 * A message in the ticket conversation shows the whole text its author wrote. A line that starts with "Attachments" is
 * that text too: the server sends a message's files in `attachments`, never as a list inside the body.
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(),
}));
vi.mock('../../chat/hooks/use-chat-identity', () => ({
  useChatIdentity: () => ({ authTier: 'session', isLoading: false, user: { email: 'customer@example.com' } }),
}));
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';
import { HelpCenterCard } from '../help-center-card';
import type { TicketEngagement } from '../hooks/use-ticket-engagements';
import type { TicketData } from '../types';

const TICKET: TicketData = {
  id: 't-1',
  external_id: 'hs-1',
  subject: 'Upload problem',
  preview: null,
  body: null,
  status: 'open',
  pipeline_stage_label: null,
  clickup_task_id: null,
  clickup: null,
  priority: null,
  customer_emails: [],
  customer_company: null,
  customer_name: 'Casey Customer',
  assigned_to: null,
  assignedOwner: null,
  hubspot_updated_at: '2026-12-18T10:00:00Z',
};

const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'flamingo',
} as ChatRuntime;

const fetchMock = vi.mocked(embedAuthedFetch);

/** The expanded card of a ticket whose conversation is one customer message. */
function renderMessage(message: Pick<TicketEngagement, 'body'> & Partial<TicketEngagement>) {
  const engagement: TicketEngagement = {
    id: 'm-1',
    authorId: null,
    authorRole: 'customer',
    authorName: null,
    authorEmail: null,
    authorAvatarUrl: null,
    createdAt: '2026-12-18T10:00:00Z',
    attachments: [],
    ...message,
  };
  fetchMock.mockResolvedValue({
    ok: true,
    json: () => Promise.resolve({ engagements: [engagement] }),
  } as unknown as Response);
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <HelpCenterCard
          ticket={TICKET}
          expanded
          onToggle={vi.fn()}
          busy={false}
          supportSystemDown={false}
          onSendMessage={vi.fn()}
          onClose={vi.fn()}
          onReopen={vi.fn()}
          onActionCollapsed={vi.fn()}
        />
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
}

/** The element whose text is exactly `text`, line breaks included: the message's whole body. */
const findWholeText = (text: string) => screen.findByText(text, { normalizer: drawn => drawn });

beforeEach(() => {
  fetchMock.mockReset();
});

describe('Ticket conversation: the text of a message', () => {
  it.each([
    ['after another line', 'Hi\nAttachments fail to upload', 'Hi\nAttachments fail to upload'],
    ['as the whole message, after a blank line', '\nAttachments fail', 'Attachments fail'],
    [
      'with a colon and more text under it',
      'Hi\n\nAttachments:\nnone of them open',
      'Hi\n\nAttachments:\nnone of them open',
    ],
  ])('shows a line that starts with "Attachments" %s', async (_where, body, shown) => {
    renderMessage({ body });

    expect(await findWholeText(shown)).toBeInTheDocument();
  });

  it('shows the files of a message beside its whole text', async () => {
    const body = 'Attachments fail to open\nAttachments: screen.png';
    renderMessage({ body, attachments: [{ id: 'f-1', name: 'screen.png', url: null, mime: null, size: null }] });

    expect(await findWholeText(body)).toBeInTheDocument();
    expect(screen.getByTitle('screen.png')).toBeInTheDocument();
  });
});
