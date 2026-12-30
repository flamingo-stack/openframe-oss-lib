'use client';

import { pushQuery, useSearchParams, usePathname } from '../embed-shims/next-navigation';
import { PAGE_PARAM, pagedHref } from '../utils/search-params';
import { Pagination } from './pagination';
import { useLoadingScope } from './ui/loading-scope';

/**
 * Where a list keeps the page it is on. A list or a wrapper that hands its pager on takes this too, and spreads it.
 *
 * - In the ADDRESS (the default): the list only reads its page from there. The pager writes it, and nothing else does:
 *   each page is a step of the browser's history, so Back returns to it, and its controls are links to it.
 * - In MEMORY (`onPageChange`): a list in a drawer or a modal, which must not touch the address of the screen under it.
 */
export type PageTurn =
  | {
      /** The param the page is under (default `page`). Lists that share a screen each name their own. */
      pageParam?: string;
      /** Params that describe the page being left (a row opened in it): they leave the address with it. */
      resetParams?: readonly string[];
      /** Opens a page's address through the host's router, for a list whose rows the SERVER reads with the page. */
      navigate?: (href: string) => void;
      onPageChange?: never;
    }
  | { onPageChange: (page: number) => void; pageParam?: never; resetParams?: never; navigate?: never };

export type UnifiedPaginationProps = PageTurn & {
  currentPage: number;
  totalPages: number;
  className?: string;
  /**
   * Keep the row's height when there is only one page, instead of rendering
   * nothing. Stops a one-page result from shifting the content above it.
   */
  reserveSpace?: boolean;
  /** The list is still being read: the pager draws its own skeleton (also in a page's loading scope). */
  loading?: boolean;
};

const NOTHING_TO_RESET: readonly string[] = [];

export function UnifiedPagination({
  currentPage,
  totalPages,
  onPageChange,
  pageParam = PAGE_PARAM,
  resetParams = NOTHING_TO_RESET,
  navigate = pushQuery,
  className = 'mt-8 flex justify-center w-full',
  reserveSpace = false,
  loading: loadingProp = false,
}: UnifiedPaginationProps) {
  const searchParams = useSearchParams();
  const pathname = usePathname();
  const loading = useLoadingScope() || loadingProp;

  // The address of a page of this list: the same for a click, a new tab and a crawler.
  const pageHref = (page: number) => {
    const query = new URLSearchParams(searchParams.toString());
    for (const param of resetParams) query.delete(param);
    return pagedHref(pathname, query, page, pageParam);
  };

  const handlePageChange = (page: number) => {
    // Preserve current scroll position
    const currentScrollY = window.scrollY;

    if (onPageChange) onPageChange(page);
    // The page already shown is no step.
    else if (page !== currentPage) navigate(pageHref(page));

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
        getPageHref={onPageChange ? undefined : pageHref}
      />
    </div>
  );
}
