'use client';

/**
 * `useRecordSearch` — debounced RAG-search hook against `/api/search`.
 *
 * Pure fetch + navigation glue. Embedders can mount this directly
 * (any host with a reverse-proxy that exposes `/api/search` will
 * work). Hub callers wire it into the lib `<RecordSearchBar>` for the
 * canonical typeahead dropdown.
 *
 * ## What moved from hub to lib
 *
 * Lifted from `multi-platform-hub/hooks/use-docs.ts:useRecordSearch`. Two
 * hub-only concerns are now optional injection points instead of
 * direct imports:
 *
 *   - `useDocNavigation()` (hub's in-page doc-tree swap) → optional
 *     `onInPageSwap?: (path: string) => boolean` config callback. When
 *     present and returns true, the hook treats a same-origin result
 *     click as "handled in-page"; when absent or returns false, the
 *     click goes through the one navigation executor.
 *   - `traceCompose` (hub-only telemetry) → dropped. The lib has no
 *     equivalent runtime-context yet; bring it back when there is one.
 *
 * Everything else (debounce, `useChatRuntime` for embed-mode short-
 * circuit, the action-resolver + result-mapper) is
 * now lib-resident.
 *
 * ## Result hrefs go through the content-href seam
 *
 * A row's href is NOT the server's `url` verbatim: when the
 * host wires `runtime.composeContentUrl` (or passes `composeContentUrl`
 * here), the row is re-resolved through it — the SAME seam the catalog
 * cards and the chat entity cards use. So a host that serves onboarding
 * guides at `/help-center/onboarding-guides/<slug>` gets that path from
 * the dropdown too, instead of bouncing the user to the canonical hub
 * URL. Unwired hosts use the url as given.
 */

import { useState, useEffect, useCallback } from 'react';
import { recordSearchFieldsOf } from '../../../chat-protocol/message-decoder';
import type { RecordSearchResult } from '../../../chat-protocol/record-search';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { useDebounce } from '../../../hooks/ui/use-debounce';
import type { ComposeContentUrl } from '../../../utils/content-href';
import { contentFetch } from '../../../utils/embed-content-fetch';
import { ASK_AI_OPEN_WITH_REF_EVENT } from '../../chat/utils/ask-ai-events';
import { executeNavigationImperative, executeNewTabNavigation } from '../../chat/utils/execute-navigation';
import type { SearchResult } from '../../ui/search-input';
import { mapRecordSearchResults } from './map-record-search-results';
import { resolveSearchResultAction } from './resolve-search-result-action';

export interface UseRecordSearchConfig {
  /** Discriminator passed to `/api/search?source=` (e.g.
   *  `'openframe'`). Embedders set it to whatever discriminator their
   *  reverse-proxy expects. */
  source: string;
  /** Base route prefix this search lives under (e.g. `'/onboarding-guides'`).
   *  When a result's href starts with `${baseRoute}/`, the hook
   *  attempts the optional in-page swap path before falling through
   *  to a full nav. */
  baseRoute: string;
  /** Optional `RagTableConfig.id` list to narrow the search to specific
   *  tables (e.g. `['onboarding-guides']`). Forwarded to
   *  `/api/search?tableIds=…` which intersects with the source's
   *  standing set. */
  tableIds?: string[];
  /** Optional in-page swap callback. When the result's href is under
   *  `baseRoute` AND this callback returns true, the hook treats the
   *  click as handled in-page (no router push). Hub's
   *  `<DocumentationSection>` wires this to
   *  `useDocNavigation().navigate(path)`. */
  onInPageSwap?: (path: string) => boolean;
  /** Optional endpoint override. Defaults to `'/api/search'`
   *  (the hub's reverse-proxy route). Embedders with a different
   *  path can override. */
  searchEndpoint?: string;
  /** Optional content-href seam override. Same fall-back chain as
   *  `searchEndpoint`: prop → `runtime.composeContentUrl` → none. Wired,
   *  it makes a result row honor the host's `hostedTypes` / `overrides`
   *  instead of navigating to the RAG's canonical hub URL — so a row
   *  lands where the catalog card for the same entity lands. */
  composeContentUrl?: ComposeContentUrl;
}

/** One shared empty array, so "no matches" keeps a stable identity. */
const NO_RESULTS: SearchResult[] = [];

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

