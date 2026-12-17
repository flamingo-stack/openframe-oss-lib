import { focusManager, notifyManager, onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(),
}));
vi.mock('../../../../contexts/chat-runtime-context', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  useRequiredChatRuntime: () => ({ endpoints: {} }),
}));
vi.mock('../../../chat/hooks/use-chat-identity', () => ({
  useChatIdentity: () => ({ authTier: 'session', isLoading: false, user: { email: 'customer@example.com' } }),
}));
import { embedAuthedFetch } from '../../../../utils/embed-authed-fetch';
import { type TicketEngagement, type TicketEngagementFile, useTicketEngagements } from '../use-ticket-engagements';

const signedUrl = 'https://1.cdnp1.hubspotusercontent-na1.net/hubfs/1/screen.png?Expires=1&Signature=s';

function file(id: string, url: string | null): TicketEngagementFile {
  return { id, name: `${id}.png`, url, mime: url ? 'image/png' : null, size: null };
}

function message(id: string, ...attachments: TicketEngagementFile[]): TicketEngagement {
  return {
    id,
    body: 'Here is the screenshot',
    authorId: null,
    authorRole: 'customer',
    authorName: null,
    authorEmail: 'customer@example.com',
    authorAvatarUrl: null,
    createdAt: '2026-12-04T12:54:49Z',
    attachments,
  };
}

const unlinked = [message('m1', file('229452971610', null))];
const linked = [message('m1', file('229452971610', signedUrl))];
// Beside a file that never gets its link, so the re-reads' budget outlives the other file's link.
const besideStuckFile = (url: string | null) => [
  message('m0', file('stuck', null)),
  message('m1', file('229452971610', url)),
];

const fetchMock = vi.mocked(embedAuthedFetch);
const reply = (engagements: TicketEngagement[]) =>
  ({ ok: true, json: () => Promise.resolve({ engagements }) }) as unknown as Response;

function respondWith(...reads: TicketEngagement[][]) {
  for (const engagements of reads) fetchMock.mockResolvedValueOnce(reply(engagements));
  fetchMock.mockResolvedValue(reply(reads[reads.length - 1] ?? []));
}

// Queues a read that answers only when the returned function is called.
function heldRead() {
  let answer!: (engagements: TicketEngagement[]) => void;
  const response = new Promise<Response>(resolve => {
    answer = engagements => resolve(reply(engagements));
  });
  fetchMock.mockImplementationOnce(() => response);
  return answer;
}

function renderEngagements(client = new QueryClient()) {
  const rendered = renderHook(() => useTicketEngagements('52119670862'), {
    wrapper: ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    ),
  });
  return { ...rendered, client };
}

// Runs the timers due within `ms`, then lets the reads they started reach the hook.
const advance = (ms: number) =>
  act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
    await vi.advanceTimersByTimeAsync(0);
  });

beforeEach(() => {
  vi.useFakeTimers();
  // react-query hands results to the hook on a `setTimeout(0)`, which fake timers run only once a millisecond has
  // passed: a microtask keeps every read's result at the time the read finished.
  notifyManager.setScheduler(queueMicrotask);
  fetchMock.mockReset();
});

afterEach(() => {
  focusManager.setFocused(undefined);
  onlineManager.setOnline(true);
  notifyManager.setScheduler(callback => setTimeout(callback, 0));
  vi.useRealTimers();
});

