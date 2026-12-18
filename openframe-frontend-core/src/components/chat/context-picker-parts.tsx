'use client';

/**
 * What both record pickers are built from: the popover over the composer (`ContextPickerPopover`), the items level, a
 * search over the host's list (`ContextItemsSearch`), and that search's state (`useItemsSearch`). The `@` picker
 * (`ChatContextPicker`) puts its levels in the popover; the record a playbook asks for (`RecordPicker`) puts the items
 * level alone.
 */

import { QueryErrorResetBoundary } from '@tanstack/react-query';
import {
  type KeyboardEvent,
  type ReactNode,
  type RefObject,
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from 'react';
import { cn } from '../../utils/cn';
import { SearchIcon } from '../icons-v2-generated/interface/search-icon';
import { LoadingSuspense } from '../loading/loading-fallback';
import { Button } from '../ui/button';
import { EscapeLayer } from '../ui/escape-layer';
import { LOADING_NOOP, useLoadingScope } from '../ui/loading-scope';
import { ContextErrorBoundary, ContextItemsList } from './context-items-list';
import type { ChatContextEntityType, ChatContextItem, ChatContextPickerConfig } from './types/context-item.types';

/** Debounce (ms) before the typed query is handed to `renderItems`. */
const SEARCH_DEBOUNCE_MS = 300;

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
    const handle = setTimeout(() => setDebounced(query.trim()), SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(handle);
  }, [query]);
  const clear = useCallback(() => {
    setQuery('');
    setDebounced('');
  }, []);
  const current = useCallback(() => queryRef.current.trim(), []);
  return { query, setQuery, debounced, clear, current };
}

export interface ContextPickerPopoverProps {
  /** The dialog's name. */
  label: string;
  rootRef: RefObject<HTMLDivElement | null>;
  /** A click outside it, other than on the `+` that toggles it. */
  onClose: () => void;
  onKeyDown?: (event: KeyboardEvent<HTMLDivElement>) => void;
  /** What its height is measured again for (the level on screen). */
  measureKey?: string;
  className?: string;
  children: ReactNode;
}

/** The popover above the composer's `+`, as tall as the space above it allows. Mounted only while it is open. */
export function ContextPickerPopover({
  label,
  rootRef,
  onClose,
  onKeyDown,
  measureKey,
  className,
  children,
}: ContextPickerPopoverProps) {
  const closeRef = useRef(onClose);
  useEffect(() => {
    closeRef.current = onClose;
  });

  useEffect(() => {
    const onDocDown = (e: MouseEvent) => {
      const target = e.target as Element | null;
      // A click on the `+` trigger is its own: it toggles the popover.
      if (rootRef.current?.contains(target) || target?.closest?.('[data-context-trigger]')) return;
      closeRef.current();
    };
    document.addEventListener('mousedown', onDocDown);
    return () => document.removeEventListener('mousedown', onDocDown);
  }, [rootRef]);

  // Capped to the space ACTUALLY visible above the `+`. The popover is `bottom-full`-anchored, so its bottom is the
  // button's top, and the usable top is the nearest clipping ancestor's (the chat sits in a panel whose body clips
  // below its header), not the window's. Measured on mount, per level, on resize, and once after a drawer's open
  // animation settles, so a mid-animation value is not kept.
  const [maxHeight, setMaxHeight] = useState<number | undefined>(undefined);
  useLayoutEffect(() => {
    const measure = () => {
      const el = rootRef.current;
      if (!el) return;
      const bottom = el.getBoundingClientRect().bottom;
      let clipTop = 0;
      for (let p = el.parentElement; p; p = p.parentElement) {
        const oy = getComputedStyle(p).overflowY;
        if (oy === 'auto' || oy === 'scroll' || oy === 'hidden') {
          clipTop = p.getBoundingClientRect().top;
          break;
        }
      }
      setMaxHeight(Math.max(180, Math.floor(bottom - clipTop - 12)));
    };
    measure();
    const raf = requestAnimationFrame(measure);
    const settle = setTimeout(measure, 320);
    window.addEventListener('resize', measure);
    return () => {
      cancelAnimationFrame(raf);
      clearTimeout(settle);
      window.removeEventListener('resize', measure);
    };
  }, [rootRef, measureKey]);

  return (
    <EscapeLayer>
      <div
        ref={rootRef}
        role="dialog"
        aria-label={label}
        // `max-h-[70vh]` is the fallback before the first measurement; the popover scrolls within its height.
        style={{ maxHeight }}
        className={cn(
          'flex flex-col overflow-x-hidden',
          'rounded-md border border-ods-border bg-ods-card text-ods-text-primary',
          // Anchored to the `+` (its `relative` parent): its left edge, 4px above it.
          'absolute bottom-full left-0 z-50 mb-1 max-h-[70vh] w-[320px] max-w-[90vw] overflow-y-auto overscroll-contain shadow-md',
          className,
        )}
        onKeyDown={onKeyDown}
      >
        {children}
      </div>
    </EscapeLayer>
  );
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
      <div className="flex shrink-0 items-center gap-2 border-b border-ods-border bg-ods-card p-3">
        <SearchIcon className="size-4 shrink-0 text-ods-text-secondary md:size-6" />
        <input
          ref={searchRef}
          data-context-row="search"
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
              <div className="flex items-center justify-between gap-2 bg-ods-bg px-4 py-3 text-ods-attention-red-error text-h4">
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
