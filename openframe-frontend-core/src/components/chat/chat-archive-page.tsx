'use client';

import { BoxArchiveIcon } from '../icons-v2-generated';
// The meta row's own module, not the data-table barrel (which reaches `features/index` through the column filter).
import { DataTableMetaRow, type TableMetaRow, tableMetaRowLayout } from '../ui/data-table/data-table-meta-row';
import { useLoadingScope } from '../ui/loading-scope';
import { ChatListEmptyState } from './chat-list-empty-state';
import { MingoChatHistory } from './mingo-chat-history';
import { ChatListLoadError } from './mingo-chat-list-shared';
import type { DialogItem } from './types/component.types';

export interface ChatArchivePageProps {
  /** Archived dialogs, grouped (Today / Yesterday / Older) by the list. */
  dialogs: ReadonlyArray<DialogItem>;
  /** Open an archived dialog. */
  onSelectDialog: (id: string) => void;
  /** A page is loading (the first: the list draws its loading state; a later one: its next-page rows). */
  isLoading?: boolean;
  /** A first-page load is in flight: the list draws its loading state, so the empty state never flashes. */
  isFetching?: boolean;
  /** Whether another page of archived dialogs remains. */
  hasMore?: boolean;
  /** Fetch the next page. */
  onLoadMore?: () => void;
  /**
   * A paged host's row above the list (`useCursorPager` `footerProps`): the page's range ("21–40 chats") with
   * First · Previous · Next, and its controls (the auto-refresh picker). `pager: null` while the first page is read;
   * `loading` while the next one is (the chats on screen are the last page's). A paged list grows on no scroll and
   * shows no "Show more": `hasMore` / `onLoadMore` are for a list read page after page.
   */
  metaRow?: TableMetaRow;
  /** The first page failed with nothing to show: "Couldn’t load your chats"
   *  (`ChatListLoadError`) instead of the empty state. Ignored while archived
   *  chats are listed (they stay on screen) and while `isLoading` (a retry's
   *  skeleton shows). */
  loadError?: boolean;
  /** "Try again" under the load error. Without it the error has no button. */
  onRetry?: () => void;
  /** The archive's page size: how many rows the first-load loading state draws. Default
   *  `CHAT_HISTORY_PAGE_SIZE`. */
  pageSize?: number;
}

/**
 * Chat Archive page — Figma node `7361:427312`. The date-grouped list of archived chats (`MingoChatHistory`
 * without the row action menus), under the host page's own title.
 */
export function ChatArchivePage(props: ChatArchivePageProps) {
  const {
    dialogs,
    onSelectDialog,
    isLoading = false,
    isFetching = false,
    hasMore = false,
    onLoadMore,
    loadError = false,
    onRetry,
    pageSize,
    metaRow,
  } = props;
  // ONE switch: a first page with nothing to show yet (in flight at all, or the page's loading state) is the list's
  // own loading state, never a blank.
  const firstLoad = useLoadingScope() || ((isLoading || isFetching) && dialogs.length === 0);
  const paged = metaRow?.pager !== undefined;
  // An empty FIRST page has no pager (the empty state is the whole answer); an empty later page keeps it.
  const meta = tableMetaRowLayout(metaRow, { rowCount: dialogs.length, loading: firstLoad });
  return (
    <div className="flex min-h-0 flex-1 flex-col p-[var(--spacing-system-m)]">
      {meta.drawn && (
        <DataTableMetaRow
          metaRow={metaRow}
          paged={meta.paged}
          itemName="chat"
          rowCount={dialogs.length}
          loading={firstLoad}
          count={null}
        />
      )}
      {firstLoad || dialogs.length > 0 ? (
        // The first load is the list's own loading state — the SAME grouped/
        // bordered rows the active list draws, so the archive loads and lands
        // without a layout shift.
        <MingoChatHistory
          loading={firstLoad}
          pageSize={pageSize}
          dialogs={dialogs}
          onSelectDialog={onSelectDialog}
          hasMore={!paged && hasMore}
          isLoadingMore={!paged && isLoading && dialogs.length > 0}
          onLoadMore={paged ? undefined : onLoadMore}
        />
      ) : loadError ? (
        // A failed first page: the wording every Mingo chat list uses, with
        // the host's retry — never the "No Archived Chats" empty state, which
        // would claim there is nothing archived. A retry in flight is the
        // first load again (above), so the click on "Try again" shows.
        <ChatListLoadError onRetry={onRetry} className="min-h-0 flex-1 justify-center p-[var(--spacing-system-l)]" />
      ) : (
        // Empty state — mirrors the "Current Chats" rail empty state
        // (Figma 113:60939): centred 24px muted glyph + h4 title + h6 caption.
        <ChatListEmptyState
          icon={<BoxArchiveIcon size={24} />}
          title="No Archived Chats"
          description="Archived Mingo sessions will show here"
        />
      )}
    </div>
  );
}
