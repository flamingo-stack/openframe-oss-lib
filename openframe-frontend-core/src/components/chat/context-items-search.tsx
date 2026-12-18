'use client';

/**
 * The items level of a record picker: a search over the host's list of one type (`ContextItemsSearch`), its search
 * state (`useItemsSearch`), and the list's loading chain (`ContextItems`). The `@` picker (`ChatContextPicker`) shows
 * it behind its levels; the record a playbook asks for (`RecordPicker`) shows it alone; a playbook form's field reads
 * the same list (`RecordField`).
 */

import { QueryErrorResetBoundary } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { SearchIcon } from '../icons-v2-generated/interface/search-icon';
import { LoadingSuspense } from '../loading/loading-fallback';
import { Button } from '../ui/button';
import { LOADING_NOOP, useLoadingScope } from '../ui/loading-scope';
import { ContextErrorBoundary, ContextItemsList } from './context-items-list';
import type { ChatContextEntityType, ChatContextItem, ChatContextPickerConfig } from './types/context-item.types';

/** How long typing rests before a record search is sent: the `@` picker, a form's record field and a group's member
 *  lookup each wait this, once. */
export const RECORD_SEARCH_DEBOUNCE_MS = 300;

/** The items list the Suspense fallback draws in a loading scope: no items yet, nothing selectable. */
const NO_SELECTED_KEYS: Set<string> = new Set();

/** What is typed in an items search, and the words the host's list is asked for once typing rests. */
export interface ItemsSearch {
  query: string;
  setQuery: (next: string) => void;
  /** Handed to `renderItems`, which keys its reads on it: the data layer is not asked on every keystroke. */
  debounced: string;
  /** Empty both at once (a level left or entered). */
  clear: () => void;
  /** What is typed now, trimmed: read by a close that hands it on. */
  current: () => string;
}

export function useItemsSearch(initial = ''): ItemsSearch {
  const [query, setQuery] = useState(initial);
  const [debounced, setDebounced] = useState(initial);
  const queryRef = useRef(query);
  useEffect(() => {
    queryRef.current = query;
  });
  useEffect(() => {
    const handle = setTimeout(() => setDebounced(query.trim()), RECORD_SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(handle);
  }, [query]);
  const clear = useCallback(() => {
    setQuery('');
    setDebounced('');
  }, []);
  const current = useCallback(() => queryRef.current.trim(), []);
  return { query, setQuery, debounced, clear, current };
}

export interface ContextItemsSearchProps {
  type: ChatContextEntityType;
  search: ItemsSearch;
  renderItems: ChatContextPickerConfig['renderItems'];
  selectedKeys: Set<string>;
  onToggle: (item: ChatContextItem) => void;
  atLimit: boolean;
  /** Enter in the search, when it takes something. */
  onEnter?: () => void;
}

/** The items level: a search over the host-rendered items of one type (Figma 31:29102). Focuses its search on mount. */
export function ContextItemsSearch({
  type,
  search,
  renderItems,
  selectedKeys,
  onToggle,
  atLimit,
  onEnter,
}: ContextItemsSearchProps) {
  const searchRef = useRef<HTMLInputElement>(null);
  useEffect(() => {
    const id = requestAnimationFrame(() => searchRef.current?.focus());
    return () => cancelAnimationFrame(id);
  }, []);
  return (
    <>
      <div className="flex shrink-0 items-center gap-[var(--spacing-system-xsf)] border-b border-ods-border bg-ods-card p-[var(--spacing-system-sf)]">
        <SearchIcon className="size-4 shrink-0 text-ods-text-secondary md:size-6" />
        <input
          ref={searchRef}
          data-context-row="search"
          aria-label={`Search for ${type.label}`}
          value={search.query}
          onChange={e => search.setQuery(e.target.value)}
          onKeyDown={event => {
            if (!onEnter || event.key !== 'Enter' || event.nativeEvent.isComposing) return;
            event.preventDefault();
            onEnter();
          }}
          placeholder={`Search for ${type.label}`}
          className="min-w-0 flex-1 bg-transparent font-medium leading-6 text-ods-text-primary outline-none text-h4 placeholder:text-ods-text-secondary"
        />
      </div>

      {/* Items are HOST-rendered (its own hooks, then a `<ContextItemsList>`). The first load is the Suspense skeleton;
        a failed read the error row with a Retry, which also resets react-query's cached suspense error so the SAME
        type and words read again. The boundary resets when either changes. */}
      <QueryErrorResetBoundary>
        {({ reset }) => (
          <ContextErrorBoundary
            resetKey={`${type.type}:${search.debounced}`}
            fallback={retry => (
              <div className="flex items-center justify-between gap-[var(--spacing-system-xsf)] bg-ods-bg px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)] text-ods-error text-h4">
                <span>Failed to load</span>
                <Button
                  variant="link"
                  size="compact"
                  noPaddingX
                  type="button"
                  data-tone="neutral"
                  onClick={() => {
                    reset();
                    retry();
                  }}
                  className="shrink-0"
                >
                  Retry
                </Button>
              </div>
            )}
          >
            <ContextItems
              renderItems={renderItems}
              args={{ type: type.type, query: search.debounced, selectedKeys, onToggle, atLimit }}
            />
          </ContextErrorBoundary>
        )}
      </QueryErrorResetBoundary>
    </>
  );
}

type ContextItemsArgs = Parameters<ChatContextPickerConfig['renderItems']>[0];

/** The host-rendered items of a type, with their own boundary: in its scope the reader draws the list's skeleton rows. */
export function ContextItems(props: { renderItems: ChatContextPickerConfig['renderItems']; args: ContextItemsArgs }) {
  return (
    <LoadingSuspense label="Loading items">
      <ContextItemsReader {...props} />
    </LoadingSuspense>
  );
}

/** In a loading scope, the SAME list the host renders with no items (one page of its own skeleton rows); else the host's. */
function ContextItemsReader({
  renderItems,
  args,
}: {
  renderItems: ChatContextPickerConfig['renderItems'];
  args: ContextItemsArgs;
}) {
  if (useLoadingScope())
    return <ContextItemsList items={[]} selectedKeys={NO_SELECTED_KEYS} onToggle={LOADING_NOOP} atLimit={false} />;
  return <>{renderItems(args)}</>;
}
