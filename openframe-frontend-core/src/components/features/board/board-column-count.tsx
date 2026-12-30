'use client';

import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import type { BoardColumnDef } from './types';

/**
 * A lane's ticket count. While the lane loads, no count and a count of 0 both mean "not read yet" (a host seeds the
 * total with 0), so the lane draws a bar of the count's size in its place, as its cards are drawn as skeletons.
 */
export function BoardColumnCount({ column, color }: { column: BoardColumnDef; color?: string }) {
  const loading = useLoadingScope() || column.isLoading;
  if (loading && !column.total) {
    return <TextLineSkeleton as="span" type="h5" className="w-6 shrink-0" />;
  }
  return (
    <span className="text-h5" style={color ? { color } : undefined}>
      {column.total ?? column.tickets.length}
    </span>
  );
}
