'use client';

/**
 * Client-side hook + helper for the per-platform chat empty-state config.
 *
 * The runtime sibling of `use-slash-commands`. Where the in-app (host-mode)
 * chat receives `emptyStateGreeting` / `suggestedQueries` / `enabledRagTableIds`
 * as SSR props, a cross-origin EMBEDDER has no server hop — it fetches the
 * same three values from the host's `/api/docs/empty-state` endpoint (URL
 * threaded via `useChatRuntime().endpoints.emptyStateUrl`).
 *
 * The lib never depends on hub-internal route paths — the caller threads the
 * URL, exactly like `fetchSlashCommands`.
 */

import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import type { PlaybookSummary } from '../../../chat-protocol/playbook';
import { usePageRecord } from '../../../contexts/page-record';
import { usePageTopic } from '../../../contexts/page-topics-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';
import { nameCommandRecord } from '../utils/command-record';

/** A structured empty-state quick-action chip — `{ id, label, prompt }` plus an
 *  optional icon (library-glyph name, uploaded URL, or icon props). Mirrors the
 *  hub's `AiAgentQuickActionChip` / the SSR `guideWelcome.quickActions` shape so
 *  the fetched (embed) and prop-injected (host) paths render identically. */
export interface EmptyStateQuickAction {
  id: string;
  label: string;
  prompt: string;
  iconName?: string | null;
  iconUrl?: string | null;
  iconProps?: Record<string, unknown> | null;
  /** The playbook the chip starts, by its address (`/disk-cleanup`). Absent on a chat that has no playbooks yet. */
  playbook?: string;
  /** The playbook's own line, filled from the page ("This device, 2% free"). */
  description?: string;
}

/** A playbook as the host sends it: its chip's icon beside what every list shows of it (`PlaybookSummary`). */
interface EmptyStatePlaybook extends PlaybookSummary {
  id: string;
  iconName?: string | null;
  iconUrl?: string | null;
  iconProps?: Record<string, unknown> | null;
}

/** An identity icon (agent mode) — library-glyph name, uploaded URL, or icon
 *  props. Resolved via `<EntityIcon>` as the empty-state glyph. */
export interface EmptyStateIcon {
  name?: string | null;
  url?: string | null;
  props?: Record<string, unknown> | null;
}

/** Wire shape of `GET /api/docs/empty-state` (and the FLAT agent config from
 *  `GET /api/ai-agents/[slug]`, a superset). */
export interface EmptyStateConfig {
  /** Agent DISPLAY NAME — shown as the empty-state title + panel header. ONLY
   *  the agent public config (`/api/ai-agents/:slug`) emits this; the platform
   *  empty-state endpoint does NOT, so a non-agent Guide chat keeps its built-in
   *  "Guide Mode Chat" / "Mingo Guide" copy. */
  name: string | null;
  /** Agent identity ICON — the configurable glyph shown on the empty state.
   *  Same agent-only provenance as `name`. Null → built-in Mingo mark. */
  icon: EmptyStateIcon | null;
  /** Admin-edited greeting (`chat_admin_personas.empty_state_greeting`).
   *  Null → caller falls back to the explicit prop / in-code default. */
  greeting: string | null;
  /** Override-aware enabled RAG-table ids — the chip-catalog filter. */
  enabledRagTableIds: string[];
  /** The empty-state chips WITH icons: the playbooks the page and its record are offered, or the admin-curated quick
   *  actions of a chat that has no playbooks yet (`chipsOf`: no reader needs to know which). This is the
   *  primary field both endpoints emit; the chat prefers it over
   *  `suggestedQueries` so embed chips carry icons (matches the host SSR path). */
  quickActions: EmptyStateQuickAction[];
  /** Legacy string-only starter prompts (= `quickActions.map(q => q.prompt)` on
   *  the agent endpoint; absent on the empty-state endpoint). Kept as a fallback
   *  for older backends that emit only strings. */
  suggestedQueries: string[];
}

const EMPTY_STATE_FALLBACK: EmptyStateConfig = {
  name: null,
  icon: null,
  greeting: null,
  enabledRagTableIds: [],
  quickActions: [],
  suggestedQueries: [],
};

/**
 * Fetch the empty-state config for the CURRENT deployment platform. The
 * chat source is server-resolved — the client sends NO `source` param.
 *
 * URL + auth handling mirror `fetchSlashCommands`: `new URL(url, origin)`
 * supports relative (proxied) and absolute paths, and `embedAuthedFetch`
 * attaches the same bearer-act-as + 401 self-heal as every other endpoint.
 *
 * On any non-2xx (auth / rate-limit / chat-disabled) returns the neutral
 * fallback so the empty state silently renders in-code defaults rather than
 * surfacing 401/403/429 toasts.
 */
