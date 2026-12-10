'use client';

import type { SecurityStoryFigure } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { figureShare, isFigureValue } from './security-story-figures';
import { SecurityStoryStudyLink } from './security-story-study-link';

export interface SecurityStoryFigureTileProps {
  /** The figure. Not needed while `loading`. */
  figure?: SecurityStoryFigure | null;
  /** A small label over the number ("Money", "Time"). */
  caption?: string;
  /** The figure is still read: the tile draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** `lead`: a figure on its own (the story page's money figure); `tile`: one of a grid, in the content card frame. */
  size?: 'lead' | 'tile';
  className?: string;
}

/** A tile's frame: THE content card frame and its padding. */
const FIGURE_TILE_FRAME_CLASS = cn(CONTENT_CARD_FRAME_CLASS, 'p-[var(--spacing-system-mf)]');

/**
 * A figure's share as a row of blocks (the year's 12 months, or 10 tenths): the filled ones in the accent, the rest in
 * the border tone, its words beside it for a screen reader and as a caption. Drawn only for a true share
 * (`figureShare`): a sum of money has no whole to show and stays a headline number.
 */
function FigureShare({ value }: { value: string }) {
  const share = figureShare(value);
  if (!share) return null;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
      <div role="img" aria-label={share.words} className="flex gap-[var(--spacing-system-xxs)]">
        {Array.from({ length: share.cells }, (_, i) => (
          <span key={i} className={cn('h-3 flex-1 rounded-sm', i < share.filled ? 'bg-ods-accent' : 'bg-ods-border')} />
        ))}
      </div>
      <span aria-hidden className="text-ods-text-secondary text-h6">
        {share.words}
      </span>
    </div>
  );
}

/**
 * THE impact figure, wherever a story states one, one anatomy everywhere: its label (`text-h5`), the figure (primary
 * text, `text-h2`: the brand's yellow is the call to action's), what it counts and where it is from. The story page's
 * cost grid and its money figure draw it.
 */
export function SecurityStoryFigureTile({
  figure,
  caption,
  loading: loadingProp,
  size = 'tile',
  className,
}: SecurityStoryFigureTileProps) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <div
      className={cn(
        'flex flex-col gap-[var(--spacing-system-xxs)]',
        size === 'tile' && FIGURE_TILE_FRAME_CLASS,
        className,
      )}
    >
      {caption && <span className="text-ods-text-secondary text-h5">{caption}</span>}
      {loading || !figure ? (
        <>
          <TextLineSkeleton type="h1" className="w-1/2" />
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
        </>
      ) : (
        <>
          {/*
            Every tile has the same slots (the figure, what it counts, its source), so a row's tiles line up: on a tile a
            value that is a phrase, not a number, takes the figure's own slot and step. Elsewhere a phrase is a headline.
          */}
          <b
            className={cn(
              'text-ods-text-primary',
              // A number is the tile's headline, at the page's largest step; a phrase stays a sub-heading.
              isFigureValue(figure.value) ? 'text-h1' : size === 'tile' ? 'text-h2' : 'text-h3',
            )}
          >
            {figure.value}
          </b>
          {/* What the figure counts, at reading size: the sentence that makes the number mean something. */}
          <span className="text-ods-text-secondary text-h4">{figure.label}</span>
          <FigureShare value={figure.value} />
          {/* The study sits at the tile's foot, so tiles of one row end on one line whatever their labels' length. */}
          <span className={cn(size === 'tile' && 'mt-auto pt-[var(--spacing-system-xxs)]')}>
            <SecurityStoryStudyLink figure={figure} />
          </span>
        </>
      )}
    </div>
  );
}
