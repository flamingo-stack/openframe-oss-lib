/**
 * The contact form's three states: what is wrong, under each field and read out; the message that takes the form's
 * place once sent, in a card that keeps its height; and a failed send, which loses nothing and says why.
 */

import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { type EndpointsRuntime, EndpointsRuntimeContext } from '../../../contexts/endpoints-runtime-context';
import { ContactForm, type ContactFormProps } from '../contact-form';

const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'opensec',
} as ChatRuntime;
const ENDPOINTS = { contactUrl: '/api/contact' } as EndpointsRuntime;

const navigate = vi.hoisted(() => vi.fn());
vi.mock('../../chat/utils/execute-navigation', async original => ({
  ...(await original<Record<string, unknown>>()),
  executeNavigationImperative: navigate,
}));
const toast = vi.hoisted(() => vi.fn());
vi.mock('../../../hooks/use-toast', async original => ({
  ...(await original<Record<string, unknown>>()),
  useToast: () => ({ toast }),
}));

const fetchMock = vi.fn();
beforeEach(() => {
  fetchMock.mockReset();
  navigate.mockReset();
  toast.mockReset();
  fetchMock.mockImplementation(() => Promise.resolve(new Response('{}', { status: 200 })));
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

function setup(props: ContactFormProps = {}) {
  render(
    <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
      <ChatRuntimeContext.Provider value={RUNTIME}>
        <ContactForm {...props} />
      </ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>,
  );
}
const field = (name: RegExp) => screen.getByRole('textbox', { name });
const type = (name: RegExp, value: string) => fireEvent.change(field(name), { target: { value } });
const send = () => fireEvent.click(screen.getByRole('button', { name: 'Send message' }));
/** Everything but the interest, which a host prefills here (`prefilledReason`): Radix's list needs a real browser. */
function fill() {
  type(/Your name/, 'Ada Author');
  type(/Email/, 'ada@example.test');
  type(/Your message/, 'A story has a mistake in it.');
}

describe('ContactForm errors', () => {
  it('says what is missing under each required field of an untouched form, and sends nothing', async () => {
    setup();
    send();
    expect(await screen.findByText('Enter your name.')).toBeInTheDocument();
    expect(screen.getByText('Enter your email.')).toBeInTheDocument();
    expect(screen.getByText('Pick what your message is about.')).toBeInTheDocument();
    expect(screen.getByText('Write a few words so we know how to help.')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('moves the focus to the first field that is wrong, and ties each line to its field', async () => {
    setup();
    send();
    await waitFor(() => expect(field(/Your name/)).toHaveFocus());
    expect(field(/Your name/)).toHaveAccessibleDescription('Enter your name.');
    expect(field(/Your message/)).toHaveAccessibleDescription('Write a few words so we know how to help.');
    const interest = screen.getByRole('combobox', { name: /Choose your main interest/ });
    expect(interest).toHaveAccessibleDescription('Pick what your message is about.');
    expect(interest).toHaveAttribute('aria-invalid', 'true');
  });

  it('moves the focus to the interest when that is all that is missing', async () => {
    setup();
    fill();
    send();
    await waitFor(() => expect(screen.getByRole('combobox', { name: /Choose your main interest/ })).toHaveFocus());
  });

  it('asks for a full address when the email is not one, and clears the line once it is', async () => {
    setup({ prefilledReason: 'Other' });
    fill();
    type(/Email/, 'ada');
    send();
    expect(await screen.findByText('Enter a full email address.')).toBeInTheDocument();
    type(/Email/, 'ada@example.test');
    await waitFor(() => expect(screen.queryByText('Enter a full email address.')).not.toBeInTheDocument());
  });
});

describe('ContactForm once sent', () => {
  it("puts the message in the form's place, with the focus on it and the host's button under it", async () => {
    const onSubmitSuccess = vi.fn();
    setup({
      prefilledReason: 'Other',
      onSubmitSuccess,
      successAction: { label: 'Read the latest stories', href: '/stories' },
    });
    fill();
    send();
    const heading = await screen.findByRole('heading', { name: 'Thanks, we got your message.' });
    expect(heading).toHaveFocus();
    expect(screen.getByText('We usually answer within 24 hours on working days.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Read the latest stories' })).toHaveAttribute('href', '/stories');
    expect(onSubmitSuccess).toHaveBeenCalledTimes(1);
    const sent: unknown = JSON.parse(String((fetchMock.mock.calls[0] as [string, RequestInit])[1].body));
    expect(sent).toMatchObject({ name: 'Ada Author', email: 'ada@example.test', helpCategory: 'Other' });
  });

  it('keeps the form under the message, out of sight and out of reach, so the card is as tall as it was', async () => {
    setup({ prefilledReason: 'Other', title: '' });
    fill();
    send();
    await screen.findByRole('heading', { name: 'Thanks, we got your message.' });
    expect(document.body.innerHTML).toMatch(/invisible" inert=""><form/);
  });

  it('leaves the result to a host that sends the message itself', async () => {
    const onCustomSubmit = vi.fn(() => Promise.resolve());
    setup({ prefilledReason: 'Other', onCustomSubmit });
    fill();
    send();
    await waitFor(() => expect(onCustomSubmit).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(field(/Your name/)).toHaveValue(''));
    expect(screen.queryByRole('heading', { name: 'Thanks, we got your message.' })).not.toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});

describe('ContactForm once sent, as its host words it', () => {
  const DONE = { name: 'Message received' };

  it("says it in the host's words, in a toast too, and then opens the host's page", async () => {
    setup({
      prefilledReason: 'Other',
      submitSuccessLabel: DONE.name,
      successToastMessage: 'Taking you to our events.',
      successRedirectUrl: '/events',
    });
    fill();
    send();
    expect(await screen.findByRole('heading', DONE)).toHaveFocus();
    expect(toast).toHaveBeenCalledWith(
      expect.objectContaining({
        description: 'Thank you! Your message has been sent. Taking you to our events.',
        variant: 'success',
      }),
    );
    expect(navigate).not.toHaveBeenCalled();
    await waitFor(
      () => expect(navigate).toHaveBeenCalledWith(expect.objectContaining({ href: '/events', openIn: 'same-tab' })),
      { timeout: 3000 },
    );
    expect(navigate).toHaveBeenCalledTimes(1);
  });

  it('neither shows a toast nor leaves the page when the host asks for neither', async () => {
    setup({ prefilledReason: 'Other' });
    fill();
    send();
    await screen.findByRole('heading', { name: 'Thanks, we got your message.' });
    await new Promise(resolve => setTimeout(resolve, 1700));
    expect(toast).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('leaves both to a host that sends the message itself', async () => {
    const onCustomSubmit = vi.fn(() => Promise.resolve());
    setup({ prefilledReason: 'Other', onCustomSubmit, successToastMessage: 'Bye.', successRedirectUrl: '/events' });
    fill();
    send();
    await waitFor(() => expect(field(/Your name/)).toHaveValue(''));
    expect(onCustomSubmit).toHaveBeenCalledTimes(1);
    expect(toast).not.toHaveBeenCalled();
  });
});

describe('ContactForm hidden fields', () => {
  it('sends the default value of a field it does not show, and draws nothing for it', async () => {
    setup({
      hideFields: ['name', 'email', 'helpCategory'],
      defaultValues: { name: 'Ada Author', email: 'ada@example.test', helpCategory: 'Support Request' },
    });
    expect(document.body.innerHTML).not.toContain('name="name"');
    type(/Your message/, 'A story has a mistake in it.');
    send();
    await screen.findByRole('heading', { name: 'Thanks, we got your message.' });
    const sent: unknown = JSON.parse(String((fetchMock.mock.calls[0] as [string, RequestInit])[1].body));
    expect(sent).toMatchObject({ name: 'Ada Author', email: 'ada@example.test', helpCategory: 'Support Request' });
  });

  it('sends nothing when a hidden field has no valid default value', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    setup({ hideFields: ['email'], prefilledReason: 'Other' });
    type(/Your name/, 'Ada Author');
    type(/Your message/, 'A story has a mistake in it.');
    send();
    await waitFor(() => expect(warn).toHaveBeenCalledWith(expect.stringContaining('hidden fields'), ['email']));
    expect(fetchMock).not.toHaveBeenCalled();
    warn.mockRestore();
  });
});

describe('ContactForm when a send fails', () => {
  it("keeps what was typed and shows the server's reason, and a second try can succeed", async () => {
    fetchMock.mockImplementationOnce(() =>
      Promise.resolve(
        new Response(JSON.stringify({ error: 'Too many messages. Try again in a minute.' }), { status: 429 }),
      ),
    );
    setup({ prefilledReason: 'Other' });
    fill();
    send();
    const alert = screen.getByRole('alert');
    expect(await within(alert).findByText('Too many messages. Try again in a minute.')).toBeInTheDocument();
    expect(field(/Your message/)).toHaveValue('A story has a mistake in it.');
    expect(screen.getByRole('button', { name: 'Send message' })).toHaveFocus();
    send();
    expect(await screen.findByRole('heading', { name: 'Thanks, we got your message.' })).toBeInTheDocument();
  });

  it('says to check the connection when nothing answered', async () => {
    fetchMock.mockImplementationOnce(() => Promise.reject(new TypeError('Failed to fetch')));
    setup({ prefilledReason: 'Other' });
    fill();
    send();
    expect(
      await screen.findByText('We could not send your message. Check your connection and try again.'),
    ).toBeInTheDocument();
  });
});
