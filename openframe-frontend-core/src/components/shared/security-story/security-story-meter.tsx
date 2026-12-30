'use client';

import { cn } from '../../../utils/cn';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';

/** A meter: a row of blocks (the year's 12 months, or 10 tenths), the filled ones in the accent, with one line under it. */
export interface SecurityStoryMeterValue {
  cells: number;
  filled: number;
  /** What the meter says, for a screen reader. */
  label: string;
  /** The line under the meter. */
  caption: string;
}

/** The meter's box, loaded, loading and empty alike: a line sets every meter apart from the figure over it. */
const METER_CLASS =
  'flex flex-col gap-[var(--spacing-system-xxs)] border-t border-ods-border pt-[var(--spacing-system-xsf)]';

/** THE meter of a story and a CVE page: the line, its title when it shows something else than the figure, the blocks and their words. */
export function SecurityStoryMeter({
  meter,
  title,
  loading: loadingProp = false,
}: {
  /** None keeps the meter's room, empty, so every tile of a row has the same lines. Not needed while `loading`. */
  meter?: SecurityStoryMeterValue | null;
  title?: string;
  /** The meter is still read: it draws its own loading form (also in a loading scope). */
  loading?: boolean;
}) {
  const loading = useLoadingScope() || loadingProp;
  if (loading) {
    return (
      <div className={METER_CLASS}>
        {title && <Span tone="secondary">{title}</Span>}
        <UnifiedSkeleton className="h-3 w-full rounded-sm" />
        <TextLineSkeleton type="h6" className="w-1/2" />
      </div>
    );
  }
  const { cells, filled, label, caption } = meter ?? { cells: 1, filled: 0, label: undefined, caption: ' ' };
  return (
    <div className={cn(METER_CLASS, !meter && 'invisible')} aria-hidden={!meter || undefined}>
      {title && <Span tone="secondary">{title}</Span>}
      <div role={meter ? 'img' : undefined} aria-label={label} className="flex gap-[var(--spacing-system-xxs)]">
        {Array.from({ length: cells }, (_, i) => (
          <span key={i} className={cn('h-3 flex-1 rounded-sm', i < filled ? 'bg-ods-accent' : 'bg-ods-border')} />
        ))}
      </div>
      <Span aria-hidden tone="secondary" className="break-words">
        {caption}
      </Span>
    </div>
  );
}
