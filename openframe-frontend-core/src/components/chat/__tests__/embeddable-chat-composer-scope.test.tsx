/**
 * The composer belongs to the conversation on screen — pinned.
 *
 * `ChatInput` is an uncontrolled contenteditable that owns its draft, and the
 * slash-command menu is derived from that draft (`/` at the start keeps it
 * open). The panel already dropped the staged context chips on a dialog
 * change, but the text stayed, so opening another conversation — from the
 * list, or from a notification the host resolves straight into the store —
 * landed with the previous one's half-typed `/` and its menu still open over
 * the new thread. The composer is now keyed on the conversation: leaving one
 * remounts it fresh in the same commit.
 *
 * Two id changes must NOT reset it. A send from the new-chat surface creates
 * the dialog, and the id the panel then lands on is this conversation being
 * named: the editor stays typable while that first turn streams, so a follow-up
 * already being typed has to survive. And a dialog a launcher creates opens a
 * round trip after the click: what is typed meanwhile is for it.
 */

import * as DialogPrimitive from '@radix-ui/react-dialog';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

// Identity + every other authed fetch: a promise that never settles keeps the
// panel offline and free of state updates landing outside `act`.
vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(() => new Promise(() => {})),
}));

// One canned command, so `/` opens a real suggestions menu.
vi.mock('../hooks/use-slash-commands', async importOriginal => {
  const actual = await importOriginal<Record<string, unknown>>();
  return {
    ...actual,
    fetchSlashCommands: vi.fn(() =>
      Promise.resolve([
        {
          id: 'roadmap',
          label: 'ClickUp Roadmap',
          description: 'Browse the public ClickUp roadmap',
          argumentHint: '[task id or name]',
          actions: [{ id: 'recent', label: 'Recent' }],
        },
      ]),
    ),
  };
});

import { ChatRuntimeContext, type ChatRuntime } from '../../../contexts/chat-runtime-context';
import { EmbeddableChat, type EmbeddableChatHandle } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
import type { UnifiedChatState } from '../types/unified-chat-state.types';

