'use client';

import { FilterSectionBlock } from './filter-section-block';
import type { FilterSection } from './filters-dropdown';

export interface FilterSectionListProps {
  sections: FilterSection[];
  /** The picks so far, by section id. */
  selected: Record<string, string[]>;
  /** The search fields' queries, by section id (`useFilterQueries`). */
  queries: Record<string, string>;
  onQueryChange: (sectionId: string, query: string) => void;
  /** A section's picks change: `change` makes the next ones from the latest. */
  onPick: (sectionId: string, change: (current: string[]) => string[]) => void;
}

/**
 * The filter panel's sections (`FiltersDropdown`), in order: each one's header with its title, Select All and search
 * field, then its loading rows while its options are read, its options, or the line that says it has none to show.
 */
export function FilterSectionList({ sections, selected, queries, onQueryChange, onPick }: FilterSectionListProps) {
  return (
    <>
      {sections.map((section, index) => (
        <FilterSectionBlock
          key={section.id}
          section={section}
          index={index}
          picks={selected[section.id] || []}
          query={section.search ? (queries[section.id] ?? '') : ''}
          onQueryChange={query => onQueryChange(section.id, query)}
          onPick={change => onPick(section.id, change)}
        />
      ))}
    </>
  );
}
