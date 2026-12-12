/**
 * `prefillDraft` from an open chat: a new chat, its composer holding the draft. A host may run its engine apart from
 * the panel (`ChatEngineProvider`) and publish the engine's state through a store from a layout effect, as OpenFrame's
 * dock does: the panel then sees the switch to the new chat one render after the prefill. The draft must still land in
 * the new chat's composer, not in the open chat's composer that the switch replaces.
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen } from '@testing-library/react';
import { createRef, useCallback, useLayoutEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

// Identity + every other authed fetch: a promise that never settles keeps the
// panel offline and free of state updates landing outside `act`.
vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(() => new Promise(() => {})),
}));

import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EmbeddableChat, type EmbeddableChatHandle } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
import type { DialogItem } from '../types/component.types';
import type { ChatContextPickerConfig } from '../types/context-item.types';
import type { UnifiedChatState } from '../types/unified-chat-state.types';

const runtime: ChatRuntime = {
  endpoints: {
    chatStreamUrl: '/api/docs/chat',
    commandsUrl: '/api/docs/commands',
    buildListUrl: () => null,
    attachmentUploadUrl: '/api/storage/generate-upload-url',
    attachmentViewUrlPrefix: '/api/storage/view/chat-attachments/',
    identityUrl: '/api/chat/identity',
  },
  navigation: { mode: 'host' },
};

const DIALOGS: DialogItem[] = [
  { id: 'd-1', title: 'Exchange migration', timestamp: new Date() },
  { id: 'd-2', title: 'Printer offline', timestamp: new Date() },
];

const MESSAGES: UnifiedChatState['messages'] = [
  {
    id: 'm-1',
    role: 'user',
    metadata: { createdAt: new Date('2026-01-01T00:00:00Z').toISOString() },
    parts: [{ type: 'text', text: 'hello there' }],
  },
];

const PICKER: ChatContextPickerConfig = {
  entityTypes: [{ type: 'DEVICE', label: 'Device', marker: 'device' }],
  renderItems: () => null,
};
const DEVICE = { type: 'DEVICE', id: 'machine-7', label: 'ELK-PROD-07' };
const DRAFT = { text: 'why is it slow?', mentions: [DEVICE] };

/** While set, the host's engine stays on its chat when the panel asks for a new one. */
const newChatRefused = { current: false };
/** The host's own way to open a chat, as a link or a notification would. */
const hostOpensChat = { current: (_id: string | null) => {} };

/** A host's engine with a chat open: `selectDialog` switches it, `clearMessages` empties it. */
function useEngine(): UnifiedChatState {
  const [activeDialogId, setActiveDialogId] = useState<string | null>('d-1');
  const [messages, setMessages] = useState(MESSAGES);
  const clearMessages = useCallback(() => setMessages([]), []);
  const selectDialog = useCallback((id: string | null) => {
    if (id !== null || !newChatRefused.current) setActiveDialogId(id);
  }, []);
  useLayoutEffect(() => {
    hostOpensChat.current = setActiveDialogId;
  }, []);
  return useMemo(() => {
    const noop = () => {};
    const asyncNoop = async () => {};
    return {
      messages,
      isLoading: false,
      streamingPhase: 'idle',
      sendMessage: asyncNoop,
      stopMessage: noop,
      clearMessages,
      discussRef: noop,
      displayRef: noop,
      currentProvider: 'anthropic',
      currentModelLabel: 'Claude Opus',
      currentContextWindowMaxTokens: 50000,
      currentInputTokens: 300,
      currentOutputTokens: 72,
      currentCacheHitRatePct: null,
      currentUsageBreakdown: null,
      dialogs: DIALOGS,
      activeDialogId,
      activeDialog: DIALOGS.find(d => d.id === activeDialogId) ?? null,
      selectDialog,
      startNewDialog: () => Promise.resolve(null),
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
      actions: {},
      dialogTokenUsage: null,
      connectionState: 'connected',
    };
  }, [activeDialogId, messages, clearMessages, selectDialog]);
}

type HostProps = { handle: React.Ref<EmbeddableChatHandle> };

