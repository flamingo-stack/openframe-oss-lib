'use client';

/**
 * The chat's slash commands, as the server lists them: the playbooks a person can type (`chat-protocol/playbook`), for the
 * `/` menu and for the ones the server pins beside the chat list.
 *
 * `fetchSlashCommands` is a stateless wrapper around the host's
 * commands endpoint. The caller threads the URL — the lib never
 * depends on hub-internal route paths.
 *
 * `useSlashCommands` is the React-state version (debounced, cancellable).
 *
 * Types live in `../types/component.types` so the autocomplete
 * dropdown and the chat-side runtime share one source of truth.
 */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';
import type { SlashCommandSummary } from '../types/component.types';

/**
 * Fetch slash-command suggestions for the CURRENT deployment platform,
 * matching id-prefix `prefix`. The chat source is server-resolved — the
 * client sends NO `source` param on the URL.
 *
 * `commandsUrl` is required — supplied by `useChatRuntime().endpoints.commandsUrl`
 * at the call site. NO default value.
 *
 * URL handling: `new URL(commandsUrl, window.location.origin)` works
 * for both relative (e.g. `/api/mingo-guide/commands` → resolved against
 * the embedder origin, proxy handles it) and absolute
 * (e.g. `https://hub.openframe.ai/api/commands` → the base arg is
 * ignored).
 *
 * Auth: rides on `embedAuthedFetch` (same bearer-act-as + 401 self-heal
 * as the chat stream / identity / attachment calls) so a host that runs
 * proxy-impersonation or a refresh-capable auth adapter gets its creds
 * attached here too — no host-side `window.fetch` patch required. Hosts
 * with no adapter fall through to cookie auth unchanged.
 *
 * Returns the parsed `commands` array; on any non-2xx (auth,
 * rate-limit, chat-disabled) returns an empty array — the autocomplete
 * UI silently shows no suggestions rather than surfacing 401/403/429
 * toasts.
 */
export async function fetchSlashCommands(
  prefix: string,
  signal: AbortSignal | undefined,
  commandsUrl: string,
  /** The page's topic: the commands offered on this page come first. */
  topic?: string,
): Promise<SlashCommandSummary[]> {
  try {
    const url = new URL(commandsUrl, window.location.origin);
    if (prefix) url.searchParams.set('q', prefix);
    if (topic) url.searchParams.set('topic', topic);
    // `headers: {}` opts out of the default `Content-Type: application/json`
    // — this is a bare GET with no body, so no content-type is needed.
    const res = await embedAuthedFetch(url.toString(), { signal, headers: {} });
    if (!res.ok) return [];
    const data = (await res.json()) as { commands?: SlashCommandSummary[] };
    return data.commands ?? [];
  } catch (err) {
    // Cancellation (unmount / dep change) MUST propagate so react-query treats
    // it as cancelled, not as a successful empty result. Every OTHER failure
    // (network down, proxy reject, non-JSON body) degrades to "no commands" so
    // a flaky commands endpoint can NEVER break the chat — the autocomplete /
    // onboarding list just renders empty.
    if ((err as Error)?.name === 'AbortError') throw err;
    console.warn('[chat] slash-commands fetch failed, showing none:', err);
    return [];
  }
}

/**
 * Debounced, cancellable React hook. Returns `{ commands, loading }`.
 *
 * `commandsUrl` is required — pass `useChatRuntime().endpoints.commandsUrl`.
 */
/** One shared empty list, so "no commands" keeps a stable identity. */
const NO_COMMANDS: SlashCommandSummary[] = [];

