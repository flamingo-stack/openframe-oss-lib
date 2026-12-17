/**
 * How a filter panel's section changes its picks (`FilterSectionBlock`, `FilterOptionRows`): pure, from the latest
 * picks to the next ones.
 */

import type { FilterOption, FilterSection } from './filters-dropdown';

/** A section's picks changing: `change` makes the next ones from the latest. */
export type PickChange = (change: (current: string[]) => string[]) => void;

/** A click on an option: a radio section holds that one, a checkbox section ticks or unticks it. */
export function toggledPicks(current: string[], optionId: string, type: FilterSection['type']): string[] {
  if (type === 'radio') return [optionId];
  return current.includes(optionId) ? current.filter(id => id !== optionId) : [...current, optionId];
}

/** Select All: every option, or none once every one is picked. */
export function allPicks(current: string[], options: FilterOption[]): string[] {
  const allOptionIds = options.map(opt => opt.id);
  return allOptionIds.every(id => current.includes(id)) ? [] : allOptionIds;
}

/**
 * Select All in a searched section: it picks, or unpicks, the options the search shows, and leaves the other picks
 * alone (they are out of sight, so they are not what the person pointed at).
 */
export function shownPicks(current: string[], shown: FilterOption[]): string[] {
  const shownIds = shown.map(opt => opt.id);
  return shownIds.every(id => current.includes(id))
    ? current.filter(id => !shownIds.includes(id))
    : [...current, ...shownIds.filter(id => !current.includes(id))];
}