const runtime: ChatRuntime = {
  endpoints: {
    chatStreamUrl: '/api/chat',
    commandsUrl: '/api/chat/commands',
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

interface HarnessProps {
  state: UnifiedChatState;
  handleRef?: React.Ref<EmbeddableChatHandle>;
  onDialogCreated?: (dialogId: string) => void;
}

function Harness({ state, handleRef, onDialogCreated }: HarnessProps) {
  return (
    <ChatRuntimeContext.Provider value={runtime}>
      <DialogPrimitive.Root open>
        <ChatEngineProvider engine={state}>
          <EmbeddableChat
            ref={handleRef}
            onDialogCreated={onDialogCreated}
            shell="none"
            defaultOpen
            showInternalTrigger={false}
          />
        </ChatEngineProvider>
      </DialogPrimitive.Root>
    </ChatRuntimeContext.Provider>
  );
}

function renderPanel(
  state: UnifiedChatState,
  handleRef?: React.Ref<EmbeddableChatHandle>,
  onDialogCreated?: (dialogId: string) => void,
) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const view = render(
    <QueryClientProvider client={client}>
      <Harness state={state} handleRef={handleRef} onDialogCreated={onDialogCreated} />
    </QueryClientProvider>,
  );
  return {
    ...view,
    rerender: (next: UnifiedChatState) =>
      view.rerender(
        <QueryClientProvider client={client}>
          <Harness state={next} handleRef={handleRef} onDialogCreated={onDialogCreated} />
        </QueryClientProvider>,
      ),
  };
}

const editor = () => screen.getByRole('textbox', { name: 'Enter your Request...' });

/** Type into the uncontrolled editor the way the browser does: mutate the DOM,
 *  then fire `input` so the component reads it back. */
function type(text: string) {
  const el = editor();
  el.textContent = `${el.textContent ?? ''}${text}`;
  fireEvent.input(el);
}

const menu = () => screen.queryByRole('menu', { name: 'Slash command suggestions' });

beforeEach(() => {
  vi.useRealTimers();
});

describe('EmbeddableChat — the composer belongs to the conversation on screen', () => {
  it('opening another dialog drops the draft and the slash menu it kept open', async () => {
    const { rerender } = renderPanel(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));

    type('/');
    expect(await screen.findByRole('menu', { name: 'Slash command suggestions' })).toBeInTheDocument();
    expect(editor()).toHaveTextContent('/');

    rerender(createState({ activeDialogId: 'd-2', messages: [MESSAGE] }));

    expect(menu()).not.toBeInTheDocument();
    expect(editor()).toHaveTextContent('');
  });

  it('opening a dialog from the new-chat surface drops the draft typed there', async () => {
    const handle = createRef<EmbeddableChatHandle>();
    const { rerender } = renderPanel(createState({ activeDialogId: null }), handle);
    // Narrow layout: the list has no composer; the compose view does.
    act(() => handle.current?.startNewChat());

    type('/');
    expect(await screen.findByRole('menu', { name: 'Slash command suggestions' })).toBeInTheDocument();

    rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));

    expect(menu()).not.toBeInTheDocument();
    expect(editor()).toHaveTextContent('');
  });

  it('a new chat being named by its first send keeps the follow-up already being typed', async () => {
    let settleSend: () => void = () => {};
    const sendMessage = vi.fn<UnifiedChatState['sendMessage']>(
      () =>
        new Promise<void>(resolve => {
          settleSend = resolve;
        }),
    );
    const handle = createRef<EmbeddableChatHandle>();
    const { rerender } = renderPanel(createState({ activeDialogId: null, sendMessage }), handle);
    act(() => handle.current?.startNewChat());

    type('first question');
    fireEvent.keyDown(editor(), { key: 'Enter' });
    expect(sendMessage.mock.calls[0]?.[0]).toBe('first question');
    expect(editor()).toHaveTextContent('');

    // The host is creating the dialog; the user is already typing the next one.
    type('and also');
    rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE], sendMessage }));
    expect(editor()).toHaveTextContent('and also');

    await act(async () => {
      settleSend();
      await Promise.resolve();
    });
    expect(editor()).toHaveTextContent('and also');

    // A real switch afterwards still resets.
    rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], sendMessage }));
    expect(editor()).toHaveTextContent('');
  });

  it('keeps the draft when the first send settles before the id lands and a second one is waiting for it', async () => {
    const settle: Array<() => void> = [];
    const sendMessage = vi.fn<UnifiedChatState['sendMessage']>(
      () => new Promise<void>(resolve => settle.push(resolve)),
    );
    const onDialogCreated = vi.fn();
    const handle = createRef<EmbeddableChatHandle>();
    const { rerender } = renderPanel(createState({ activeDialogId: null, sendMessage }), handle, onDialogCreated);
    act(() => handle.current?.startNewChat());

    for (const question of ['first question', 'second question']) {
      type(question);
      fireEvent.keyDown(editor(), { key: 'Enter' });
    }
    expect(sendMessage).toHaveBeenCalledTimes(2);
    type('and also');

    await act(async () => {
      settle[0]();
      await Promise.resolve();
    });
    rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE], sendMessage }));
    expect(editor()).toHaveTextContent('and also');
    expect(onDialogCreated).toHaveBeenCalledExactlyOnceWith('d-new');

    // Both settled: a real switch resets again.
    await act(async () => {
      settle[1]();
      await Promise.resolve();
    });
    rerender(createState({ activeDialogId: null, sendMessage }));
    act(() => handle.current?.startNewChat());
    type('left behind');
    rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], sendMessage }));
    expect(editor()).toHaveTextContent('');
  });

  describe('a dialog a launcher creates (CU-17tkuw69k15)', () => {
    it('keeps what was typed on the new-chat surface, before the click and after it', () => {
      const onDialogCreated = vi.fn();
      const handle = createRef<EmbeddableChatHandle>();
      const { rerender } = renderPanel(createState({ activeDialogId: null }), handle, onDialogCreated);
      act(() => handle.current?.startNewChat());

      type('alert when ');
      rerender(createState({ activeDialogId: null, isCreatingDialog: true }));
      type('disk drops');
      const typedInto = editor();
      rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE] }));

      expect(editor()).toHaveTextContent('alert when disk drops');
      // The same box: the caret and the focus are the user's.
      expect(editor()).toBe(typedInto);
      // No send of this panel created it.
      expect(onDialogCreated).not.toHaveBeenCalled();

      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('');
    });

    it('keeps what was typed after the click over an open dialog', () => {
      const { rerender } = renderPanel(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], isCreatingDialog: true }));
      type('disk drops');
      rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('disk drops');
    });

    it('drops a draft the open dialog already held at the click', () => {
      const { rerender } = renderPanel(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      type('for the first');
      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], isCreatingDialog: true }));
      type(' dialog');
      rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('');
    });

    it('drops what was typed for another dialog opened meanwhile', () => {
      const { rerender } = renderPanel(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], isCreatingDialog: true }));
      rerender(createState({ activeDialogId: 'd-2', messages: [MESSAGE], isCreatingDialog: true }));
      type('for the second');
      rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('');
    });

    it('holds a second message in the box while the first one creates the dialog, and takes it along', () => {
      const sendMessage = vi.fn(() => Promise.resolve(true));
      const handle = createRef<EmbeddableChatHandle>();
      const { rerender } = renderPanel(createState({ activeDialogId: null, sendMessage }), handle);
      act(() => handle.current?.startNewChat());
      rerender(createState({ activeDialogId: null, isCreatingDialog: true, isFirstTurnPending: true, sendMessage }));
      type('and scripts?');
      fireEvent.keyDown(editor(), { key: 'Enter' });
      expect(sendMessage).not.toHaveBeenCalled();
      expect(editor()).toHaveTextContent('and scripts?');
      // Send is held, and nothing is being answered yet, so it is not Stop either.
      expect(screen.getByRole('button', { name: 'Send message' })).toBeDisabled();

      rerender(createState({ activeDialogId: 'd-new', messages: [MESSAGE], sendMessage }));
      expect(editor()).toHaveTextContent('and scripts?');
      fireEvent.keyDown(editor(), { key: 'Enter' });
      expect(sendMessage).toHaveBeenCalledTimes(1);
    });

    it('keeps Stop for the open dialog still answering while another is created from it', () => {
      const stopMessage = vi.fn();
      const open = { activeDialogId: 'd-1', messages: [MESSAGE], isLoading: true, stopMessage };
      renderPanel(createState({ ...open, isCreatingDialog: true, isFirstTurnPending: true }));
      fireEvent.click(screen.getByRole('button', { name: 'Stop generation' }));
      expect(stopMessage).toHaveBeenCalledTimes(1);
    });

    it('keeps the draft where it is when the create fails, and a switch after that still resets', () => {
      const { rerender } = renderPanel(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE], isCreatingDialog: true }));
      type('disk drops');
      rerender(createState({ activeDialogId: 'd-1', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('disk drops');
      rerender(createState({ activeDialogId: 'd-2', messages: [MESSAGE] }));
      expect(editor()).toHaveTextContent('');
    });
  });
});
