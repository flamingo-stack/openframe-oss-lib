'use client';

import { useEffect, useRef, useState } from 'react';
import type { DateRange } from 'react-day-picker';
import { useIsomorphicLayoutEffect } from '../../hooks/ui/use-isomorphic-layout-effect';
import { cn } from '../../utils/cn';
import { SearchIcon } from '../icons-v2-generated/interface/search-icon';
import { Filter02Icon } from '../icons-v2-generated/sort-and-filter/filter-02-icon';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';
import type { DataTableFilters } from './data-table/types';
import { DateFilterPanel, type DateFilterResult } from './date-picker';
import { FilterCheckboxItem } from './filter-checkbox-item';
import { matchesFilterSearch, searchFilterOptions } from './filter-option-search';
import { Input } from './input';
import { LOADING_NOOP, LoadingItems, LoadingScope, LoadingStatus } from './loading-scope';
import { ModalV2, ModalV2Content, ModalV2Footer, ModalV2Header, ModalV2Title } from './modal-v2';
import { ScrollFadeOverlay, useScrollFade } from './scroll-fade';
import { SortColumnItem, type SortConfig, type SortDirection } from './sort-column-item';
import { TagKeyValueFilter, type TagKeyConfig } from './tag-key-value-filter';

export interface FilterModalOption {
  id: string;
  label: string;
  count?: number;
}

export interface FilterGroup {
  id: string;
  title: string;
  options: FilterModalOption[];
  /**
   * The group's options are read when the sheet opens (a table column's `meta.filter.loadOnOpen`): it is drawn even
   * while it has none, and opening the sheet calls `onOpenChange(true)` for it (closing, `false`).
   */
  loadOnOpen?: boolean;
  /** The options are in flight: loading rows stand in their place. */
  loading?: boolean;
  /**
   * With `loadOnOpen`: told when the sheet opens and closes. Every such group is told in one synchronous pass, so a
   * host that batches its state reads all of them in one request.
   */
  onOpenChange?: (open: boolean) => void;
  /** A search field above the group's options, matched as the column dropdown matches (`matchesFilterSearch`). */
  search?: { placeholder: string };
}

export interface FilterModalProps {
  isOpen: boolean;
  onClose: () => void;
  title?: string;
  filterGroups: FilterGroup[];
  onFilterChange: (filters: DataTableFilters) => void;
  currentFilters?: DataTableFilters;
  resetButtonText?: string;
  applyButtonText?: string;
  className?: string;
  sortConfig?: SortConfig;
  onSort?: (column: string, direction: SortDirection) => void;
  onSortClear?: (column: string) => void;
  /** Tag key:value filter config. When provided, renders a key→value filter section */
  tagFilterKeys?: TagKeyConfig[];
  /** Currently selected tags in "key:value" format */
  selectedTags?: string[];
  /** Called when tag selection changes */
  onTagsChange?: (tags: string[]) => void;
  /** Title for the tag keys section */
  tagFilterTitle?: string;
  /** Show skeleton loading state */
  isLoading?: boolean;
  /** Date sort + range filter rendered as the last section. Drafted with the
   *  other filters and committed via `onChange` on Apply (defaults on Reset). */
  dateFilter?: {
    /** Section title. Defaults to 'Date'. */
    title?: string;
    /** Applied sort direction. Defaults to `defaultSort`. */
    sort?: SortDirection;
    /** Baseline sort direction restored by Reset. Defaults to 'desc'. */
    defaultSort?: SortDirection;
    /** Applied date range. */
    range?: DateRange;
    /** Minimum selectable date. */
    fromDate?: Date;
    /** Maximum selectable date (e.g. today, to block future dates). */
    toDate?: Date;
    /** Fired on Apply with the drafted values, and on Reset with the defaults. */
    onChange: (result: DateFilterResult) => void;
  };
  /** Text shown in empty state title */
  emptyStateTitle?: string;
  /** Text shown in empty state description */
  emptyStateDescription?: string;
}

/** Filter groups a loading modal draws (its groups are read with the facets): a typical two. */
const FILTER_MODAL_SKELETON_GROUPS = 2;

/** Options each loading group draws: a typical three (a facet's option count is the data's). */
const FILTER_MODAL_SKELETON_OPTIONS = 3;

/** No query typed in any group. */
const NO_QUERIES: Record<string, string> = Object.freeze({});

