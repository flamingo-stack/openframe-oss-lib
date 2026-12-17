import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../../utils/embed-authed-fetch', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  embedAuthedFetch: vi.fn(),
}));
vi.mock('../../../../contexts/chat-runtime-context', async importOriginal => ({
  ...(await importOriginal<Record<string, unknown>>()),
  useRequiredChatRuntime: () => ({ endpoints: {} }),
}));
import { embedAuthedFetch } from '../../../../utils/embed-authed-fetch';
import { TOAST_COPY } from '../../types';
import { type UseTicketActionsReturn, useTicketActions } from '../use-ticket-actions';

const fetchMock = vi.mocked(embedAuthedFetch);

const ticket = { id: 'b3f1c2a4-local', external_id: '52119670862' };

/** What a person sees when the answer is not the support backend's own: the
 *  tool name, the status code, the status text or the browser's fetch error. */
const TECHNICAL = /create_ticket|update_ticket|\b5\d\d\b|Service Unavailable|Bad Gateway|Load failed|Failed to fetch/;

const ACTIONS = [
  {
    name: 'create',
    title: 'Could not open ticket',
    copy: TOAST_COPY.unconfirmed.open,
    run: (a: UseTicketActionsReturn) => a.submitTicket({ subject: 'Time (UTC) is off', content: 'Details' }),
  },
  {
    name: 'reply',
    title: 'Could not send message',
    copy: TOAST_COPY.unconfirmed.reply,
    run: (a: UseTicketActionsReturn) => a.sendMessage(ticket, 'Any update?', []),
  },
  {
    // The note is posted before the status changes, so a refused close with
    // one may have posted it: the reply copy (CU-17tkuw6edpq).
    name: 'close with a note',
    title: 'Could not close ticket',
    copy: TOAST_COPY.unconfirmed.reply,
    run: (a: UseTicketActionsReturn) => a.closeTicket(ticket, 'Solved').then(r => r.closed),
  },
  {
    name: 'close without a note',
    title: 'Could not close ticket',
    copy: TOAST_COPY.unconfirmed.status,
    run: (a: UseTicketActionsReturn) => a.closeTicket(ticket).then(r => r.closed),
  },
  {
    name: 'reopen',
    title: 'Could not reopen ticket',
    copy: TOAST_COPY.unconfirmed.status,
    run: (a: UseTicketActionsReturn) => a.reopenTicket(ticket),
  },
] as const;

/** Answers that come from in front of the support backend. */
const NOT_THE_BACKENDS = [
  {
    name: 'a non-JSON 502 (load balancer / WAF page)',
    answer: () =>
      fetchMock.mockResolvedValue(
        new Response('<html><head><title>502 Server Error</title></head><body>Bad Gateway</body></html>', {
          status: 502,
          headers: { 'Content-Type': 'text/html' },
        }),
      ),
  },
  {
    name: 'a non-JSON 503 with an empty body',
    answer: () => fetchMock.mockResolvedValue(new Response(null, { status: 503 })),
  },
  {
    name: "the gateway's JSON 503 with no code",
    answer: () =>
      fetchMock.mockResolvedValue(
        Response.json(
          {
            timestamp: '2026-12-10T18:02:11.000+00:00',
            path: '/content/api/chat/agent/ticket-action',
            status: 503,
            error: 'Service Unavailable',
            requestId: '6f2c9d1e-12',
          },
          { status: 503 },
        ),
      ),
  },
  {
    name: 'a JSON null body on a 502',
    answer: () => fetchMock.mockResolvedValue(Response.json(null, { status: 502 })),
  },
  {
    name: 'a request that gets no answer (TypeError)',
    answer: () => fetchMock.mockRejectedValue(new TypeError('Load failed')),
  },
] as const;

