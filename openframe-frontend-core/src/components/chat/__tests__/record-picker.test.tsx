/**
 * The record a playbook asks for is picked in the composer's own `@` list after its command, and in the field every
 * OpenFrame form uses in its form. Both read the same lists: the host's for OpenFrame's records, the hub's for its own.
 */

import { act, createEvent, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createRef, type ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';

vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(),
}));

import { ChatRuntimeContext, type ChatRuntime } from '../../../contexts/chat-runtime-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';
import { ChatInput } from '../chat-input';
import { ContextItemsList } from '../context-items-list';
import { PlaybookInputsCard, type PlaybookInputsCardProps } from '../playbook-inputs-card';
import { RecordPickerHostContext } from '../record-picker';
import type { ChatInputRef, SlashCommandSummary } from '../types/component.types';
import type { ChatContextPickerConfig, ContextItemsRenderArgs } from '../types/context-item.types';
import { typeDraft } from './type-draft';

const RELEASES = [
  { value: 'v1.9.0', label: 'Version 1.9' },
  { value: 'v1.8.0', label: 'Version 1.8' },
];

const runtime = { endpoints: { commandsUrl: 'https://hub.test/api/chat/commands' } } as ChatRuntime;

/** The host's `@` picker, with two devices whatever is searched. */
function hostPicker() {
  const searched = vi.fn();
  const renderItems = ({ type, query, ...args }: ContextItemsRenderArgs) => {
    searched(type, query);
    return (
      <ContextItemsList
        {...args}
        items={[
          { type, id: 'd1', label: 'ACME-LT-042' },
          { type, id: 'd2', label: 'ACME-LT-043' },
        ]}
      />
    );
  };
  const config: ChatContextPickerConfig = {
    entityTypes: [{ type: 'DEVICE', label: 'Device', marker: 'device' }],
    renderItems,
  };
  return { config, searched };
}

function Hosts({ picker, children }: { picker?: ChatContextPickerConfig; children: ReactNode }) {
  return (
    <ChatRuntimeContext.Provider value={runtime}>
      <RecordPickerHostContext.Provider value={picker ?? null}>{children}</RecordPickerHostContext.Provider>
    </ChatRuntimeContext.Provider>
  );
}

const command = (over: Partial<SlashCommandSummary>): SlashCommandSummary => ({
  id: 'release-email',
  label: 'Release email',
  description: 'Write the email',
  actions: [],
  ...over,
});

function composer(row: SlashCommandSummary, draft: string, picker?: ChatContextPickerConfig) {
  vi.mocked(embedAuthedFetch).mockImplementation(() =>
    Promise.resolve(new Response(JSON.stringify({ records: RELEASES }), { status: 200 })),
  );
  const onSend = vi.fn();
  const ref = createRef<ChatInputRef>();
  const slashCommands = { fetchCommands: () => Promise.resolve([row]) };
  const { container } = render(
    <Hosts picker={picker}>
      <ChatInput ref={ref} onSend={onSend} slashCommands={slashCommands} />
    </Hosts>,
  );
  const editor = within(container).getByLabelText('Enter your Request...');
  typeDraft(editor, draft);
  return { ref, onSend, editor };
}

const search = () => screen.findByPlaceholderText(/search/i);

/**
 * A mouse click on a button as WebKit runs it (Safari, the macOS desktop app). A press the page does not cancel focuses
 * no button: the focus leaves `focused` for nothing, and React has re-rendered before the button comes up, so the click
 * reaches the button only if it is still on the page.
 */
function clickButtonInWebKit(button: HTMLElement, focused: HTMLElement) {
  const press = createEvent.mouseDown(button);
  fireEvent(button, press);
  if (!press.defaultPrevented) act(() => focused.blur());
  if (button.isConnected) fireEvent.click(button);
}

