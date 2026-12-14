/**
 * What the chat adds around the composer for a playbook: the record picked after a command is attached to the message
 * like an `@` mention, and a step that waits is answered over the composer.
 */

import * as DialogPrimitive from '@radix-ui/react-dialog';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

// Identity + every other authed fetch: a promise that never settles keeps the
// panel offline and free of state updates landing outside `act`.
vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(() => new Promise(() => {})),
}));

// One canned command, so `/` opens a real suggestions menu.
vi.mock('../hooks/use-slash-commands', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  fetchSlashCommands: vi.fn(() =>
    Promise.resolve([
      {
        id: 'disk-cleanup',
        label: 'Disk cleanup',
        description: 'Free up space',
        actions: [],
        recordType: 'device',
        recordSource: 'device',
      },
    ]),
  ),
}));

import { ChatRuntimeContext, type ChatRuntime } from '../../../contexts/chat-runtime-context';
import { ContextItemsList } from '../context-items-list';
import { EmbeddableChat } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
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

const MESSAGE: UnifiedChatState['messages'][number] = {
  id: 'm-1',
  role: 'user',
  metadata: { createdAt: '2026-01-01T00:00:00.000Z' },
  parts: [{ type: 'text', text: 'hello' }],
};

/** A host's engine (`ChatEngineProvider`): the panel renders this object and
 *  opens no transport, so the test drives `activeDialogId` by re-rendering. */
function createState(overrides: Partial<UnifiedChatState>): UnifiedChatState {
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
    dialogs: [
      { id: 'd-1', title: 'First' },
      { id: 'd-2', title: 'Second' },
    ],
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
    dialogCapabilities: { canRename: true, canArchive: true },
    ...overrides,
  };
}

function renderChat(engine: Partial<UnifiedChatState>) {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <ChatRuntimeContext.Provider value={runtime}>
        <DialogPrimitive.Root open>
          <ChatEngineProvider engine={createState({ activeDialogId: 'd-1', ...engine })}>
            <EmbeddableChat
              shell="none"
              defaultOpen
              contextPicker={{
                entityTypes: [{ type: 'DEVICE', label: 'Device', marker: 'device', icon: null }],
                renderItems: ({ type, ...args }) => (
                  <ContextItemsList {...args} items={[{ type, id: 'd1', label: 'ACME-LT-042' }]} />
                ),
              }}
            />
          </ChatEngineProvider>
        </DialogPrimitive.Root>
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
}

describe('a record picked for a command', () => {
  it("is picked in the host's own list and goes out attached to the message", async () => {
    const sendMessage = vi.fn(() => Promise.resolve());
    renderChat({ messages: [MESSAGE], sendMessage });
    const editor = screen.getByRole('textbox');
    editor.textContent = '/disk-cleanup acme';
    fireEvent.input(editor);
    fireEvent.click(await screen.findByRole('option', { name: 'ACME-LT-042' }));
    expect(screen.queryByRole('option')).toBeNull();

    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(sendMessage).toHaveBeenCalledWith(
      '/disk-cleanup [ACME-LT-042](record://device/d1)',
      expect.objectContaining({ contextItems: [{ type: 'DEVICE', id: 'd1', label: 'ACME-LT-042' }] }),
    );
  });
});

describe('a step that waits for an OK', () => {
  const asking: UnifiedChatState['messages'][number] = {
    id: 'm-2',
    role: 'assistant',
    parts: [
      {
        type: 'data-playbook-steps',
        id: 's',
        data: {
          ref: '/disk-cleanup',
          title: 'Disk cleanup',
          playbookId: 'p',
          version: 1,
          steps: [{ text: 'Delete the temporary files', state: 'waiting', approval: 'user' }],
        },
      },
    ],
  };

  it('is asked between the thread and the composer, and the answer is sent', async () => {
    const sendMessage = vi.fn(() => Promise.resolve());
    renderChat({ messages: [MESSAGE, asking], sendMessage });
    const bar = screen.getByRole('region', { name: 'Waits for your OK' });
    expect(bar.compareDocumentPosition(screen.getByRole('textbox'))).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    fireEvent.click(screen.getByRole('button', { name: 'Yes, go on' }));
    await waitFor(() => expect(sendMessage).toHaveBeenCalledWith('Yes, go on with step 1.', undefined));
  });

  it('is not asked while the assistant still writes, nor after the person spoke', () => {
    const { unmount } = renderChat({ messages: [MESSAGE, asking], isLoading: true, streamingPhase: 'streaming' });
    expect(screen.queryByRole('region', { name: 'Waits for your OK' })).toBeNull();
    unmount();
    renderChat({ messages: [asking, MESSAGE] });
    expect(screen.queryByRole('region', { name: 'Waits for your OK' })).toBeNull();
  });
});
