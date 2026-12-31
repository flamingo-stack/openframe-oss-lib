import type { MouseEvent } from 'react';
import {
  DEFAULT_RECORD_PARAM,
  entryUrl,
  type HistoryEntryLike,
  historyEntries,
  hrefOf,
  pageOf,
  pathOf,
} from '../../utils/history-entries';

/**
 * Runs before a crumb takes the user off the page: a session to end, unsaved changes to ask about. `false`, or a
 * promise of it, keeps the user on the page. It is told where the crumb leads: another view of the same page asks nothing.
 */
export type LeavePage = ((href: string) => void) | ((href: string) => boolean | Promise<boolean>);

export interface CrumbClickOptions {
  /** Opens a page as a new history entry (the router's `push`). */
  push: (href: string) => void;
  onLeave?: LeavePage;
  /**
   * The level's own click, in place of opening it as the user left it; it runs after `onLeave`. When the page had to
   * ask first, the browser's click is over by the answer: the level's link opens instead.
   */
  onClick?: (event: MouseEvent<HTMLAnchorElement>) => void;
  /** The query param that names the page's record, for a record opened on its list's own path. Default `id`. */
  recordParam?: string;
  /** Another page that shows the level too (`PageBreadcrumbParent.shownAt`). */
  shownAt?: (page: URL) => boolean;
  /**
   * The page being left (its path) goes back in history instead of adding an entry: a page that connects to something
   * as it opens would otherwise connect again when the browser's Back returns to it.
   */
  leavesByHistory?: (path: string) => boolean;
}

/** The entry shows the crumb's page: the same path and record, and every param of the crumb's link the same. */
function shows(entry: URL, crumb: URL, recordParam: string): boolean {
  if (pageOf(entry, recordParam) !== pageOf(crumb, recordParam)) return false;
  for (const [key, value] of crumb.searchParams) {
    if (entry.searchParams.get(key) !== value) return false;
  }
  return true;
}

/** The entry is a page under the crumb's: a path below its path, or a record opened on that path. Everything is under Home. */
function isUnder(entry: URL, crumb: URL, recordParam: string): boolean {
  const path = pathOf(crumb);
  if (path === '/') return false;
  if (pathOf(entry) === path) return entry.searchParams.has(recordParam) && !crumb.searchParams.has(recordParam);
  return pathOf(entry).startsWith(`${path}/`);
}

/**
 * How many history entries back the crumb's page is, when this page was opened over it: the nearest entry showing
 * another page, the entries this page added for itself (a paged table's pages) skipped, and the pages under the same
 * crumb this one was opened from (one record's link to the next). A crumb click adds an entry, so the page behind can
 * be one this page led to (customer, device, customer again): the walk then goes on from this page's earlier visit.
 * `null` when no visit was opened over the crumb's page (the user came from elsewhere), or when there is nothing
 * behind; the crumb then opens its link.
 */
export function stepsBackToCrumb(
  href: string,
  entries: readonly HistoryEntryLike[],
  currentIndex: number,
  base: string,
  { recordParam = DEFAULT_RECORD_PARAM, shownAt }: Pick<CrumbClickOptions, 'recordParam' | 'shownAt'> = {},
): number | null {
  const here = entryUrl(entries[currentIndex]?.url, base);
  const crumb = entryUrl(href, base);
  if (!here || !crumb) return null;
  // Whether the entry after this one leads to this page, so this one is what that visit was opened over.
  let openedHere = true;
  for (let index = currentIndex - 1; index >= 0; index--) {
    const entry = entryUrl(entries[index]?.url, base);
    // An entry the API cannot read (another origin): nothing to compare.
    if (!entry || entry.origin !== crumb.origin) return null;
    const isHere = pageOf(entry, recordParam) === pageOf(here, recordParam);
    if (!isHere && openedHere && (shows(entry, crumb, recordParam) || shownAt?.(entry))) return currentIndex - index;
    openedHere = isHere || (openedHere && isUnder(entry, crumb, recordParam));
  }
  return null;
}

/** Opens the crumb's page as the user left it; `null` when this page was not opened over it. */
function openAsLeft(
  href: string,
  { push, recordParam, shownAt, leavesByHistory }: CrumbClickOptions,
  base: string,
): (() => void) | null {
  const history = historyEntries();
  const steps = history ? stepsBackToCrumb(href, history.entries, history.index, base, { recordParam, shownAt }) : null;
  if (!history || steps === null) return null;
  const target = entryUrl(history.entries[history.index - steps]?.url, base);
  if (!target) return null;
  const here = entryUrl(history.entries[history.index]?.url, base);
  if (here && leavesByHistory?.(pathOf(here))) return () => window.history.go(-steps);
  return () => push(hrefOf(target));
}

/**
 * THE rule of a crumb's plain click (a click with a modifier key opens a new tab and never gets here). `onLeave` runs
 * first, and may keep the user on the page. Then, when this page was opened over the crumb's page, the click opens that
 * entry's URL, so its filters, search and paging come back with it; otherwise the link opens the crumb's page. Either
 * way it is a new entry, so the browser's Back returns to the page left (except `leavesByHistory`).
 */
export function crumbClick(href: string, options: CrumbClickOptions) {
  return (event: MouseEvent<HTMLAnchorElement>) => {
    const answer = options.onLeave?.(href);
    if (answer === false) {
      event.preventDefault();
      return;
    }
    const base = window.location.href;
    if (answer instanceof Promise) {
      // The link must not go on while the question is open.
      event.preventDefault();
      void answer.then(
        leaves => {
          if (leaves) (openAsLeft(href, options, base) ?? (() => options.push(href)))();
        },
        // A question that failed is not a yes.
        () => undefined,
      );
      return;
    }
    if (options.onClick) {
      options.onClick(event);
      return;
    }
    const open = openAsLeft(href, options, base);
    if (!open) return;
    event.preventDefault();
    open();
  };
}
