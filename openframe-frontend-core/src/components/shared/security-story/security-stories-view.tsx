'use client';

/**
 * `<SecurityStoriesView>`: the Latest list of security stories, SELF-CONTAINED like `<ProductReleasesView>`. The host configures the
 * api route (`endpoint`, default `/api/stories`) and, through `runtime.composeContentUrl` / `basePath`, where a story's
 * page is. The view reads `?urgency=` (spelled by `SECURITY_STORY_URGENCY_URL_VALUES`) and `?page=` from the URL,
 * asks the server for that page (`?urgency=&tags=&page=&pageSize=`: the server filters, counts and pages), and draws the
 * tags of its address (`?tags=`, a tag badge's link) as removable chips, the urgency cards as its filter (`UrgencyCards`: what each label means and how many stories it holds; shown
 * once there are two stories to choose between), the story grid (`SecurityStoryGrid`, the home page's), the pager when there is more than one page, and its empty, error and loading states.
 *
 * SSR: pass `initialData` to hydrate the first page without a client round trip.
 */

import { useRouter, useSearchParams, usePathname } from '../../../embed-shims';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import { SECURITY_STORIES_PAGE_SIZE, type SecurityStoryListResponse } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { pageCount, positiveInt } from '../../../utils/search-params';
import { urgencyTotal } from '../../../utils/security-story-copy';
import {
  SECURITY_STORY_TAGS_PARAM,
  SECURITY_STORY_URGENCY_PARAM,
  SECURITY_STORY_URGENCY_URL_VALUES,
  securityStoryTagsFromUrl,
  securityStoryUrgencyFromUrl,
  SECURITY_STORY_BASE_PATH,
} from '../../../utils/security-story-url';
import { ListEmptyState } from '../../list-empty-state';
import { LoadingRegion } from '../../loading/loading-region';
import { LoadError } from '../../ui/error-state';
import { Tag } from '../../ui/tag';
import { UnifiedPagination } from '../../unified-pagination';
import { UrgencyCards } from '../urgency/urgency-cards';
import { SecurityStoryGrid } from './security-story-grid';

/** What the list says when its filter finds nothing. */
const NO_URGENCY_MATCH = {
  title: 'Nothing at this level',
  description: 'No story at this level of urgency right now.',
};
const NO_TAG_MATCH = { title: 'No stories found', description: 'No story matches these filters right now.' };

/** The filter shows once a reader has two stories to choose between. */
const FILTER_MIN_STORIES = 2;

