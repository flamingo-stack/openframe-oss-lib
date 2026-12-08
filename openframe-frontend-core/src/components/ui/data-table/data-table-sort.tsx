import { type ReactNode, useState } from 'react';
import { cn } from '../../../utils/cn';
import { alignJustify } from './utils';

/** A header's sort as both layouts compute it: the column is not sorted, or sorted up or down. */
export type DataTableSortDirection = false | 'asc' | 'desc';

const SORTED_TEXT = { asc: 'sorted ascending', desc: 'sorted descending' } as const;

interface DataTableSortButtonProps {
  sorted: DataTableSortDirection;
  align?: 'left' | 'center' | 'right';
  /** The column's visible label. */
  children: ReactNode;
}

/**
 * A sortable header's keyboard control: the column's label as a button, so Tab reaches it and Enter or Space sorts.
 *
 * It wraps the label only. The column's hint and the sort arrows stay where they are beside it (a hint is a button of
 * its own, which a button cannot hold), so a header with a hint keeps its label, hint, arrows order in both layouts.
 *
 * It has no click handler of its own: its click, from a mouse press or from Enter / Space, reaches the header cell's
 * handler, the one that sorts. With one handler a press on the label sorts once, and a press anywhere else on the cell
 * (the arrows, the padding) still sorts, as it did before the label was a button.
 *
 * Its name is the visible label followed by the sort state (WCAG 2.5.3, Label in Name). `DataTableSortStatus`
 * announces a change, which a screen reader does not reliably read out from a name that changes under focus.
 */
export function DataTableSortButton({ sorted, align, children }: DataTableSortButtonProps) {
  return (
    <button
      type="button"
      data-table-sort
      className={cn(
        // `min-w-0` and the column's own alignment: a card label wraps inside the button as it did inside its cell,
        // instead of centring its lines (a button's default) or refusing to shrink.
        'inline-flex min-w-0 cursor-pointer rounded-sm outline-none focus-visible:ring-1 focus-visible:ring-ods-accent',
        alignJustify(align),
      )}
    >
      {children}
      <span className="sr-only">, {sorted ? SORTED_TEXT[sorted] : 'sort'}</span>
    </button>
  );
}

interface DataTableSortStatusProps {
  /** The table's sort (the header's `sort` prop). */
  sort: { id: string; desc: boolean } | null;
  /** The sorted column's label, `null` with no sort. */
  label: string | null;
}

/**
 * A visually hidden status line that says the table's new sort after it changes ("Sorted by Amount, ascending"), so a
 * keyboard or screen reader user hears what Enter on a header did. It says nothing on the first render: only a change
 * is news. Mounted with the header, so the live region exists before its first message.
 */
export function DataTableSortStatus({ sort, label }: DataTableSortStatusProps) {
  const key = sort ? `${sort.id}:${sort.desc ? 'desc' : 'asc'}` : '';
  const [shown, setShown] = useState(key);
  const [message, setMessage] = useState('');
  // Adjusted while rendering, not in an effect: the message lands in the same commit as the new arrows.
  if (key !== shown) {
    setShown(key);
    setMessage(sort ? `Sorted by ${label ?? sort.id}, ${sort.desc ? 'descending' : 'ascending'}` : 'Sort cleared');
  }
  return (
    <span role="status" className="sr-only" data-table-sort-status>
      {message}
    </span>
  );
}
