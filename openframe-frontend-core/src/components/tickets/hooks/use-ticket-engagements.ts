'use client';

/**
 * Fetch the conversation timeline (Note engagements + attachments) for
 * a single ticket. Powers the drawer's timeline view — separate from
 * `useTicketsList` because the engagements are expensive to fetch
 * (multi-stage HubSpot API calls) and only needed when a row is
 * expanded.
 *
 * Auth: rides `embedAuthedFetch` (same proxy creds as the chat). The
 * server-side route asserts ticket ownership via
 * `ticketBelongsToCustomer` for self-scoped sources before reading
 * notes — a customer can't enumerate another customer's notes by
 * guessing ticket ids.
 */

import {
  focusManager,
  onlineManager,
  type Query,
  type QueryClient,
  type QueryKey,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query';
import { useEffect } from 'react';
import { useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';
import { useChatIdentity } from '../../chat/hooks/use-chat-identity';

const LIST_ENGAGEMENTS_ENDPOINT = '/api/chat/agent/list-engagements';
const RELINK_DELAYS_MS = [2_000, 4_000, 8_000];
/** A re-read's fetch meta: the query keeps it while that fetch runs and resets it when another starts. */
const RELINK_META = {};

interface RelinkBudget {
  /** Each file seen without a link, and whether a read brought its link since. */
  files: Map<string, boolean>;
  /** The query's result count when the re-reads last started. */
  since: number;
  /** The pending re-read. */
  timer?: ReturnType<typeof setTimeout>;
}
const relinkBudgets = new WeakMap<object, RelinkBudget>();

function unlinkedFiles(engagements: readonly TicketEngagement[] | undefined): Set<string> {
  return new Set(
    (engagements ?? []).flatMap(engagement => engagement.attachments.filter(file => !file.url).map(file => file.id)),
  );
}

/**
 * The hub signs a ticket's files on each read, within a short budget, so a file can come without its link. Such a read
 * is followed by up to three more, 2, 4 and 8 s apart, until one brings every link. Runs on every result of the query.
 *
 * - The count belongs to the query: drawers open on the ticket together share it, and opening one after the last was
 *   closed starts over. Failed reads count; replaced reads do not.
 * - A file starts the count over when it first comes without a link, or loses it again after a run is over.
 * - A re-read due while the tab is hidden, the device is offline or another read is on its way is not sent: the next
 *   result schedules the one after it.
 * - A re-read carries {@link RELINK_META} and is not retried, so a run sends at most three requests. Every read that
 *   sends its own request keeps the client's retry.
 */
function scheduleRelink(query: Query<TicketEngagement[], Error>): void {
  clearTimeout(relinkBudgets.get(query)?.timer);
  const unlinked = unlinkedFiles(query.state.data);
  if (unlinked.size === 0) {
    relinkBudgets.delete(query);
    return;
  }
  const results = query.state.dataUpdateCount + query.state.errorUpdateCount;
  const budget = relinkBudgets.get(query) ?? { files: new Map<string, boolean>(), since: results };
  const runOver = results - budget.since > RELINK_DELAYS_MS.length;
  const startsOver = [...unlinked].some(file => {
    const linkedSince = budget.files.get(file);
    return linkedSince === undefined || (runOver && linkedSince);
  });
  for (const file of budget.files.keys()) budget.files.set(file, !unlinked.has(file));
  for (const file of unlinked) budget.files.set(file, false);
  if (startsOver) budget.since = results;
  const delay = RELINK_DELAYS_MS[results - budget.since];
  budget.timer =
    delay === undefined
      ? undefined
      : setTimeout(() => {
          if (
            query.isActive() &&
            query.state.fetchStatus === 'idle' &&
            focusManager.isFocused() &&
            onlineManager.isOnline()
          ) {
            void query.fetch(undefined, { meta: RELINK_META }).catch(() => undefined);
          }
        }, delay);
  relinkBudgets.set(query, budget);
}

/** Whether the host's client would retry this read: its own `retry`, or query-core's three in the browser. */
function hostRetries(queryClient: QueryClient, queryKey: QueryKey, failureCount: number, error: Error): boolean {
  const retry = queryClient.defaultQueryOptions({ queryKey }).retry ?? 3;
  if (typeof retry === 'function') return retry(failureCount, error);
  if (typeof retry === 'number') return failureCount < retry;
  return retry;
}

export interface TicketEngagementFile {
  id: string;
  name: string | null;
  url: string | null;
  mime: string | null;
  size: number | null;
}

export interface TicketEngagement {
  id: string;
  body: string | null;
  authorId: string | null;
  /** Whether this engagement is customer-authored (Custom Channels
   *  Messages — INCOMING direction) or team-authored (Notes + future
   *  OUTGOING messages). Drives avatar variant + the "Customer"/"Support
   *  team" header label in the drawer's conversation thread. */
  authorRole: 'customer' | 'support';
  /** Display name. Server resolves it differently per role:
   *    - `support` (Notes) → HubSpot owner id is resolved to an owner
   *      email, then matched against our `profiles` table; the matched
   *      employee's `full_name` is returned here. Null when the owner
   *      isn't a known Flamingo employee.
   *    - `customer` (Conversations messages) → null on new messages
   *      (drawer renders identity.user.name LIVE for the current
   *      user's own messages). Set only on legacy rows from earlier
   *      migrations. */
  authorName: string | null;
  /** Resolved author email — for `support` it's the HubSpot owner's
   *  email; for `customer` it's the message sender. Used by the
   *  drawer to cross-check "is this me?" against `identity.user.email`. */
  authorEmail: string | null;
  /** Avatar URL. For `support`, resolved from the matched `profiles`
   *  row's `avatar_url`. Null when the owner isn't a known Flamingo
   *  employee. For `customer`, always null on the wire (drawer reads
   *  identity.user.avatarUrl live for own messages). */
  authorAvatarUrl: string | null;
  createdAt: string;
  attachments: TicketEngagementFile[];
}

interface ListEngagementsResponse {
  engagements?: TicketEngagement[];
  count?: number;
}

export interface UseTicketEngagementsReturn {
  engagements: TicketEngagement[];
  isLoading: boolean;
  isFetching: boolean;
  error: Error | null;
  refetch: () => void;
}

export function useTicketEngagements(
  externalTicketId: string | null | undefined,
  enabled = true,
): UseTicketEngagementsReturn {
  const identity = useChatIdentity();
  const identityKey = identity.user?.email ?? 'anon';
  // Endpoint from the runtime config (like every other endpoint); falls back to
  // the bare hub path when unconfigured.
  const listEngagementsEndpoint = useRequiredChatRuntime().endpoints.listEngagementsUrl ?? LIST_ENGAGEMENTS_ENDPOINT;

  // "Will this ticket fetch its timeline once identity is ready?" — i.e. it's a
  // real, non-optimistic ticket the caller enabled. INDEPENDENT of whether
  // identity has resolved yet, so the loading state is correct from the very
  // first render (before `useChatIdentity` settles).
  const fetchable = enabled && !!externalTicketId && !externalTicketId.startsWith('temp-'); // optimistic placeholders have no real id yet

  const queryEnabled = fetchable && identity.authTier !== 'anon' && !!identity.user?.email;
  const queryClient = useQueryClient();
  const queryKey = ['ticket-engagements', externalTicketId, identityKey];
  const queryHash = queryClient.defaultQueryOptions({ queryKey }).queryHash;

  useEffect(
    () =>
      queryClient.getQueryCache().subscribe(event => {
        if (
          event.type === 'updated' &&
          event.query.queryHash === queryHash &&
          (event.action.type === 'success' || event.action.type === 'error')
        ) {
          scheduleRelink(event.query as Query<TicketEngagement[], Error>);
        }
      }),
    [queryClient, queryHash],
  );

  const query = useQuery({
    queryKey,
    enabled: queryEnabled,
    // Caches OFF — same reasoning as `useTicketsList`. The conversation
    // timeline must reflect HubSpot truth on every drawer-open; a stale
    // window risks hiding a freshly-arrived agent reply.
    staleTime: 0,
    gcTime: 0,
    refetchOnMount: 'always',
    refetchOnWindowFocus: true,
    // NO interval polling (deleted 2026-08): new agent replies arrive via
    // `TicketLiveProvider`'s stream-driven invalidation of
    // `['ticket-engagements', id]`; focus/mount refetch is the no-stream
    // fallback.
    retry: (failureCount, error) => {
      const cached = queryClient.getQueryCache().find({ queryKey, exact: true });
      return cached?.state.fetchMeta !== RELINK_META && hostRetries(queryClient, queryKey, failureCount, error);
    },
    queryFn: async (): Promise<TicketEngagement[]> => {
      const response = await embedAuthedFetch(listEngagementsEndpoint, {
        method: 'POST',
        body: JSON.stringify({ ticket_id: externalTicketId }),
      });
      if (!response.ok) {
        const text = await response.text().catch(() => '');
        throw new Error(`list-engagements failed: ${response.status} ${text.slice(0, 200)}`);
      }
      const body = (await response.json()) as ListEngagementsResponse;
      return Array.isArray(body.engagements) ? body.engagements : [];
    },
  });

  return {
    engagements: query.data ?? [],
    // Loading-state truth that prevents the "body → blink → skeleton → data"
    // double-flash. The bug: `useChatIdentity` starts at anon defaults and
    // resolves async, so on the first render `queryEnabled` is false and the
    // OLD `queryEnabled && query.isLoading` returned FALSE — the panel rendered
    // the ticket body, THEN identity resolved, the query enabled, isLoading
    // flipped true → skeleton appeared (the blink), then data landed.
    //
    // Fix: for a fetchable ticket we are "loading" whenever we don't yet have
    // the timeline to show — that includes the window while identity is still
    // resolving (so we skeleton from the FIRST render, never the body) AND the
    // cold query fetch (`data === undefined`). A background poll keeps
    // `query.data` defined, so it never re-flashes the skeleton. Non-fetchable
    // (optimistic/disabled) or a resolved-anon viewer → not loading.
    isLoading: fetchable && (identity.isLoading || (queryEnabled && query.data === undefined)),
    isFetching: query.isFetching,
    error: query.error ?? null,
    refetch: () => {
      void query.refetch();
    },
  };
}
