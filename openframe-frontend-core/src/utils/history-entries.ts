/**
 * THE one place that reads the browser's history: which page an entry shows, the walk back through them, and when they
 * change. Nothing else opens the Navigation API or walks its entries.
 */

/** A history entry as the Navigation API lists it. */
export interface HistoryEntryLike {
  url: string | null;
}

/** The query param that names a page's record, where the page and its list may share a path. */
export const DEFAULT_RECORD_PARAM = 'id';

/** An entry's URL, resolved against `base` when it is relative; `null` where there is none or it does not parse. */
export function entryUrl(url: string | null | undefined, base?: string): URL | null {
  if (!url) return null;
  try {
    return new URL(url, base);
  } catch {
    return null;
  }
}

/** A URL's path without its trailing slash (a static export serves `/devices/`, the routes say `/devices`). */
export const pathOf = (url: URL): string => url.pathname.replace(/\/+$/, '') || '/';

/** A URL as an in-app link: its path, params and hash, without the origin. */
export const hrefOf = (url: URL): string => `${url.pathname}${url.search}${url.hash}`;

/**
 * The page an entry shows: its path and its record (`recordParam`, by default `id`). Its other params are the page's
 * own state (filters, search, paging), so two entries that differ only there show the same page.
 */
export const pageOf = (url: URL, recordParam: string = DEFAULT_RECORD_PARAM): string =>
  `${pathOf(url)}?${url.searchParams.get(recordParam) ?? ''}`;

/** The history as `historyEntries` lists it: its entries and the current one's index. */
export interface ListedHistory {
  entries: readonly HistoryEntryLike[];
  index: number;
}

/**
 * The history from the page on screen back, nearest entry first: each entry's URL and how many steps back it is (the
 * current one is 0). It ends at an entry that cannot be read or is another site's: nothing past it is a page to go to.
 */
export function* entriesFromHere(
  { entries, index }: ListedHistory,
  base: string,
): Generator<{ url: URL; steps: number }> {
  const origin = entryUrl(entries[index]?.url, base)?.origin;
  for (let at = index; at >= 0; at--) {
    const url = entryUrl(entries[at]?.url, base);
    if (!url || url.origin !== origin) return;
    yield { url, steps: index - at };
  }
}

/**
 * The entries behind the page on screen, and whether each shows that same page (its own state: a paged table, a filter).
 */
export function* entriesBehind(
  history: ListedHistory,
  base: string,
  recordParam: string = DEFAULT_RECORD_PARAM,
): Generator<{ url: URL; steps: number; isHere: boolean }> {
  let page = '';
  for (const { url, steps } of entriesFromHere(history, base)) {
    if (steps === 0) page = pageOf(url, recordParam);
    else yield { url, steps, isHere: pageOf(url, recordParam) === page };
  }
}

interface NavigationLike {
  currentEntry?: { index: number } | null;
  entries?: () => HistoryEntryLike[];
  addEventListener?: (type: string, listener: () => void) => void;
  removeEventListener?: (type: string, listener: () => void) => void;
}

/**
 * The browser's Navigation API (Chrome and Edge 102+, Safari and iOS 26.2+, Firefox 147+), read here and nowhere else.
 * It is not in every TS `lib.dom` this is built against, and augmenting the global collides with the built-in
 * `Navigation` interface where it ships, so it is read through an `unknown` cast. `undefined` on the server and where
 * the API is missing.
 */
function navigationApi(): NavigationLike | undefined {
  if (typeof window === 'undefined') return undefined;
  return (window as unknown as { navigation?: NavigationLike }).navigation;
}

/** The history's entries and the current one's index; `null` on the server and where the browser does not list them. */
export function historyEntries(): ListedHistory | null {
  const navigation = navigationApi();
  const current = navigation?.currentEntry;
  if (!current || typeof navigation.entries !== 'function') return null;
  return { entries: navigation.entries(), index: current.index };
}

/** Runs `onChange` when the current entry changes (Back and Forward alone where the API is missing). Answers the undo. */
export function subscribeToHistory(onChange: () => void): () => void {
  const navigation = navigationApi();
  if (navigation?.addEventListener) {
    navigation.addEventListener('currententrychange', onChange);
    return () => navigation.removeEventListener?.('currententrychange', onChange);
  }
  if (typeof window === 'undefined') return () => undefined;
  window.addEventListener('popstate', onChange);
  return () => window.removeEventListener('popstate', onChange);
}
