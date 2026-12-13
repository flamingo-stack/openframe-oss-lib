'use client';

/**
 * The records a playbook's command or form can name, found while the person types (at most eight).
 *
 * ONE rule for where they are searched: an OpenFrame record (`device`, `ticket`) by the host itself
 * (`ChatRuntime.searchOpenFrameRecords`), with the person's own access, so its name never goes to the hub; anything else
 * is the hub's content, searched by the hub (`<commandsUrl>/records`). A search that fails offers nothing: what was
 * typed can still be sent, and the server says whether it names a record.
 */

import { useCallback, useEffect, useState } from 'react';
import { openFrameRecordKindOf } from '../../../chat-protocol/openframe-record-types';
import { type ChatPlaybookOption, parsePlaybookOptions } from '../../../chat-protocol/playbook';
import { isRecord, unwrapEnvelope } from '../../../chat-protocol/wire-narrow';
import { type ChatRuntime, useChatRuntime } from '../../../contexts/chat-runtime-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';

const SEARCH_DEBOUNCE_MS = 200;

export interface PlaybookRecordSearch {
  /** The command's name, without its slash. */
  command: string;
  /** Where the record comes from: a hub source id, or an OpenFrame record type. */
  source: string;
  /** An input of the playbook that picks a record of its own; absent for the record after the command. */
  input?: string;
  /** What is typed so far; empty for the first ones. */
  query: string;
  signal?: AbortSignal;
}

async function searchHubRecords(commandsUrl: string, search: PlaybookRecordSearch): Promise<ChatPlaybookOption[]> {
  const url = new URL(`${commandsUrl.replace(/\/+$/, '')}/records`, window.location.origin);
  url.searchParams.set('name', search.command);
  if (search.input) url.searchParams.set('input', search.input);
  if (search.query) url.searchParams.set('q', search.query);
  const response = await embedAuthedFetch(url.toString(), { signal: search.signal, headers: {} });
  if (!response.ok) return [];
  const body = unwrapEnvelope(await response.json().catch(() => null));
  return isRecord(body) ? parsePlaybookOptions(body.records) : [];
}

export async function searchPlaybookRecords(
  runtime: ChatRuntime | null,
  search: PlaybookRecordSearch,
): Promise<ChatPlaybookOption[]> {
  const kind = openFrameRecordKindOf(search.source);
  try {
    if (kind) {
      return (await runtime?.searchOpenFrameRecords?.({ kind, query: search.query, signal: search.signal })) ?? [];
    }
    return runtime ? await searchHubRecords(runtime.endpoints.commandsUrl, search) : [];
  } catch (err) {
    if ((err as Error)?.name === 'AbortError') throw err;
    console.warn('[chat] playbook record search failed, offering none:', err);
    return [];
  }
}

const NO_OPTIONS: ChatPlaybookOption[] = [];

/** The records for one field, for what is typed in it. `search` null: the field searches nothing (its options are given). */
export function usePlaybookRecords(search: Omit<PlaybookRecordSearch, 'signal'> | null): {
  options: ChatPlaybookOption[];
  loading: boolean;
} {
  const runtime = useChatRuntime();
  const key = search ? JSON.stringify([search.command, search.source, search.input ?? null, search.query]) : null;
  const [answered, setAnswered] = useState<{ key: string; options: ChatPlaybookOption[] } | null>(null);
  const run = useCallback(
    (wanted: string, signal: AbortSignal) => {
      const [command, source, input, query] = JSON.parse(wanted) as [string, string, string | null, string];
      return searchPlaybookRecords(runtime, { command, source, query, signal, ...(input ? { input } : {}) });
    },
    [runtime],
  );

  useEffect(() => {
    if (key === null) return undefined;
    const ctrl = new AbortController();
    const handle = setTimeout(() => {
      run(key, ctrl.signal).then(
        options => {
          if (!ctrl.signal.aborted) setAnswered({ key, options });
        },
        // Only an abort rejects: the next keystroke's search answers instead.
        () => {},
      );
    }, SEARCH_DEBOUNCE_MS);
    return () => {
      clearTimeout(handle);
      ctrl.abort();
    };
  }, [key, run]);

  return {
    // The last answer stays listed while the next one is read, so the list never blinks empty between keystrokes.
    options: key === null ? NO_OPTIONS : (answered?.options ?? NO_OPTIONS),
    loading: key !== null && answered?.key !== key,
  };
}
