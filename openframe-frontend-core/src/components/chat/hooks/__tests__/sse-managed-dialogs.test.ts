/**
 * GOLDEN CONTRACT TESTS — Guide/SSE adapter with a managed conversation list
 * (`ChatRuntime.endpoints.chatConversationsUrl`).
 *
 * Pins:
 *   - mount with a stored id → `activeDialogId` = stored, ONE list GET
 *     (`status=active&limit=20`), ONE history GET;
 *   - `selectDialog('b')` → thread reset, history GET for `b`, storage = `b`,
 *     `isMessagesLoading` true → false;
 *   - `clearMessages` → draft state (null id, storage cleared);
 *   - first send of a NEW conversation → id captured from the metadata frame,
 *     NO history GET for that id, list re-read at end of turn;
 *   - rename / archive / restore go to the PATCH wire; archiving the open
 *     conversation drops to draft;
 *   - ZERO-REGRESSION: without the endpoint `dialogs` is `[]`,
 *     `dialogCapabilities` is `undefined` and no conversations request is issued.
 */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, renderHook, act, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { textOfParts } from '../../../../chat-protocol/chat-message';
import type { PlaybookRequest } from '../../../../chat-protocol/playbook';
import { ChatRuntimeContext, type ChatRuntime } from '../../../../contexts/chat-runtime-context';
import { PageRecord } from '../../../../contexts/page-record';
import { useSseChatAdapter } from '../use-sse-chat-adapter';

const SOURCE = 'managedsrc';
const CONVERSATION_KEY = `mingo-chat-${SOURCE}.conversation`;
const CONVERSATIONS_URL = '/api/chat/conversations';
/** One conversation's messages: `<conversations>/<id>/messages`. */
const messagesIdOf = (url: string) => /^\/api\/chat\/conversations\/([^/?]+)\/messages$/.exec(url)?.[1] ?? null;

const baseEndpoints: ChatRuntime['endpoints'] = {
  chatStreamUrl: '/api/chat',
  commandsUrl: '/api/chat/commands',
  buildListUrl: () => null,
  attachmentUploadUrl: '/api/storage/generate-upload-url',
  attachmentViewUrlPrefix: '/api/storage/view/chat-attachments/',
  identityUrl: '/api/chat/identity',
};

function makeWrapper(runtime: ChatRuntime) {
  return function wrapper({ children }: { children: ReactNode }) {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return createElement(
      QueryClientProvider,
      { client: queryClient },
      createElement(ChatRuntimeContext.Provider, { value: runtime }, children),
    );
  };
}

const managedRuntime: ChatRuntime = {
  endpoints: { ...baseEndpoints, chatConversationsUrl: CONVERSATIONS_URL },
  navigation: { mode: 'host' },
  source: SOURCE,
};
const plainRuntime: ChatRuntime = { endpoints: baseEndpoints, navigation: { mode: 'host' }, source: SOURCE };

const enc = new TextEncoder();
function streamOf(chunks: string[]): ReadableStream<Uint8Array> {
  return new ReadableStream<Uint8Array>({
    start(controller) {
      for (const c of chunks) controller.enqueue(enc.encode(c));
      controller.close();
    },
  });
}
/** A turn on the standard's wire, echoing a server-minted conversation id. */
function wireTurn(conversationId: string, answer: string): string[] {
  return [
    { type: 'start', messageId: 'a-1', messageMetadata: { conversationId } },
    { type: 'text-delta', id: 't1', delta: answer },
    { type: 'finish', finishReason: 'stop' },
  ]
    .map(chunk => `data: ${JSON.stringify(chunk)}\n\n`)
    .concat('data: [DONE]\n\n');
}

const historyFor = (id: string) => ({
  data: {
    messages: [
      {
        id: `${id}-q`,
        role: 'user',
        metadata: { seq: 0, createdAt: '2026-09-01T09:00:00.000Z' },
        parts: [{ type: 'text', text: `q for ${id}` }],
      },
      {
        id: `${id}-a`,
        role: 'assistant',
        metadata: { seq: 1, createdAt: '2026-09-01T09:00:05.000Z' },
        parts: [{ type: 'text', text: `a for ${id}` }],
      },
    ],
  },
});
const listPayload = (ids: string[]) => ({
  data: {
    dialogs: ids.map(id => ({ id, title: `Chat ${id}`, timestamp: '2026-09-01T09:00:00.000Z' })),
    nextCursor: null,
  },
});