function renderActions() {
  const toast = vi.fn();
  const removeTicketFromCache = vi.fn();
  const onSupportSystemDown = vi.fn();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const { result } = renderHook(
    () =>
      useTicketActions({
        prependOptimistic: vi.fn(),
        removeOptimistic: vi.fn(),
        removeTicketFromCache,
        toast,
        onSupportSystemDown,
      }),
    {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    },
  );
  return { result, toast, removeTicketFromCache, onSupportSystemDown, client };
}

async function perform(run: (a: UseTicketActionsReturn) => Promise<boolean>) {
  const rendered = renderActions();
  let ok: boolean | undefined;
  await act(async () => {
    ok = await run(rendered.result.current);
  });
  return { ...rendered, ok };
}

beforeEach(() => {
  fetchMock.mockReset();
});

describe.each(ACTIONS)('$name: an answer that is not the backend’s own', action => {
  it.each(NOT_THE_BACKENDS)('$name shows the unconfirmed copy', async ({ answer }) => {
    answer();

    const { ok, toast } = await perform(action.run);

    expect(ok).toBe(false);
    expect(toast).toHaveBeenCalledTimes(1);
    expect(toast).toHaveBeenCalledWith({ title: action.title, description: action.copy, variant: 'destructive' });
    const [{ description }] = toast.mock.calls[0] as [{ description: string }];
    expect(description).not.toMatch(TECHNICAL);
  });
});

describe('the reply banner', () => {
  it('stays empty for a refused reply: the toast is the only signal, as before', async () => {
    fetchMock.mockResolvedValue(new Response('<html>502</html>', { status: 502 }));

    const { result } = await perform(a => a.sendMessage(ticket, 'Any update?', []));

    expect(result.current.replyErrorFor(ticket.external_id)).toBeNull();
  });
});

describe.each([ACTIONS[0], ACTIONS[2], ACTIONS[3]])('$name: the backend’s own answers keep their messages', action => {
  it('a non-JSON 429 is still a rate limit', async () => {
    fetchMock.mockResolvedValue(new Response('Too Many Requests', { status: 429 }));

    const { toast } = await perform(action.run);

    expect(toast).toHaveBeenCalledWith({
      title: action.title,
      description: 'Too many actions. Try again shortly.',
      variant: 'destructive',
    });
  });

  it('a non-JSON 412 still turns the support system off', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 412 }));

    const { toast, onSupportSystemDown } = await perform(action.run);

    expect(toast).toHaveBeenCalledWith({
      title: action.title,
      description: 'Support system temporarily unavailable.',
      variant: 'destructive',
    });
    expect(onSupportSystemDown).toHaveBeenCalledTimes(1);
  });

  it('a coded error shows the backend’s own text', async () => {
    fetchMock.mockResolvedValue(
      Response.json({ error: 'HubSpot rejected the ticket.', code: 'TICKET_ACTION_FAILED' }, { status: 500 }),
    );

    const { toast } = await perform(action.run);

    expect(toast).toHaveBeenCalledWith({
      title: action.title,
      description: 'HubSpot rejected the ticket.',
      variant: 'destructive',
    });
  });

  it('an error the host throws on purpose keeps its message', async () => {
    class SessionGoneError extends Error {}
    fetchMock.mockRejectedValue(new SessionGoneError('Your session ended. Sign in again.'));

    const { toast } = await perform(action.run);

    expect(toast).toHaveBeenCalledWith({
      title: action.title,
      description: 'Your session ended. Sign in again.',
      variant: 'destructive',
    });
  });
});

describe('close: a known code', () => {
  it('TICKET_NOT_FOUND keeps its copy and drops the row', async () => {
    fetchMock.mockResolvedValue(
      Response.json({ error: 'Ticket 52119670862 not found', code: 'TICKET_NOT_FOUND' }, { status: 404 }),
    );

    const { toast, removeTicketFromCache } = await perform(a => a.closeTicket(ticket).then(r => r.closed));

    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: 'This ticket is no longer available.',
      variant: 'destructive',
    });
    expect(removeTicketFromCache).toHaveBeenCalledWith(ticket.id);
  });
});
