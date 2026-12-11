'use client';

import type { ReactNode } from 'react';

import { cn } from '../../../utils/cn';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';

/** A tile's meter: a row of blocks, the filled ones in the accent, with one line under it. */
export interface SecurityStoryTileMeter {
  cells: number;
  filled: number;
  /** What the meter says, for a screen reader. */
  label: string;
  /** The line under the meter. */
  caption: string;
}

export interface SecurityStoryImpactTileProps {
  /** The small label over the headline ("Money", "Cost of fixing it"). */
  caption: string;
  /** The headline: a number, or a short phrase. Not needed while loading. */
  headline?: string;
  /** A number or a one-word level takes the page's largest step; a longer phrase the next one, on the same line box. */
  largeHeadline?: boolean;
  /** What the headline counts. */
  label?: string;
  /** The meter, when the tile has one; the slot is kept either way, so every tile of a row has the same lines. */
  meter?: SecurityStoryTileMeter | null;
  /** The tile's foot: where the figure is from, or where to read more. */
  foot?: ReactNode;
  loading?: boolean;
}

const FRAME_CLASS = cn(
  CONTENT_CARD_FRAME_CLASS,
  'flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]',
);
/** The label: two lines, always (shorter text keeps their room, longer is cut). */
const LABEL_CLASS = 'line-clamp-2 min-h-[calc(var(--font-line-space-h4-body)*2)] text-ods-text-secondary text-h4';
const ONE_LINE_CLASS = 'block truncate';

function MeterBlocks({ cells, filled }: { cells: number; filled: number }) {
  return Array.from({ length: cells }, (_, i) => (
    <span key={i} className={cn('h-3 flex-1 rounded-sm', i < filled ? 'bg-ods-accent' : 'bg-ods-border')} />
  ));
}

/**
 * ONE tile of a story's cost grid, every tile the same lines in the same places: the caption (one line), the headline
 * (one line), what it counts (two lines), the meter and its line (kept, empty, when the tile has none) and the foot
 * (one line, at the tile's bottom). Loading draws the same slots as skeletons, so a row never moves when it loads.
 */
export function SecurityStoryImpactTile({
  caption,
  headline,
  largeHeadline,
  label,
  meter,
  foot,
  loading: loadingProp,
}: SecurityStoryImpactTileProps) {
  const loading = useLoadingScope() || !!loadingProp || headline == null;
  return (
    <div className={FRAME_CLASS}>
      <span className={cn(ONE_LINE_CLASS, 'text-ods-text-secondary text-h5')}>{caption}</span>
      {loading ? (
        <>
          <TextLineSkeleton type="h1" className="w-1/2" />
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
          <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
            <UnifiedSkeleton className="h-3 w-full rounded-sm" />
            <TextLineSkeleton type="h6" className="w-1/2" />
          </div>
          <TextLineSkeleton type="h6" className="mt-auto w-2/3 pt-[var(--spacing-system-xxs)]" />
        </>
      ) : (
        <>
          {/* The line box is the largest step's whatever the headline is, so a phrase sits where a number does. */}
          <b className={cn(ONE_LINE_CLASS, 'text-ods-text-primary text-h1')}>
            <span className={largeHeadline ? undefined : 'text-h2'}>{headline}</span>
          </b>
          <span className={LABEL_CLASS}>{label}</span>
          <div
            className={cn('flex flex-col gap-[var(--spacing-system-xxs)]', !meter && 'invisible')}
            aria-hidden={!meter || undefined}
          >
            <div
              role={meter ? 'img' : undefined}
              aria-label={meter?.label}
              className="flex gap-[var(--spacing-system-xxs)]"
            >
              <MeterBlocks cells={meter?.cells ?? 1} filled={meter?.filled ?? 0} />
            </div>
            <span aria-hidden className={cn(ONE_LINE_CLASS, 'text-ods-text-secondary text-h6')}>
              {meter?.caption ?? ' '}
            </span>
          </div>
          <span className={cn(ONE_LINE_CLASS, 'mt-auto pt-[var(--spacing-system-xxs)] text-h6')}>{foot}</span>
        </>
      )}
    </div>
  );
}
