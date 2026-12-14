'use client';

import { cn } from '../../../utils/cn';

/** A share as a row of blocks (the year's 12 months, or 10 tenths): the filled ones in the accent, the rest in the border tone. */
export function SecurityStoryMeterBlocks({ cells, filled }: { cells: number; filled: number }) {
  return Array.from({ length: cells }, (_, i) => (
    <span key={i} className={cn('h-3 flex-1 rounded-sm', i < filled ? 'bg-ods-accent' : 'bg-ods-border')} />
  ));
}
