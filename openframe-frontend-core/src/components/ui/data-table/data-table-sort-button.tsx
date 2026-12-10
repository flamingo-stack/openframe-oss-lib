import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { Button } from '../button';
import type { DataTableSortDirection } from './types';
import { alignJustify } from './utils';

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
 *
 * The common `Button`: `size="wrap"` (the label is the affordance, the button adds no box) and `variant="bare"` (no
 * surface; a label that sets no colour of its own takes the secondary text, the primary on hover and focus).
 */
export function DataTableSortButton({ sorted, align, children }: DataTableSortButtonProps) {
  return (
    <Button
      type="button"
      variant="bare"
      size="wrap"
      data-table-sort
      className={cn(
        // `min-w-0`, `whitespace-normal` and the column's own alignment: a card label wraps inside the button as it
        // did inside its cell, instead of staying on one line and centred (the button's defaults). A grid label keeps
        // its own `whitespace-nowrap`.
        'min-w-0 whitespace-normal',
        alignJustify(align),
      )}
    >
      {children}
      <span className="sr-only">, {sorted ? SORTED_TEXT[sorted] : 'sort'}</span>
    </Button>
  );
}
