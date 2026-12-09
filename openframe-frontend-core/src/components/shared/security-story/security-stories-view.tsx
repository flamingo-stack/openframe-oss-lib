'use client';

/**
 * `<SecurityStoriesView>`: the Latest list of security stories, SELF-CONTAINED like `<ProductReleasesView>`. The host configures the
 * api route (`endpoint`, default `/api/stories`) and, through `runtime.composeContentUrl` / `basePath`, where a story's
 * page is. The view reads `?urgency=` (spelled by `SECURITY_STORY_URGENCY_URL_VALUES`) and `?page=` from the URL,
 * asks the server for that page (`?urgency=&page=&pageSize=`: the server filters, counts and pages), and draws the
 * filter pills (small, with each urgency's count; an urgency that holds no story is left out, and the row itself only
 * once there are two stories to choose between), the labels in one muted line linking to where they are explained
 * (`labelsHref`), the cards (`SecurityStoryCardList`, the first page's first card featured) across the full width, the
 * pager when there is more than one page, and its empty, error and loading states.
 *
 * SSR: pass `initialData` to hydrate the first page without a client round trip.
 */

import { useRouter, useSearchParams, usePathname } from '../../../embed-shims';
import Link from '../../../embed-shims/next-link';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import {
  SECURITY_STORY_URGENCIES,
  QUIET_LINK_CLASS,
  SECURITY_STORY_URGENCY_LABELS,
  SECURITY_STORY_URGENCY_PARAM,
  SECURITY_STORY_URGENCY_URL_VALUES,
  SECURITY_STORIES_PAGE_SIZE,
  securityStoryUrgencyFromUrl,
  urgencyTotal,
  type SecurityStoryListResponse,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { pageCount, positiveInt } from '../../../utils/search-params';
import { ListEmptyState } from '../../list-empty-state';
import { LoadingRegion } from '../../loading/loading-region';
import { LoadError } from '../../ui/error-state';
import { FilterPillRow } from '../../ui/filter-pill-row';
import { useLoadingScope } from '../../ui/loading-scope';
import { UnifiedPagination } from '../../unified-pagination';
import { SecurityStoryCardList } from './security-story-card';
import { SecurityStoryUrgencyKey, SecurityStoryUrgencyTag } from './security-story-display';

/** The filter shows once a reader has two stories to choose between. */
const FILTER_MIN_STORIES = 2;

/**
 * The labels in one muted line above the list, linking to where they are explained (`labelsHref`): the list runs the
 * page's full width, never beside a second copy of the key. Below the content's md step it stacks (the caption, the
 * badges, the link, each on its own line), so no part hangs alone at a wrap.
 */
function LabelsLine({ href }: { href: string }) {
  // The real badges (the key looks like what it explains), written copy: they stay real while the list loads.
  return (
    <div className="flex flex-col items-start gap-[var(--spacing-system-xsf)] text-ods-text-secondary text-h6 content-md:flex-row content-md:flex-wrap content-md:items-center content-md:gap-[var(--spacing-system-sf)]">
      <span>Labels:</span>
      <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)] content-md:gap-[var(--spacing-system-sf)]">
        {SECURITY_STORY_URGENCIES.map(u => (
          <SecurityStoryUrgencyTag key={u} urgency={u} staticText />
        ))}
      </div>
      <Link href={href} className={QUIET_LINK_CLASS}>
        What they mean
      </Link>
    </div>
  );
}

const DEFAULT_ENDPOINT = '/api/stories';
const URGENCY_PARAM_KEY = SECURITY_STORY_URGENCY_PARAM;
const PAGE_PARAM_KEY = 'page';
/** The filter's "every urgency" value (never written to the URL). */
const ALL = 'all';

/** What each urgency means, in the filter's hint: THE urgency key. */
const URGENCY_HINT = <SecurityStoryUrgencyKey />;

/**
 * The filter's options: All, then each urgency with its count when the server states them (`urgencyCounts`). An
 * urgency that holds no story is left out, unless it is the one chosen.
 */
function filterOptions(counts: SecurityStoryListResponse['urgencyCounts'], selected: string) {
  const all = counts ? urgencyTotal(counts) : undefined;
  return [
    { value: ALL, label: 'All', count: all },
    ...SECURITY_STORY_URGENCIES.filter(
      u => !counts || (counts[u] ?? 0) > 0 || SECURITY_STORY_URGENCY_URL_VALUES[u] === selected,
    ).map(u => ({
      value: SECURITY_STORY_URGENCY_URL_VALUES[u],
      label: SECURITY_STORY_URGENCY_LABELS[u],
      count: counts ? (counts[u] ?? 0) : undefined,
    })),
  ];
}

export interface SecurityStoriesViewProps {
  /** GET endpoint for the story list. Default `/api/stories`. */
  endpoint?: string;
  /** Optional SSR hydrate for the first page: skips the first client fetch. */
  initialData?: SecurityStoryListResponse;
  /** Page size: the fixed slot count and the `pageSize` sent. Default `SECURITY_STORIES_PAGE_SIZE`. */
  itemsPerPage?: number;
  /** Fallback detail-href prefix when `runtime.composeContentUrl` is not wired. Default `/stories`. */
  basePath?: string;
  /** Where the urgency labels are explained (an About page's section): a muted line above the list links there. */
  labelsHref?: string;
  className?: string;
}

export function SecurityStoriesView({
  endpoint = DEFAULT_ENDPOINT,
  initialData,
  itemsPerPage = SECURITY_STORIES_PAGE_SIZE,
  basePath = '/stories',
  labelsHref,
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
  const totalStories = data?.urgencyCounts ? urgencyTotal(data.urgencyCounts) : (data?.count ?? 0);
  const showFilter = isLoading || urgency !== null || totalStories >= FILTER_MIN_STORIES;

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
    <div className={cn('flex w-full min-w-0 flex-col gap-[var(--spacing-system-lf)]', className)}>
      {labelsHref && <LabelsLine href={labelsHref} />}
      {showFilter && (
        <FilterPillRow
          bare
          size="small"
          label="How urgent"
          labelHint={URGENCY_HINT}
          selectedValue={urgencyValue}
          onValueChange={chooseUrgency}
          options={filterOptions(data?.urgencyCounts, urgencyValue)}
        />
      )}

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
          <LoadingRegion label="Loading the stories" announce={isLoading}>
            <SecurityStoryCardList
              stories={stories}
              loading={isLoading}
              skeletonRows={itemsPerPage}
              basePath={basePath}
              featureFirst={currentPage === 1}
            />
          </LoadingRegion>
          <UnifiedPagination
            loading={isLoading}
            currentPage={currentPage}
            totalPages={stories.length > 0 ? totalPages : 0}
            onPageChange={goToPage}
            className="flex w-full justify-center"
          />
        </>
      )}
    </div>
  );
}
