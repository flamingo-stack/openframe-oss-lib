'use client';

import type { ReactNode } from 'react';

import { cn } from '../../../utils/cn';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { splitFigure } from './security-story-figures';
import { SecurityStoryMeterBlocks } from './security-story-meter-blocks';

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
  /** What the headline counts. */
  label?: string;
  /** The meter, when the tile has one; the slot is kept either way, so every tile of a row has the same lines. */
  meter?: SecurityStoryTileMeter | null;
  /** The tile's foot: where the figure is from, or where to read more. */
  foot?: ReactNode;
  loading?: boolean;
  /** Classes for the tile's frame (its place in a grid, its height). */
  className?: string;
}

const FRAME_CLASS = cn(
  CONTENT_CARD_FRAME_CLASS,
  'flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]',
);
/** The label: at least two lines (shorter text keeps their room); longer text is shown whole, never cut. */
const LABEL_CLASS = 'min-h-[calc(var(--font-line-space-h4-body)*2)] text-ods-text-secondary text-h4';
/** The caption: one short word ("Money"), on one line. */
const ONE_LINE_CLASS = 'block truncate';
/** Every other line of a tile wraps rather than being cut: a figure, a meter's words and a study's name are read whole. */
const WRAP_CLASS = 'block break-words';

/**
 * THE way a story draws a figure's value, the stat-card convention: every number at the page's largest step, the same
 * size on every card ("$141K", "241", "30"), and the words around it ("days", "to") a reading size smaller, in the
 * secondary tone, on the number's baseline. A value with no number is a phrase: one word ("High") at the largest step,
 * a longer one ("Every US state") at the next. Its line box is always the largest step's, so a phrase sits where a
 * number does.
 */
export function SecurityStoryFigureValue({ value, className }: { value: string; className?: string }) {
  const parts = splitFigure(value);
  const hasNumber = parts.some(part => part.number);
  return (
    <b className={cn(WRAP_CLASS, 'text-ods-text-primary text-h1', className)}>
      {hasNumber ? (
        parts.map((part, i) => (
          <span key={i} className={part.number ? undefined : 'text-ods-text-secondary text-h4'}>
            {i > 0 && ' '}
            {part.text}
          </span>
        ))
      ) : (
        <span className={/\s/.test(value.trim()) ? 'text-h2' : undefined}>{value}</span>
      )}
    </b>
  );
}

/**
 * ONE tile of a story's cost grid, every tile the same parts in the same order: the caption (one line), the headline, what
 * it counts (two lines at least), the meter and its line (kept, empty, when the tile has none) and the foot (at the
 * tile's bottom). Nothing in a tile is cut: a longer headline, label or study name wraps, and the grid's row grows with it.
 * Loading draws the same slots as skeletons.
 */
export function SecurityStoryImpactTile({
  caption,
  headline,
  label,
  meter,
  foot,
  loading: loadingProp,
  className,
}: SecurityStoryImpactTileProps) {
  const loading = useLoadingScope() || !!loadingProp || headline == null;
  return (
    <div className={cn(FRAME_CLASS, className)}>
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
          <SecurityStoryFigureValue value={headline} />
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
              <SecurityStoryMeterBlocks cells={meter?.cells ?? 1} filled={meter?.filled ?? 0} />
            </div>
            <span aria-hidden className={cn(WRAP_CLASS, 'text-ods-text-secondary text-h6')}>
              {meter?.caption ?? ' '}
            </span>
          </div>
          <span className={cn(WRAP_CLASS, 'mt-auto pt-[var(--spacing-system-xxs)] text-h6')}>{foot}</span>
        </>
      )}
    </div>
  );
}
