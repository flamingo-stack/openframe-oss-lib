import type { ReactNode } from 'react';

/** The search under the summary on a phone, a short field at the row's end on a wide page. */
const STACKED = {
  row: 'flex flex-col gap-[var(--spacing-system-s)] content-md:flex-row content-md:items-center content-md:justify-between',
  search: 'w-full content-md:w-80',
};
/** One row everywhere: on a phone the search is a magnifier that opens over the whole row, on a wide page half of it. */
const ONE_ROW = {
  row: 'relative flex h-11 items-center justify-between gap-[var(--spacing-system-mf)] content-md:h-12',
  search: 'content-max-md:absolute content-max-md:inset-0 content-md:w-96 content-md:shrink-0 content-lg:w-1/2',
};

export interface ListToolbarProps {
  /** What the list holds now ("57 stories"). */
  summary: ReactNode;
  /** The list's search field; a `collapsible` one with `oneRow`. */
  children: ReactNode;
  oneRow?: boolean;
}

/** The row over a list: what it holds, and its search at the end. */
export function ListToolbar({ summary, children, oneRow = false }: ListToolbarProps) {
  const layout = oneRow ? ONE_ROW : STACKED;
  return (
    <div className={layout.row}>
      {summary}
      <div className={layout.search}>{children}</div>
    </div>
  );
}