/** The panel over the host's engine; `modes={{}}`, so the panel's Mingo mode is that engine and nothing else. */
function Panel({ engine, handle }: HostProps & { engine: UnifiedChatState }) {
  return (
    <ChatEngineProvider engine={engine}>
      <EmbeddableChat
        ref={handle}
        modes={{}}
        shell="inline"
        appearance="v2"
        closable={false}
        open
        onOpenChange={vi.fn()}
        rail="none"
        contextPicker={PICKER}
      />
    </ChatEngineProvider>
  );
}

/** The engine runs in the component that renders the panel: the switch reaches the panel in the prefill's render. */
function SameRenderHost({ handle }: HostProps) {
  return <Panel engine={useEngine()} handle={handle} />;
}

/** The engine runs in a sibling and reaches the panel through a store it publishes to from a layout effect. */
function LatePublishHost({ handle }: HostProps) {
  const [store] = useState(createEngineStore);
  return (
    <>
      <EngineRunner store={store} />
      <StoredEnginePanel store={store} handle={handle} />
    </>
  );
}

type EngineStore = ReturnType<typeof createEngineStore>;

function createEngineStore() {
  let engine: UnifiedChatState | null = null;
  const listeners = new Set<() => void>();
  return {
    publish(next: UnifiedChatState) {
      engine = next;
      for (const listener of listeners) listener();
    },
    get: () => engine,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
  };
}

function EngineRunner({ store }: { store: EngineStore }) {
  const engine = useEngine();
  useLayoutEffect(() => store.publish(engine), [store, engine]);
  return null;
}

function StoredEnginePanel({ store, handle }: HostProps & { store: EngineStore }) {
  const engine = useSyncExternalStore(store.subscribe, store.get);
  return engine ? <Panel engine={engine} handle={handle} /> : null;
}

function renderHost(Host: (props: HostProps) => React.ReactElement) {
  const handle = createRef<EmbeddableChatHandle>();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <ChatRuntimeContext.Provider value={runtime}>
        <Host handle={handle} />
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
  return handle;
}

const editor = () => screen.getByRole('textbox');
const chip = () => screen.queryByRole('group', { name: 'Context ELK-PROD-07' });

afterEach(() => {
  newChatRefused.current = false;
  vi.restoreAllMocks();
  document.body.innerHTML = '';
});

describe.each([
  ['in the render of the prefill', SameRenderHost],
  ['a render later, through a store', LatePublishHost],
])('EmbeddableChat prefillDraft from an open chat: the engine switches %s', (_when, Host) => {
  it('opens a new chat whose composer holds the chips and the text', () => {
    const handle = renderHost(Host);
    expect(screen.getByText('hello there')).toBeInTheDocument();

    act(() => handle.current?.prefillDraft(DRAFT));

    expect(screen.queryByText('hello there')).not.toBeInTheDocument();
    expect(chip()).toBeInTheDocument();
    expect(editor()).toHaveTextContent('why is it slow?');
  });

  it('does the same after the composer has already moved between chats', () => {
    const handle = renderHost(Host);
    act(() => hostOpensChat.current('d-2'));

    act(() => handle.current?.prefillDraft(DRAFT));

    expect(chip()).toBeInTheDocument();
    expect(editor()).toHaveTextContent('why is it slow?');
  });
});

describe('EmbeddableChat prefillDraft: a draft waiting for the new chat', () => {
  it("stays out of the open chat's composer while the host has not switched", () => {
    newChatRefused.current = true;
    const handle = renderHost(SameRenderHost);

    act(() => handle.current?.prefillDraft(DRAFT));

    expect(chip()).not.toBeInTheDocument();
    expect(editor()).not.toHaveTextContent('why is it slow?');
  });

  it('is dropped when the host opens another chat instead, not kept for a later new chat', () => {
    newChatRefused.current = true;
    const handle = renderHost(SameRenderHost);
    act(() => handle.current?.prefillDraft(DRAFT));

    act(() => hostOpensChat.current('d-2'));
    newChatRefused.current = false;
    act(() => handle.current?.startNewChat());

    expect(chip()).not.toBeInTheDocument();
    expect(editor()).not.toHaveTextContent('why is it slow?');
  });
});
