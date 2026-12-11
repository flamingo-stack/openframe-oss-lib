/**
 * Column widths of the logs table. Data-only, read by the table's columns (loaded and loading alike, the table
 * draws its own skeleton rows), so a width is changed in one place.
 */
export const LOG_COLUMN_WIDTHS = {
  logId: 'w-[200px]',
  status: 'w-[120px]',
  // Sized for the widest badge, "Google Workspace": the 24px mark, its gap and the
  // text-h4 label, inside the cell's own padding, on one line.
  tool: 'w-[240px]',
  source: 'w-[120px]',
  description: 'flex-1',
  /** One icon button. */
  action: 'w-12 shrink-0 flex-none',
} as const;

/**
 * Width classes that replace a column's own, by column: a narrow rendering's (the product page's Logs card on a phone).
 * A column left out keeps its `LOG_COLUMN_WIDTHS` width.
 */
export type LogsTableColumnWidths = Partial<Record<keyof typeof LOG_COLUMN_WIDTHS, string>>;
