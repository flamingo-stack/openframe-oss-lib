'use client';

import { DataTable } from '../ui/data-table';

/**
 * The bare 40px icon button of a grid table's action cell (with `variant="transparent"`): the 56px cell is its frame,
 * where a card row draws the outlined button.
 */
export const GRID_ACTION_BUTTON_CLASS = 'size-10 border-0 md:size-10';

export interface GridTextWithDetailCellProps {
  /** The cell's subject (a name, a time). */
  text: string;
  /** What a card row prints on its second line (a description, an id): the grid cell's second line too. */
  detail?: string;
}

/**
 * A card row's two lines as a grid cell: the subject, then its detail on the line under it. It is `DataTable.Cell`
 * with `secondary`, the one form of a cell's second line; new code writes that directly.
 */
export function GridTextWithDetailCell({ text, detail }: GridTextWithDetailCellProps) {
  return <DataTable.Cell text={text} secondary={detail || undefined} />;
}
