'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { Button } from '../button';

/** One action that takes every selected row. */
export interface DataTableBulkAction {
  id: string;
  label: string;
  onClick: () => void;
  icon?: ReactNode;
  /** Off for a reason of the action's own (a merge needs two rows of one kind), or the viewer may not take it. */
  disabled?: boolean;
}

/**
 * A table's bulk selection, drawn IN its header row while something is selected (the Shopify Polaris IndexTable
 * pattern, and IBM Carbon's batch actions): "N selected", the actions, an optional note, and Clear. It takes the header
 * row's place at the header row's height, so selecting the first row never moves the page. The screen owns the
 * selection (it may span pages, so `count` is the screen's) and the actions.
 */
export interface DataTableBulkActions {
  count: number;
  actions: DataTableBulkAction[];
  /** A line beside the actions: whom they wait for, when the viewer may not take them. */
  note?: ReactNode;
  onClear: () => void;
}

/** The bar, over the header cells after the select column (`left` is that column's width). */
export function DataTableBulkBar({ bulk, left }: { bulk: DataTableBulkActions; left: number }) {
  return (
    <div
      data-grid-bulk-bar
      role="toolbar"
      aria-label={`${bulk.count} selected`}
      className={cn(
        'absolute inset-y-0 right-0 z-[6] flex min-w-0 items-center gap-[var(--spacing-system-xsf)] bg-ods-card px-[var(--spacing-system-sf)]',
      )}
      style={{ left }}
    >
      <span className="shrink-0 whitespace-nowrap text-ods-text-primary text-h6">{bulk.count} selected</span>
      <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)] overflow-x-auto">
        {bulk.actions.map(a => (
          <Button
            key={a.id}
            type="button"
            variant="outline"
            size="small"
            leftIcon={a.icon}
            disabled={a.disabled}
            onClick={a.onClick}
            className="shrink-0"
          >
            {a.label}
          </Button>
        ))}
      </div>
      {bulk.note && <span className="ml-auto min-w-0 truncate text-ods-text-secondary text-h6">{bulk.note}</span>}
      <Button
        type="button"
        variant="transparent"
        size="small"
        onClick={bulk.onClear}
        className={cn('shrink-0', !bulk.note && 'ml-auto')}
      >
        Clear
      </Button>
    </div>
  );
}
