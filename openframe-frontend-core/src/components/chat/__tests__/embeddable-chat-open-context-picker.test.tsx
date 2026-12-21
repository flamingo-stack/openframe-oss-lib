/**
 * `EmbeddableChatHandle.openContextPicker`: a host's own entry to the composer's
 * context picker ("+ Add context" in its context strip) opens it as the `+` does,
 * and does nothing where the chat has no picker. A `+` menu a tap opened (focus stays in the message box) closes on
 * an Esc there, and a sent message closes an open menu (CU-17tkuw6ftcg).
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';

vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(() => new Promise(() => {})),
}));

import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EmbeddableChat, type EmbeddableChatHandle } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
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

const PICKER: ChatContextPickerConfig = {
  entityTypes: [{ type: 'DEVICE', label: 'Device', marker: 'device' }],
  renderItems: () => null,
};

function newChatState(): UnifiedChatState {
  const noop = () => {};
  const asyncNoop = async () => {};
  return {
    messages: [],
    isLoading: false,
    streamingPhase: 'idle',
    sendMessage: asyncNoop,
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
    dialogs: [],
    activeDialogId: null,
    selectDialog: noop,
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
}

/** An agent's chat (a host engine), unless `hubChat`: the hub's own, which sends no context items. */
function renderChat(contextPicker: ChatContextPickerConfig | undefined, { hubChat = false } = {}) {
  const handle = createRef<EmbeddableChatHandle>();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const chat = (
    <EmbeddableChat
      ref={handle}
      shell="inline"
      closable={false}
      open
      onOpenChange={vi.fn()}
      showInternalTrigger={false}
      contextPicker={contextPicker}
      rail="none"
    />
  );
  render(
    <QueryClientProvider client={client}>
      <ChatRuntimeContext.Provider value={runtime}>
        {hubChat ? chat : <ChatEngineProvider engine={newChatState()}>{chat}</ChatEngineProvider>}
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
  return handle;
}

describe('EmbeddableChatHandle.openContextPicker', () => {
  it('opens the context picker, as the composer + does', () => {
    const handle = renderChat(PICKER);
    expect(screen.queryByRole('dialog', { name: 'Add context' })).not.toBeInTheDocument();

    act(() => handle.current?.openContextPicker());

    expect(screen.getByRole('dialog', { name: 'Add context' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Add context' })).toHaveAttribute('aria-expanded', 'true');
  });

  it('does nothing in a chat without a picker', () => {
    const handle = renderChat(undefined);

    act(() => handle.current?.openContextPicker());

    expect(screen.queryByRole('dialog', { name: 'Add context' })).not.toBeInTheDocument();
  });

  it("offers no picker on the hub's chat, which sends no context items", () => {
    const handle = renderChat(PICKER, { hubChat: true });
    expect(screen.queryByRole('button', { name: 'Add context' })).not.toBeInTheDocument();

    act(() => handle.current?.openContextPicker());

    expect(screen.queryByRole('dialog', { name: 'Add context' })).not.toBeInTheDocument();
  });
});

describe('the + menu with focus in the message box', () => {
  const menu = () => screen.queryByRole('dialog', { name: 'Add context' });
  const plus = () => screen.getByRole('button', { name: 'Add context' });

  function tapPlus() {
    const editor = screen.getByRole('textbox');
    editor.focus();
    fireEvent.pointerDown(plus(), { pointerType: 'touch' });
    fireEvent.click(plus(), { detail: 1 });
    return editor;
  }

  it('a tap opens it with the caret in the box; Esc there closes it, is taken, and the caret stays', () => {
    renderChat(PICKER);
    const editor = tapPlus();
    expect(menu()).toBeInTheDocument();
    expect(editor).toHaveFocus();

    expect(fireEvent.keyDown(editor, { key: 'Escape' })).toBe(false);
    expect(menu()).not.toBeInTheDocument();
    expect(editor).toHaveFocus();

    // Nothing open any more: the next Esc is the page's (the Mingo sheet closes on it).
    expect(fireEvent.keyDown(editor, { key: 'Escape' })).toBe(true);
  });

  it('a sent message closes it', () => {
    renderChat(PICKER);
    const editor = tapPlus();
    editor.textContent = 'check the disk';
    fireEvent.input(editor);
    expect(menu()).toBeInTheDocument();

    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(menu()).not.toBeInTheDocument();
  });
});
