/**
 * One chat on every host: the hub's own (no engine around the panel) and an agent's (`ChatEngineProvider`) draw the same
 * screen, and the assistant's name, greeting and quick actions are read by the chat itself.
 */
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const ASSISTANT = {
  name: 'Mingo',
  icon: null,
  greeting: 'Ask me about OpenFrame.',
  playbooks: [
    { id: 'p1', ref: '/disk-cleanup', title: 'Free up disk space', prompt: '/disk-cleanup', stepCount: 3, inputs: [] },
  ],
  quickActions: [{ id: 'q1', label: 'Old action', prompt: 'old' }],
};

const fetched = vi.hoisted(() => vi.fn<(url: string, init?: RequestInit) => Promise<Response>>());
vi.mock('../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: fetched,
}));

import type { ChatPlaybookInputsPart } from '../../../chat-protocol/playbook';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { EmbeddableChat, type EmbeddableChatProps } from '../embeddable-chat';
import { ChatEngineProvider } from '../engine/chat-engine-context';
import type { UnifiedChatState } from '../types/unified-chat-state.types';

const runtime: ChatRuntime = {
  endpoints: {
    chatStreamUrl: '/api/docs/chat',
    commandsUrl: 'https://hub.test/api/docs/commands',
    emptyStateUrl: 'https://hub.test/api/docs/empty-state',
    buildListUrl: () => null,
    attachmentUploadUrl: '/api/storage/generate-upload-url',
    attachmentViewUrlPrefix: '/api/storage/view/chat-attachments/',
    identityUrl: '/api/chat/identity',
  },
  navigation: { mode: 'host' },
  source: 'openframe',
};

const sendMessage = vi.fn(() => Promise.resolve(undefined));
const agentEngine = {
  messages: [],
  isLoading: false,
  dialogs: [],
  activeDialogId: null,
  sendMessage,
  selectDialog: () => {},
  clearMessages: () => {},
  actions: {},
} as unknown as UnifiedChatState;

function show(engine: UnifiedChatState | null, props: EmbeddableChatProps = {}) {
  const chat = <EmbeddableChat shell="inline" defaultOpen showInternalTrigger={false} {...props} />;
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ChatRuntimeContext.Provider value={runtime}>
        {engine ? <ChatEngineProvider engine={engine}>{chat}</ChatEngineProvider> : chat}
      </ChatRuntimeContext.Provider>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  sendMessage.mockClear();
  fetched.mockReset();
  fetched.mockImplementation(url =>
    Promise.resolve(
      url.includes('empty-state') ? new Response(JSON.stringify(ASSISTANT)) : new Response('{}', { status: 404 }),
    ),
  );
});

describe.each([
  ["the hub's own chat", null],
  ["an agent's engine", agentEngine],
])('%s', (_, engine) => {
  it('draws the one new chat: greeting, quick actions and composer', async () => {
    show(engine);
    expect(await screen.findByText('Ask me about OpenFrame.')).toBeInTheDocument();
    expect(screen.getByText("Hey, I'm Mingo")).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Enter your Request...' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Free up disk space' })).toBeInTheDocument();
  });
});

describe('the quick actions', () => {
  it('start the playbook they name', async () => {
    show(agentEngine);
    fireEvent.click(await screen.findByRole('button', { name: 'Free up disk space' }));
    await waitFor(() => expect(sendMessage).toHaveBeenCalledTimes(1));
    expect(sendMessage).toHaveBeenCalledWith('Free up disk space', {
      playbook: { ref: '/disk-cleanup', start: 'chip' },
    });
  });

  it("are the page's buttons first, then the assistant's", async () => {
    show(agentEngine, { pageQuickActions: [{ id: 'form', label: 'Create a profile' }] });
    const assistants = await screen.findByRole('button', { name: 'Free up disk space' });
    const pages = screen.getByRole('button', { name: 'Create a profile' });
    expect(pages.compareDocumentPosition(assistants)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
  });

  it("are the host's own set when it has one", async () => {
    show(agentEngine, { mingoWelcome: { quickActions: [{ id: 'own', label: 'Our own action' }] } });
    expect(await screen.findByRole('button', { name: 'Our own action' })).toBeInTheDocument();
    await screen.findByText('Ask me about OpenFrame.');
    expect(screen.queryByRole('button', { name: 'Free up disk space' })).toBeNull();
  });

  it('wait while the host is still finding out whether it has a set', async () => {
    show(agentEngine, { mingoWelcome: { quickActionsLoading: true } });
    await screen.findByText('Ask me about OpenFrame.');
    expect(screen.queryByRole('button', { name: 'Free up disk space' })).toBeNull();
    expect(screen.getAllByTestId('quick-action-row-loading-tag').length).toBeGreaterThan(0);
  });
});

describe('a playbook form in the thread', () => {
  it('starts into the chat it sits in, also while another is being created', async () => {
    const form: ChatPlaybookInputsPart['data'] = {
      ref: '/disk-cleanup',
      title: 'Free up disk space',
      fields: [
        {
          name: 'scope',
          question: 'Which devices?',
          kind: 'choice',
          required: true,
          options: [{ value: 'all', label: 'All devices' }],
        },
      ],
    };
    const messages = [{ id: 'm-1', role: 'assistant', parts: [{ type: 'data-playbook-inputs', data: form }] }];
    show({ ...agentEngine, activeDialogId: 'd-1', messages } as unknown as UnifiedChatState);
    fireEvent.click(await screen.findByRole('button', { name: 'All devices' }));
    fireEvent.click(screen.getByRole('button', { name: 'Start' }));
    await waitFor(() => expect(sendMessage).toHaveBeenCalledTimes(1));
    expect(sendMessage).toHaveBeenCalledWith('Free up disk space\nWhich devices? All devices', {
      playbook: { ref: '/disk-cleanup', start: 'command', inputs: { scope: 'all' } },
      inOpenDialog: true,
    });
  });
});
