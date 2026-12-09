'use client';

/**
 * `<SecurityStoriesView>`: OpenSec's Latest list, SELF-CONTAINED like `<ProductReleasesView>`. The host configures the
 * api route (`endpoint`, default `/api/stories`) and, through `runtime.composeContentUrl` / `basePath`, where a story's
 * page is. The view reads `?urgency=` (spelled by `SECURITY_STORY_URGENCY_URL_VALUES`) and `?page=` from the URL,
 * asks the server for that page (`?urgency=&page=&pageSize=`: the server filters, counts and pages), and draws the
 * filter pills, the cards, the pager, and its empty, error and loading states.
 *
 * SSR: pass `initialData` to hydrate the first page without a client round trip.
 */

import { useRouter, useSearchParams, usePathname } from '../../../embed-shims';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import {
  SECURITY_STORY_URGENCIES,
  SECURITY_STORY_URGENCY_LABELS,
  SECURITY_STORY_URGENCY_MEANINGS,
  SECURITY_STORY_URGENCY_URL_VALUES,
  securityStoryUrgencyFromUrl,
  type SecurityStoryListResponse,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { pageCount, positiveInt } from '../../../utils/search-params';
import { ListEmptyState } from '../../list-empty-state';
import { LoadingRegion } from '../../loading/loading-region';
import { LoadError } from '../../ui/error-state';
import { FilterPillRow } from '../../ui/filter-pill-row';
import { LoadingItems, useLoadingScope } from '../../ui/loading-scope';
import { UnifiedPagination } from '../../unified-pagination';
import { SecurityStoryCard } from './security-story-card';

const DEFAULT_ENDPOINT = '/api/stories';
/** Stories a page lists when the host states no `itemsPerPage`: the public API's own page size. */
export const SECURITY_STORIES_PAGE_SIZE = 20;
const URGENCY_PARAM_KEY = 'urgency';
const PAGE_PARAM_KEY = 'page';
/** The filter's "every urgency" value (never written to the URL). */
const ALL = 'all';

const FILTER_OPTIONS = [
  { value: ALL, label: 'All' },
  ...SECURITY_STORY_URGENCIES.map(u => ({
    value: SECURITY_STORY_URGENCY_URL_VALUES[u],
    label: SECURITY_STORY_URGENCY_LABELS[u],
  })),
];

const LIST_FRAME_CLASS = 'overflow-hidden rounded-md border border-ods-border bg-ods-card';
const LIST_ITEM_CLASS = 'border-b border-ods-border last:border-b-0';

export interface SecurityStoriesViewProps {
  /** GET endpoint for the story list. Default `/api/stories`. */
  endpoint?: string;
  /** Optional SSR hydrate for the first page: skips the first client fetch. */
  initialData?: SecurityStoryListResponse;
  /** Page size: the fixed slot count and the `pageSize` sent. Default `SECURITY_STORIES_PAGE_SIZE`. */
  itemsPerPage?: number;
  /** Fallback detail-href prefix when `runtime.composeContentUrl` is not wired. Default `/stories`. */
  basePath?: string;
  className?: string;
}

export function SecurityStoriesView({
  endpoint = DEFAULT_ENDPOINT,
  initialData,
  itemsPerPage = SECURITY_STORIES_PAGE_SIZE,
  basePath = '/stories',
  className,
}: SecurityStoriesViewProps = {}) {
  const searchParams = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();

  const urgency = securityStoryUrgencyFromUrl(searchParams.get(URGENCY_PARAM_KEY));
  const urgencyValue = urgency ? SECURITY_STORY_URGENCY_URL_VALUES[urgency] : ALL;
  const currentPage = positiveInt(searchParams.get(PAGE_PARAM_KEY), 1);

  // Every query param folded into the url, so the url IS the fetch key.
  const listParams = new URLSearchParams({ page: String(currentPage), pageSize: String(itemsPerPage) });
  if (urgency) listParams.set(URGENCY_PARAM_KEY, urgencyValue);
  const inScope = useLoadingScope();
  const {
    data,
    isLoading: fetching,
    error,
    reload,
  } = useSelfFetch<SecurityStoryListResponse>(inScope ? null : `${endpoint}?${listParams.toString()}`, {
    initialData,
  });
  const isLoading = inScope || fetching;

  const stories = data?.data ?? [];
  const totalPages = pageCount(data?.count ?? 0, itemsPerPage);
  const showEmpty = !isLoading && !error && stories.length === 0;

  const writeParams = (edit: (params: URLSearchParams) => void) => {
    const params = new URLSearchParams(searchParams.toString());
    edit(params);
    const query = params.toString();
    router.replace(query ? `${pathname}?${query}` : pathname, { scroll: false });
  };
  const chooseUrgency = (value: string) =>
    writeParams(params => {
      params.delete(PAGE_PARAM_KEY);
      if (value === ALL) params.delete(URGENCY_PARAM_KEY);
      else params.set(URGENCY_PARAM_KEY, value);
    });
  const goToPage = (page: number) => writeParams(params => params.set(PAGE_PARAM_KEY, String(page)));
  const resetFilters = () => chooseUrgency(ALL);

  return (
    <div className={cn('flex w-full flex-col gap-[var(--spacing-system-lf)]', className)}>
      <FilterPillRow
        label="How urgent"
        selectedValue={urgencyValue}
        onValueChange={chooseUrgency}
        options={FILTER_OPTIONS}
      />

      {error ? (
        <LoadError message="Failed to load the stories." onRetry={reload} />
      ) : showEmpty ? (
        <ListEmptyState
          isFiltered={urgency !== null}
          filtered={{
            title: 'Nothing at this level',
            description: 'No story at this level of urgency right now.',
            clearText: 'Show every story',
          }}
          onClearFilters={resetFilters}
          empty={{
            title: 'No stories yet',
            description: 'New stories are published here as soon as they are checked.',
          }}
        />
      ) : (
        <>
          {/* ALWAYS a full page of slots: the list is one height loading and loaded. */}
          <LoadingRegion label="Loading the stories" announce={isLoading} className={LIST_FRAME_CLASS}>
            <LoadingItems count={isLoading ? itemsPerPage : stories.length}>
              {i => (
                <div data-loading-item className={LIST_ITEM_CLASS}>
                  <SecurityStoryCard loading={isLoading} story={stories[i]} basePath={basePath} />
                </div>
              )}
            </LoadingItems>
          </LoadingRegion>
          <div className="flex w-full justify-center">
            <UnifiedPagination
              loading={isLoading}
              currentPage={currentPage}
              totalPages={stories.length > 0 ? totalPages : 0}
              onPageChange={goToPage}
              className="flex w-full justify-center"
              reserveSpace
            />
          </div>
        </>
      )}

      <p className="text-ods-text-muted text-h6">
        How urgent:{' '}
        {SECURITY_STORY_URGENCIES.map((u, i) => (
          <span key={u}>
            {i > 0 && ' '}
            <b className="text-ods-text-secondary">{SECURITY_STORY_URGENCY_LABELS[u]}</b>:{' '}
            {SECURITY_STORY_URGENCY_MEANINGS[u]}
          </span>
        ))}
      </p>
    </div>
  );
}
