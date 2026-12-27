/**
 * `<ContactForm layout="card">` is the app's form card (OpenFrame's Help Center, Support Tickets): a 6px-radius
 * bordered card on the base background, body-size labels, and an actions row whose outlined "Attach files" button
 * opens the same hidden file picker the default layout's `+` opens. The default layout keeps its `+` and its
 * "Attach files (optional)" caption (its markup is pinned in `contact-form-default-layout.test.tsx`).
 */
import { fireEvent, render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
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

/**
 * The classes of the form's outermost box, read from the rendered markup: the box is a role-less <div>, so no
 * `screen` query reaches it.
 */
function renderRootClasses(props: ContactFormProps): string[] {
  const { container } = render(withRuntimes(<ContactForm {...props} />));
  const rootClass = /^<div class="([^"]*)"/.exec(container.innerHTML)?.[1];
  if (rootClass === undefined) throw new Error('ContactForm did not render a classed <div> at its root');
  return rootClass.split(/\s+/);
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('ContactForm layout="card"', () => {
  it('draws the app form card: 6px radius on the base background', () => {
    const classes = renderRootClasses({ layout: 'card', attachmentsEnabled: true });
    expect(classes).toEqual(expect.arrayContaining(['rounded-md', 'border', 'border-ods-border', 'bg-ods-bg-base']));
    expect(classes).not.toContain('rounded-2xl');
  });

  it('labels its fields at body size (Label variant="large", text-h4)', () => {
    render(withRuntimes(<ContactForm layout="card" />));
    expect(screen.getByText('Your message')).toHaveClass('text-h4');
    expect(screen.getByText('Your name')).toHaveClass('text-h4');
  });

  it('opens the hidden file picker from its outlined "Attach files" button', () => {
    const click = vi.spyOn(HTMLInputElement.prototype, 'click').mockImplementation(() => {});
    render(withRuntimes(<ContactForm layout="card" attachmentsEnabled />));

    fireEvent.click(screen.getByRole('button', { name: 'Attach files' }));

    expect(click).toHaveBeenCalledTimes(1);
    const picker = click.mock.contexts[0];
    expect(picker).toHaveAttribute('type', 'file');
    expect(picker).toHaveAttribute('multiple');
    expect(picker).toHaveClass('hidden');
  });

  it('has neither the "+" nor the "Attach files (optional)" caption of the default layout', () => {
    render(withRuntimes(<ContactForm layout="card" attachmentsEnabled />));
    expect(screen.queryByText('Attach files (optional)')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Add attachments' })).toBeNull();
  });

  it('draws no "Attach files" button when attachments are off', () => {
    render(withRuntimes(<ContactForm layout="card" />));
    expect(screen.queryByRole('button', { name: 'Attach files' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Send message' })).toBeInTheDocument();
  });
});

describe('ContactForm default layout', () => {
  it('keeps the "+" (aria-label "Add attachments", 28px) and the "Attach files (optional)" caption', () => {
    render(withRuntimes(<ContactForm attachmentsEnabled />));
    expect(screen.getByText('Attach files (optional)')).toBeInTheDocument();
    const add = screen.getByRole('button', { name: 'Add attachments' });
    expect(add).toHaveClass('!h-7', '!w-7');
    expect(screen.queryByRole('button', { name: 'Attach files' })).toBeNull();
  });

  it('is a card on the card background, unless it stands inside another box', () => {
    const classes = renderRootClasses({});
    expect(classes).toEqual(expect.arrayContaining(['rounded-lg', 'border', 'border-ods-border', 'bg-ods-card']));
    expect(classes).not.toContain('bg-ods-bg-base');
    const inside = renderRootClasses({ noBorder: true, noPadding: true });
    expect(inside).not.toContain('border');
    expect(inside).not.toContain('bg-ods-card');
  });
});
