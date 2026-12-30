import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';

vi.mock('../../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(),
}));
import { PageRecord } from '../../../../contexts/page-record';
import { PageTopicsProvider } from '../../../../contexts/page-topics-context';
import { embedAuthedFetch } from '../../../../utils/embed-authed-fetch';
import { emptyStateUrlForTopic, fetchEmptyStateConfig, useEmptyStateConfig } from '../use-empty-state-config';

describe('emptyStateUrlForTopic', () => {
  it('leaves the endpoint as given when the page has no topic', () => {
    expect(emptyStateUrlForTopic('/api/chat/empty-state')).toBe('/api/chat/empty-state');
    expect(emptyStateUrlForTopic('/api/chat/empty-state', null)).toBe('/api/chat/empty-state');
    expect(emptyStateUrlForTopic('/api/chat/empty-state', '')).toBe('/api/chat/empty-state');
  });

  it('sends the page topic as a query parameter', () => {
    expect(emptyStateUrlForTopic('/api/chat/empty-state', 'pricing')).toBe('/api/chat/empty-state?topic=pricing');
  });

  it('adds the topic to an endpoint that already has a query', () => {
    expect(emptyStateUrlForTopic('/content/api/ai-agents/fae?x=1', 'home')).toBe(
      '/content/api/ai-agents/fae?x=1&topic=home',
    );
  });

  it('encodes the topic', () => {
    expect(emptyStateUrlForTopic('/e', 'a b&c')).toBe('/e?topic=a+b%26c');
  });
});

describe('the record the page is about', () => {
  it('goes beside the topic, as the record link names it', () => {
    expect(emptyStateUrlForTopic('/e', '/devices', 'record://device/d1')).toBe(
      '/e?topic=%2Fdevices&record=record%3A%2F%2Fdevice%2Fd1',
    );
    expect(emptyStateUrlForTopic('/e', null, 'record://device/d1')).toBe('/e?record=record%3A%2F%2Fdevice%2Fd1');
  });

  it('is asked with while its page is mounted', async () => {
    vi.mocked(embedAuthedFetch).mockReset();
    vi.mocked(embedAuthedFetch).mockResolvedValue({
      ok: true,
      json: () => Promise.resolve({ playbooks: [] }),
    } as unknown as Response);
    const client = new QueryClient();
    const view = render(<PageRecord uri="record://device/d1" />);
    renderHook(() => useEmptyStateConfig('https://hub.test/e'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    const askedWith = () =>
      vi.mocked(embedAuthedFetch).mock.calls.map(([url]) => new URL(String(url)).searchParams.get('record'));
    await waitFor(() => expect(askedWith()).toEqual(['record://device/d1']));
    view.unmount();
    await waitFor(() => expect(askedWith()).toEqual(['record://device/d1', null]));
  });
});

describe('the chips', () => {
  const playbook = {
    id: 'p',
    ref: '/disk-cleanup record://device/d1',
    title: 'Disk cleanup',
    subtitle: 'This device',
    prompt: 'Disk cleanup',
    stepCount: 3,
  };
  const answers = (body: object) =>
    vi
      .mocked(embedAuthedFetch)
      .mockResolvedValue({ ok: true, json: () => Promise.resolve(body) } as unknown as Response);

  it("are the chat's playbooks, each naming its own, and nothing when it has none", async () => {
    answers({ playbooks: [playbook] });
    expect((await fetchEmptyStateConfig(undefined, 'https://hub.test/e')).quickActions).toMatchObject([
      { id: 'p', label: 'Disk cleanup', playbook: '/disk-cleanup record://device/d1', description: 'This device' },
    ]);
    const quick = { id: 'q', label: 'Quick', prompt: 'Quick?' };
    answers({ playbooks: [], quickActions: [quick] });
    expect((await fetchEmptyStateConfig(undefined, 'https://hub.test/e')).quickActions).toEqual([]);
    // A hub without playbooks yet still sends its chips as they are drawn.
    answers({ quickActions: [quick] });
    expect((await fetchEmptyStateConfig(undefined, 'https://hub.test/e')).quickActions).toEqual([quick]);
  });

  it("call the page's record by the name the page gave, which is never sent", async () => {
    vi.mocked(embedAuthedFetch).mockReset();
    answers({ playbooks: [playbook] });
    const client = new QueryClient();
    render(<PageRecord uri="record://device/d1" name="ACME-LT-042" />);
    const { result } = renderHook(() => useEmptyStateConfig('https://hub.test/e'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    await waitFor(() =>
      expect(result.current.config.quickActions[0]?.playbook).toBe('/disk-cleanup [ACME-LT-042](record://device/d1)'),
    );
    expect(String(vi.mocked(embedAuthedFetch).mock.calls[0][0])).not.toContain('ACME');
  });

  it("name the page's record on the cards too", async () => {
    vi.mocked(embedAuthedFetch).mockReset();
    answers({ playbooks: [], cards: [{ ...playbook, answers: { device: 'record://device/d1' } }] });
    const client = new QueryClient();
    render(<PageRecord uri="record://device/d1" name="ACME-LT-042" />);
    const { result } = renderHook(() => useEmptyStateConfig('https://hub.test/e'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    await waitFor(() =>
      expect(result.current.config.cards[0]).toMatchObject({
        playbook: '/disk-cleanup [ACME-LT-042](record://device/d1)',
        answers: { device: '[ACME-LT-042](record://device/d1)' },
      }),
    );
  });

  it('carry what the page answers for a playbook, its record named as a picked one is', async () => {
    vi.mocked(embedAuthedFetch).mockReset();
    const restart = {
      id: 'r',
      ref: '/restart',
      title: 'Restart a service',
      prompt: '/restart',
      stepCount: 2,
      answers: { devices: 'record://device/d1', mode: 'Restart' },
    };
    answers({ playbooks: [restart] });
    const client = new QueryClient();
    render(<PageRecord uri="record://device/d1" name="ACME-LT-042" />);
    const { result } = renderHook(() => useEmptyStateConfig('https://hub.test/e'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    await waitFor(() =>
      expect(result.current.config.quickActions[0]?.answers).toEqual({
        devices: '[ACME-LT-042](record://device/d1)',
        mode: 'Restart',
      }),
    );
  });
});

describe("useEmptyStateConfig: the page's topic", () => {
  it('reads the empty state for the topic of the page on screen', async () => {
    vi.mocked(embedAuthedFetch).mockReset();
    vi.mocked(embedAuthedFetch).mockResolvedValue({
      ok: true,
      json: () => Promise.resolve({ playbooks: [] }),
    } as unknown as Response);
    const client = new QueryClient();
    renderHook(() => useEmptyStateConfig('https://hub.test/api/chat/empty-state'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>
          <PageTopicsProvider pathname="/pricing">{children}</PageTopicsProvider>
        </QueryClientProvider>
      ),
    });
    await waitFor(() => expect(embedAuthedFetch).toHaveBeenCalledTimes(1));
    expect(new URL(String(vi.mocked(embedAuthedFetch).mock.calls[0][0])).searchParams.get('topic')).toBe('/pricing');
  });
});