const DEFAULT_ENDPOINT = '/api/stories';
const URGENCY_PARAM_KEY = SECURITY_STORY_URGENCY_PARAM;
const PAGE_PARAM_KEY = 'page';
/** The filter's "every urgency" value (never written to the URL). */
const ALL = 'all';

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
  basePath = SECURITY_STORY_BASE_PATH,
  className,
}: SecurityStoriesViewProps = {}) {
  const searchParams = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();

  const urgency = securityStoryUrgencyFromUrl(searchParams.get(URGENCY_PARAM_KEY));
  const urgencyValue = urgency ? SECURITY_STORY_URGENCY_URL_VALUES[urgency] : ALL;
  const tags = securityStoryTagsFromUrl(searchParams.get(SECURITY_STORY_TAGS_PARAM));
  const currentPage = positiveInt(searchParams.get(PAGE_PARAM_KEY), 1);

  // Every query param folded into the url, so the url IS the fetch key.
  const listParams = new URLSearchParams({ page: String(currentPage), pageSize: String(itemsPerPage) });
  if (urgency) listParams.set(URGENCY_PARAM_KEY, urgencyValue);
  if (tags.length > 0) listParams.set(SECURITY_STORY_TAGS_PARAM, tags.join(','));
  // In a loading scope `useSelfFetch` fetches nothing and reports loading itself.
  const { data, isLoading, error, reload } = useSelfFetch<SecurityStoryListResponse>(
    `${endpoint}?${listParams.toString()}`,
    { initialData },
  );

  const stories = data?.data ?? [];
  const totalPages = pageCount(data?.count ?? 0, itemsPerPage);
  const showEmpty = !isLoading && !error && stories.length === 0;
  const totalStories = data?.urgencyCounts ? urgencyTotal(data.urgencyCounts) : (data?.count ?? 0);
  const showFilter = isLoading || urgency !== null || tags.length > 0 || totalStories >= FILTER_MIN_STORIES;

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
  const removeTag = (slug: string) =>
    writeParams(params => {
      params.delete(PAGE_PARAM_KEY);
      const left = tags.filter(tag => tag !== slug);
      if (left.length === 0) params.delete(SECURITY_STORY_TAGS_PARAM);
      else params.set(SECURITY_STORY_TAGS_PARAM, left.join(','));
    });
  // Page 1 is the list's own address (no `page`), as the pager's links spell it.
  const goToPage = (page: number) =>
    writeParams(params => {
      if (page <= 1) params.delete(PAGE_PARAM_KEY);
      else params.set(PAGE_PARAM_KEY, String(page));
    });
  const resetFilters = () =>
    writeParams(params => {
      for (const key of [PAGE_PARAM_KEY, URGENCY_PARAM_KEY, SECURITY_STORY_TAGS_PARAM]) params.delete(key);
    });

  return (
    <div className={cn('flex w-full min-w-0 flex-col gap-[var(--spacing-system-lf)]', className)}>
      {tags.length > 0 && (
        <div role="group" aria-label="Filtered by tag" className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          {tags.map(slug => {
            const name = data?.tags?.find(tag => tag.slug === slug)?.name;
            // A tag the host does not know is shown as the address spells it, so it can still be removed.
            const label = name ?? slug;
            return (
              <Tag
                key={slug}
                // The skin and label width of a tag in every other list's filter (`SearchInput`'s tag chips).
                variant="badge"
                label={label}
                labelClassName="max-w-[120px] truncate"
                loading={isLoading && !name}
                closeLabel={`Remove ${label}`}
                onClose={() => removeTag(slug)}
              />
            );
          })}
        </div>
      )}
      {/* The filter is THE urgency cards (what each label means, with its count): the chosen one again shows all. */}
      {showFilter && (
        <UrgencyCards
          counts={data?.urgencyCounts}
          selected={urgency}
          onSelect={u => chooseUrgency(u ? SECURITY_STORY_URGENCY_URL_VALUES[u] : ALL)}
        />
      )}

      {error ? (
        <LoadError message="Failed to load the stories." onRetry={reload} />
      ) : (
        <>
          {/* ALWAYS a full page of room: the list is one height loading, loaded, filtered and empty. */}
          <div className="relative">
            <LoadingRegion label="Loading the stories" announce={isLoading}>
              <SecurityStoryGrid
                stories={stories}
                loading={isLoading}
                skeletonCount={itemsPerPage}
                reserveSlots={itemsPerPage}
                priorityCover
                basePath={basePath}
              />
            </LoadingRegion>
            {showEmpty && (
              <div className="absolute inset-x-0 top-0">
                <ListEmptyState
                  isFiltered={urgency !== null || tags.length > 0}
                  filtered={{
                    ...(tags.length > 0 ? NO_TAG_MATCH : NO_URGENCY_MATCH),
                    clearText: 'Show every story',
                  }}
                  onClearFilters={resetFilters}
                  empty={{
                    title: 'No stories yet',
                    description: 'New stories are published here as soon as they are checked.',
                  }}
                />
              </div>
            )}
          </div>
          <UnifiedPagination
            loading={isLoading}
            currentPage={currentPage}
            totalPages={stories.length > 0 ? totalPages : 0}
            onPageChange={goToPage}
            // The view is the ONE writer of `?page=` (`goToPage`, through the router); the pager writes no URL itself.
            syncUrl={false}
            reserveSpace
            className="flex w-full justify-center"
          />
        </>
      )}
    </div>
  );
}
