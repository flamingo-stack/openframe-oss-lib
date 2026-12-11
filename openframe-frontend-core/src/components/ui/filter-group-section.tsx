'use client';

import { SearchIcon } from '../icons-v2-generated/interface/search-icon';
import { FilterCheckboxItem } from './filter-checkbox-item';
import { FilterGroupLoadingRows } from './filter-group-loading-rows';
import type { FilterGroup } from './filter-modal';
import { matchesFilterSearch, searchFilterOptions } from './filter-option-search';
import { Input } from './input';
import { LoadingScope, LoadingStatus } from './loading-scope';

export interface FilterGroupSectionProps {
  group: FilterGroup;
  /** The group's picks so far. */
  selected: string[];
  /** What is typed in the group's search field; a group without one ignores it. */
  query: string;
  onQueryChange: (query: string) => void;
  onToggle: (optionId: string, checked: boolean) => void;
}

/**
 * One filter group of the sheet (`FilterModal`): its title and search field, then its loading rows while its options
 * are read, its options, or the line that says it has none to show.
 */
export function FilterGroupSection({
  group,
  selected,
  query: typed,
  onQueryChange,
  onToggle,
}: FilterGroupSectionProps) {
  // A group with no options draws nothing (see `FilterModal`); one read on opening is drawn with none, loading or
  // saying it has none.
  if (group.options.length === 0 && !group.loadOnOpen) return null;
  const query = group.search ? typed : '';
  // A searched group shows the options its query finds and every ticked one.
  const shown = group.search ? searchFilterOptions(group.options, query, selected) : group.options;
  const loading = group.loading === true;
  const noMatch = query.trim() !== '' && !group.options.some(option => matchesFilterSearch(option.label, query));
  const noOptions = !loading && group.loadOnOpen === true && group.options.length === 0;
  return (
    <div data-loading-item className="flex flex-col gap-1">
      <span className="text-ods-text-secondary text-h5">{group.title}</span>
      {group.search && (
        <Input
          userValue
          aria-label={group.search.placeholder}
          placeholder={group.search.placeholder}
          value={query}
          onChange={event => onQueryChange(event.target.value)}
          startAdornment={<SearchIcon />}
        />
      )}
      {loading && <LoadingStatus label={`Loading ${group.title} options`} />}
      {loading ? (
        // The group's own loading rows, the same ones the whole sheet draws while it loads.
        <LoadingScope className="overflow-hidden rounded-md border border-ods-border">
          <FilterGroupLoadingRows />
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
                checked={selected.includes(option.id)}
                onChange={checked => onToggle(option.id, checked)}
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
}
