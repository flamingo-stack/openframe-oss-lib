'use client';

import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';
import { SearchIcon } from '../icons-v2-generated/interface/search-icon';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { matchesFilterSearch, searchFilterOptions } from '../ui/filter-option-search';
import { Input } from '../ui/input';
import { LoadingItems, LoadingStatus } from '../ui/loading-scope';
import { FilterOptionRows } from './filter-option-rows';
import { allPicks, type PickChange, shownPicks } from './filter-section-picks';
import type { FilterSection } from './filters-dropdown';

/** Loading rows a section draws while its options are read: a typical three (the real count is the data's). */
const FILTER_SKELETON_OPTIONS = 3;

/** A section's options while they are read: the option rows' own box, a bar for each part, and one polite status. */
function FilterOptionsLoading() {
  return (
    <>
      <LoadingStatus label="Loading options" />
      <div
        data-filter-panel="loading"
        aria-hidden
        className="divide-y divide-ods-border overflow-hidden rounded-md border border-ods-border bg-ods-bg"
      >
        <LoadingItems count={FILTER_SKELETON_OPTIONS}>
          {() => (
            <div
              data-loading-item
              className="flex w-full items-center gap-[var(--spacing-system-s)] px-[var(--spacing-system-m)] py-[var(--spacing-system-s)]"
            >
              <UnifiedSkeleton className="h-6 w-6 shrink-0 rounded-[6px]" />
              <TextLineSkeleton type="h4" className="min-w-0 flex-1" />
              <TextLineSkeleton type="h6" className="w-8 shrink-0" />
            </div>
          )}
        </LoadingItems>
      </div>
    </>
  );
}

/**
 * A section's header — sticky so title + Select All (and the search field) stay visible while options scroll.
 */
function FilterSectionHeader({
  section,
  selectAll,
  query,
  onQueryChange,
}: {
  section: FilterSection;
  selectAll: ReactNode;
  query: string;
  onQueryChange: (query: string) => void;
}) {
  const title = <h3 className="text-ods-text-secondary text-h5">{section.title}</h3>;
  if (!section.search) {
    return (
      <div
        data-filter-panel="section-header"
        className="sticky top-0 z-10 flex items-center justify-between bg-ods-bg pb-2"
      >
        {title}
        {selectAll}
      </div>
    );
  }
  return (
    <div
      data-filter-panel="section-header"
      className="sticky top-0 z-10 flex flex-col gap-[var(--spacing-system-xsf)] bg-ods-bg pb-[var(--spacing-system-xsf)]"
    >
      <div className="flex items-center justify-between">
        {title}
        {selectAll}
      </div>
      <Input
        userValue
        data-filter-panel="search"
        aria-label={section.search.placeholder}
        placeholder={section.search.placeholder}
        value={query}
        onChange={event => onQueryChange(event.target.value)}
        startAdornment={<SearchIcon />}
      />
    </div>
  );
}

export interface FilterSectionBlockProps {
  section: FilterSection;
  /** Its place among the sections: every one after the first keeps a gap above it. */
  index: number;
  picks: string[];
  query: string;
  onQueryChange: (query: string) => void;
  onPick: PickChange;
}

/** One section: its header, then its loading rows, or its options and the line that says it has none to show. */
export function FilterSectionBlock({ section, index, picks, query, onQueryChange, onPick }: FilterSectionBlockProps) {
  // A searched section shows the options its query finds and every ticked one.
  const shown = section.search ? searchFilterOptions(section.options, query, picks) : section.options;
  const loading = section.loading === true;
  // A query that finds nothing is said, under the ticked options it keeps.
  const noMatch = query.trim() !== '' && !section.options.some(option => matchesFilterSearch(option.label, query));
  // A list read on opening that came back with nothing.
  const noOptions = !loading && section.loadOnOpen === true && section.options.length === 0;
  // A searched or loaded-on-open list that has nothing to show draws no empty box, only its line below.
  const nothingShown = shown.length === 0 && Boolean(section.search || section.loadOnOpen);
  const allSelected = shown.every(opt => picks.includes(opt.id));
  // Select All picks what is on screen: nothing while the list loads or the search shows none.
  const canSelectAll = section.allowSelectAll === true && section.type === 'checkbox' && !loading && !nothingShown;

  const selectAll = canSelectAll && (
    <Button
      variant="link"
      size="compact"
      noPaddingX
      data-tone="neutral"
      onClick={() =>
        onPick(current => (section.search ? shownPicks(current, shown) : allPicks(current, section.options)))
      }
    >
      {allSelected ? 'Deselect All' : 'Select All'}
    </Button>
  );

  return (
    <div className={cn('space-y-2', index > 0 && 'mt-4')}>
      <FilterSectionHeader section={section} selectAll={selectAll} query={query} onQueryChange={onQueryChange} />
      {loading ? (
        <FilterOptionsLoading />
      ) : (
        <>
          {!nothingShown && <FilterOptionRows section={section} shown={shown} picks={picks} onPick={onPick} />}
          {(noMatch || noOptions) && (
            <p data-filter-panel="empty" className="text-ods-text-secondary text-h6">
              {noMatch ? 'No matches' : 'No options'}
            </p>
          )}
        </>
      )}
    </div>
  );
}
