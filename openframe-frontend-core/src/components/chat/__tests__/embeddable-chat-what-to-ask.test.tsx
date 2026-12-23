/**
 * The commands the server pins beside the chat list ("What to ask?"): shown only when it pins one, under the name it
 * gives. A click starts it in a new chat - never the open conversation - as a chip does. A suggestion chip in an answer
 * sends its prompt through the panel. The ⋯ menu takes the host's extra items after the chat's own.
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

/** What the chat's command catalog lists (`commandsUrl`), per test. */
let catalog: unknown[] = [];
vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn((url: string) =>
    String(url).includes('/api/docs/commands')
      ? Promise.resolve(new Response(JSON.stringify({ commands: catalog })))
      : new Promise(() => {}),
  ),
}));

import type { ChatMessage } from '../../../chat-protocol/chat-message';
import type { PlaybookRequest } from '../../../chat-protocol/playbook';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EmbeddableChat } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
import type { UnifiedChatState } from '../types/unified-chat-state.types';

const runtime: ChatRuntime = {
  endpoints: {
    chatStreamUrl: '/api/docs/chat',
    // Absolute: this test's page has no origin to resolve a relative address against.
    commandsUrl: 'https://hub.test/api/docs/commands',
    buildListUrl: () => null,
    attachmentUploadUrl: '/api/storage/generate-upload-url',
    attachmentViewUrlPrefix: '/api/storage/view/chat-attachments/',
    identityUrl: '/api/chat/identity',
  },
  navigation: { mode: 'host' },
};

const ENTRY_LABEL = 'What can you do?';
/** What goes beside the label: the command the entry starts. */
const STARTS_COMMAND = { ref: '/what-can-you-do', start: 'chip' };
const COMMAND = {
  id: 'what-can-you-do',
  ref: '/what-can-you-do',
  pinned: true,
  label: ENTRY_LABEL,
  description: 'Every quick action.',
  actions: [],
};

const HELLO: ChatMessage = {
  id: 'm-1',
  role: 'user',
  metadata: { createdAt: new Date(0).toISOString() },
  parts: [{ type: 'text', text: 'hello' }],
};

/** The server's answer to the command, as a stored turn: a line and the chips. */
const ANSWER: ChatMessage = {
  id: 'm-2',
  role: 'assistant',
  metadata: { createdAt: new Date(1).toISOString() },
  parts: [
    { type: 'text', text: 'Here is what you can ask me.' },
    {
      type: 'data-suggestions',
      data: { groups: [{ label: 'Check', prompts: [{ label: 'Which devices went offline today?' }] }] },
    },
  ],
};

/** A host that owns the dialogs; a send from a new chat creates `d-new`. */
function Host({
  initialDialogId = null,
  onReset,
  onSend,
  onStart,
  onAdapterSend,
  locked = false,
  openChat = [HELLO],
  busy = false,
}: {
  initialDialogId?: string | null;
  onReset?: () => void;
  onSend?: (text: string, playbook?: PlaybookRequest) => void;
  /** A new chat was started with these words. */
  onStart?: (prompt: string, playbook?: PlaybookRequest) => void;
  /** The adapter's own `actions`: nothing in the panel may reach past the panel's send to them. */
  onAdapterSend?: (text: string) => void;
  /** The chat cannot take a message. */
  locked?: boolean;
  /** What the open chat `d-1` holds. */
  openChat?: ChatMessage[];
  /** A turn is running in the open chat. */
  busy?: boolean;
}) {
  const [activeDialogId, setActiveDialogId] = useState<string | null>(initialDialogId);
  const [sent, setSent] = useState<ChatMessage[]>([]);
  const noop = () => {};
  const adapterSend = (text: string) => {
    onAdapterSend?.(text);
  };
  const asyncNoop = async () => {};
  const state: UnifiedChatState = {
    messages: activeDialogId === 'd-1' ? openChat : activeDialogId === 'd-new' ? sent : [],
    isLoading: busy && activeDialogId === 'd-1',
    streamingPhase: 'idle',
    sendMessage: (text, options) => {
      onSend?.(text, ...(options?.playbook ? [options.playbook] : []));
      setSent([{ id: 'sent', role: 'user', parts: [{ type: 'text', text: text }] }]);
      setActiveDialogId(current => current ?? 'd-new');
      return Promise.resolve();
    },
    stopMessage: noop,
    clearMessages: noop,
    discussRef: noop,
    displayRef: noop,
    currentProvider: 'anthropic',
    currentModelLabel: 'Claude',
    currentContextWindowMaxTokens: null,
    currentInputTokens: null,
    currentOutputTokens: null,
    currentCacheHitRatePct: null,
    currentUsageBreakdown: null,
    dialogs: [{ id: 'd-1', title: 'First' }, ...(activeDialogId === 'd-new' ? [{ id: 'd-new', title: 'Sent' }] : [])],
    activeDialogId,
    selectDialog: setActiveDialogId,
    startNewDialog: ({ prompt = '', playbook } = {}) => {
      onStart?.(prompt, playbook);
      setSent([{ id: 'sent', role: 'user', parts: [{ type: 'text', text: prompt }] }]);
      setActiveDialogId('d-new');
      return Promise.resolve('d-new');
    },
    deleteDialog: asyncNoop,
    renameDialog: asyncNoop,
    archiveDialog: asyncNoop,
    isDialogsLoading: false,
    dialogsError: false,
    reloadDialogs: noop,
    isMessagesLoading: false,
    hasMoreDialogs: false,
    loadMoreDialogs: asyncNoop,
    hasMoreMessages: false,
    loadMoreMessages: asyncNoop,
    // What every real adapter hands the thread: a send that knows nothing of the panel's lock.
    actions: {
      selectAsk: adapterSend,
      pickSuggestion: adapterSend,
    },
    dialogTokenUsage: null,
    connectionState: 'connected',
    dialogCapabilities: {
      canRename: true,
      fetchArchivedDialogs: () => Promise.resolve({ dialogs: [], nextCursor: null }),
    },
  };
  return (
    <ChatEngineProvider engine={state}>
      <EmbeddableChat
        shell="inline"
        defaultOpen
        showInternalTrigger={false}

        composerLock={locked ? { placeholder: 'Out of balance' } : null}
        chatMenuExtraItems={onReset ? [{ id: 'reset', label: 'Reset Onboarding', onClick: onReset }] : undefined}
      />
    </ChatEngineProvider>
  );
}