export function FilterModal({
  isOpen,
  onClose,
  title = 'Sort and Filter',
  filterGroups,
  onFilterChange,
  currentFilters = {},
  resetButtonText = 'Reset Filters',
  applyButtonText = 'Apply Filters',
  className,
  sortConfig,
  onSort,
  onSortClear,
  tagFilterKeys,
  selectedTags,
  onTagsChange,
  tagFilterTitle,
  dateFilter,
  isLoading = false,
  emptyStateTitle = 'No filters available',
  emptyStateDescription = 'There are no filter options to display at the moment',
}: FilterModalProps) {
  const [selectedFilters, setSelectedFilters] = useState<DataTableFilters>(() => {
    return { ...currentFilters };
  });
  const [pendingTags, setPendingTags] = useState<string[]>(selectedTags ?? []);
  // The groups' search queries, by group id. They last while the sheet is open: each opening starts with the full
  // lists.
  const [queries, setQueries] = useState<Record<string, string>>(NO_QUERIES);
  const [queriesOpen, setQueriesOpen] = useState(isOpen);
  if (queriesOpen !== isOpen) {
    setQueriesOpen(isOpen);
    if (isOpen && queries !== NO_QUERIES) setQueries(NO_QUERIES);
  }

  // The groups read on opening are told the sheet opened, and that it closed (or unmounted open): every one in ONE
  // synchronous pass, so a host that batches its state sends one request. In a layout effect, so their loading rows
  // are what the opened sheet first paints. The groups are read through a ref (a host rebuilds them every render); the
  // ones told `true` are the ones told `false`, each with its current callback when it is still there.
  const groupsRef = useRef(filterGroups);
  useIsomorphicLayoutEffect(() => {
    groupsRef.current = filterGroups;
  });
  useIsomorphicLayoutEffect(() => {
    if (!isOpen) return undefined;
    const told = groupsRef.current.filter(group => group.loadOnOpen && group.onOpenChange);
    for (const group of told) group.onOpenChange?.(true);
    return () => {
      for (const group of told) {
        (groupsRef.current.find(current => current.id === group.id)?.onOpenChange ?? group.onOpenChange)?.(false);
      }
    };
  }, [isOpen]);

  const dateDefaultSort: SortDirection = dateFilter?.defaultSort ?? 'desc';
  const [draftDateSort, setDraftDateSort] = useState<SortDirection>(dateFilter?.sort ?? dateDefaultSort);
  const [draftDateRange, setDraftDateRange] = useState<DateRange | undefined>(dateFilter?.range);

  // Scroll shadows: bottom fade by default while content continues below,
  // top fade once scrolled (same pattern as the chat lists).
  const { scrollRef, fadeTop, fadeBottom, update: updateFade } = useScrollFade<HTMLDivElement>();

  // Re-seeding the drafts is keyed on the modal opening and on the CONTENT of
  // the incoming filters — a parent that rebuilds the same objects every render
  // must not stomp what the user has picked. The keys are extracted to named
  // variables (a `JSON.stringify(...)` inline in the array is opaque to static
  // checking), and the values themselves are read at fire time through a ref so
  // the effect has no stale-closure gap and no identity dependency.
  const seedKey = `${JSON.stringify(currentFilters)}|${JSON.stringify(selectedTags ?? [])}`;
  const seedSourceRef = useRef({ currentFilters, selectedTags, dateFilter, dateDefaultSort });
  useEffect(() => {
    seedSourceRef.current = { currentFilters, selectedTags, dateFilter, dateDefaultSort };
  });

  useEffect(() => {
    if (!isOpen) return;
    const seed = seedSourceRef.current;
    setSelectedFilters({ ...seed.currentFilters });
    setPendingTags(seed.selectedTags ?? []);
    setDraftDateSort(seed.dateFilter?.sort ?? seed.dateDefaultSort);
    setDraftDateRange(seed.dateFilter?.range);
  }, [isOpen, seedKey]);

  const handleFilterToggle = (groupId: string, optionId: string, checked: boolean) => {
    setSelectedFilters((prev: DataTableFilters) => {
      const current = prev[groupId] || [];
      const updated = checked
        ? current.includes(optionId)
          ? current
          : [...current, optionId]
        : current.filter((id: string) => id !== optionId);

      if (updated.length > 0) {
        return { ...prev, [groupId]: updated };
      }
      const next = { ...prev };
      delete next[groupId];
      return next;
    });
  };

  const handleReset = () => {
    onFilterChange({});
    onTagsChange?.([]);
    dateFilter?.onChange({ sort: dateDefaultSort, range: undefined });
    onClose();
  };

  const handleApply = () => {
    onFilterChange(selectedFilters);
    onTagsChange?.(pendingTags);
    dateFilter?.onChange({ sort: draftDateSort, range: draftDateRange });
    onClose();
  };

  const getColumnDirection = (columnKey: string): SortDirection | undefined => {
    return sortConfig?.sortBy === columnKey ? sortConfig.sortDirection : undefined;
  };

  const hasSort = !!sortConfig && sortConfig.columns.length > 0;
  // A group with no options is skipped below, so it does not count: a modal whose
  // groups are all empty would otherwise draw a blank body instead of its empty state.
  // A group read on opening is drawn with none (loading, or saying it has none), so it counts.
  const hasFilterGroups = filterGroups.some(group => group.options.length > 0 || group.loadOnOpen === true);
  const hasTagFilter = !!tagFilterKeys && tagFilterKeys.length > 0 && !!onTagsChange;
  const isEmpty = !isLoading && !hasSort && !hasFilterGroups && !hasTagFilter && !dateFilter;

  return (
    <ModalV2
      isOpen={isOpen}
      onClose={onClose}
      // Full width as the phone's bottom sheet. A wide window gets the medium dialog
      // width instead: page content narrowed by a docked side panel shows the
      // mobile filter button there too, and a window-wide sheet read as broken.
      className={cn('max-h-[90vh] max-w-none md:max-w-[min(42rem,calc(100vw-2rem))]', className)}
    >
      <ModalV2Header>
        <ModalV2Title>{title}</ModalV2Title>
      </ModalV2Header>

      <ModalV2Content
        className={cn(
          'flex min-h-0 flex-1 flex-col',
          !isEmpty && 'md:rounded-md md:border md:border-ods-border md:bg-ods-bg md:px-3',
        )}
      >
        <div className="relative flex min-h-0 flex-1 flex-col">
          <div
            ref={scrollRef}
            onScroll={updateFade}
            className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto md:py-3"
          >
            {isEmpty ? (
              <div className="flex h-[240px] flex-col items-center justify-center gap-6 p-6">
                <Filter02Icon className="text-ods-text-secondary" size={24} />
                <div className="flex flex-col items-center text-center text-ods-text-secondary">
                  <p className="text-h4">{emptyStateTitle}</p>
                  <p className="text-h6">{emptyStateDescription}</p>
                </div>
              </div>
            ) : (
              // ONE tree for both forms: while the facets are read (`isLoading`) the modal is its own loading state in a
              // scope (inert): the sort columns and the date filter the page configures are drawn real, the read filter
              // groups as their loading rows.
              <LoadingScope active={isLoading} className="contents">
                {/* Sort columns */}
                {sortConfig && sortConfig.columns.length > 0 && (
                  <div className="flex flex-col gap-1">
                    <span className="text-ods-text-secondary text-h5">{sortConfig.title || 'Sort By'}</span>
                    <div className="overflow-hidden rounded-md border border-ods-border">
                      {sortConfig.columns.map(column => (
                        <SortColumnItem
                          key={column.key}
                          column={column}
                          currentDirection={getColumnDirection(column.key)}
                          onSort={direction => onSort?.(column.key, direction)}
                          onClear={onSortClear ? () => onSortClear(column.key) : undefined}
                        />
                      ))}
                    </div>
                  </div>
                )}

                {isLoading ? (
                  <LoadingItems count={FILTER_MODAL_SKELETON_GROUPS}>
                    {() => (
                      <div data-loading-item className="flex flex-col gap-1">
                        <TextLineSkeleton type="h5" className="w-24" />
                        <div className="overflow-hidden rounded-md border border-ods-border">
                          <LoadingItems count={FILTER_MODAL_SKELETON_OPTIONS}>
                            {() => (
                              <FilterCheckboxItem
                                data-loading-item
                                label=""
                                count={0}
                                checked={false}
                                onChange={LOADING_NOOP}
                              />
                            )}
                          </LoadingItems>
                        </div>
                      </div>
                    )}
                  </LoadingItems>
                ) : (
                  <>
                    {/* Filter groups. A group with no options is skipped, not drawn as an
            empty box: same rule the column funnels follow — a control that
            cannot be used is worse than no control. */}
                    {filterGroups.map(group => {
                      if (group.options.length === 0 && !group.loadOnOpen) return null;
                      const groupSelection = selectedFilters[group.id] || [];
                      const query = group.search ? (queries[group.id] ?? '') : '';
                      // A searched group shows the options its query finds and every ticked one.
                      const shown = group.search
                        ? searchFilterOptions(group.options, query, groupSelection)
                        : group.options;
                      const loading = group.loading === true;
                      const noMatch =
                        query.trim() !== '' && !group.options.some(option => matchesFilterSearch(option.label, query));
                      const noOptions = !loading && group.loadOnOpen === true && group.options.length === 0;
                      return (
                        <div key={group.id} data-loading-item className="flex flex-col gap-1">
                          <span className="text-ods-text-secondary text-h5">{group.title}</span>
                          {group.search && (
                            <Input
                              userValue
                              aria-label={group.search.placeholder}
                              placeholder={group.search.placeholder}
                              value={query}
                              onChange={event => {
                                const { value } = event.target;
                                setQueries(prev => ({ ...prev, [group.id]: value }));
                              }}
                              startAdornment={<SearchIcon />}
                            />
                          )}
                          {loading && <LoadingStatus label={`Loading ${group.title} options`} />}
                          {loading ? (
                            // The group's own loading rows, the same ones the whole sheet draws while it loads.
                            <LoadingScope className="overflow-hidden rounded-md border border-ods-border">
                              <LoadingItems count={FILTER_MODAL_SKELETON_OPTIONS}>
                                {() => (
                                  <FilterCheckboxItem
                                    data-loading-item
                                    label=""
                                    count={0}
                                    checked={false}
                                    onChange={LOADING_NOOP}
                                  />
                                )}
                              </LoadingItems>
                            </LoadingScope>
                          ) : (
                            shown.length > 0 && (
                              <div className="overflow-hidden rounded-md border border-ods-border">
                                {shown.map(option => (
                                  <FilterCheckboxItem
                                    key={option.id}
                                    data-loading-item
                                    label={option.label}
                                    count={option.count}
                                    checked={groupSelection.includes(option.id)}
                                    onChange={checked => handleFilterToggle(group.id, option.id, checked)}
                                  />
                                ))}
                              </div>
                            )
                          )}
                          {(noMatch || noOptions) && (
                            <p className="text-ods-text-secondary text-h6">{noMatch ? 'No matches' : 'No options'}</p>
                          )}
                        </div>
                      );
                    })}
                  </>
                )}
                {/* Tag key:value filter */}
                {tagFilterKeys && tagFilterKeys.length > 0 && onTagsChange && (
                  <TagKeyValueFilter
                    keys={tagFilterKeys}
                    selectedTags={pendingTags}
                    onTagsChange={setPendingTags}
                    keysTitle={tagFilterTitle}
                  />
                )}
                {/* Date sort + range filter */}
                {dateFilter && (
                  <div className="flex flex-col gap-1">
                    <span className="text-ods-text-secondary text-h5">{dateFilter.title ?? 'Date'}</span>
                    <DateFilterPanel
                      mode="range"
                      sort={draftDateSort}
                      onSortChange={setDraftDateSort}
                      selected={draftDateRange}
                      onSelect={value => setDraftDateRange(value as DateRange | undefined)}
                      fromDate={dateFilter.fromDate}
                      toDate={dateFilter.toDate}
                      className="gap-[var(--spacing-system-xxs)]"
                    />
                  </div>
                )}
              </LoadingScope>
            )}
          </div>

          {/* Scroll shadows over the filter list edges */}
          <ScrollFadeOverlay edge="top" visible={fadeTop} />
          <ScrollFadeOverlay edge="bottom" visible={fadeBottom} />
        </div>
      </ModalV2Content>

      <ModalV2Footer>
        <Button variant="outline" className="h-11 flex-1" onClick={handleReset}>
          {resetButtonText}
        </Button>
        <Button variant="accent" className="h-11 flex-1" onClick={handleApply}>
          {applyButtonText}
        </Button>
      </ModalV2Footer>
    </ModalV2>
  );
}