type Call = { url: string; init: RequestInit };
function mockFetch(options: { list?: () => unknown; streams?: string[][] }) {
  const calls: Call[] = [];
  let streamCall = 0;
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const u = String(url);
    calls.push({ url: u, init: init ?? {} });
    const json = (body: unknown, status = 200) =>
      Promise.resolve({ ok: status < 300, status, json: () => Promise.resolve(body) } as unknown as Response);
    const messagesOf = messagesIdOf(u);
    if (messagesOf !== null) return json(historyFor(messagesOf));
    if (u.startsWith(CONVERSATIONS_URL + '/')) return json({ data: { id: 'x' } });
    if (u.startsWith(CONVERSATIONS_URL)) return json(options.list ? options.list() : listPayload([]));
    if (u.includes('/commands')) return json({ commands: [] });
    const streams = options.streams ?? [];
    const chunks = streams[Math.min(streamCall, streams.length - 1)] ?? [];
    streamCall += 1;
    return Promise.resolve({ ok: true, status: 200, body: streamOf(chunks) } as unknown as Response);
  });
  vi.stubGlobal('fetch', fetchMock);
  return { fetchMock, calls };
}
const urlsOf = (calls: Call[], prefix: string) =>
  calls.filter(c => c.url.startsWith(prefix) && messagesIdOf(c.url) === null).map(c => c.url);
const messagesUrlsOf = (calls: Call[]) => calls.filter(c => messagesIdOf(c.url) !== null).map(c => c.url);