describe('useTicketEngagements: a file the server could not link yet', () => {
  it('reads the timeline again and shows the link the next read brings', async () => {
    respondWith(unlinked, linked);
    const { result } = renderEngagements();
    await advance(0);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBeNull();

    await advance(2_000);

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('stops after three more reads when the link never comes', async () => {
    respondWith(unlinked);
    renderEngagements();
    await advance(0);

    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('waits longer before each further read', async () => {
    respondWith(unlinked);
    renderEngagements();
    await advance(0);

    await advance(1_999);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    await advance(1);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(3_999);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(1);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    await advance(7_999);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    await advance(1);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('does not read again when every file has its link', async () => {
    respondWith([message('m0'), ...linked]);
    renderEngagements();
    await advance(0);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('reads again when one file among several messages has no link', async () => {
    respondWith(
      [message('m0'), message('m1', file('f1', signedUrl)), message('m2', file('f2', null))],
      [message('m0'), message('m1', file('f1', signedUrl)), message('m2', file('f2', signedUrl))],
    );
    renderEngagements();
    await advance(0);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('reads again when one of a message’s files has no link', async () => {
    respondWith([message('m1', file('f1', signedUrl), file('f2', null))]);
    renderEngagements();
    await advance(0);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('sends one request per re-read when they keep failing, without the client’s retries', async () => {
    respondWith(unlinked);
    fetchMock.mockRejectedValue(new Error('network down'));
    const { result } = renderEngagements();
    await advance(0);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(3_000);
    await advance(8_000);
    await advance(60_000);

    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBeNull();
  });

  it('retries a failed first read as the client does, and does not read again after it', async () => {
    fetchMock.mockRejectedValue(new Error('network down'));
    const { result } = renderEngagements();
    await advance(0);
    await advance(1_000);
    await advance(2_000);
    await advance(4_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.error).not.toBeNull();

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('stops loading once a first read failed for good, and loads again on a retry', async () => {
    fetchMock.mockRejectedValue(new Error('network down'));
    const { result } = renderEngagements(new QueryClient({ defaultOptions: { queries: { retry: false } } }));
    expect(result.current.isLoading).toBe(true);
    await advance(0);
    expect(result.current.error).not.toBeNull();
    expect(result.current.isLoading).toBe(false);
    expect(result.current.hasLoaded).toBe(false);

    const answer = heldRead();
    act(() => result.current.refetch());
    await advance(0);
    expect(result.current.isLoading).toBe(true);

    answer(linked);
    await advance(0);
    expect(result.current.isLoading).toBe(false);
    expect(result.current.error).toBeNull();
    expect(result.current.engagements).toEqual(linked);
    expect(result.current.hasLoaded).toBe(true);
  });

  it('keeps an empty conversation it read as loaded when a later read fails', async () => {
    fetchMock.mockResolvedValueOnce(reply([]));
    const { result } = renderEngagements(new QueryClient({ defaultOptions: { queries: { retry: false } } }));
    await advance(0);
    expect(result.current.hasLoaded).toBe(true);
    expect(result.current.engagements).toEqual([]);

    fetchMock.mockRejectedValueOnce(new Error('network down'));
    act(() => result.current.refetch());
    await advance(0);
    expect(result.current.error).not.toBeNull();
    expect(result.current.hasLoaded).toBe(true);
    expect(result.current.isLoading).toBe(false);
  });

  it.each([
    { policy: 'retry: 1', retry: 1, requests: 2 },
    { policy: 'a retry function', retry: (failureCount: number) => failureCount < 2, requests: 3 },
    { policy: 'retry: false', retry: false, requests: 1 },
  ])('retries a failed first read as the client’s $policy says', async ({ retry, requests }) => {
    fetchMock.mockRejectedValue(new Error('network down'));
    renderEngagements(new QueryClient({ defaultOptions: { queries: { retry } } }));
    await advance(0);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(requests);
  });

  it('retries a failed first read as the client’s defaults for ticket timelines say', async () => {
    fetchMock.mockRejectedValue(new Error('network down'));
    const client = new QueryClient();
    client.setQueryDefaults(['ticket-engagements'], { retry: false });
    renderEngagements(client);
    await advance(0);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('retries a read the re-reads did not send, as the client does, before the last re-read', async () => {
    for (let read = 0; read < 3; read++) fetchMock.mockResolvedValueOnce(reply(unlinked));
    fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply([...unlinked, message('m2')]));
    const { result, client } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    expect(fetchMock).toHaveBeenCalledTimes(3);

    // An agent reply arrives on the ticket stream while the last re-read is still due.
    act(() => {
      void client.invalidateQueries({ queryKey: ['ticket-engagements'] });
    });
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    expect(result.current.engagements).toHaveLength(2);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(5);
  });

  it('retries a read the re-reads did not send after a re-read failed', async () => {
    fetchMock.mockResolvedValueOnce(reply(unlinked));
    for (let read = 0; read < 3; read++) fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply([...unlinked, message('m2')]));
    const { result, client } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    expect(fetchMock).toHaveBeenCalledTimes(3);

    // A full wait after the first read, but only two seconds after the failed one.
    await advance(2_000);
    act(() => {
      void client.invalidateQueries({ queryKey: ['ticket-engagements'] });
    });
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    expect(result.current.engagements).toHaveLength(2);
  });

  it('gives a read the re-reads did not send all the client’s retries, past the time a re-read was due', async () => {
    respondWith(unlinked);
    fetchMock.mockRejectedValue(new Error('network down'));
    const { client } = renderEngagements();
    await advance(0);
    await advance(1_000);

    act(() => {
      void client.invalidateQueries({ queryKey: ['ticket-engagements'] });
    });
    await advance(0);
    await advance(1_000);
    await advance(2_000);
    await advance(4_000);
    // The first read and four of the stream read: it failed, then retried at 2, 4 and 8 s.
    expect(fetchMock).toHaveBeenCalledTimes(5);

    // Its failure counts as one of the three; the other two re-reads follow, 4 and 8 s apart.
    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(7);
  });

  it('retries a read that replaced a re-read on its way, as the client does', async () => {
    for (let read = 0; read < 3; read++) fetchMock.mockResolvedValueOnce(reply(unlinked));
    heldRead();
    fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply([...unlinked, message('m2')]));
    const { result, client } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    // An agent reply arrives on the ticket stream while the last re-read is on its way, and replaces it.
    act(() => {
      void client.invalidateQueries({ queryKey: ['ticket-engagements'] });
    });
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
    expect(result.current.engagements).toHaveLength(2);
  });

  it('sends no re-read while the tab is hidden, and retries the read on its return as the client does', async () => {
    fetchMock.mockResolvedValueOnce(reply(unlinked));
    fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply(linked));
    const { result } = renderEngagements();
    await advance(0);
    act(() => focusManager.setFocused(false));
    await advance(30_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    act(() => focusManager.setFocused(true));
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('sends no re-read while the device is offline, and retries the read on reconnect as the client does', async () => {
    fetchMock.mockResolvedValueOnce(reply(unlinked));
    fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply(linked));
    const { result } = renderEngagements();
    await advance(0);
    act(() => onlineManager.setOnline(false));
    await advance(30_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    act(() => onlineManager.setOnline(true));
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('sends no re-read once the drawer is closed', async () => {
    respondWith(unlinked);
    const { unmount } = renderEngagements();
    await advance(0);
    unmount();

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('leaves the results of other queries alone', async () => {
    respondWith(linked);
    const { client } = renderEngagements();
    await advance(0);

    act(() => {
      client.setQueryData(['ticket-list'], [{ id: 'not a timeline' }]);
    });
    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('reads again on a client that hashes query keys its own way', async () => {
    respondWith(unlinked, linked);
    renderEngagements(
      new QueryClient({ defaultOptions: { queries: { queryKeyHashFn: key => `custom:${JSON.stringify(key)}` } } }),
    );
    await advance(0);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('retries a failed read after the re-reads ran out, as the client does', async () => {
    for (let read = 0; read < 4; read++) fetchMock.mockResolvedValueOnce(reply(unlinked));
    fetchMock.mockRejectedValueOnce(new Error('network down'));
    fetchMock.mockResolvedValue(reply(linked));
    const { result } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    act(() => result.current.refetch());
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    await advance(1_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('reads again when a later read brings the file without its link once more', async () => {
    respondWith(unlinked, linked, unlinked, linked);
    const { result } = renderEngagements();
    await advance(0);
    await advance(2_000);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);

    act(() => result.current.refetch());
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBeNull();

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('starts over for a new file without a link after the re-reads ran out', async () => {
    respondWith(unlinked, unlinked, unlinked, unlinked, [...unlinked, message('m2', file('f2', null))]);
    const { result } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    act(() => result.current.refetch());
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
  });

  it('does not start over when a later read brings the same file without a link', async () => {
    respondWith(unlinked);
    const { result } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);

    act(() => result.current.refetch());
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(5);
  });

  it('starts over for a file that lost its link again after the re-reads ran out', async () => {
    respondWith(
      besideStuckFile(null),
      besideStuckFile(signedUrl),
      besideStuckFile(signedUrl),
      besideStuckFile(signedUrl),
      besideStuckFile(null),
    );
    const { result } = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    act(() => result.current.refetch());
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
  });

  it('does not start over for a file that lost its link again during the re-reads', async () => {
    respondWith(besideStuckFile(null), besideStuckFile(signedUrl), besideStuckFile(signedUrl), besideStuckFile(null));
    renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);

    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('counts only the reads the timeline keeps, not one a newer read replaced', async () => {
    fetchMock.mockResolvedValueOnce(reply(unlinked));
    const replaced = heldRead();
    const newer = heldRead();
    fetchMock.mockResolvedValue(reply(linked));
    const { result, client } = renderEngagements();
    await advance(0);
    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);

    // A stream event invalidates the ticket while the re-read is on its way: a newer read replaces it.
    act(() => {
      void client.invalidateQueries({ queryKey: ['ticket-engagements'] });
    });
    expect(fetchMock).toHaveBeenCalledTimes(3);
    act(() => {
      replaced(linked);
      newer(unlinked);
    });
    await advance(0);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBeNull();

    await advance(4_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('keeps reading again for a drawer reopened while the first read was on its way', async () => {
    const first = heldRead();
    fetchMock.mockResolvedValue(reply(linked));
    const closed = renderEngagements();
    await advance(0);
    closed.unmount();

    const { result } = renderEngagements(closed.client);
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    act(() => first(unlinked));
    await advance(0);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBeNull();

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(result.current.engagements[0]?.attachments[0]?.url).toBe(signedUrl);
  });

  it('sends one run of re-reads for two drawers open on the ticket together', async () => {
    respondWith(unlinked);
    const first = renderEngagements();
    renderEngagements(first.client);
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('keeps the run going for the drawer left open when the other one closes', async () => {
    respondWith(unlinked);
    const first = renderEngagements();
    renderEngagements(first.client);
    await advance(0);
    await advance(2_000);
    first.unmount();

    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    await advance(60_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('starts over for a drawer opened after the last one closed', async () => {
    respondWith(unlinked);
    const closed = renderEngagements();
    await advance(0);
    await advance(2_000);
    await advance(4_000);
    await advance(8_000);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    closed.unmount();
    await advance(0);

    renderEngagements(closed.client);
    await advance(0);
    expect(fetchMock).toHaveBeenCalledTimes(5);
    await advance(2_000);
    expect(fetchMock).toHaveBeenCalledTimes(6);
  });
});
