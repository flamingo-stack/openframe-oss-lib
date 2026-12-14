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
    // The hub posts the note as a message before it changes the status, so a close with a note may have
    // gone through as far as the note: it gets the reply's copy, not the status change's.
    name: 'close with a note',
    title: 'Could not close ticket',
    copy: TOAST_COPY.unconfirmed.reply,
    run: (a: UseTicketActionsReturn) => a.closeTicket(ticket, 'Solved'),
  },
  {
    name: 'reopen',
    title: 'Could not reopen ticket',
    copy: TOAST_COPY.unconfirmed.status,
    run: (a: UseTicketActionsReturn) => a.reopenTicket(ticket),
  },
  {
    name: 'close without a note',
    title: 'Could not close ticket',
    copy: TOAST_COPY.unconfirmed.status,
    run: (a: UseTicketActionsReturn) => a.closeTicket(ticket),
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

describe.each([ACTIONS[0], ACTIONS[2]])('$name: the backend’s own answers keep their messages', action => {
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

    const { toast, removeTicketFromCache } = await perform(a => a.closeTicket(ticket));

    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: 'This ticket is no longer available.',
      variant: 'destructive',
    });
    expect(removeTicketFromCache).toHaveBeenCalledWith(ticket.id);
  });
});

/** The hub's answer when it posted the close's note and then failed to change the status. */
const NOTE_POSTED_ANSWER = {
  error:
    'Your message was sent, but the rest of this update may not have gone through. Check the ticket before asking again, so the message is not sent twice.',
  code: 'HUBSPOT_UPDATE_AFTER_REPLY_FAILED',
};

describe('close with a note: the note on a failure', () => {
  async function closeWithNote() {
    const onResolutionPosted = vi.fn();
    const rendered = renderActions();
    const invalidate = vi.spyOn(rendered.client, 'invalidateQueries');
    let ok: boolean | undefined;
    await act(async () => {
      ok = await rendered.result.current.closeTicket(ticket, 'Solved', { onResolutionPosted });
    });
    const engagementsRefreshed = invalidate.mock.calls.some(
      ([filters]) => filters?.queryKey?.[0] === 'ticket-engagements',
    );
    return { ...rendered, ok, onResolutionPosted, engagementsRefreshed };
  }

  it('HUBSPOT_UPDATE_AFTER_REPLY_FAILED says the note went out, drops it from the dialog and refreshes the conversation', async () => {
    fetchMock.mockResolvedValue(Response.json(NOTE_POSTED_ANSWER, { status: 502 }));

    const { ok, toast, onResolutionPosted, engagementsRefreshed } = await closeWithNote();

    expect(ok).toBe(false);
    expect(onResolutionPosted).toHaveBeenCalledTimes(1);
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: NOTE_POSTED_ANSWER.error,
      variant: 'destructive',
    });
    expect(engagementsRefreshed).toBe(true);
  });

  it.each(NOT_THE_BACKENDS)('$name keeps the note and refreshes the conversation', async ({ answer }) => {
    answer();

    const { ok, onResolutionPosted, engagementsRefreshed } = await closeWithNote();

    expect(ok).toBe(false);
    expect(onResolutionPosted).not.toHaveBeenCalled();
    expect(engagementsRefreshed).toBe(true);
  });

  it('a successful close does not call onResolutionPosted: the caller clears the note itself', async () => {
    fetchMock.mockResolvedValue(Response.json({ ok: true, ticket_id: ticket.external_id, status: 'CLOSED' }));

    const { ok, onResolutionPosted } = await closeWithNote();

    expect(ok).toBe(true);
    expect(onResolutionPosted).not.toHaveBeenCalled();
  });
});

describe('close without a note', () => {
  it('does not refresh the conversation on a failure: nothing could have been posted', async () => {
    fetchMock.mockResolvedValue(new Response('<html>502</html>', { status: 502 }));
    const rendered = renderActions();
    const invalidate = vi.spyOn(rendered.client, 'invalidateQueries');

    await act(async () => {
      await rendered.result.current.closeTicket(ticket);
    });

    expect(invalidate).not.toHaveBeenCalled();
  });
});

/** The hub posts a close's note as a reply first, so a close with a note can fail with a reply code. The lib's
 *  copy for those codes is written for a reply ("Your reply wasn't sent"); the hub's own text speaks of the
 *  message, and may say it could have landed. */
const REPLY_CODE_ANSWERS = [
  {
    code: 'HUBSPOT_5XX',
    status: 503,
    error: 'Your message may or may not have reached the ticket. Check the ticket before sending it again.',
  },
  { code: 'HUBSPOT_REPLY_UNKNOWN', status: 503, error: 'Your message was not sent. Please try again in a moment.' },
  {
    code: 'HUBSPOT_400_VALIDATION',
    status: 422,
    error: 'HubSpot refused this message, so it was not sent. Rephrase it or remove the attachments, and try again.',
  },
  {
    code: 'HUBSPOT_404_THREAD',
    status: 410,
    error:
      'This conversation is no longer accepting replies, so your message was not sent. Open a new ticket to continue.',
  },
] as const;

describe('close with a note: a reply code', () => {
  it.each(REPLY_CODE_ANSWERS)(
    '$code shows support’s own text, keeps the note and refreshes the conversation',
    async ({ code, status, error }) => {
      fetchMock.mockResolvedValue(Response.json({ error, code }, { status }));
      const onResolutionPosted = vi.fn();
      const rendered = renderActions();
      const invalidate = vi.spyOn(rendered.client, 'invalidateQueries');

      await act(async () => {
        await rendered.result.current.closeTicket(ticket, 'Solved', { onResolutionPosted });
      });

      expect(rendered.toast).toHaveBeenCalledWith({
        title: 'Could not close ticket',
        description: error,
        variant: 'destructive',
      });
      expect(onResolutionPosted).not.toHaveBeenCalled();
      expect(invalidate.mock.calls.some(([filters]) => filters?.queryKey?.[0] === 'ticket-engagements')).toBe(true);
    },
  );

  it('a reply keeps the lib’s own copy for the same code', async () => {
    const [answer] = REPLY_CODE_ANSWERS;
    fetchMock.mockResolvedValue(Response.json({ error: answer.error, code: answer.code }, { status: answer.status }));

    const { toast } = await perform(a => a.sendMessage(ticket, 'Any update?', []));

    expect(toast).toHaveBeenCalledWith({
      title: 'Could not send message',
      description: "We couldn't reach the support system. Your reply wasn't sent — please retry in a moment.",
      variant: 'destructive',
    });
  });
});
