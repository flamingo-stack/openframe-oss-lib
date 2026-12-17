/**
 * The search of a filter's option list (`meta.filter.search`): the column filter dropdown and the filter sheet match an
 * option the same way, so one query finds the same options in both.
 */

/** The words of a label or a query: runs of letters and digits, lower case. */
function searchWords(text: string): string[] {
  return text
    .toLowerCase()
    .split(/[^\p{L}\p{N}]+/u)
    .filter(word => word !== '');
}

/**
 * Whether an option's label answers a query: every word of the query begins some word of the label, case ignored.
 * "edi" and "tic ed" find "Ticket edited"; "dited" does not. A query with no words matches everything.
 */
export function matchesFilterSearch(label: string, query: string): boolean {
  const wanted = searchWords(query);
  if (wanted.length === 0) return true;
  const words = searchWords(label);
  return wanted.every(part => words.some(word => word.startsWith(part)));
}

/**
 * The options a searched list shows: those whose label answers the query, and every ticked one whatever the query,
 * so a pick is never hidden from the person who can take it back.
 */
export function searchFilterOptions<O extends { id: string; label: string }>(
  options: readonly O[],
  query: string,
  selected: readonly string[],
): O[] {
  if (searchWords(query).length === 0) return [...options];
  return options.filter(option => selected.includes(option.id) || matchesFilterSearch(option.label, query));
}