export async function fetchEmptyStateConfig(
  signal: AbortSignal | undefined,
  emptyStateUrl: string,
): Promise<EmptyStateConfig> {
  try {
    const url = new URL(emptyStateUrl, window.location.origin);
    // Bare GET, no body → opt out of the default `Content-Type: application/json`.
    const res = await embedAuthedFetch(url.toString(), { signal, headers: {} });
    if (!res.ok) {
      // 401/403/429/404 are expected (auth / rate-limit / chat-disabled) and stay
      // silent. A 5xx is a real backend/proxy fault: still fall back gracefully so
      // the empty state renders, but log it so operators can distinguish a broken
      // empty-state proxy from "admin configured nothing".
      if (res.status >= 500) {
        console.error(`[chat] empty-state config fetch failed (${res.status}): ${url.pathname}`);
      }
      return EMPTY_STATE_FALLBACK;
    }
    const data = (await res.json()) as (Partial<EmptyStateConfig> & { playbooks?: EmptyStatePlaybook[] }) | null;
    return {
      name: data?.name ?? null,
      icon: data?.icon ?? null,
      greeting: data?.greeting ?? null,
      enabledRagTableIds: data?.enabledRagTableIds ?? [],
      quickActions: chipsOf(data?.playbooks ?? [], data?.quickActions ?? []),
      suggestedQueries: data?.suggestedQueries ?? [],
    };
  } catch (err) {
    // Cancellation (unmount / dep change) MUST propagate so react-query treats
    // it as cancelled. Every OTHER failure (network down, proxy reject, non-JSON
    // body) degrades to the neutral fallback so a flaky empty-state endpoint can
    // NEVER break the chat — the empty state just renders the in-code defaults.
    if ((err as Error)?.name === 'AbortError') throw err;
    console.warn('[chat] empty-state config fetch failed, using neutral defaults:', err);
    return EMPTY_STATE_FALLBACK;
  }
}

/**
 * The empty-state URL for the page the chat is on: the host's endpoint with the
 * page's `topic` (its path: `/pricing`, `/`), which the host uses to place
 * the quick actions (that topic's first, then the ones written for no topic,
 * never another topic's), and with the one `record` the page is about, whose
 * playbooks come filled in. Neither: the endpoint as given.
 */
export function emptyStateUrlForTopic(emptyStateUrl: string, topic?: string | null, record?: string | null): string {
  const asked = new URLSearchParams({ ...(topic ? { topic } : {}), ...(record ? { record } : {}) }).toString();
  if (!asked) return emptyStateUrl;
  return `${emptyStateUrl}${emptyStateUrl.includes('?') ? '&' : '?'}${asked}`;
}

/** The chips to draw: the playbooks when the chat has any for this page, else its quick actions. */
function chipsOf(playbooks: EmptyStatePlaybook[], quickActions: EmptyStateQuickAction[]): EmptyStateQuickAction[] {
  if (playbooks.length === 0) return quickActions;
  return playbooks.map(playbook => ({
    id: playbook.id,
    label: playbook.title,
    prompt: playbook.prompt,
    playbook: playbook.ref,
    iconName: playbook.iconName,
    iconUrl: playbook.iconUrl,
    iconProps: playbook.iconProps,
    ...(playbook.subtitle ? { description: playbook.subtitle } : {}),
  }));
}

/**
 * Shared empty-state config (single fetch per chat surface), via react-query
 * so every consumer dedupes to ONE request. The request carries the topic of
 * the page on screen, read from its address (`usePageTopic`), so the host
 * places the quick actions for it. Keyed on the URL ALONE (the endpoint plus
 * the topic, `emptyStateUrlForTopic`) — the request
 * sends no `source` param (resolved server-side), so the URL fully determines
 * the response: each topic is read once per session.
 *
 * `staleTime`/`gcTime: Infinity` → static per session (toggling modes or
 * remounting the drawer reads from cache, never refetches).
 *
 * `enabled` gates the live fetch: pass `false` (e.g. when `emptyStateUrl` is
 * unset, host-mode) to skip the network call entirely; the hook then returns
 * the neutral fallback and `loaded: true`.
 */
export function useEmptyStateConfig(
  emptyStateUrl: string | undefined,
  options?: {
    enabled?: boolean;
    /** False for a reader of the chat's identity (name, icon): it is the same on every record, so one record's page is
     *  not a read of its own. Default true. */
    forPageRecord?: boolean;
  },
): { config: EmptyStateConfig; loading: boolean; loaded: boolean } {
  const enabled = (options?.enabled ?? true) && !!emptyStateUrl;
  const topic = usePageTopic();
  const pageRecord = usePageRecord();
  const record = options?.forPageRecord === false ? null : pageRecord;
  const url = emptyStateUrl ? emptyStateUrlForTopic(emptyStateUrl, topic, record?.uri) : undefined;
  const query = useQuery({
    queryKey: ['chat-empty-state', url],
    queryFn: ({ signal }) => fetchEmptyStateConfig(signal, url as string),
    enabled,
    staleTime: Infinity,
    gcTime: Infinity,
    // The empty-state config is non-critical chrome — a failure degrades to the
    // neutral fallback (handled in `fetchEmptyStateConfig`). Don't retry: settle
    // immediately so a flaky endpoint never holds the welcome in a spinner.
    retry: false,
  });
  // The hub writes a command about the page's record with its address; the page knows its name.
  const config = useMemo(() => {
    const read = query.data ?? EMPTY_STATE_FALLBACK;
    if (!record?.name) return read;
    const quickActions = read.quickActions.map(chip => ({ ...chip, prompt: nameCommandRecord(chip.prompt, record) }));
    return { ...read, quickActions };
  }, [query.data, record]);
  return {
    config,
    loading: query.isLoading && enabled,
    // "Loaded" = settled, or not running (disabled / no URL).
    loaded: !enabled || !query.isLoading,
  };
}
