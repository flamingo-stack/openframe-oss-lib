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
  render(
    <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <ContactForm {...props} />
      </ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>,
  );
}

const messageBox = () => screen.getByRole('textbox', { name: /Your Message/ });

describe('ContactForm wording', () => {
  it('keeps its own hint and draws no extra line when the host states neither', () => {
    setup();
    expect(messageBox()).toHaveAttribute('placeholder', expect.stringContaining('open-source alternatives'));
    // The footer text is the form's one paragraph.
    expect(screen.getAllByRole('paragraph')).toHaveLength(1);
  });

  it('shows the host’s hint in the empty message box', () => {
    setup({ messagePlaceholder: 'Tell us what you need' });
    expect(messageBox()).toHaveAttribute('placeholder', 'Tell us what you need');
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
    expect(link.compareDocumentPosition(screen.getByRole('button', { name: 'Send Message' }))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
  });
});