export function useSlashCommands(
  prefix: string | null,
  commandsUrl: string,
): { commands: SlashCommandSummary[]; loading: boolean } {
  // The result carries the prefix it answers. That tag is what makes BOTH
  // outputs derivable: "no prefix" and "a prefix whose answer has not landed
  // yet" are the empty list and the loading flag respectively, so the effect no
  // longer writes either of them synchronously — it used to clear the list AND
  // raise the loading flag from its own body, two render passes per keystroke
  // on a dropdown that is already re-rendering for the keystroke.
  const [answered, setAnswered] = useState<{ prefix: string; commands: SlashCommandSummary[] } | null>(null);
  const commands = prefix != null && answered?.prefix === prefix ? answered.commands : NO_COMMANDS;
  const loading = prefix != null && answered?.prefix !== prefix;

  useEffect(() => {
    if (prefix == null) return undefined;
    let cancelled = false;
    const ctrl = new AbortController();
    // Named async function rather than an async timer callback: `setTimeout`
    // throws away what its callback returns, so a rejection would escape as an
    // unhandled one. The body below already catches its own failures; the
    // handler on the call site is the net for anything else (a throwing state
    // setter), which must not leave `loading` stuck true.
    const runFetch = async () => {
      try {
        const next = await fetchSlashCommands(prefix, ctrl.signal, commandsUrl);
        if (!cancelled) setAnswered({ prefix, commands: next });
      } catch (err) {
        // AbortError on dep-change / unmount is expected; log others.
        if (!cancelled && (err as Error)?.name !== 'AbortError') {
          console.warn('[use-slash-commands] fetch failed:', err);
          // Answer the prefix with an empty list anyway: `loading` is derived
          // from "this prefix has no answer yet", so leaving it unanswered
          // would spin forever instead of degrading to "no commands".
          setAnswered({ prefix, commands: NO_COMMANDS });
        }
      }
    };
    const handle = setTimeout(() => {
      runFetch().catch((err: unknown) => {
        console.warn('[use-slash-commands] unexpected failure:', err);
      });
    }, 150);
    return () => {
      cancelled = true;
      ctrl.abort();
      clearTimeout(handle);
    };
  }, [prefix, commandsUrl]);

  return { commands, loading };
}

/**
 * The full slash-command registry (empty-prefix fetch), shared via
 * react-query so every consumer in one chat surface dedupes to a SINGLE
 * network request.
 *
 * Keyed on `commandsUrl` ALONE — the request sends no `source` param (the
 * hub resolves source server-side), so the URL fully determines the
 * response, and every reader shares the one cache entry.
 *
 * `staleTime`/`gcTime: Infinity` → static per session, so remounting the (close-on-unmount) drawer reads from cache, never
 * refetches.
 *
 * `enabled` gates the live fetch: an idle hub chat (`useSseChatAdapter`'s `active`)
 * never hits the commands endpoint.
 */
export function useSlashCommandRegistry(
  commandsUrl: string,
  options?: { enabled?: boolean },
): { commands: SlashCommandSummary[]; loading: boolean; loaded: boolean } {
  const query = useQuery({
    queryKey: ['chat-slash-commands', commandsUrl],
    queryFn: ({ signal }) => fetchSlashCommands('', signal, commandsUrl),
    enabled: options?.enabled ?? true,
    staleTime: Infinity,
    gcTime: Infinity,
    // The commands registry is non-critical chrome — a failure degrades to an
    // empty registry (handled in `fetchSlashCommands`). Don't retry: settle to
    // the neutral empty state immediately so a flaky endpoint never holds the
    // welcome UI in a loading spinner.
    retry: false,
  });
  return {
    commands: query.data ?? NO_COMMANDS,
    loading: query.isLoading,
    // "Loaded" = the fetch has settled, or it isn't running (disabled).
    loaded: !query.isLoading,
  };
}

/** A command the server pins, as the chip a tap on it is (`sentByChip`). */
export interface PinnedCommand {
  id: string;
  label: string;
  /** Its address (`/what-can-you-do`). */
  playbook: string;
}

export interface PinnedCommands {
  commands: PinnedCommand[];
  /** The commands are still read, so what is pinned is not known yet. */
  loading: boolean;
}

/**
 * The commands the server offers in the chat's own list, beside "Start New Chat" ("What to ask?"): which ones, and what
 * each is called, is the server's to say. Shares the registry's one cache entry.
 */
export function usePinnedCommands(commandsUrl: string | undefined): PinnedCommands {
  const { commands, loading } = useSlashCommandRegistry(commandsUrl ?? '', { enabled: Boolean(commandsUrl) });
  const pinned = useMemo(
    () =>
      commands.flatMap(({ id, label, ref, pinned: isPinned }) =>
        isPinned && ref ? [{ id, label: label ?? ref, playbook: ref }] : [],
      ),
    [commands],
  );
  return { commands: pinned, loading };
}
