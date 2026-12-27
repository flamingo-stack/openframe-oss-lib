/**
 * What a host words itself on the contact form: the empty message box's hint and a line above the submit button. A
 * host that states neither gets the form as it was.
 */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { type EndpointsRuntime, EndpointsRuntimeContext } from '../../../contexts/endpoints-runtime-context';
import { ContactForm, type ContactFormProps } from '../contact-form';

const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'opensec',
} as ChatRuntime;
const ENDPOINTS = { contactUrl: '/api/contact' } as EndpointsRuntime;

function setup(props: ContactFormProps = {}) {
  return render(
    <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <ContactForm {...props} />
      </ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>,
  );
}

const messageBox = () => screen.getByRole('textbox', { name: /Your message/ });

describe('ContactForm wording', () => {
  it('has a title and a line beside the button of its own, and neither when the host says so', () => {
    const { unmount } = setup();
    expect(screen.getByRole('heading', { name: 'Hit Us Up' })).toBeInTheDocument();
    expect(screen.getByText(/We typically respond within 24 hours/)).toBeInTheDocument();
    unmount();
    setup({ title: '', footerText: '' });
    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
    expect(screen.queryByText(/We typically respond within 24 hours/)).not.toBeInTheDocument();
  });

  it('keeps its own hint when the host states none', () => {
    setup();
    expect(messageBox()).toHaveAttribute('placeholder', 'Tell us what you need');
  });

  it('shows the host’s hint in the empty message box', () => {
    setup({ messagePlaceholder: 'Describe the problem' });
    expect(messageBox()).toHaveAttribute('placeholder', 'Describe the problem');
  });

  it('puts the host’s line, links included, between the message box and the button', () => {
    setup({
      submitNote: (
        <>
          Leave out passwords. <a href="/security-policy">Security policy</a>
        </>
      ),
    });
    const link = screen.getByRole('link', { name: 'Security policy' });
    expect(link).toHaveAttribute('href', '/security-policy');
    expect(messageBox().compareDocumentPosition(link)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    expect(link.compareDocumentPosition(screen.getByRole('button', { name: 'Send message' }))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
  });
});
