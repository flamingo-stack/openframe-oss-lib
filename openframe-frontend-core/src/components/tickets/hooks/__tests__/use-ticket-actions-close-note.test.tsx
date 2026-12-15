/**
 * A close with a resolution note (CU-17tkuw6edpq). Support posts the note
 * first and changes the status second, so a failed close tells the dialog
 * whether the note is already in the conversation (`noteSent`), and the
 * person sees the conversation refreshed and support's own words before a
 * retry that could post the note twice.
 */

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
const NOTE = 'Resolution note to keep';

const loadBalancer502 = () =>
  new Response('<html>Bad Gateway</html>', { status: 502, headers: { 'Content-Type': 'text/html' } });
const closed = () => Response.json({ ok: true, ticket_id: ticket.external_id, status: 'CLOSED' });
const coded = (code: string, error: string, status: number) => Response.json({ error, code }, { status });

/** Support's own text for a status change that failed after the note was posted. */
const AFTER_REPLY_COPY =
  'Your message was sent, but the rest of this update may not have gone through. Check the ticket before asking again, so the message is not sent twice.';
const MAY_HAVE_LANDED =
  'Your message may or may not have reached the ticket. Check the ticket before sending it again.';

function renderActions() {
  const toast = vi.fn();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const invalidate = vi.spyOn(client, 'invalidateQueries');
  const { result } = renderHook(
    () =>
      useTicketActions({
        prependOptimistic: vi.fn(),
        removeOptimistic: vi.fn(),
        removeTicketFromCache: vi.fn(),
        toast,
        onSupportSystemDown: vi.fn(),
      }),
    {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    },
  );
  const run = async <T,>(action: (a: UseTicketActionsReturn) => Promise<T>): Promise<T> => {
    let out: T | undefined;
    await act(async () => {
      out = await action(result.current);
    });
    return out as T;
  };
  /** True when the conversation (engagements) was refetched. */
  const refreshedConversation = () =>
    invalidate.mock.calls.some(([filters]) => JSON.stringify(filters?.queryKey) === '["ticket-engagements"]');
  return { run, toast, invalidate, refreshedConversation, result };
}

/** The `resolution` the n-th request sent (0-based). */
function sentResolution(call: number): unknown {
  const init = fetchMock.mock.calls[call]?.[1];
  const body = JSON.parse(String(init?.body)) as { args: { resolution?: string } };
  return body.args.resolution;
}

beforeEach(() => {
  fetchMock.mockReset();
});

describe('close with a note: refused before support (non-JSON 502), then a retry', () => {
  it('keeps the note for the retry, which closes the ticket with it', async () => {
    fetchMock.mockResolvedValueOnce(loadBalancer502()).mockResolvedValueOnce(closed());
    const { run, toast, refreshedConversation } = renderActions();

    const refused = await run(a => a.closeTicket(ticket, NOTE));

    expect(refused).toEqual({ closed: false, noteSent: false });
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: TOAST_COPY.unconfirmed.reply,
      variant: 'destructive',
    });
    expect(refreshedConversation()).toBe(true);

    const retried = await run(a => a.closeTicket(ticket, NOTE));

    expect(retried).toEqual({ closed: true, noteSent: true });
    expect(sentResolution(0)).toBe(NOTE);
    expect(sentResolution(1)).toBe(NOTE);
    expect(toast).toHaveBeenLastCalledWith(TOAST_COPY.close_success);
  });

  it('a close without a note keeps the status copy and does not refresh the conversation', async () => {
    fetchMock.mockResolvedValueOnce(loadBalancer502());
    const { run, toast, refreshedConversation } = renderActions();

    const refused = await run(a => a.closeTicket(ticket));

    expect(refused).toEqual({ closed: false, noteSent: false });
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: TOAST_COPY.unconfirmed.status,
      variant: 'destructive',
    });
    expect(refreshedConversation()).toBe(false);
  });

  it('a request that gets no answer at all is handled the same way', async () => {
    fetchMock.mockRejectedValueOnce(new TypeError('Load failed'));
    const { run, toast } = renderActions();

    expect(await run(a => a.closeTicket(ticket, NOTE))).toEqual({ closed: false, noteSent: false });
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ description: TOAST_COPY.unconfirmed.reply }));
  });
});

