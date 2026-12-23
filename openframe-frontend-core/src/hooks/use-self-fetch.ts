'use client';

import { useEffect, useRef, useState, type Dispatch, type SetStateAction } from 'react';
import { useLoadingScope } from '../components/ui/loading-scope';
import { contentFetch } from '../utils/embed-content-fetch';

export interface UseSelfFetchResult<T> {
  data: T | null;
  /** The url `data` came from (`null` until something lands). While a new url
   *  loads, `data` still holds the previous one — compare before trusting it. */
  dataUrl: string | null;
  /** Imperatively patch the fetched data (e.g. optimistic vote updates). */
  setData: Dispatch<SetStateAction<T | null>>;
  isLoading: boolean;
  error: boolean;
  /** The failure was the server's 404: there is no such record. Any other `error` is worth a retry. */
  notFound: boolean;
  /** Re-run the fetch (error-retry affordance). */
  reload: () => void;
}

/**
 * The single source for the 4 self-fetching content views
 * (`ProductReleasesView`, `RoadmapView`, the onboarding catalog/detail). GETs a
 * configured `url` into component state with **plain `fetch` + `useEffect`** —
 * deliberately NO react-query, so embedders don't need a QueryClient. This is
 * the same technology choice the shipped `DeliveryLists` makes; that component
 * predates this hook and still hand-rolls the loop (a future pass can migrate
 * it onto a two-url variant of this hook).
 *
 * Behaviour:
 *   - `url = null` → fetching is DISABLED (controlled / SSR mode, or missing
 *     config); returns `initialData ?? null` and never fetches.
 *   - `initialData` provided → hydrates immediately and SKIPS the first fetch
 *     (so the hub's server-rendered data isn't re-fetched on mount); later
 *     `url` changes still re-fetch.
 *   - a `cancelled` guard ensures an in-flight response from a STALE `url`
 *     (e.g. a fast pagination / section toggle) can't overwrite a newer one.
 *   - `reload()` bumps an internal key to retry after an error.
 *   - `revalidateOnVisibleAfterMs` (opt-in) → re-fetch when the tab becomes
 *     visible AND the held data is older than the threshold. Event-driven
 *     freshness with ZERO background requests — the replacement for
 *     setInterval polling. Data age counts from the last completed fetch, or
 *     from mount when `initialData` seeded it (an SSR seed is milliseconds
 *     old — without that, the first refocus would always refire).
 *
 * Re-fetches whenever `url` changes, so callers fold all query params INTO the
 * url string (the url IS the cache key).
 */
