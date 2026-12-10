import { useState } from 'react';
import type { DataTableSortState } from './data-table-header';

interface DataTableSortStatusProps {
  /** The table's sort (the header's `sort` prop). */
  sort: DataTableSortState | null;
  /** The sorted column's label; `null` with no sort, or when the sorted column has no header drawn. */
  label: string | null;
}

/**
 * A visually hidden status line that says the table's new sort after it changes ("Sorted by Amount, ascending"), so a
 * keyboard or screen reader user hears what Enter on a header did. It says nothing on the first render: only a change
 * is news. Mounted with the header, so the live region exists before its first message.
 *
 * A sort on a column with no header drawn (hidden, or a field the table does not show) is said without a name
 * ("Sorted ascending"): the column's id is not something a person reads.
 */
export function DataTableSortStatus({ sort, label }: DataTableSortStatusProps) {
  const key = sort ? `${sort.id}:${sort.desc ? 'desc' : 'asc'}` : '';
  const [shown, setShown] = useState(key);
  const [message, setMessage] = useState('');
  // Adjusted while rendering, not in an effect: the message lands in the same commit as the new arrows.
  if (key !== shown) {
    setShown(key);
    setMessage(sortMessage(sort, label));
  }
  return (
    <span role="status" className="sr-only" data-table-sort-status>
      {message}
    </span>
  );
}

function sortMessage(sort: DataTableSortState | null, label: string | null): string {
  if (!sort) return 'Sort cleared';
  const direction = sort.desc ? 'descending' : 'ascending';
  return label ? `Sorted by ${label}, ${direction}` : `Sorted ${direction}`;
}