describe('the record after a command', () => {
  it("lists the hub's records, and Enter in the search takes the first", async () => {
    const { ref, onSend } = composer(
      command({ recordType: 'release', recordSource: 'product-releases' }),
      '/release-email 1.9',
    );
    const field = await search();
    expect(field).toHaveValue('1.9');
    expect(await screen.findByRole('option', { name: 'Version 1.9' })).toBeInTheDocument();
    expect(String(vi.mocked(embedAuthedFetch).mock.calls[0][0])).toContain('/api/chat/commands/records');
    fireEvent.keyDown(field, { key: 'Enter' });
    expect(ref.current?.getValue()).toBe('/release-email v1.9.0');
    expect(onSend).not.toHaveBeenCalled();
    expect(screen.queryByRole('option')).toBeNull();
  });

  it('takes no row of the words before: Enter waits for the list it asked for', async () => {
    const { ref } = composer(command({ recordType: 'release', recordSource: 'product-releases' }), '/release-email ');
    const field = await search();
    await screen.findByRole('option', { name: 'Version 1.9' });
    vi.mocked(embedAuthedFetch).mockImplementation(() => new Promise(() => {}));
    fireEvent.change(field, { target: { value: 'v1.8' } });
    await act(() => new Promise(resolve => setTimeout(resolve, 600)));
    fireEvent.keyDown(field, { key: 'Enter' });
    expect(ref.current?.getValue()).toBe('/release-email ');
  });

  it("lists OpenFrame's records with the host's own list, and asks the hub for none", async () => {
    vi.mocked(embedAuthedFetch).mockClear();
    const { config, searched } = hostPicker();
    const { ref } = composer(command({ id: 'disk-cleanup', recordSource: 'device' }), '/disk-cleanup acme', config);
    fireEvent.click(await screen.findByRole('option', { name: 'ACME-LT-043' }));
    expect(searched).toHaveBeenCalledWith('DEVICE', 'acme');
    expect(ref.current?.getValue()).toBe('/disk-cleanup [ACME-LT-043](record://device/d2)');
    expect(embedAuthedFetch).not.toHaveBeenCalled();
  });

  it('takes a row clicked with the mouse in WebKit, where a press focuses no button', async () => {
    const { ref } = composer(command({ recordType: 'release', recordSource: 'product-releases' }), '/release-email ');
    const field = await search();
    const row = await screen.findByRole('option', { name: 'Version 1.8' });
    await waitFor(() => expect(field).toHaveFocus());
    clickButtonInWebKit(row, field);
    expect(ref.current?.getValue()).toBe('/release-email v1.8.0');
  });

  it('closes on Esc and keeps what was typed as plain words', async () => {
    const { ref } = composer(command({ recordSource: 'product-releases' }), '/release-email v2');
    const field = await search();
    fireEvent.change(field, { target: { value: 'v2 beta' } });
    fireEvent.keyDown(field, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByPlaceholderText(/search/i)).toBeNull());
    expect(ref.current?.getValue()).toBe('/release-email v2 beta');
  });

  it('stays closed over a command the host wrote whole, until the person types', async () => {
    const { ref, editor } = composer(command({ recordType: 'release', recordSource: 'product-releases' }), 'hello');
    act(() => ref.current?.setValue('/release-email v1.9.0'));
    await act(() => new Promise(resolve => setTimeout(resolve, 50)));
    // Leaving and coming back is no edit.
    act(() => editor.blur());
    act(() => ref.current?.focus());
    await act(() => new Promise(resolve => setTimeout(resolve, 50)));
    expect(screen.queryByPlaceholderText(/search/i)).toBeNull();
    // Typing opens it, also when it ends in the same words.
    typeDraft(editor, '/release-email v1.9.0');
    expect(await search()).toHaveValue('v1.9.0');
  });

  it('asks for the record after a command the host wrote for the person to go on with', async () => {
    const { ref } = composer(command({ recordType: 'release', recordSource: 'product-releases' }), 'hello');
    act(() => ref.current?.setValueAndCursor('/release-email ', '/release-email '.length));
    expect(await search()).toHaveValue('');
  });

  it('opens nothing for a command that takes no record, or whose records this chat cannot list', async () => {
    composer(command({}), '/release-email v2');
    composer(command({ id: 'disk-cleanup', recordSource: 'device' }), '/disk-cleanup acme');
    await act(() => new Promise(resolve => setTimeout(resolve, 50)));
    expect(screen.queryByPlaceholderText(/search/i)).toBeNull();
  });
});

