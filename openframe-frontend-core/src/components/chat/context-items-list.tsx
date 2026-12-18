'use client';

/**
 * Shared building blocks for the entity-context picker's ITEMS level
 * (Figma 31:29102). The picker SHELL (root menu, type list, search, Back) lives
 * in `chat-context-picker.tsx`; the per-type DATA is host-owned and rendered
 * via `ChatContextPickerConfig.renderItems`, which returns a `<ContextItemsList>`
 * fed from the host's own hooks (TanStack / react-relay).
 *
 * Row chrome here matches the design-system menu rows (same as `ActionsMenu`):
 * 16px→24px responsive icon, h4 label, border-b, hover surface.
 */

import {
  Component,
  createContext,
  type KeyboardEvent,
  type ReactNode,
  type UIEvent,
  useCallback,
  useContext,
  useEffect,
} from 'react';
import { cn } from '../../utils/cn';
import { CheckFillIcon } from '../icons-v2-generated/signs-and-symbols/check-fill-icon';
import { LoadingRegion } from '../loading/loading-region';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from '../ui/button';
import { LoadingItems, loadingItemProps, useLoadingScope } from '../ui/loading-scope';
import type { ChatContextItem } from './types/context-item.types';

const itemKey = (i: { type: string; id: string }) => `${i.type}:${i.id}`;

// Shared row classes — used by the picker (root / types) and the item rows so
// every level is visually identical and there's one source of truth.
export const CONTEXT_ROW_CLASS =
  'flex w-full items-center gap-2 border-b border-ods-border bg-ods-bg py-3 pl-4 pr-2 text-left outline-none transition-colors last:border-b-0 hover:bg-ods-bg-hover focus-visible:bg-ods-bg-hover [&_svg]:size-4 md:[&_svg]:size-6';
export const CONTEXT_ICON_CLASS =
  'flex size-4 shrink-0 items-center justify-center text-ods-text-secondary md:size-6 [&_svg]:size-4 md:[&_svg]:size-6';
export const CONTEXT_LABEL_CLASS = 'flex-1 truncate text-h4 font-medium leading-6 text-ods-text-primary';
/** A row's second line: what it is, under its name. */
export const CONTEXT_DESCRIPTION_CLASS = 'truncate text-h6 text-ods-text-secondary';
/** The bar that pins a level's Back row while the list under it scrolls: its surface keeps rows from showing through. */
export const CONTEXT_BACK_BAR_CLASS = 'sticky top-0 z-10 shrink-0 bg-ods-bg';
export const CONTEXT_STATE_CLASS = 'bg-ods-bg px-4 py-3 text-h4 text-ods-text-secondary';
/** The items list's scroll box, loaded and loading. Capped at 340px but never past ~half the viewport, so on short
 *  screens the list (inside the bottom-anchored picker popover) still fits and scrolls. */
const CONTEXT_LIST_CLASS = 'max-h-[min(340px,45vh)] divide-y divide-ods-border overflow-y-auto overscroll-contain';

/** The rows a page of items holds when the host states no page size: the loading list and each next page draw it. */
const CONTEXT_ITEMS_PAGE_SIZE = 10;

// ===========================================================================
// ROW — one menu row (icon + label + optional trailing). Shared primitive.
// ===========================================================================

export interface ContextMenuRowProps {
  /** Lead glyph (entity-type icon). Omit for item rows (label only). */
  icon?: ReactNode;
  label: ReactNode;
  /** A second line under the label, in the secondary colour: what the row is, not part of its name. */
  description?: ReactNode;
  /** Trailing slot (e.g. the selected ✓, or the command a row types). */
  trailing?: ReactNode;
  /** Buttons of the row's own, drawn at its trailing edge in place of `trailing`. A button cannot hold buttons, so a row
   *  with actions is a `div` taking the same click, and its actions keep their own. */
  actions?: ReactNode;
  onClick?: () => void;
  disabled?: boolean;
  /** Selected state for `role="option"` rows (aria + caller styling). */
  selected?: boolean;
  /** The row the keyboard is on while the focus stays in the field that owns the list (a combobox's active row): drawn
   *  as a hovered row, and named by `aria-current`. */
  active?: boolean;
  role?: 'menuitem' | 'option';
  title?: string;
  /** The row's id: a field that owns the list points `aria-activedescendant` at the active one. */
  id?: string;
  /** What names the row's group (its section heading's id). */
  'aria-describedby'?: string;
  onPointerMove?: () => void;
  /** The row's item is still being read: the SAME row (an inert `div`) draws its label as a bar. In a loading scope a
   *  row with no label yet does the same. */
  loading?: boolean;
}

