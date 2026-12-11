/**
 * The DEFAULT layout of `<ContactForm>` is the marketing contact form every public surface renders. These snapshots
 * were written from the form as it was before the `layout` prop existed, so a change to the app's `card` look that
 * leaks into the default (a class, a wrapper, the attach row) fails here. Both shapes the lib renders are pinned: the
 * full contact form and the ticket form's (contact fields hidden, a Subject field on top), each with and without the
 * attachments bar.
 */
import { render } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EndpointsRuntimeContext, type EndpointsRuntime } from '../../../contexts/endpoints-runtime-context';
import { ContactForm, type ContactFormProps } from '../contact-form';

/** The attachment bag reads its upload endpoint from the runtime; nothing here uploads. */
const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'flamingo',
} as ChatRuntime;

/** The built-in submit path reads the contact endpoint; nothing here submits. */
const ENDPOINTS: EndpointsRuntime = {
  announcementsUrl: '/api/announcements/active',
  accessCode: { validateUrl: '/api/validate-access-code', consumeUrl: '/api/consume-access-code' },
  contactUrl: '/api/contact',
};

function withRuntimes(node: ReactNode) {
  return (
    <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
      <ChatRuntimeContext.Provider value={RUNTIME}>{node}</ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>
  );
}

/** The ticket form's configuration (`HelpCenterCreateForm`), minus its submit wiring. */
const TICKET_SHAPE: ContactFormProps = {
  rescue: null,
  title: 'Open a new ticket',
  footerText: 'The support team typically responds within one business day.',
  hideFields: ['name', 'email', 'companySize', 'referralSource', 'helpCategory'],
  defaultValues: { name: 'Ada', email: 'ada@example.test', helpCategory: 'Support Request' },
  extraTopField: <input aria-label="Subject" />,
  submitLabel: 'Open ticket',
};

/** The rendered form (React Testing Library's fragment, which the snapshot serializer prints as markup). */
function markup(props: ContactFormProps): DocumentFragment {
  return render(withRuntimes(<ContactForm {...props} />)).asFragment();
}

describe('ContactForm default layout snapshot', () => {
  it('full contact form, attachments off', () => {
    expect(markup({})).toMatchSnapshot();
  });

  it('full contact form, attachments on', () => {
    expect(markup({ attachmentsEnabled: true })).toMatchSnapshot();
  });

  it('ticket form shape, attachments off', () => {
    expect(markup(TICKET_SHAPE)).toMatchSnapshot();
  });

  it('ticket form shape, attachments on', () => {
    expect(markup({ ...TICKET_SHAPE, attachmentsEnabled: true })).toMatchSnapshot();
  });
});
