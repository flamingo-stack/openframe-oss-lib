'use client';

/**
 * `<SecurityStoriesView>`: the Latest list of security stories, SELF-CONTAINED like `<ProductReleasesView>`. The host configures the
 * api route (`endpoint`, default `/api/stories`) and, through `runtime.composeContentUrl` / `basePath`, where a story's
 * page is. The view reads its filters and page from the URL and asks the server for that page
 * (`?search=&urgency=&tags=&page=&pageSize=`: the server filters, counts and pages). It draws its toolbar (how many
 * stories, and the shared `ListSearchBar`, which suggests stories) and the urgency cards (`UrgencyCards`: what each label means and
 * how many stories it holds), both shown once there are two stories to choose between, what was searched instead of
 * misspelled words, the story grid (`SecurityStoryGrid`, the home page's), the pager when there is more than one page, and its empty, error
 * and loading states.
 *
 * SSR: pass `initialData` to hydrate the first page without a client round trip.
 */

import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { useRouter, useSearchParams, usePathname } from '../../../embed-shims';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import {
  SECURITY_STORIES_PAGE_SIZE,
  SECURITY_STORY_DOCUMENT_TYPE,
  type SecurityStoryListResponse,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { resolveContentHref } from '../../../utils/content-href';
import { countOf } from '../../../utils/count-of';
import { pageCount, positiveInt } from '../../../utils/search-params';
import { urgencyTotal } from '../../../utils/security-story-copy';
import {
  SECURITY_STORY_URGENCY_PARAM,
  SECURITY_STORY_URGENCY_URL_VALUES,
  securityStoryUrgencyFromUrl,
  SECURITY_STORY_BASE_PATH,
} from '../../../utils/security-story-url';
import { TAG_FILTER_PARAM, tagSlugsFromUrl, tagSlugsToUrl } from '../../../utils/tag-filter-url';
import { ListEmptyState } from '../../list-empty-state';
import { LoadingRegion } from '../../loading/loading-region';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { LoadError } from '../../ui/error-state';
import { UnifiedPagination } from '../../unified-pagination';
import { ListSearchBar } from '../list-search/list-search-bar';
import { ListToolbar } from '../list-search/list-toolbar';
import { SearchedFor } from '../list-search/searched-for';
import { UrgencyCards } from '../urgency/urgency-cards';
import { SecurityStoryGrid } from './security-story-grid';

/** What the list says when its filter finds nothing. */
const NO_URGENCY_MATCH = {
  title: 'Nothing at this level',
  description: 'No story at this level of urgency right now.',
};
const NO_MATCH = { title: 'No stories found', description: 'No story matches these filters right now.' };

/** The filter shows once a reader has two stories to choose between. */
const FILTER_MIN_STORIES = 2;

const DEFAULT_ENDPOINT = '/api/stories';
const URGENCY_PARAM_KEY = SECURITY_STORY_URGENCY_PARAM;
const SEARCH_PARAM_KEY = 'search';
const PAGE_PARAM_KEY = 'page';

const NOTE_CLASS = 'min-w-0 text-ods-text-secondary text-h4';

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
  const runtime = useChatRuntime();

  const urgency = securityStoryUrgencyFromUrl(searchParams.get(URGENCY_PARAM_KEY));
  const search = searchParams.get(SEARCH_PARAM_KEY)?.trim() ?? '';
  const tags = tagSlugsFromUrl(searchParams.get(TAG_FILTER_PARAM));
  const narrowed = search !== '' || tags.length > 0;
  const currentPage = positiveInt(searchParams.get(PAGE_PARAM_KEY), 1);

  // Every query param folded into the url, so the url IS the fetch key.
  const listParams = new URLSearchParams({ page: String(currentPage), pageSize: String(itemsPerPage) });
  if (search) listParams.set(SEARCH_PARAM_KEY, search);
  if (urgency) listParams.set(URGENCY_PARAM_KEY, SECURITY_STORY_URGENCY_URL_VALUES[urgency]);
  if (tags.length > 0) listParams.set(TAG_FILTER_PARAM, tagSlugsToUrl(tags));
  // In a loading scope `useSelfFetch` fetches nothing and reports loading itself.
  const { data, isLoading, error, reload } = useSelfFetch<SecurityStoryListResponse>(
    `${endpoint}?${listParams.toString()}`,
    { initialData },
  );

  const stories = data?.data ?? [];
  const totalPages = pageCount(data?.count ?? 0, itemsPerPage);
  const showEmpty = !isLoading && !error && stories.length === 0;
  const totalStories = data?.urgencyCounts ? urgencyTotal(data.urgencyCounts) : (data?.count ?? 0);
  const showFilter = isLoading || urgency !== null || narrowed || totalStories >= FILTER_MIN_STORIES;

  const correction = data?.searchedFor && !isLoading && <SearchedFor searchedFor={data.searchedFor} search={search} />;

  const writeParams = (edit: (params: URLSearchParams) => void) => {
    const params = new URLSearchParams(searchParams.toString());
    edit(params);
    const query = params.toString();
    router.replace(query ? `${pathname}?${query}` : pathname, { scroll: false });
  };
  /** Sets one filter ('' takes it off) and goes back to page 1. */
  const filterBy = (key: string, value: string) =>
    writeParams(params => {
      params.delete(PAGE_PARAM_KEY);
      if (value) params.set(key, value);
      else params.delete(key);
    });
  // Page 1 is the list's own address (no `page`), as the pager's links spell it.
  const goToPage = (page: number) =>
    writeParams(params => {
      if (page <= 1) params.delete(PAGE_PARAM_KEY);
      else params.set(PAGE_PARAM_KEY, String(page));
    });
  const resetFilters = () =>
    writeParams(params => {
      for (const key of [PAGE_PARAM_KEY, SEARCH_PARAM_KEY, URGENCY_PARAM_KEY, TAG_FILTER_PARAM]) params.delete(key);
    });

  return (
    <div className={cn('flex w-full min-w-0 flex-col gap-[var(--spacing-system-lf)]', className)}>
      {showFilter && (
        <ListToolbar
          oneRow
          summary={
            <p className={NOTE_CLASS}>
              {isLoading ? (
                <TextLineSkeleton type="h4" as="span" className="w-24" />
              ) : (
                <>
                  {countOf(data?.count ?? 0, 'story', 'stories')}
                  {/* On a phone the open bar covers this line: there it is said over the list. */}
                  {correction && <span className="content-max-md:hidden"> {correction}</span>}
                </>
              )}
            </p>
          }
        >
          <ListSearchBar<SecurityStoryListResponse>
            collapsible
            placeholder="Search stories"
            search={search}
            onSearch={words => filterBy(SEARCH_PARAM_KEY, words)}
            filterChips={tags.map(slug => {
              const name = data?.tags?.find(tag => tag.slug === slug)?.name;
              // A tag the host does not know is shown as the address spells it, so it can still be removed.
              return { id: slug, label: name ?? slug, variant: 'tag' as const, loading: isLoading && !name };
            })}
            onFilterRemove={slug => filterBy(TAG_FILTER_PARAM, tagSlugsToUrl(tags.filter(tag => tag !== slug)))}
            suggest={{
              urlOf: (words, limit) =>
                `${endpoint}?${new URLSearchParams({ [SEARCH_PARAM_KEY]: words, pageSize: String(limit) })}`,
              // Each leads where its card in the list does.
              itemsOf: ({ data: found }) =>
                found.map(({ id, title, slug, url }) => ({
                  sourceId: `record://${SECURITY_STORY_DOCUMENT_TYPE}/${id}`,
                  title,
                  ...resolveContentHref(runtime?.composeContentUrl, {
                    type: SECURITY_STORY_DOCUMENT_TYPE,
                    slug,
                    basePath,
                    url,
                  }),
                })),
              emptyText: 'No story found',
            }}
          />
        </ListToolbar>
      )}
      {/* The filter is THE urgency cards (what each label means, with its count): the chosen one again shows all. */}
      {showFilter && (
        <UrgencyCards
          counts={data?.urgencyCounts}
          selected={urgency}
          onSelect={u => filterBy(URGENCY_PARAM_KEY, u ? SECURITY_STORY_URGENCY_URL_VALUES[u] : '')}
        />
      )}

      {error ? (
        <LoadError message="Failed to load the stories." onRetry={reload} />
      ) : (
        <>
          {correction && <p className={cn(NOTE_CLASS, 'content-md:hidden')}>Showing stories {correction}</p>}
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
                  isFiltered={urgency !== null || narrowed}
                  filtered={{
                    ...(narrowed ? NO_MATCH : NO_URGENCY_MATCH),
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
