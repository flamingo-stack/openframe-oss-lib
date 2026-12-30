'use client';

import { useSearchParams, usePathname } from '../embed-shims/next-navigation';
import { asPageTurn, PAGE_PARAM, pagedHref } from '../utils/search-params';
import { Pagination } from './pagination';
import { useLoadingScope } from './ui/loading-scope';

interface UnifiedPaginationProps {
  currentPage: number;
  totalPages: number;
  onPageChange?: (page: number) => void;
  className?: string;
  /**
   * Write `?page=` into the URL on every change (default true). The list reads its page from there: each page is a step
   * of the browser's history, so Back changes the address and the list has to follow it. Set false when the caller
   * writes the URL itself through a router, or when the page is not in the URL at all (a list in a drawer or a modal).
   */
  syncUrl?: boolean;
  /**
   * The URL param this list keeps its page in. A caller that owns the URL (`syncUrl={false}`) names it, so its page
   * controls are real links too (a crawler reaches every page, a person opens one in a new tab) while a plain click
   * stays the caller's `onPageChange`. Left out there, the page is not in the URL and the controls are buttons.
   */
  pageParam?: string;
  /**
   * Keep the row's height when there is only one page, instead of rendering
   * nothing. Stops a one-page result from shifting the content above it.
   */
  reserveSpace?: boolean;
  /** The list is still being read: the pager draws its own skeleton (also in a page's loading scope). */
  loading?: boolean;
}

export function UnifiedPagination({
  currentPage,
  totalPages,
  onPageChange,
  className = 'mt-8 flex justify-center w-full',
  syncUrl = true,
  pageParam = syncUrl ? PAGE_PARAM : undefined,
  reserveSpace = false,
  loading: loadingProp = false,
}: UnifiedPaginationProps) {
  const searchParams = useSearchParams();
  const pathname = usePathname();
  const loading = useLoadingScope() || loadingProp;

  // The address of a page of this list, or none when its page is not in the URL.
  const pageHref = pageParam ? (page: number) => pagedHref(pathname, searchParams, page, pageParam) : undefined;

  const handlePageChange = (page: number) => {
    // Preserve current scroll position
    const currentScrollY = window.scrollY;

    // Call the callback to update local state (prevents reload)
    const before = window.location.href;
    asPageTurn(() => onPageChange?.(page));

    // Put the page in the address bar (Back, a bookmark, a shared link), unless
    // it is the page already shown, or the caller owns the URL: it says so
    // (`syncUrl={false}`), or it has just written it. A second write here starts from the address before the
    // click, so it would undo the caller's own. The address is the one the
    // page's link carries, so a click and a new-tab open land on the same URL.
    if (syncUrl && pageHref && page !== currentPage && window.location.href === before) {
      window.history.pushState(null, '', pageHref(page));
    }

    // Restore scroll position after a brief delay to allow content to render
    setTimeout(() => {
      window.scrollTo({
        top: currentScrollY,
        behavior: 'instant', // Instant to prevent any scroll animation
      });
    }, 0);
  };

  // While the list is read its page count may not be known (0 in a loading state): the pager draws its own skeleton,
  // never left out, so the content above it keeps its place.
  if (loading) {
    return (
      <div className={className}>
        <Pagination loading currentPage={currentPage} totalPages={totalPages} onPageChange={handlePageChange} />
      </div>
    );
  }

  // Don't render pagination if there's only one page (optionally holding the
  // row's height so the content above it does not shift).
  //
  // The reserved row renders the REAL control, hidden — an empty div reserves
  // nothing, and a hardcoded spacer height silently drifts the day the control
  // changes. `invisible` keeps the box, `aria-hidden` + `pointer-events-none`
  // keep it out of the accessibility tree and out of the way.
  if (totalPages <= 1) {
    return reserveSpace ? (
      <div className={className} aria-hidden="true">
        <div className="pointer-events-none invisible">
          <Pagination currentPage={1} totalPages={1} onPageChange={() => {}} />
        </div>
      </div>
    ) : null;
  }

  return (
    <div className={className}>
      <Pagination
        currentPage={currentPage}
        totalPages={totalPages}
        onPageChange={handlePageChange}
        getPageHref={pageHref}
      />
    </div>
  );
}
