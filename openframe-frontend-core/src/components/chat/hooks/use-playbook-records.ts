'use client';

/**
 * The hub's own records a playbook's command or form can name (`<commandsUrl>/records`), found while the person types
 * (at most eight). An OpenFrame record is never searched here: the host lists it (`RecordPicker`). A search that fails
 * offers nothing: what was typed can still be sent, and the hub says whether it names a record.
 */

import { useCallback, useEffect, useState } from 'react';
import { type ChatPlaybookOption, parsePlaybookOptions } from '../../../chat-protocol/playbook';
import { isRecord, unwrapEnvelope } from '../../../chat-protocol/wire-narrow';
import { type ChatRuntime, useChatRuntime } from '../../../contexts/chat-runtime-context';
import { embedAuthedFetch } from '../../../utils/embed-authed-fetch';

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

async function searchHubRecords(
  commandsUrl: string,
  search: PlaybookRecordSearch,
): Promise<ChatPlaybookOption[] | null> {
  const url = new URL(`${commandsUrl.replace(/\/+$/, '')}/records`, window.location.origin);
  url.searchParams.set('name', search.command);
  if (search.input) url.searchParams.set('input', search.input);
  if (search.query) url.searchParams.set('q', search.query);
  const response = await embedAuthedFetch(url.toString(), { signal: search.signal, headers: {} });
  if (!response.ok) return null;
  const body = unwrapEnvelope(await response.json().catch(() => null));
  return isRecord(body) ? parsePlaybookOptions(body.records) : null;
}

/** The records a search finds; null when it failed, so an answer that is kept is never a failure. Only an abort rejects. */
export async function searchPlaybookRecords(
  runtime: ChatRuntime | null,
  search: PlaybookRecordSearch,
): Promise<ChatPlaybookOption[] | null> {
  try {
    return runtime ? await searchHubRecords(runtime.endpoints.commandsUrl, search) : [];
  } catch (err) {
    if ((err as Error)?.name === 'AbortError') throw err;
    console.warn('[chat] playbook record search failed, offering none:', err);
    return null;
  }
}

const NO_OPTIONS: ChatPlaybookOption[] = [];

/** The records for one list, for what is typed in its search (its caller waits for the typing to rest). */
export function usePlaybookRecords(search: Omit<PlaybookRecordSearch, 'signal'>): {
  options: ChatPlaybookOption[];
  loading: boolean;
} {
  const runtime = useChatRuntime();
  const key = JSON.stringify([search.command, search.source, search.input ?? null, search.query]);
  const [answered, setAnswered] = useState<{ key: string; options: ChatPlaybookOption[] } | null>(null);
  const run = useCallback(
    (wanted: string, signal: AbortSignal) => {
      const [command, source, input, query] = JSON.parse(wanted) as [string, string, string | null, string];
      return searchPlaybookRecords(runtime, { command, source, query, signal, ...(input ? { input } : {}) });
    },
    [runtime],
  );

  useEffect(() => {
    const ctrl = new AbortController();
    run(key, ctrl.signal).then(
      options => {
        if (!ctrl.signal.aborted) setAnswered({ key, options: options ?? NO_OPTIONS });
      },
      // Only an abort rejects: the next keystroke's search answers instead.
      () => {},
    );
    return () => ctrl.abort();
  }, [key, run]);

  return {
    // The last answer stays listed while the next one is read, so the list never blinks empty between keystrokes.
    options: answered?.options ?? NO_OPTIONS,
    loading: answered?.key !== key,
  };
}