export function useSelfFetch<T>(
  givenUrl: string | null,
  options?: { initialData?: T; revalidateOnVisibleAfterMs?: number },
): UseSelfFetchResult<T> {
  // In a loading scope nothing is fetched: the view draws itself with the data it was given (its loading state
  // when it was given none).
  const held = useLoadingScope();
  const url = held ? null : givenUrl;
  const initialData = options?.initialData;
  const revalidateOnVisibleAfterMs = options?.revalidateOnVisibleAfterMs;
  const [data, setData] = useState<T | null>(initialData ?? null);
  const [dataUrl, setDataUrl] = useState<string | null>(initialData !== undefined ? givenUrl : null);
  // From `givenUrl`, not the held `url`, on purpose: a view held in a loading scope with no data IS loading
  // (callers such as RoadmapView draw their skeleton from `isLoading && !data`). When the scope ends, `url` becomes
  // `givenUrl` and the fetch below settles it.
  const [isLoading, setIsLoading] = useState(initialData === undefined && givenUrl !== null);
  const [error, setError] = useState(false);
  const [notFound, setNotFound] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  // When the held data was obtained: seeded at mount for SSR-hydrated data,
  // stamped after each completed fetch. Drives the visibility revalidation age
  // check. 0 = nothing held yet (first visible event may fetch).
  // The mount timestamp comes from a lazy `useState` initialiser — a
  // `useRef(Date.now())` argument is re-evaluated on every render.
  const [mountedAt] = useState(() => Date.now());
  const dataAtRef = useRef<number>(initialData !== undefined ? mountedAt : 0);
  // The url whose data we currently hold — seeded from SSR `initialData`, then set after
  // each completed fetch. The effect skips the fetch when this equals `url` (so server-
  // rendered data isn't re-fetched on mount). A VALUE compare (not a one-shot flag) so the
  // SSR-hydration skip survives React 18 StrictMode's mount→unmount→remount in dev;
  // `reload()` nulls it to force a re-fetch of the same url.
  const dataUrlRef = useRef<string | null>(initialData !== undefined ? givenUrl : null);

  // Both resets below are prop-driven, so they use React's "adjust state while
  // rendering" pattern rather than an effect. From an effect each one commits a
  // frame showing the superseded data (or a spinner that will never resolve)
  // and then immediately re-renders to correct it; done here the wrong frame
  // never reaches the screen.
  const [syncedProps, setSyncedProps] = useState({ url, initialData });
  if (syncedProps.url !== url || syncedProps.initialData !== initialData) {
    setSyncedProps({ url, initialData });
    // A CONTROLLED `initialData` changed (e.g. the host navigates between
    // detail slugs without remounting). No-op in self-fetch mode, where
    // `initialData` is `undefined`.
    if (syncedProps.initialData !== initialData && initialData !== undefined) {
      setData(initialData);
      setDataUrl(url);
    }
    // Fetching just got disabled — nothing will land to clear the spinner.
    if (syncedProps.url !== url && url === null) {
      setIsLoading(false);
    }
  }

  useEffect(() => {
    if (url === null) return undefined;
    // Already hold data for this exact url (SSR-hydrated, or a prior completed fetch) →
    // skip. `reload()` clears `dataUrlRef` so a retry of the same url still fetches.
    if (dataUrlRef.current === url) return undefined;
    const ctrl = new AbortController();
    let cancelled = false;
    async function load() {
      try {
        setIsLoading(true);
        setError(false);
        setNotFound(false);
        const res = await contentFetch(url as string, { signal: ctrl.signal });
        if (!cancelled && res.status === 404) setNotFound(true);
        if (!res.ok) throw new Error(`Request failed (${res.status})`);
        const json = (await res.json()) as T;
        if (!cancelled) {
          setData(json);
          setDataUrl(url);
          dataUrlRef.current = url; // remember the url we now hold data for
          dataAtRef.current = Date.now();
        }
      } catch (err) {
        // AbortError on cleanup (unmount / stale-url change / React StrictMode's dev
        // double-invoke) is EXPECTED — the request was intentionally aborted. Aborting
        // also means the orphaned StrictMode fetch shows as "cancelled" instead of
        // completing as a wasted duplicate (parity with useChatIdentity). Only real
        // failures fall through to the error state + console.
        if (cancelled || (err as Error)?.name === 'AbortError') return;
        setError(true);
        console.error('useSelfFetch:', url, err);
      } finally {
        if (!cancelled) setIsLoading(false);
      }
    }
    // Never rejects — try/catch/finally, every write gated on `cancelled`.
    void load();
    return () => {
      cancelled = true;
      ctrl.abort();
    };
    // `url` folds in every query param; `reloadKey` drives retry.
  }, [url, reloadKey]);

  // ONE force-refetch mechanic shared by reload() and the visibility
  // revalidation: clear the held-url skip, bump the effect key.
  const forceReload = () => {
    dataUrlRef.current = null;
    setReloadKey(k => k + 1);
  };

  // Opt-in visibility-driven revalidation. Registered only when the option is
  // set and fetching is enabled; SSR-safe (effects don't run on the server)
  // and StrictMode-safe (idempotent listener, cleaned up per mount cycle).
  useEffect(() => {
    if (!revalidateOnVisibleAfterMs || url === null) return undefined;
    const onVisible = () => {
      if (document.visibilityState !== 'visible') return;
      if (Date.now() - dataAtRef.current < revalidateOnVisibleAfterMs) return;
      forceReload();
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => document.removeEventListener('visibilitychange', onVisible);
  }, [url, revalidateOnVisibleAfterMs]);

  return {
    data,
    dataUrl,
    setData,
    isLoading,
    error,
    notFound,
    // Force a re-fetch of the current url (error-retry affordance).
    reload: forceReload,
  };
}
