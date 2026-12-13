/**
 * A command that works on an OpenFrame record: the host finds the records, and the one picked is attached to the
 * message like an `@` mention, so the agent gets the record and the message shows its name.
 */

import * as DialogPrimitive from '@radix-ui/react-dialog';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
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

describe('a record picked for a command', () => {
  it('is searched by the host and goes out attached to the message', async () => {
    const searchOpenFrameRecords = vi.fn(() =>
      Promise.resolve([{ value: '[ACME-LT-042](record://device/d1)', label: 'ACME-LT-042' }]),
    );
    const sendMessage = vi.fn(() => Promise.resolve());
    render(
      <QueryClientProvider client={new QueryClient()}>
        <ChatRuntimeContext.Provider value={{ ...runtime, searchOpenFrameRecords }}>
          <DialogPrimitive.Root open>
            <ChatEngineProvider engine={createState({ activeDialogId: 'd-1', messages: [MESSAGE], sendMessage })}>
              <EmbeddableChat
                shell="none"
                defaultOpen
                modes={{}}
                contextPicker={{
                  entityTypes: [{ type: 'DEVICE', label: 'Device', marker: 'device', icon: null }],
                  renderItems: () => null,
                }}
              />
            </ChatEngineProvider>
          </DialogPrimitive.Root>
        </ChatRuntimeContext.Provider>
      </QueryClientProvider>,
    );
    const editor = screen.getByRole('textbox');
    editor.textContent = '/disk-cleanup acme';
    fireEvent.input(editor);
    fireEvent.click(await screen.findByRole('menuitem', { name: 'ACME-LT-042' }));
    expect(searchOpenFrameRecords).toHaveBeenCalledWith(expect.objectContaining({ kind: 'DEVICE', query: 'acme' }));

    fireEvent.keyDown(editor, { key: 'Enter' });
    expect(sendMessage).toHaveBeenCalledWith(
      '/disk-cleanup [ACME-LT-042](record://device/d1)',
      expect.objectContaining({ contextItems: [{ type: 'DEVICE', id: 'd1', label: 'ACME-LT-042' }] }),
    );
  });
});
