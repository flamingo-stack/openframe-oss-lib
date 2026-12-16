'use client';

import type { SecurityStoryFigure } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { compactMoneyValue } from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { figureShare, isFigureValue, isSingleFigure } from './security-story-figures';
import { SecurityStoryImpactTile } from './security-story-impact-tile';
import { SecurityStoryMeterBlocks } from './security-story-meter-blocks';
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
        <SecurityStoryMeterBlocks cells={share.cells} filled={share.filled} />
      </div>
      <Span aria-hidden tone="secondary">
        {share.words}
      </Span>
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
  if (size === 'tile') {
    const share = figure ? figureShare(figure.value) : null;
    return (
      <SecurityStoryImpactTile
        caption={caption ?? ''}
        headline={loading || !figure ? undefined : compactMoneyValue(figure.value)}
        largeHeadline={figure ? isSingleFigure(compactMoneyValue(figure.value)) : true}
        label={figure?.label}
        meter={share ? { cells: share.cells, filled: share.filled, label: share.words, caption: share.words } : null}
        foot={figure ? <SecurityStoryStudyLink figure={figure} /> : null}
        loading={loading}
        className={className}
      />
    );
  }
  return (
    <div className={cn('flex flex-col gap-[var(--spacing-system-xxs)]', className)}>
      {caption && (
        <Span size="h5" tone="secondary">
          {caption}
        </Span>
      )}
      {loading || !figure ? (
        <>
          <TextLineSkeleton type="h1" className="w-1/2" />
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
        </>
      ) : (
        <>
          <b
            className={cn(
              'text-ods-text-primary',
              // A number is the headline, at the page's largest step; a phrase stays a sub-heading.
              isFigureValue(figure.value) ? 'text-h1' : 'text-h3',
            )}
          >
            {compactMoneyValue(figure.value)}
          </b>
          {/* What the figure counts, at reading size: the sentence that makes the number mean something. */}
          <Span size="h4" tone="secondary">
            {figure.label}
          </Span>
          <FigureShare value={figure.value} />
          <SecurityStoryStudyLink figure={figure} />
        </>
      )}
    </div>
  );
}