/** `Array.isArray` narrows `unknown` to `any[]`; this keeps the elements `unknown`. */
function isUnknownArray(value: unknown): value is readonly unknown[] {
  return Array.isArray(value);
}

function readString(source: Record<string, unknown>, key: string): string | undefined {
  const value = source[key];
  return typeof value === 'string' ? value : undefined;
}

/**
 * Decode `/api/search`'s `{ success, data }` envelope.
 *
 * `Response.json()` is typed `any`, so the rows used to reach
 * `mapRecordSearchResults` through an `as RecordSearchResult[]` that asserted a
 * shape nothing had checked. `title` is the one that bites: a row with none
 * renders as a blank entry in the dropdown. Such rows are dropped; the rest of
 * the result set still lists.
 *
 * Returns null when the envelope itself is not a successful result set.
 */
function toRecordSearchResults(payload: unknown): RecordSearchResult[] | null {
  if (!isRecord(payload) || !payload.success || !isUnknownArray(payload.data)) return null;

  const rows: RecordSearchResult[] = [];
  for (const entry of payload.data) {
    if (!isRecord(entry)) continue;
    const { sourceId, title, url } = recordSearchFieldsOf(entry);
    if (!title) continue;
    rows.push({
      sourceId,
      title,
      ...(url ? { url } : {}),
      type: entry.type === 'folder' ? 'folder' : 'file',
      snippet: readString(entry, 'snippet') ?? '',
      matchType: entry.matchType === 'title' ? 'title' : 'content',
    });
  }
  return rows;
}

