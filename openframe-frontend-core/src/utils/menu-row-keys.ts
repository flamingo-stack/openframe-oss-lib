/**
 * The keys a menu's rows answer (WAI-ARIA APG, "Menu Button"), shared by the menus the library draws itself:
 * `ActionsMenu` and the chat composer's `+` menu. Each menu says which of its elements are rows (a selector), so a
 * Back row, a search field or listbox options can be rows of one menu without being rows of another.
 */

/** ↓/↑ move between rows (wrapping), Home/End jump to the ends. `index` is the focused row, `count` the rows. */
export const MENU_ROW_KEYS: Record<string, (index: number, count: number) => number> = {
  ArrowDown: (index, count) => (index + 1) % count,
  ArrowUp: (index, count) => (index - 1 + count) % count,
  Home: () => 0,
  End: (_index, count) => count - 1,
};

/** The rows a keyboard moves between in `container`: every element `selector` matches, in document order. */
export function menuRows(container: HTMLElement | null, selector: string): HTMLElement[] {
  if (!container) return [];
  return [...container.querySelectorAll<HTMLElement>(selector)];
}
