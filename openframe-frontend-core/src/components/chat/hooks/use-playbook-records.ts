'use client';

/**
 * The hub's own records a playbook's command or form can name (`<commandsUrl>/records`), found while the person types
 * a page at a time. An OpenFrame record is never searched here: the host lists it (`RecordPicker`). A search that fails
 * offers nothing: what was typed can still be sent, and the hub says whether it names a record.
 */

import { useCallback, useEffect, useRef, useState } from 'react';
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
  /** The page of them, from 1, and how many it holds; the hub's own size when absent. */
  page?: number;
  pageSize?: number;
  signal?: AbortSignal;
}

/** One page of the records a search finds, and whether another follows. */
export interface PlaybookRecordPage {
  options: ChatPlaybookOption[];
  hasMore: boolean;
}

async function searchHubRecords(commandsUrl: string, search: PlaybookRecordSearch): Promise<PlaybookRecordPage | null> {
  const url = new URL(`${commandsUrl.replace(/\/+$/, '')}/records`, window.location.origin);
  url.searchParams.set('name', search.command);
  if (search.input) url.searchParams.set('input', search.input);
  if (search.query) url.searchParams.set('q', search.query);
  if (search.page && search.page > 1) url.searchParams.set('page', String(search.page));
  if (search.pageSize) url.searchParams.set('pageSize', String(search.pageSize));
  const response = await embedAuthedFetch(url.toString(), { signal: search.signal, headers: {} });
  if (!response.ok) return null;
  const body = unwrapEnvelope(await response.json().catch(() => null));
  return isRecord(body) ? { options: parsePlaybookOptions(body.records), hasMore: body.hasMore === true } : null;
}

const NO_RECORDS: PlaybookRecordPage = { options: [], hasMore: false };

/** A page of the records a search finds; null when it failed, so an answer that is kept is never a failure. Only an abort rejects. */
export async function searchPlaybookRecords(
  runtime: ChatRuntime | null,
  search: PlaybookRecordSearch,
): Promise<PlaybookRecordPage | null> {
  try {
    return runtime ? await searchHubRecords(runtime.endpoints.commandsUrl, search) : NO_RECORDS;
  } catch (err) {
    if ((err as Error)?.name === 'AbortError') throw err;
    console.warn('[chat] playbook record search failed, offering none:', err);
    return null;
  }
}

/** What one search has read so far. */
interface ReadSoFar extends PlaybookRecordPage {
  /** The search it answers. */
  key: string;
  page: number;
}

/** The records for one list, for what is typed in its search (its caller waits for the typing to rest), and the next
 *  page of them when the list asks. */
export function usePlaybookRecords(search: Omit<PlaybookRecordSearch, 'signal' | 'page'>): {
  options: ChatPlaybookOption[];
  loading: boolean;
  hasMore: boolean;
  loadingMore: boolean;
  loadMore: () => void;
} {
  const runtime = useChatRuntime();
  const key = JSON.stringify([
    search.command,
    search.source,
    search.input ?? null,
    search.query,
    search.pageSize ?? null,
  ]);
  const [answered, setAnswered] = useState<ReadSoFar | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const nextPage = useRef<AbortController | null>(null);
  const run = useCallback(
    (wanted: string, page: number, signal: AbortSignal) => {
      const [command, source, input, query, pageSize] = JSON.parse(wanted) as [
        string,
        string,
        string | null,
        string,
        number | null,
      ];
      return searchPlaybookRecords(runtime, {
        command,
        source,
        query,
        page,
        signal,
        ...(input ? { input } : {}),
        ...(pageSize ? { pageSize } : {}),
      });
    },
    [runtime],
  );

  useEffect(() => {
    const ctrl = new AbortController();
    run(key, 1, ctrl.signal).then(
      found => {
        if (!ctrl.signal.aborted) setAnswered({ key, page: 1, ...(found ?? NO_RECORDS) });
      },
      // Only an abort rejects: the next keystroke's search answers instead.
      () => {},
    );
    return () => {
      ctrl.abort();
      // A page still on its way answers the words before.
      nextPage.current?.abort();
      nextPage.current = null;
      setLoadingMore(false);
    };
  }, [key, run]);

  const current = answered?.key === key ? answered : null;
  const loadMore = useCallback(() => {
    if (!current?.hasMore || nextPage.current) return;
    const ctrl = new AbortController();
    nextPage.current = ctrl;
    setLoadingMore(true);
    run(current.key, current.page + 1, ctrl.signal).then(
      found => {
        if (ctrl.signal.aborted) return;
        nextPage.current = null;
        setLoadingMore(false);
        // A page that failed leaves the list as it is: scrolling to its end asks again.
        if (found) setAnswered(held => (held?.key === current.key ? withPage(held, found) : held));
      },
      () => {},
    );
  }, [current, run]);

  return {
    // The last answer stays listed while the next one is read, so the list never blinks empty between keystrokes.
    options: answered?.options ?? NO_RECORDS.options,
    loading: current === null,
    hasMore: current?.hasMore ?? false,
    loadingMore,
    loadMore,
  };
}

/** The list with its next page; a record that moved between two reads is listed once. */
function withPage(held: ReadSoFar, next: PlaybookRecordPage): ReadSoFar {
  const listed = new Set(held.options.map(option => option.value));
  return {
    ...held,
    page: held.page + 1,
    hasMore: next.hasMore,
    options: [...held.options, ...next.options.filter(option => !listed.has(option.value))],
  };
}