export function ContextMenuRow({
  icon,
  label,
  description,
  trailing,
  actions,
  onClick,
  disabled = false,
  selected,
  active,
  role = 'menuitem',
  title,
  id,
  'aria-describedby': describedBy,
  onPointerMove,
  loading: loadingProp = false,
  ...props
}: ContextMenuRowProps) {
  // ONE switch. A row with a label of its own (a static menu entry such as "Assign Item") stays real in a loading
  // scope; only a row whose item is not here yet draws its label as a bar.
  const inScope = useLoadingScope();
  const loading = loadingProp || (inScope && (label == null || label === ''));
  const labelLine = (
    <span className={CONTEXT_LABEL_CLASS} title={typeof label === 'string' ? label : undefined}>
      {loading ? <TextLineSkeleton type="inherit" as="span" className="w-1/2" /> : label}
    </span>
  );
  const content = (
    <>
      {icon != null && <span className={CONTEXT_ICON_CLASS}>{icon}</span>}
      {description != null && !loading ? (
        <span className="flex min-w-0 flex-1 flex-col">
          {labelLine}
          <span className={CONTEXT_DESCRIPTION_CLASS}>{description}</span>
        </span>
      ) : (
        labelLine
      )}
      {!loading && (actions ?? trailing)}
    </>
  );
  if (loading) {
    return (
      <div aria-hidden className={BUTTON_KIND_CLASS.row} {...loadingItemProps(props)}>
        {content}
      </div>
    );
  }
  const shared = {
    id,
    role,
    title,
    onPointerMove,
    'aria-describedby': describedBy,
    'aria-current': active ? ('true' as const) : undefined,
    'data-state': active ? 'active' : undefined,
    ...loadingItemProps(props),
  };
  if (actions) {
    return (
      // A row is not a tab stop: the field that owns the list moves through it (`active`), and Enter takes the row.
      <div
        {...shared}
        tabIndex={-1}
        aria-disabled={disabled || undefined}
        onClick={disabled ? undefined : onClick}
        onKeyDown={(event: KeyboardEvent<HTMLDivElement>) => {
          if (disabled || event.target !== event.currentTarget || (event.key !== 'Enter' && event.key !== ' ')) return;
          event.preventDefault();
          onClick?.();
        }}
        className={cn(BUTTON_KIND_CLASS.row, 'cursor-pointer')}
      >
        {content}
      </div>
    );
  }
  return (
    <Button
      variant="row"
      type="button"
      aria-selected={role === 'option' ? selected : undefined}
      disabled={disabled}
      onClick={onClick}
      {...shared}
    >
      {content}
    </Button>
  );
}

/** The heading over a group of rows, with how many rows it holds. `id` names the group for its rows. */
export function ContextMenuHeading({
  id,
  label,
  count,
  first = false,
}: {
  id: string;
  label: ReactNode;
  count?: number;
  first?: boolean;
}) {
  return (
    <div
      id={id}
      role="presentation"
      className={cn(
        'flex items-center justify-between px-[var(--spacing-system-m)] pb-[var(--spacing-system-xxs)] pt-[var(--spacing-system-sf)] text-ods-text-secondary text-h5',
        !first && 'border-t border-ods-border',
      )}
    >
      <span>{label}</span>
      {count !== undefined && <span className="text-ods-text-tertiary">{count}</span>}
    </div>
  );
}

// ===========================================================================
// SKELETON — Suspense fallback (initial load) + inline load-more rows.
// ===========================================================================

/** Item rows while they are read: `count` loading item rows (`ContextMenuRow loading`), each one item of the list. */
function ContextItemsSkeleton({ count }: { count: number }) {
  return <LoadingItems count={count}>{() => <ContextMenuRow loading label="" data-loading-item />}</LoadingItems>;
}

/** The items a list read, given to a form's field that draws them itself (`RecordField`). */
export interface ContextItemsPage {
  items: readonly ChatContextItem[];
  iconOf?: (item: ChatContextItem) => ReactNode;
}

/** Where a list hands its items instead of drawing rows: the field around it. Null in a picker. */
export const ContextItemsFieldContext = createContext<((page: ContextItemsPage) => void) | null>(null);

// ===========================================================================
// LIST — host-fed items + scroll-driven load-more. (Initial load / errors are
// handled by the picker's <Suspense> / error boundary around renderItems.)
// ===========================================================================