function renderHost(props: Parameters<typeof Host>[0] = {}, chatRuntime: ChatRuntime = runtime) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <ChatRuntimeContext.Provider value={chatRuntime}>
        <Host {...props} />
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
}

const entry = () => screen.findByRole('button', { name: COMMAND.label });

describe('EmbeddableChat - What to ask', () => {
  // Wide enough for the list beside the chat (jsdom measures 0 otherwise).
  beforeEach(() => {
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(1400);
    catalog = [COMMAND];
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('opens a new chat and sends the command there, not in the open conversation', async () => {
    const onStart = vi.fn();
    renderHost({ initialDialogId: 'd-1', onStart });

    fireEvent.click(await entry());

    await waitFor(() => expect(onStart).toHaveBeenCalledWith(ENTRY_LABEL, STARTS_COMMAND));
    expect(onStart).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('hello')).not.toBeInTheDocument();
  });

  it('shows no entry for a command the server does not pin', async () => {
    catalog = [{ ...COMMAND, pinned: undefined }];
    renderHost({ initialDialogId: 'd-1' });

    await screen.findByRole('button', { name: 'Chat Archive' });
    await waitFor(() => expect(screen.queryByRole('button', { name: COMMAND.label })).not.toBeInTheDocument());
  });

  it('sends the command from a new chat while a turn runs in the open one', async () => {
    const onStart = vi.fn();
    renderHost({ initialDialogId: 'd-1', busy: true, onStart });

    fireEvent.click(await entry());

    await waitFor(() => expect(onStart).toHaveBeenCalledWith(ENTRY_LABEL, STARTS_COMMAND));
  });

  it('opens a new chat from the archive list, not into the chat open before it', async () => {
    const onStart = vi.fn();
    renderHost({ initialDialogId: 'd-1', onStart });

    fireEvent.click(screen.getByRole('button', { name: 'Chat Archive' }));
    await screen.findAllByText(/archived/i);
    fireEvent.click(await entry());

    await waitFor(() => expect(onStart).toHaveBeenCalledWith(ENTRY_LABEL, STARTS_COMMAND));
    expect(screen.queryByText('hello')).not.toBeInTheDocument();
  });

  it('sends a picked chip of the answer through the panel, not past it to the adapter', async () => {
    const onSend = vi.fn();
    const onAdapterSend = vi.fn();
    renderHost({ initialDialogId: 'd-1', openChat: [HELLO, ANSWER], onSend, onAdapterSend });

    fireEvent.click(await screen.findByRole('button', { name: 'Which devices went offline today?' }));

    expect(onSend).toHaveBeenCalledWith('Which devices went offline today?');
    expect(onAdapterSend).not.toHaveBeenCalled();
  });

  it('does not send a picked chip while the chat cannot take a message', async () => {
    const onSend = vi.fn();
    renderHost({ initialDialogId: 'd-1', openChat: [HELLO, ANSWER], onSend, locked: true });

    fireEvent.click(await screen.findByRole('button', { name: 'Which devices went offline today?' }));

    expect(onSend).not.toHaveBeenCalled();
  });

  it("lists the host's extra items after the chat's own in the ⋯ menu", () => {
    const onReset = vi.fn();
    renderHost({ initialDialogId: 'd-1', onReset });

    fireEvent.pointerDown(screen.getByRole('button', { name: 'Chat actions' }), { button: 0, pointerType: 'mouse' });
    const items = screen.getAllByRole('menuitem').map(item => item.textContent);
    expect(items[items.length - 1]).toBe('Reset Onboarding');
    expect(items).toContain('Rename Chat');
    fireEvent.click(screen.getByRole('menuitem', { name: 'Reset Onboarding' }));
    expect(onReset).toHaveBeenCalledTimes(1);
  });
});