describe('close with a note: HUBSPOT_UPDATE_AFTER_REPLY_FAILED', () => {
  it('reports the note as sent, shows support’s text and refreshes the conversation', async () => {
    fetchMock.mockResolvedValueOnce(coded('HUBSPOT_UPDATE_AFTER_REPLY_FAILED', AFTER_REPLY_COPY, 502));
    const { run, toast, refreshedConversation, result } = renderActions();

    const outcome = await run(a => a.closeTicket(ticket, NOTE));

    expect(outcome).toEqual({ closed: false, noteSent: true });
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: AFTER_REPLY_COPY,
      variant: 'destructive',
    });
    expect(refreshedConversation()).toBe(true);
    // A close failure is not a reply failure: no banner above the composer.
    expect(result.current.replyErrorFor(ticket.external_id)).toBeNull();
  });
});

describe('close with a note: support answers a note-failure code', () => {
  it.each([
    ['HUBSPOT_5XX', 503],
    ['HUBSPOT_REPLY_UNKNOWN', 503],
    ['HUBSPOT_400_VALIDATION', 422],
    ['HUBSPOT_404_THREAD', 410],
  ])('%s shows support’s own text, keeps the note and refreshes the conversation', async (code, status) => {
    fetchMock.mockResolvedValueOnce(coded(code, MAY_HAVE_LANDED, status));
    const { run, toast, refreshedConversation } = renderActions();

    expect(await run(a => a.closeTicket(ticket, NOTE))).toEqual({ closed: false, noteSent: false });
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not close ticket',
      description: MAY_HAVE_LANDED,
      variant: 'destructive',
    });
    expect(refreshedConversation()).toBe(true);
  });

  it('a reply with the same code keeps the lib’s copy', async () => {
    fetchMock.mockResolvedValueOnce(coded('HUBSPOT_5XX', MAY_HAVE_LANDED, 503));
    const { run, toast } = renderActions();

    expect(await run(a => a.sendMessage(ticket, 'Any update?', []))).toBe(false);
    expect(toast).toHaveBeenCalledWith({
      title: 'Could not send message',
      description: "We couldn't reach the support system. Your reply wasn't sent — please retry in a moment.",
      variant: 'destructive',
    });
  });
});

describe('a successful close', () => {
  it('with a note: closed and the note sent', async () => {
    fetchMock.mockResolvedValueOnce(closed());
    const { run } = renderActions();

    expect(await run(a => a.closeTicket(ticket, `  ${NOTE}  `))).toEqual({ closed: true, noteSent: true });
    expect(sentResolution(0)).toBe(NOTE);
  });

  it('without a note: closed, nothing sent as a note', async () => {
    fetchMock.mockResolvedValueOnce(closed());
    const { run } = renderActions();

    expect(await run(a => a.closeTicket(ticket, '   '))).toEqual({ closed: true, noteSent: false });
    expect(sentResolution(0)).toBeUndefined();
  });
});

describe('each action reads only its own failure', () => {
  it('a close after a failed reply does not take the reply’s code', async () => {
    fetchMock
      .mockResolvedValueOnce(coded('HUBSPOT_UPDATE_AFTER_REPLY_FAILED', AFTER_REPLY_COPY, 502))
      .mockResolvedValueOnce(loadBalancer502());
    const { run } = renderActions();

    await run(a => a.sendMessage(ticket, 'Any update?', []));

    expect(await run(a => a.closeTicket(ticket, NOTE))).toEqual({ closed: false, noteSent: false });
  });

  it('a reply after a failed close does not fill the reply banner with the close’s error', async () => {
    fetchMock
      .mockResolvedValueOnce(coded('HUBSPOT_5XX', MAY_HAVE_LANDED, 503))
      .mockResolvedValueOnce(loadBalancer502());
    const { run, result } = renderActions();

    await run(a => a.closeTicket(ticket, NOTE));
    await run(a => a.sendMessage(ticket, 'Any update?', []));

    expect(result.current.replyErrorFor(ticket.external_id)).toBeNull();
  });
});