export function useRecordSearch(config: UseRecordSearchConfig) {
  const { source, baseRoute, tableIds, onInPageSwap, searchEndpoint, composeContentUrl } = config;
  const tableIdsKey = tableIds && tableIds.length > 0 ? tableIds.join(',') : '';

  // Optional chat-runtime read — when present and mode='embed' the
  // search-result row click short-circuits to a new-tab open against
  // the absolutized URL. Null/host preserves today's behavior.
  // Also used as the proxy-prefix fallback for `searchEndpoint`, matching
  // how tickets resolves `findTicketUrl`.
  const runtime = useChatRuntime();
  const resolvedSearchEndpoint = searchEndpoint ?? runtime?.endpoints.searchUrl ?? '/api/search';
  // Content-href seam, same prop → runtime → none chain. Threading it into
  // `resolveSearchResultAction` is what makes the dropdown obey the host's
  // route map; without it the row navigates to the RAG's canonical hub URL
  // even when the host serves that content in-app under a different path.
  const resolvedComposeContentUrl = composeContentUrl ?? runtime?.composeContentUrl;

  const [query, setQuery] = useState('');
  const [results, setResults] = useState<SearchResult[]>(NO_RESULTS);
  const [isFetching, setIsFetching] = useState(false);
  const debouncedQuery = useDebounce(query, 300);

  // Falling below the two-character floor empties the dropdown. Adjusted while
  // rendering (React's documented pattern for a reset the render already has
  // the answer to) rather than from an effect, which committed one more frame
  // of the previous matches under a query that no longer searches for them.
  const searchable = debouncedQuery.trim().length >= 2;
  const [wasSearchable, setWasSearchable] = useState(searchable);
  if (wasSearchable !== searchable) {
    setWasSearchable(searchable);
    if (!searchable) {
      setResults(NO_RESULTS);
      setIsFetching(false);
    }
  }

  useEffect(() => {
    if (!searchable) return undefined;

    let cancelled = false;

    async function fetchResults() {
      setIsFetching(true);
      try {
        const params = new URLSearchParams({
          q: debouncedQuery,
          source,
          limit: '10',
        });
        if (tableIdsKey) params.set('tableIds', tableIdsKey);

        const response = await contentFetch(`${resolvedSearchEndpoint}?${params.toString()}`);
        if (!response.ok) {
          throw new Error(`Search request failed: ${response.status}`);
        }

        const json: unknown = await response.json();

        if (!cancelled) {
          // An envelope that is not a successful result set now clears the
          // dropdown instead of leaving it untouched. Previously a 200 that
          // carried `success: false` (or a non-array `data`) fell through
          // every branch, so the PREVIOUS query's matches stayed on screen
          // under the new query — the throw path already reset them.
          const rows = toRecordSearchResults(json);
          setResults(rows ? mapRecordSearchResults(rows) : NO_RESULTS);
        }
      } catch (error) {
        console.error('Search error:', error);
        if (!cancelled) {
          setResults(NO_RESULTS);
        }
      } finally {
        if (!cancelled) {
          setIsFetching(false);
        }
      }
    }

    // Never rejects — try/catch/finally, every write gated on `cancelled`.
    void fetchResults();

    return () => {
      cancelled = true;
    };
  }, [debouncedQuery, searchable, source, tableIdsKey, resolvedSearchEndpoint]);

  // Derived loading state — single source of truth for "should the
  // dropdown draw its loading rows instead of 'No results found'":
  const isLoading = query.trim().length >= 2 && (query !== debouncedQuery || isFetching);

  // Track whether dropdown should stay open (external link opened in new tab).
  const [keepOpen, setKeepOpen] = useState(false);

  const handleResultSelect = useCallback(
    (
      result: SearchResult,
      modifiers?: {
        metaKey?: boolean;
        ctrlKey?: boolean;
        shiftKey?: boolean;
        altKey?: boolean;
        button?: number;
      },
    ) => {
      const action = resolveSearchResultAction(result, source, runtime, resolvedComposeContentUrl);
      // Modifier / non-primary mouse click → force new tab regardless of
      // same-tab/new-tab decision. The dropdown row is a `<div>`, not an
      // `<a target="_blank">`, so the browser doesn't background-tab
      // natively on cmd-click. Honor it explicitly here for parity with
      // the anchor-based surfaces (cards, chips, related-content). Plain
      // Enter from the keyboard passes `modifiers === undefined`.
      const wantsNewTab =
        modifiers &&
        (modifiers.metaKey ||
          modifiers.ctrlKey ||
          modifiers.shiftKey ||
          modifiers.altKey ||
          (typeof modifiers.button === 'number' && modifiers.button !== 0));
      switch (action.kind) {
        case 'navigate-same-tab':
        case 'navigate-new-tab': {
          // A modifier / non-primary click asks for a new tab, whatever the decision: the row is a `<div>`, not an
          // anchor, so the browser will not do it natively. Opened the one way a new tab is opened.
          if (wantsNewTab) {
            setKeepOpen(true);
            executeNewTabNavigation({ runtime, href: action.href, targetPlatform: action.targetPlatform });
            return;
          }
          // A new-tab result keeps the dropdown open, so the user can pick another without searching again.
          setKeepOpen(action.kind === 'navigate-new-tab');
          // The host's in-place doc swap, when the href is under the current doc tree.
          const path =
            baseRoute && action.href.startsWith(`${baseRoute}/`) ? action.href.slice(baseRoute.length + 1) : null;
          if (action.kind === 'navigate-same-tab' && path && onInPageSwap?.(path)) return;
          // THE click executor, given the inputs the action was decided from, so it decides the same way.
          executeNavigationImperative({
            runtime,
            href: action.href,
            path,
            targetPlatform: action.targetPlatform,
            hostRoute: action.hostRoute,
          });
          return;
        }
        case 'ask-ai':
          // Row is searchable-but-not-openable (cap_table positions,
          // financial-kpi snapshots, anything backed by
          // `resolveUrl: () => null`). Dispatch a CustomEvent that
          // GlobalAskAI listens for — opens chat + drills via
          // `entityIdFilter` (primary-key only, same as inline-card Ask).
          setKeepOpen(false);
          window.dispatchEvent(new CustomEvent(ASK_AI_OPEN_WITH_REF_EVENT, { detail: action.detail }));
          return;
        case 'noop':
          return;
      }
    },
    [source, baseRoute, onInPageSwap, runtime, resolvedComposeContentUrl],
  );

  // Reset keepOpen when query changes. Adjusted while rendering, not from an
  // effect: the dropdown's open state is read from this in the same render the
  // keystroke produced, so an effect held it pinned open for one extra frame.
  const [keepOpenForQuery, setKeepOpenForQuery] = useState(query);
  if (keepOpenForQuery !== query) {
    setKeepOpenForQuery(query);
    setKeepOpen(false);
  }

  return {
    query,
    setQuery,
    results,
    isLoading,
    handleResultSelect,
    keepDropdownOpen: keepOpen,
  };
}