describe("a record in a playbook's form", () => {
  const form = (many: boolean) => ({
    ref: '/disk-cleanup',
    title: 'Disk cleanup',
    fields: [
      { name: 'devices', question: 'Which device?', kind: 'record' as const, source: 'device', many, required: true },
    ],
  });
  const field = () => screen.getByPlaceholderText(/Choose|Add More/);
  const row = (name: string) => screen.findByText(name);
  const open = () => fireEvent.click(field());

  it("lists the host's records in the form's own field, and sends the one picked", async () => {
    const onStart = vi.fn<NonNullable<PlaybookInputsCardProps['onStart']>>();
    const { config, searched } = hostPicker();
    render(
      <Hosts picker={config}>
        <PlaybookInputsCard data={form(false)} onStart={onStart} />
      </Hosts>,
    );
    expect(screen.getByText('Which device?')).toBeInTheDocument();
    open();
    fireEvent.click(await row('ACME-LT-042'));
    expect(field()).toHaveValue('ACME-LT-042');
    expect(screen.queryByText('ACME-LT-043')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Start' }));
    expect(onStart.mock.calls[0][1].inputs).toEqual({ devices: '[ACME-LT-042](record://device/d1)' });
    expect(searched).toHaveBeenCalledWith('DEVICE', '');
  });

  it('searches the host for what is typed, once it stops', async () => {
    const { config, searched } = hostPicker();
    render(
      <Hosts picker={config}>
        <PlaybookInputsCard data={form(false)} onStart={vi.fn()} />
      </Hosts>,
    );
    open();
    fireEvent.change(field(), { target: { value: 'ac' } });
    fireEvent.change(field(), { target: { value: 'acme' } });
    await waitFor(() => expect(searched).toHaveBeenCalledWith('DEVICE', 'acme'));
    expect(searched).not.toHaveBeenCalledWith('DEVICE', 'ac');
  });

  it('takes several, each shown on its own', async () => {
    const onStart = vi.fn<NonNullable<PlaybookInputsCardProps['onStart']>>();
    render(
      <Hosts picker={hostPicker().config}>
        <PlaybookInputsCard data={form(true)} onStart={onStart} />
      </Hosts>,
    );
    open();
    fireEvent.click(await row('ACME-LT-042'));
    fireEvent.click(await row('ACME-LT-043'));
    fireEvent.click(screen.getByRole('button', { name: 'Start' }));
    expect(onStart.mock.calls[0][1].inputs).toEqual({
      devices: '[ACME-LT-042](record://device/d1), [ACME-LT-043](record://device/d2)',
    });
  });

  it("lists the hub's own records the same way", async () => {
    vi.mocked(embedAuthedFetch).mockImplementation(() =>
      Promise.resolve(new Response(JSON.stringify({ records: RELEASES }), { status: 200 })),
    );
    const data = {
      ref: '/release-email',
      title: 'Release email',
      fields: [
        {
          name: 'record',
          question: 'Which release?',
          kind: 'record' as const,
          source: 'product-releases',
          required: true,
        },
      ],
    };
    render(
      <Hosts>
        <PlaybookInputsCard data={data} onStart={vi.fn()} />
      </Hosts>,
    );
    open();
    fireEvent.click(await row('Version 1.8'));
    expect(field()).toHaveValue('Version 1.8');
  });

  it('says when the list could not be read', async () => {
    const quiet = vi.spyOn(console, 'error').mockImplementation(() => {});
    const Broken = (): never => {
      throw new Error('down');
    };
    const renderItems = () => <Broken />;
    render(
      <Hosts picker={{ entityTypes: [], renderItems }}>
        <PlaybookInputsCard data={form(false)} onStart={vi.fn()} />
      </Hosts>,
    );
    expect(await screen.findByText(/could not be read/)).toBeInTheDocument();
    quiet.mockRestore();
  });

  it('asks for the name where this chat cannot list the records', () => {
    render(
      <Hosts>
        <PlaybookInputsCard data={form(false)} onStart={vi.fn()} />
      </Hosts>,
    );
    expect(screen.getByRole('textbox')).toBeInTheDocument();
  });
});

describe("a command's own form around the record", () => {
  const guides = command({
    id: 'getting-started',
    recordType: 'guide',
    recordSource: 'onboarding-guides',
    actions: [
      { id: 'find', label: 'Find' },
      { id: 'display', label: 'Show one' },
    ],
  });
  const asked = () => new URL(String(vi.mocked(embedAuthedFetch).mock.lastCall?.[0])).searchParams.get('q');

  it.each([
    ['/getting-started display ""', '/getting-started display "v1.9.0"'],
    ['/getting-started ""', '/getting-started "v1.9.0"'],
  ])('%s lists every record, and the one picked is written in the same form', async (draft, sent) => {
    const { ref } = composer(guides, draft);
    expect(await search()).toHaveValue('');
    const first = await screen.findByRole('option', { name: 'Version 1.9' });
    expect(asked()).toBeNull();
    fireEvent.click(first);
    expect(ref.current?.getValue()).toBe(sent);
    expect(screen.queryByRole('option')).toBeNull();
  });

  it('searches for the words inside the quotes', async () => {
    composer(guides, '/getting-started display "devices list"');
    expect(await search()).toHaveValue('devices list');
    await screen.findByRole('option', { name: 'Version 1.9' });
    expect(asked()).toBe('devices list');
  });

  it('takes "display" as a word where the command shows no record', async () => {
    composer(command({ id: 'blogs', recordSource: 'blog-posts' }), '/blogs display "x"');
    expect(await search()).toHaveValue('display "x"');
  });
});

describe('a long list of records', () => {
  it('reads the next page at its end, lists each record once, and stops at the last page', async () => {
    const { ref } = composer(command({ recordSource: 'product-releases' }), '');
    const page = (from: number, hasMore: boolean) => ({
      records: [0, 1, 2].map(i => ({ value: `v${from + i}`, label: `Version ${from + i}` })),
      hasMore,
    });
    const read: string[] = [];
    vi.mocked(embedAuthedFetch).mockImplementation(url => {
      const wanted = new URL(String(url)).searchParams.get('page') ?? '1';
      read.push(wanted);
      return Promise.resolve(new Response(JSON.stringify(wanted === '1' ? page(1, true) : page(3, false))));
    });
    act(() => ref.current?.setValueAndCursor('/release-email ', '/release-email '.length));
    await screen.findByRole('option', { name: 'Version 3' });
    fireEvent.scroll(screen.getByRole('listbox', { name: 'Items' }));
    await screen.findByRole('option', { name: 'Version 5' });
    expect(screen.getAllByRole('option').map(row => row.textContent)).toEqual([1, 2, 3, 4, 5].map(n => `Version ${n}`));
    fireEvent.scroll(screen.getByRole('listbox', { name: 'Items' }));
    expect(read).toEqual(['1', '2']);
  });
});
