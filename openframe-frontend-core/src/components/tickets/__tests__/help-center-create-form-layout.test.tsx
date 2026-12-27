/**
 * `<HelpCenterCreateForm layout>` forwards the look to `<ContactForm layout>` and draws its own Subject field to
 * match: body-size label (Label variant="large", text-h4) in the app's `card`, the contact form's small label in
 * `default`.
 */
import { render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EndpointsRuntimeContext, type EndpointsRuntime } from '../../../contexts/endpoints-runtime-context';
import { HelpCenterCreateForm } from '../help-center-create-form';
import type { UseTicketActionsReturn } from '../hooks/use-ticket-actions';

/** The attachment bag reads its upload endpoint from the runtime; nothing here uploads. */
const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'flamingo',
} as ChatRuntime;

/** `ContactForm`'s built-in submit path reads the contact endpoint; the ticket form never uses it. */
const ENDPOINTS: EndpointsRuntime = {
  announcementsUrl: '/api/announcements/active',
  accessCode: { validateUrl: '/api/validate-access-code', consumeUrl: '/api/consume-access-code' },
  contactUrl: '/api/contact',
};

/** Nothing here submits. */
const ACTIONS: UseTicketActionsReturn = {
  submitTicket: vi.fn(() => Promise.resolve(true)),
  sendMessage: vi.fn(() => Promise.resolve(true)),
  closeTicket: vi.fn(() => Promise.resolve({ closed: true, noteSent: true })),
  reopenTicket: vi.fn(() => Promise.resolve(true)),
  isSubmittingForm: false,
  isRowBusy: () => false,
  replyErrorFor: () => null,
  clearReplyError: vi.fn(),
};

function withRuntimes(node: ReactNode) {
  return (
    <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
      <ChatRuntimeContext.Provider value={RUNTIME}>{node}</ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>
  );
}

describe('HelpCenterCreateForm layout', () => {
  it('card: the Subject label is body size (text-h4), like the message label, and the actions row attaches files', () => {
    render(
      withRuntimes(
        <HelpCenterCreateForm layout="card" actions={ACTIONS} sessionName="Ada" sessionEmail="ada@example.test" />,
      ),
    );
    expect(screen.getByText('Subject')).toHaveClass('text-h4');
    expect(screen.getByText('Your Message')).toHaveClass('text-h4');
    expect(screen.getByRole('button', { name: 'Attach files' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open ticket' })).toBeInTheDocument();
  });

  it('default: the Subject label keeps the small size (text-h6) and the form keeps its "+"', () => {
    render(withRuntimes(<HelpCenterCreateForm actions={ACTIONS} sessionName="Ada" sessionEmail="ada@example.test" />));
    expect(screen.getByText('Subject')).toHaveClass('text-h6');
    expect(screen.getByText('Subject')).not.toHaveClass('text-h4');
    expect(screen.getByRole('button', { name: 'Add attachments' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Attach files' })).toBeNull();
  });

  it('the loading form wears the same layout', () => {
    render(withRuntimes(<HelpCenterCreateForm loading layout="card" />));
    expect(screen.getByText('Subject')).toHaveClass('text-h4');
  });
});