export interface ContextItemsListProps {
  items: ChatContextItem[];
  /** Selected keys (`${type}:${id}`) for the ✓ state. */
  selectedKeys: Set<string>;
  onToggle: (item: ChatContextItem) => void;
  /** Selection cap reached → non-selected rows disabled. */
  atLimit: boolean;
  /** Another page is available. */
  hasMore?: boolean;
  /** Load the next page (called when the user nears the bottom). */
  onLoadMore?: () => void;
  /** A page is currently loading (shows inline skeleton rows). */
  loadingMore?: boolean;
  /** The host's page size: the rows the loading list and each next page draw. Default
   *  {@link CONTEXT_ITEMS_PAGE_SIZE}. */
  pageSize?: number;
  /** The item's picture (a customer's logo), drawn where a form's field lists the items. Picker rows are words. */
  iconOf?: (item: ChatContextItem) => ReactNode;
  emptyLabel?: string;
  className?: string;
}

export function ContextItemsList({
  items,
  selectedKeys,
  onToggle,
  atLimit,
  hasMore = false,
  onLoadMore,
  loadingMore = false,
  pageSize = CONTEXT_ITEMS_PAGE_SIZE,
  iconOf,
  emptyLabel = 'No results',
  className,
}: ContextItemsListProps) {
  // ONE switch: in a loading scope (the picker's Suspense fallback) the list is one page of its own skeleton rows.
  const loading = useLoadingScope();
  const onScroll = useCallback(
    (e: UIEvent<HTMLDivElement>) => {
      if (!hasMore || loadingMore || !onLoadMore) return;
      const el = e.currentTarget;
      if (el.scrollHeight - el.scrollTop - el.clientHeight <= 48) onLoadMore();
    },
    [hasMore, loadingMore, onLoadMore],
  );

  const handToField = useContext(ContextItemsFieldContext);
  useEffect(() => {
    if (!loading) handToField?.({ items, iconOf });
  }, [handToField, loading, items, iconOf]);
  if (handToField) return null;

  if (loading) {
    return (
      <div className={cn(CONTEXT_LIST_CLASS, className)}>
        <ContextItemsSkeleton count={pageSize} />
      </div>
    );
  }

  if (items.length === 0 && !loadingMore) {
    return <div className={CONTEXT_STATE_CLASS}>{emptyLabel}</div>;
  }

  return (
    <div role="listbox" aria-label="Items" onScroll={onScroll} className={cn(CONTEXT_LIST_CLASS, className)}>
      {items.map(item => {
        const selected = selectedKeys.has(itemKey(item));
        return (
          <ContextMenuRow
            key={itemKey(item)}
            role="option"
            selected={selected}
            disabled={!selected && atLimit}
            onClick={() => onToggle(item)}
            label={item.label}
            title={!selected && atLimit ? 'Selection limit reached' : undefined}
            trailing={selected ? <CheckFillIcon className="size-4 shrink-0 text-ods-accent md:size-6" /> : undefined}
            // One item of a read list, like its loading row.
            data-loading-item
          />
        );
      })}
      {loadingMore && (
        // `contents`: the rows stay the list's own rows; the region only adds the one announcement.
        <LoadingRegion label="Loading more items" className="contents">
          <ContextItemsSkeleton count={pageSize} />
        </LoadingRegion>
      )}
    </div>
  );
}

// ===========================================================================
// ERROR BOUNDARY — catches a failed host items fetch; resets when the
// (type, query) key changes so a new search retries.
// ===========================================================================

export interface ContextErrorBoundaryProps {
  /** Change this (e.g. `type:query`) to clear a previous error and retry. */
  resetKey: string;
  /** Error UI. As a render-prop it receives a `retry` callback that clears the
   *  boundary so the children re-mount (pair it with react-query's `reset()` so
   *  the cached suspense error is dropped and the fetch actually re-runs). */
  fallback: ReactNode | ((retry: () => void) => ReactNode);
  children: ReactNode;
}

export class ContextErrorBoundary extends Component<ContextErrorBoundaryProps, { errored: boolean }> {
  state = { errored: false };

  static getDerivedStateFromError() {
    return { errored: true };
  }

  componentDidUpdate(prev: ContextErrorBoundaryProps) {
    if (prev.resetKey !== this.props.resetKey && this.state.errored) {
      this.setState({ errored: false });
    }
  }

  private retry = () => {
    if (this.state.errored) this.setState({ errored: false });
  };

  render() {
    if (!this.state.errored) return this.props.children;
    return typeof this.props.fallback === 'function' ? this.props.fallback(this.retry) : this.props.fallback;
  }
}
