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
 * THE walk back through the history, nearest entry first: each entry's URL, how many steps back it is, and whether it
 * shows the page the user is on (that page's own state: a paged table, a filter). It ends at an entry that cannot be
 * read or is another site's: nothing past it is a page to go back to.
 */
export function* entriesBehind(
  { entries, index }: ListedHistory,
  base: string,
  recordParam: string = DEFAULT_RECORD_PARAM,
): Generator<{ url: URL; steps: number; isHere: boolean }> {
  const here = entryUrl(entries[index]?.url, base);
  if (!here) return;
  const page = pageOf(here, recordParam);
  for (let at = index - 1; at >= 0; at--) {
    const url = entryUrl(entries[at]?.url, base);
    if (!url || url.origin !== here.origin) return;
    yield { url, steps: index - at, isHere: pageOf(url, recordParam) === page };
  }
}

/**
 * The Navigation API's entries and the current one's index (Chrome and Edge 102+, Safari and iOS 26.2+, Firefox 147+).
 * The API is not in every TS `lib.dom` this is built against, and augmenting the global collides with the built-in
 * `Navigation` interface where it ships, so it is read through an `unknown` cast. `null` on the server and where the
 * API is missing.
 */
export function historyEntries(): ListedHistory | null {
  if (typeof window === 'undefined') return null;
  const navigation = (
    window as unknown as {
      navigation?: { currentEntry?: { index: number } | null; entries?: () => HistoryEntryLike[] };
    }
  ).navigation;
  const current = navigation?.currentEntry;
  if (!current || typeof navigation.entries !== 'function') return null;
  return { entries: navigation.entries(), index: current.index };
}
