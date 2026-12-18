'use client';

import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';

/** The heading over a group of rows, with how many rows it holds. `id` names the group for its rows. */
export function ContextMenuHeading({
  id,
  label,
  count,
  first = false,
}: {
  id: string;
  label: ReactNode;
  count?: number;
  first?: boolean;
}) {
  return (
    <div
      id={id}
      role="presentation"
      className={cn(
        'flex items-center justify-between px-[var(--spacing-system-m)] pb-[var(--spacing-system-xxs)] pt-[var(--spacing-system-sf)] text-ods-text-secondary text-h5',
        !first && 'border-t border-ods-border',
      )}
    >
      <span>{label}</span>
      {count !== undefined && <span className="text-ods-text-tertiary">{count}</span>}
    </div>
  );
}

// ===========================================================================
// SKELETON — Suspense fallback (initial load) + inline load-more rows.
// ===========================================================================
