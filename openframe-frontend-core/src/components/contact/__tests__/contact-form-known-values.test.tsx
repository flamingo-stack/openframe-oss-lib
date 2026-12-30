/**
 * What the host knows of the visitor (`knownValues`): it fills the fields the visitor has not changed, wins over a draft
 * of an earlier visit, and is never itself saved as an unfinished form.
 */
import { act, fireEvent, render, screen } from '@testing-library/react';
import { renderToString } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { type EndpointsRuntime, EndpointsRuntimeContext } from '../../../contexts/endpoints-runtime-context';
import { FORM_RESCUE_DEBOUNCE_MS, RESCUE_FORMS } from '../../../utils/form-rescue';
import { ContactForm, type ContactFormProps } from '../contact-form';

const RUNTIME = {
  endpoints: { chatStreamUrl: '/chat', attachmentUploadUrl: '/upload-url' },
  navigation: { mode: 'host' },
  source: 'opensec',
} as ChatRuntime;
const ENDPOINTS = { contactUrl: '/api/contact', formDraftsUrl: '/api/contact/drafts' } as EndpointsRuntime;
const READER = { name: 'Ada Author', email: 'ada@example.test' };
const TOPIC = 'Change my account email';

const fetchMock = vi.fn((_input: RequestInfo | URL, _init?: RequestInit) =>
  Promise.resolve(new Response('{}', { status: 202 })),
);
beforeEach(() => {
  vi.useFakeTimers();
  window.localStorage.clear();
  fetchMock.mockClear();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const tree = (props: ContactFormProps) => (
  <EndpointsRuntimeContext.Provider value={ENDPOINTS}>
    <ChatRuntimeContext.Provider value={RUNTIME}>
      <ContactForm rescue={RESCUE_FORMS.contact} helpCategoryOptions={[TOPIC, 'Other']} {...props} />
    </ChatRuntimeContext.Provider>
  </EndpointsRuntimeContext.Provider>
);
const field = (name: RegExp) => screen.getByRole('textbox', { name });
const type = (name: RegExp, value: string) => fireEvent.change(field(name), { target: { value } });
const waitForSave = () => act(() => void vi.advanceTimersByTime(FORM_RESCUE_DEBOUNCE_MS));
const saved = () =>
  fetchMock.mock.calls.map(([, init]) => (JSON.parse(String(init?.body)) as { values: Record<string, string> }).values);

describe('ContactForm knownValues', () => {
  it('fills the fields once the host knows them, and saves no draft for a reader who only looked', () => {
    const { rerender } = render(tree({}));
    expect(field(/Your name/)).toHaveValue('');
    rerender(tree({ knownValues: READER }));
    expect(field(/Your name/)).toHaveValue(READER.name);
    expect(field(/Email/)).toHaveValue(READER.email);
    waitForSave();
    expect(fetchMock).not.toHaveBeenCalled();
    expect(window.localStorage).toHaveLength(0);
  });

  it('saves the draft, with who they are, once the reader writes', () => {
    render(tree({ knownValues: READER }));
    type(/Your message/, 'A story has a mistake in it.');
    waitForSave();
    expect(saved()).toEqual([expect.objectContaining(READER)]);
  });

  it('never replaces what the visitor changed on this visit, a field they emptied included', () => {
    const { rerender } = render(tree({}));
    type(/Your name/, 'Grace');
    type(/Email/, 'g');
    type(/Email/, '');
    rerender(tree({ knownValues: READER }));
    expect(field(/Your name/)).toHaveValue('Grace');
    expect(field(/Email/)).toHaveValue('');
  });

  it('wins over the draft of an earlier visit', () => {
    window.localStorage.setItem(
      `form-rescue:v1:${RESCUE_FORMS.contact.id}`,
      JSON.stringify({
        attemptId: '6f1c2a7e-3b9d-4e21-9a4f-0c8d5e7b1a22',
        values: { name: 'Somebody Else', email: 'else@example.test' },
        savedAt: Date.now(),
      }),
    );
    const { rerender } = render(tree({}));
    expect(field(/Email/)).toHaveValue('else@example.test');
    rerender(tree({ knownValues: READER }));
    expect(field(/Your name/)).toHaveValue(READER.name);
    expect(field(/Email/)).toHaveValue(READER.email);
  });

  it('never replaces what the visitor typed before the page was interactive', () => {
    const container = document.body.appendChild(document.createElement('div'));
    container.innerHTML = renderToString(tree({}));
    (field(/Your name/) as HTMLInputElement).value = 'Grace';
    const { rerender } = render(tree({}), { container, hydrate: true });
    rerender(tree({ knownValues: READER }));
    expect(field(/Your name/)).toHaveValue('Grace');
    expect(field(/Email/)).toHaveValue(READER.email);
  });

  it('keeps a filled topic when the list reports nothing picked, as it does before it has its options', () => {
    render(tree({ hideFields: ['companySize', 'referralSource'], knownValues: { helpCategory: TOPIC } }));
    const [topics, hiddenList] = screen.getAllByRole('combobox', { hidden: true });
    expect(hiddenList.tagName).toBe('SELECT');
    fireEvent.change(hiddenList, { target: { value: '' } });
    expect(topics).toHaveTextContent(TOPIC);
  });

  it('picks a known topic, whose own hint the message box then shows', () => {
    const props = { messageHints: { [TOPIC]: 'Which email should we use instead?' } };
    const { rerender } = render(tree(props));
    expect(screen.getByRole('combobox', { name: /Choose your main interest/ })).toBeInTheDocument();
    expect(field(/Your message/)).toHaveAttribute('placeholder', 'Tell us what you need');
    rerender(tree({ ...props, knownValues: { helpCategory: TOPIC } }));
    expect(screen.getByRole('combobox', { name: /Choose your main interest/ })).toHaveTextContent(TOPIC);
    expect(field(/Your message/)).toHaveAttribute('placeholder', 'Which email should we use instead?');
  });
});
