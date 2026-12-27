/**
 * `<HelpCenterCreateForm>` draws the look its list states (`HelpCenterFormLayoutContext`) through `<ContactForm layout>`, and draws its own Subject field to
 * match: a body-size label (text-h4), as every field of the form has.
 */
import { render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EndpointsRuntimeContext, type EndpointsRuntime } from '../../../contexts/endpoints-runtime-context';
import { HelpCenterCreateForm } from '../help-center-create-form';
import { HelpCenterFormLayoutContext } from '../help-center-form-layout-context';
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
        <HelpCenterFormLayoutContext.Provider value="card">
          <HelpCenterCreateForm actions={ACTIONS} sessionName="Ada" sessionEmail="ada@example.test" />
        </HelpCenterFormLayoutContext.Provider>,
      ),
    );
    expect(screen.getByText('Subject')).toHaveClass('text-h4');
    expect(screen.getByText('Your message')).toHaveClass('text-h4');
    expect(screen.getByRole('button', { name: 'Attach files' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open ticket' })).toBeInTheDocument();
  });

  it("default: the Subject label is the size of the form's own labels, and attaching files keeps its + button", () => {
    render(withRuntimes(<HelpCenterCreateForm actions={ACTIONS} sessionName="Ada" sessionEmail="ada@example.test" />));
    expect(screen.getByText('Subject')).toHaveClass('text-h4');
    expect(screen.getByText('Your message')).toHaveClass('text-h4');
    expect(screen.getByRole('button', { name: 'Add attachments' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Attach files' })).toBeNull();
  });

  it('the loading form wears the same layout', () => {
    render(
      withRuntimes(
        <HelpCenterFormLayoutContext.Provider value="card">
          <HelpCenterCreateForm loading />
        </HelpCenterFormLayoutContext.Provider>,
      ),
    );
    expect(screen.getByText('Subject')).toHaveClass('text-h4');
  });
});