describe('useSseChatAdapter — managed conversation list', () => {
  beforeEach(() => {
    window.localStorage.clear();
    vi.spyOn(console, 'error').mockImplementation(() => {});
  });
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('mount with a stored id: lists once, hydrates once, highlights the stored conversation', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({ list: () => listPayload(['a', 'b']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });

    await waitFor(() => expect(result.current.dialogs.map(d => d.id)).toEqual(['a', 'b']));
    await waitFor(() => expect(result.current.messages.length).toBe(2));
    expect(result.current.dialogCapabilities).toBeDefined();
    expect(result.current.activeDialogId).toBe('a');
    expect(urlsOf(calls, CONVERSATIONS_URL)).toEqual([`${CONVERSATIONS_URL}?status=active&limit=20`]);
    expect(messagesUrlsOf(calls)).toEqual(['/api/chat/conversations/a/messages']);
    expect(result.current.dialogCapabilities).toMatchObject({ canRename: true, canArchive: true, searchQuery: '' });
    expect(result.current.dialogCapabilities?.fetchArchivedDialogs).toBeTypeOf('function');
    expect(result.current.dialogCapabilities?.unarchiveDialog).toBeTypeOf('function');
  });

  it('selectDialog switches the thread: reset, hydrate the new id, persist it', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({ list: () => listPayload(['a', 'b']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));

    act(() => result.current.selectDialog('b'));
    expect(result.current.activeDialogId).toBe('b');
    expect(JSON.parse(window.localStorage.getItem(CONVERSATION_KEY) ?? '{}')).toEqual({ conversationId: 'b' });
    await waitFor(() => expect(result.current.messages.map(m => textOfParts(m.parts))).toEqual(['q for b', 'a for b']));
    expect(result.current.isMessagesLoading).toBe(false);
    expect(messagesUrlsOf(calls)).toEqual(['/api/chat/conversations/a/messages', '/api/chat/conversations/b/messages']);

    // Idempotent on the active id — no extra fetch.
    act(() => result.current.selectDialog('b'));
    expect(messagesUrlsOf(calls).length).toBe(2);
  });

  it('clearMessages drops to draft state (null id, storage cleared)', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    mockFetch({ list: () => listPayload(['a']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));
    act(() => result.current.clearMessages());
    expect(result.current.activeDialogId).toBeNull();
    expect(result.current.messages).toEqual([]);
    expect(window.localStorage.getItem(CONVERSATION_KEY)).toBeNull();
  });

  it('first send: captures the minted id WITHOUT hydrating it, and re-reads the list at end of turn', async () => {
    let listed = 0;
    const { calls } = mockFetch({
      list: () => {
        listed += 1;
        return listed === 1 ? listPayload([]) : listPayload(['conv-new']);
      },
      streams: [wireTurn('conv-new', 'Hello there.')],
    });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(listed).toBe(1));

    await act(async () => {
      await result.current.sendMessage('first question');
    });
    expect(result.current.activeDialogId).toBe('conv-new');
    expect(messagesUrlsOf(calls)).toEqual([]);
    await waitFor(() => expect(listed).toBe(2));
    expect(result.current.dialogs.map(d => d.id)).toEqual(['conv-new']);
    // The streamed turn is the thread — nothing was prepended by hydration.
    expect(result.current.messages.map(m => m.role)).toEqual(['user', 'assistant']);
  });

  describe('Stop before the server has named the chat', () => {
    /** A chat whose first request answers only when told to; every later one answers at once. */
    async function stoppedEarly(firstAnswer = wireTurn('conv-new', 'Never read.')) {
      const { calls } = mockFetch({ streams: [wireTurn('conv-new', 'Second answer.')] });
      const answered = globalThis.fetch;
      let signal: AbortSignal | undefined;
      let respond = () => {};
      vi.stubGlobal('fetch', (url: string, init?: RequestInit) => {
        if (url !== baseEndpoints.chatStreamUrl || signal) return answered(url, init);
        calls.push({ url, init: init ?? {} });
        signal = init?.signal ?? undefined;
        return new Promise<Response>((resolve, reject) => {
          signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
          respond = () =>
            resolve({
              ok: true,
              status: 200,
              body: streamOf(firstAnswer),
            } as unknown as Response);
        });
      });
      const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
      let first: Promise<boolean | void> = Promise.resolve();
      await act(async () => {
        first = result.current.sendMessage('first question');
        await Promise.resolve();
      });
      await waitFor(() => expect(signal).toBeDefined());
      act(() => result.current.stopMessage());
      const settle = () =>
        act(async () => {
          respond();
          await first;
        });
      const idsSent = () =>
        calls
          .filter(c => c.url === baseEndpoints.chatStreamUrl)
          .map(c => (JSON.parse(String(c.init.body)) as { id: string }).id);
      return { result, settle, idsSent, requestEnded: () => signal?.aborted === true };
    }

    it('stops at once, and the chat still learns its id', async () => {
      const { result, settle, requestEnded } = await stoppedEarly();
      expect(result.current.streamingPhase).toBe('idle');
      await settle();
      expect(result.current.activeDialogId).toBe('conv-new');
      expect(result.current.messages.map(m => textOfParts(m.parts)).join('')).not.toContain('Never read.');
      expect(requestEnded()).toBe(true);
    });

    it('learns the id from a later chunk: a fixed answer opens with a bare `start`', async () => {
      const [, ...rest] = wireTurn('conv-new', 'Never read.');
      const { result, settle, requestEnded } = await stoppedEarly([
        `data: ${JSON.stringify({ type: 'start', messageId: 'a-1' })}\n\n`,
        `data: ${JSON.stringify({ type: 'message-metadata', messageMetadata: { conversationId: 'conv-new' } })}\n\n`,
        ...rest,
      ]);
      await settle();
      expect(result.current.activeDialogId).toBe('conv-new');
      expect(result.current.messages.map(m => textOfParts(m.parts)).join('')).not.toContain('Never read.');
      expect(requestEnded()).toBe(true);
    });

    it('a message stopped while it waits for the id is not sent, and says so', async () => {
      const { result, settle, idsSent } = await stoppedEarly();
      let second: Promise<boolean | void> = Promise.resolve();
      await act(async () => {
        second = result.current.sendMessage('second question');
        await Promise.resolve();
      });
      act(() => result.current.stopMessage());
      await settle();
      await act(async () => {
        expect(await second).toBe(false);
      });
      expect(idsSent()).toHaveLength(1);
      expect(result.current.activeDialogId).toBe('conv-new');
    });

    it.each([
      ['left', false],
      ['stopped, then left', true],
    ])('a waiting message whose chat is %s does not come back as unsent', async (_name, stopsFirst) => {
      const { result, settle, idsSent } = await stoppedEarly();
      let second: Promise<boolean | void> = Promise.resolve();
      await act(async () => {
        second = result.current.sendMessage('second question');
        await Promise.resolve();
      });
      if (stopsFirst) act(() => result.current.stopMessage());
      act(() => result.current.clearMessages());
      await settle();
      await act(async () => {
        expect(await second).toBe(true);
      });
      expect(idsSent()).toHaveLength(1);
      expect(result.current.activeDialogId ?? null).toBeNull();
    });

    it('a message sent before the id is here waits for it, and goes into the same chat', async () => {
      const { result, settle, idsSent } = await stoppedEarly();
      let second: Promise<boolean | void> = Promise.resolve();
      await act(async () => {
        second = result.current.sendMessage('second question');
        await Promise.resolve();
      });
      expect(idsSent()).toHaveLength(1);
      await settle();
      await act(async () => {
        await second;
      });
      expect(idsSent()[1]).toBe('conv-new');
      expect(result.current.messages.filter(m => m.role === 'user').map(m => textOfParts(m.parts))).toEqual([
        'first question',
        'second question',
      ]);
      expect(textOfParts(result.current.messages[result.current.messages.length - 1].parts)).toBe('Second answer.');
    });

    it('a chat left before its id is here stays left', async () => {
      const { result, settle, requestEnded } = await stoppedEarly();
      act(() => result.current.clearMessages());
      expect(requestEnded()).toBe(true);
      await settle();
      expect(result.current.activeDialogId ?? null).toBeNull();
    });
  });

  it('a started playbook goes beside the text a person reads, and a plain message carries none', async () => {
    const { calls } = mockFetch({ streams: [wireTurn('c', 'One.'), wireTurn('c', 'Two.')] });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(plainRuntime) });
    const playbook: PlaybookRequest = { ref: '/release-email v1.9.0', start: 'record', inputs: { audience: 'staff' } };
    await act(async () => {
      await result.current.sendMessage('/release-email v1.9.0', { playbook });
    });
    await act(async () => {
      await result.current.sendMessage('thanks');
    });
    const bodies = calls
      .filter(call => call.url === '/api/chat')
      .map(call => JSON.parse(String(call.init.body)) as { playbook?: unknown });
    expect(bodies.map(body => body.playbook)).toEqual([playbook, undefined]);
    expect(textOfParts(result.current.messages[0].parts)).toBe('/release-email v1.9.0');
  });

  it("names the page's record beside a command and a chip, never an OpenFrame one and never a plain message", async () => {
    const { calls } = mockFetch({ streams: [wireTurn('c', 'One.')] });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(plainRuntime) });
    const chip: PlaybookRequest = { ref: '/opensec', start: 'chip' };
    const send = (text: string, playbook?: PlaybookRequest) =>
      act(async () => {
        await result.current.sendMessage(text, playbook ? { playbook } : undefined);
      });
    const view = render(createElement(PageRecord, { uri: 'record://security_story/s1' }));
    await send('/opensec');
    await send('Am I affected?', chip);
    await send('Am I affected?');
    view.rerender(createElement(PageRecord, { uri: 'record://device/d1' }));
    await send('/opensec');
    await send('Clean it', chip);
    view.unmount();
    const bodies = calls
      .filter(call => call.url === '/api/chat')
      .map(call => (JSON.parse(String(call.init.body)) as { playbook?: unknown }).playbook);
    expect(bodies).toEqual([
      { ref: '/opensec', page: 'record://security_story/s1' },
      { ...chip, page: 'record://security_story/s1' },
      undefined,
      { ref: '/opensec' },
      chip,
    ]);
  });

  it('starts a new chat with its first message from an open one: sent at once, in a chat the server names', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({ list: () => listPayload(['a']), streams: [wireTurn('conv-new', 'Here you go.')] });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));
    const playbook: PlaybookRequest = { ref: '/what-can-you-do', start: 'chip' };

    for (let time = 0; time < 2; time += 1) {
      await act(async () => {
        await result.current.startNewDialog({ prompt: 'What can you do?', playbook });
      });
      expect(result.current.activeDialogId).toBe('conv-new');
      expect(result.current.messages.map(m => textOfParts(m.parts))).toEqual(['What can you do?', 'Here you go.']);
    }

    const bodies = calls
      .filter(call => call.url === '/api/chat')
      .map(call => JSON.parse(String(call.init.body)) as { id: string; playbook?: unknown });
    expect(bodies.map(body => body.playbook)).toEqual([playbook, playbook]);
    expect(bodies.map(body => body.id)).not.toContain('a');
    expect(bodies[1]?.id).not.toBe('conv-new');
  });

  it('starts an empty new chat when there is nothing to send', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({ list: () => listPayload(['a']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));
    await act(async () => {
      await result.current.startNewDialog();
    });
    expect(result.current.activeDialogId).toBeNull();
    expect(result.current.messages).toEqual([]);
    expect(urlsOf(calls, '/api/chat').filter(url => url === '/api/chat')).toEqual([]);
  });

  it('rename / archive / restore hit the PATCH wire; archiving the open chat drops to draft', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({ list: () => listPayload(['a', 'b']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.dialogs.length).toBe(2));

    await act(async () => {
      await result.current.renameDialog('b', 'Renamed B');
    });
    expect(result.current.dialogs.find(d => d.id === 'b')?.title).toBe('Renamed B');

    await act(async () => {
      await result.current.archiveDialog('a');
    });
    expect(result.current.dialogs.map(d => d.id)).toEqual(['b']);
    expect(result.current.activeDialogId).toBeNull();

    await act(async () => {
      await result.current.dialogCapabilities?.unarchiveDialog?.('a');
    });

    const patches = calls.filter(c => c.url.startsWith(CONVERSATIONS_URL + '/') && messagesIdOf(c.url) === null);
    const parseBody = (c: Call): unknown => JSON.parse(String(c.init.body));
    expect(patches.map(c => [c.url, c.init.method, parseBody(c)])).toEqual([
      [`${CONVERSATIONS_URL}/b`, 'PATCH', { title: 'Renamed B' }],
      [`${CONVERSATIONS_URL}/a`, 'PATCH', { archived: true }],
      [`${CONVERSATIONS_URL}/a`, 'PATCH', { archived: false }],
    ]);
    // Restore re-reads the active list.
    expect(urlsOf(calls, `${CONVERSATIONS_URL}?`).length).toBeGreaterThanOrEqual(2);
  });

  it('search term change re-reads page 1 with `search`', async () => {
    const { calls } = mockFetch({ list: () => listPayload(['a']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.dialogs.length).toBe(1));
    act(() => result.current.dialogCapabilities?.onSearchChange?.('print'));
    await waitFor(() =>
      expect(urlsOf(calls, `${CONVERSATIONS_URL}?`)).toEqual([
        `${CONVERSATIONS_URL}?status=active&limit=20`,
        `${CONVERSATIONS_URL}?status=active&limit=20&search=print`,
      ]),
    );
    expect(result.current.dialogCapabilities?.searchQuery).toBe('print');
  });

  it('never wedges on the message skeleton when a hydration is superseded', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    mockFetch({ list: () => listPayload(['a', 'b']) });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));

    // "New chat" while a hydration could still be in flight: the loading flag
    // must clear, or `hasConversation` pins the panel on a skeleton forever.
    act(() => result.current.clearMessages());
    await waitFor(() => expect(result.current.isMessagesLoading).toBe(false));
    expect(result.current.activeDialogId).toBeNull();

    // Same for selecting away mid-flight.
    act(() => result.current.selectDialog('b'));
    act(() => result.current.selectDialog(null));
    await waitFor(() => expect(result.current.isMessagesLoading).toBe(false));
  });

  it('keeps a stored id whose thread is legitimately empty but owned', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'empty-but-mine' }));
    const { fetchMock } = mockFetch({ list: () => listPayload([]) });
    fetchMock.mockImplementation((url: string) => {
      const u = String(url);
      const json = (body: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(body) } as unknown as Response);
      // Owned, just has no rows yet — the id must SURVIVE.
      if (u.includes('/messages')) return json({ conversationId: 'empty-but-mine', messages: [], found: true });
      if (u.startsWith(CONVERSATIONS_URL)) return json(listPayload([]));
      return json({ commands: [] });
    });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(result.current.dialogCapabilities).toBeDefined());
    await new Promise(resolve => setTimeout(resolve, 20));
    expect(window.localStorage.getItem(CONVERSATION_KEY)).not.toBeNull();
    expect(result.current.activeDialogId).toBe('empty-but-mine');
  });

  it('drops a stored id the server reports as not ours (found: false)', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'gone' }));
    const { fetchMock } = mockFetch({ list: () => listPayload([]) });
    fetchMock.mockImplementation((url: string) => {
      const u = String(url);
      const json = (body: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(body) } as unknown as Response);
      // `found: false` = the server does not recognize this id for us.
      if (u.includes('/messages')) return json({ conversationId: 'gone', messages: [], found: false });
      if (u.startsWith(CONVERSATIONS_URL)) return json(listPayload([]));
      return json({ commands: [] });
    });
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(managedRuntime) });
    await waitFor(() => expect(window.localStorage.getItem(CONVERSATION_KEY)).toBeNull());
    expect(result.current.activeDialogId).toBeNull();
  });

  it('ZERO-REGRESSION: without chatConversationsUrl the single-thread stubs are returned', async () => {
    window.localStorage.setItem(CONVERSATION_KEY, JSON.stringify({ conversationId: 'a' }));
    const { calls } = mockFetch({});
    const { result } = renderHook(() => useSseChatAdapter(), { wrapper: makeWrapper(plainRuntime) });
    await waitFor(() => expect(result.current.messages.length).toBe(2));
    expect(result.current.dialogs).toEqual([]);
    // The ABSENT capability object is what keeps this panel single-thread.
    expect(result.current.dialogCapabilities).toBeUndefined();
    expect(result.current.activeDialogId).toBeNull();
    expect(urlsOf(calls, CONVERSATIONS_URL)).toEqual([]);
  });
});
