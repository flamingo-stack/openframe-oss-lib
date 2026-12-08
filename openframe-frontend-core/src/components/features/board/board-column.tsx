'use client';

import { attachClosestEdge } from '@atlaskit/pragmatic-drag-and-drop-hitbox/closest-edge';
import { dropTargetForElements } from '@atlaskit/pragmatic-drag-and-drop/element/adapter';
import { memo, useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { autoScrollColumn } from '../../../utils/auto-scroll-ancestors';
import { cn } from '../../../utils/cn';
import { TagIcon } from '../../icons-v2-generated/shopping/tag-icon';
import { LoadingItems } from '../../ui/loading-scope';
import { BoardColumnHeader } from './board-column-header';
import { tintOnDark } from './color-utils';
import { useDropAim } from './drop-aim';
import { DROP_LINE_ATTRIBUTE, nearestCardIn } from './lane-geometry';
import { TicketCard } from './ticket-card';
import { BOARD_COLUMN_PAGE_SIZE, type BoardColumnDef, type BoardTicket } from './types';
import { useLaneScrollAnchor } from './use-lane-scroll-anchor';

export interface BoardColumnProps {
  column: BoardColumnDef;
  collapsed?: boolean;
  /** Takes the id so the board can pass one stable handler to every lane.
   *  Absent = the lane cannot collapse and renders no collapse arrow. */
  onToggleCollapse?: (columnId: string) => void;
  onAddTicket?: (columnId: string) => void;
  onArchive?: (columnId: string) => void;
  getTicketHref?: (ticketId: string) => string;
  renderAssignSlot?: (ticket: BoardTicket) => ReactNode;
  onApprove?: (ticketId: string, requestId?: string) => void | Promise<void>;
  onReject?: (ticketId: string, requestId?: string) => void | Promise<void>;
  onLoadMore?: (columnId: string) => void;
  loadMoreRootMargin?: string;
  joinLeft?: boolean;
  joinRight?: boolean;
  /**
   * The touch-pager variant of the lane: registers NO drag-and-drop at all (no
   * drop target, no auto-scroll, cards forced non-draggable — the HTML5 drag
   * events Pragmatic builds on never fire under touch) and words the empty
   * state without "drag". Everything else — header, collapse, load-more — is
   * the same lane.
   */
  touchMode?: boolean;
  /** A CSS length the list keeps clear at its end (`BoardProps.laneEndInset`). */
  endInset?: string;
  /**
   * Merged last, so a board can override the fixed lane width: the touch pager's peek width, and the sole lane's
   * {@link SOLE_LANE_CLASS}.
   */
  className?: string;
}

/**
 * The width of a board's only open lane: the board's. A lane's 400px is room for its neighbours, so with none it would
 * leave blank space beside a lane narrowed to it. Each board passes it as the lane's `className`.
 */
export const SOLE_LANE_CLASS = 'w-full';

/** Memoized: `Board` rebuilds only the two columns a drag touches, so the
 *  untouched ones keep their object identity and can skip the render entirely.
 *  Without this, every pointer move that shifts a card re-renders all lanes. */
export const BoardColumn = memo(function BoardColumnImpl({
  column,
  collapsed = false,
  onToggleCollapse,
  onAddTicket,
  onArchive,
  getTicketHref,
  renderAssignSlot,
  onApprove,
  onReject,
  onLoadMore,
  loadMoreRootMargin = '200px 0px',
  joinLeft = false,
  joinRight = false,
  touchMode = false,
  endInset,
  className,
}: BoardColumnProps) {
  // The drop zone is the WHOLE lane, header included — not just the list. A
  // target that stops at the list leaves dead strips (the header, the padding)
  // where the pointer is over a column yet hits nothing. Collapsed lanes stay
  // out: they render no list to drop into.
  //
  // A card sitting inside this lane is a drop target too, and Pragmatic reports
  // the innermost one first — so the lane only ever answers for the gaps, and
  // "which card" never has to be guessed from rect overlap.
  const laneRef = useRef<HTMLDivElement>(null);
  const [isOver, setIsOver] = useState(false);

  useEffect(() => {
    const element = laneRef.current;
    if (!element || collapsed || touchMode || column.dropDisabled) return undefined;

    return dropTargetForElements({
      element,
      canDrop: ({ source }) => {
        if (source.data.type !== 'ticket') return false;
        const from = source.data.columnId;
        if (from === column.id) return true;
        return !column.allowedFromColumns || column.allowedFromColumns.includes(String(from));
      },
      // A drop that lands between cards — most of the lane, once a hovered card
      // has opened the room the preview is drawn in — answers with the nearest
      // card and the edge of it the pointer is on, exactly as that card would
      // have. Reporting a bare lane instead sent the ticket to the BOTTOM of the
      // column, which is what made small moves look like they had not worked and
      // large ones like the only thing that did.
      getData: ({ input, element: lane, source }) => {
        const nearest = nearestCardIn(lane, input.clientY, String(source.data.ticketId));
        const ticketId = nearest?.dataset.ticketId;
        // An empty lane, or one whose only card is the one being dragged: the
        // drop appends, which is the only place it could go.
        if (!nearest || !ticketId) return { type: 'column', columnId: column.id };
        return attachClosestEdge(
          { type: 'ticket', ticketId, columnId: column.id },
          { input, element: nearest, allowedEdges: ['top', 'bottom'] },
        );
      },
      onDragEnter: () => setIsOver(true),
      onDragLeave: () => setIsOver(false),
      onDrop: () => setIsOver(false),
    });
  }, [column.id, column.dropDisabled, column.allowedFromColumns, collapsed, touchMode]);

  // The header's own prop stays zero-arg; the id is bound here, where it is
  // already known, rather than by the board building one closure per lane.
  const handleToggleCollapse = useCallback(() => onToggleCollapse?.(column.id), [onToggleCollapse, column.id]);

  return (
    <div
      ref={laneRef}
      className={cn(
        'flex h-full shrink-0 flex-col gap-[var(--spacing-system-sf)] overflow-hidden rounded-md border border-ods-border p-[var(--spacing-system-sf)]',
        'transition-[width] duration-300 ease-out',
        collapsed ? 'w-14' : 'w-[400px]',
        column.system && 'bg-ods-card',
        joinLeft && 'rounded-l-none border-l-0',
        joinRight && 'rounded-r-none',
        isOver && 'outline outline-2 -outline-offset-2 outline-ods-focus',
        className,
      )}
      style={column.system ? undefined : { backgroundColor: tintOnDark(column.color) }}
    >
      <BoardColumnHeader
        column={column}
        collapsed={collapsed}
        onToggleCollapse={onToggleCollapse ? handleToggleCollapse : undefined}
        onAddTicket={!collapsed && onAddTicket ? () => onAddTicket(column.id) : undefined}
        onArchive={!collapsed && column.archivable && onArchive ? () => onArchive(column.id) : undefined}
      />
      {!collapsed && (
        <>
          <div aria-hidden className="-mx-[var(--spacing-system-sf)] h-px shrink-0 bg-ods-border" />
          <ColumnBody
            column={column}
            getTicketHref={getTicketHref}
            renderAssignSlot={renderAssignSlot}
            onApprove={onApprove}
            onReject={onReject}
            onLoadMore={onLoadMore}
            loadMoreRootMargin={loadMoreRootMargin}
            touchMode={touchMode}
            endInset={endInset}
          />
        </>
      )}
    </div>
  );
});

interface ColumnBodyProps {
  column: BoardColumnDef;
  getTicketHref?: (ticketId: string) => string;
  renderAssignSlot?: (ticket: BoardTicket) => ReactNode;
  onApprove?: (ticketId: string, requestId?: string) => void | Promise<void>;
  onReject?: (ticketId: string, requestId?: string) => void | Promise<void>;
  onLoadMore?: (columnId: string) => void;
  loadMoreRootMargin: string;
  touchMode: boolean;
  endInset?: string;
}

function ColumnBody({
  column,
  getTicketHref,
  renderAssignSlot,
  onApprove,
  onReject,
  onLoadMore,
  loadMoreRootMargin,
  touchMode,
  endInset,
}: ColumnBodyProps) {
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const sentinelRef = useRef<HTMLDivElement | null>(null);

  useLaneScrollAnchor(scrollRef, column.tickets);

  // Dragging near the top or bottom of a long lane scrolls THIS lane, and only
  // this one — the reach past the lane's edges is vertical, so a pointer below
  // the board is below exactly one column. The page's own scrollers are
  // registered once by the board, not once per lane: registering them here gave
  // `<main>` one auto-scroller per column, all pulling at the same time.
  // Touch mode registers nothing: there is no drag to scroll for.
  useEffect(() => {
    const element = scrollRef.current;
    if (!element || touchMode) return undefined;
    return autoScrollColumn(element);
  }, [touchMode]);

  // Refreshed in an unconditional effect, declared before the observer effect
  // so it wins the same flush. Not in the render body: a render attempt React
  // discards must not install a loader for a column that never committed.
  const loadMoreRef = useRef(onLoadMore);
  const columnIdRef = useRef(column.id);
  useEffect(() => {
    loadMoreRef.current = onLoadMore;
    columnIdRef.current = column.id;
  });

  useEffect(() => {
    if (!column.hasMore || column.isLoadingMore) return undefined;
    const sentinel = sentinelRef.current;
    const root = scrollRef.current;
    if (!sentinel || !root || !loadMoreRef.current) return undefined;

    const observer = new IntersectionObserver(
      entries => {
        if (entries.some(e => e.isIntersecting)) {
          loadMoreRef.current?.(columnIdRef.current);
        }
      },
      { root, rootMargin: loadMoreRootMargin },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [column.hasMore, column.isLoadingMore, loadMoreRootMargin]);

  return (
    // `overflow-anchor:none` hands scroll anchoring to `useLaneScrollAnchor`
    // wholesale. The browser's own anchoring is unusable here — it silently
    // skips transformed elements, so it works between drags and does nothing
    // during one — and leaving both on double-corrects every insertion.
    <div
      ref={scrollRef}
      // `py-[5px]`: the insertion line sits in the middle of the gap between two
      // cards, and the first and last card have no gap on their outer side. This
      // is the sliver it lives in there — without it the line is clipped away by
      // this element's own overflow exactly when a card is aimed at either end.
      className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-xs)] overflow-y-auto py-[5px] [overflow-anchor:none]"
      // The end inset on top of that sliver: the last card scrolls clear of what lies over the board's bottom.
      style={endInset ? { paddingBottom: `calc(5px + ${endInset})` } : undefined}
    >
      {column.isLoading ? (
        // A lane loads one page of its tickets: its loading form draws that page, each card its own skeleton.
        <LoadingItems count={column.pageSize ?? BOARD_COLUMN_PAGE_SIZE}>
          {() => <TicketCard ticket={null} columnId={column.id} data-loading-item />}
        </LoadingItems>
      ) : column.tickets.length === 0 ? (
        <EmptyState columnId={column.id} touchMode={touchMode} />
      ) : (
        column.tickets.map(t => (
          <TicketCard
            key={t.id}
            ticket={t}
            columnId={column.id}
            columnColor={column.color}
            href={getTicketHref?.(t.id)}
            renderAssignSlot={renderAssignSlot}
            onApprove={onApprove}
            onReject={onReject}
            dragDisabled={touchMode || column.dragDisabled}
            dropDisabled={touchMode || column.dropDisabled}
            allowedFromColumns={column.allowedFromColumns}
            data-loading-item
          />
        ))
      )}
      {/* The next page on its way: one card drawing itself while it is read. */}
      {column.isLoadingMore && !column.isLoading && <TicketCard ticket={null} columnId={column.id} />}
      {column.hasMore && <div ref={sentinelRef} aria-hidden className="h-1 shrink-0" />}
    </div>
  );
}

/** Also carries the insertion line when a drop is aimed here, since the lane has
 *  no card to hang it off. */
function EmptyState({ columnId, touchMode }: { columnId: string; touchMode: boolean }) {
  const aim = useDropAim();
  if (aim && aim.columnId === columnId) {
    return <div aria-hidden {...{ [DROP_LINE_ATTRIBUTE]: '' }} className="h-0.5 shrink-0 rounded-full bg-ods-accent" />;
  }
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-[var(--spacing-system-lf)] p-[var(--spacing-system-lf)] text-center text-ods-text-secondary">
      <TagIcon className="h-6 w-6 shrink-0" />
      <div className="flex w-full flex-col">
        <p className="text-h4">No tickets here</p>
        <p className="text-h6">
          {/* No drag to offer on touch — a ticket arrives here by a status change. */}
          {touchMode
            ? "Change a ticket's status to move it to this column"
            : 'Drag a ticket here or change its status to move it to this column'}
        </p>
      </div>
    </div>
  );
}
