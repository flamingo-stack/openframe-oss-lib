'use client';

import type { SecurityStoryFigure } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { compactMoneyValue } from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { figureShare } from './security-story-figures';
import { SecurityStoryFigureValue, SecurityStoryImpactTile } from './security-story-impact-tile';
import { SecurityStoryMeter, type SecurityStoryMeterValue } from './security-story-meter';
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
 * A figure's share as the story's meter. Drawn only for a true share (`figureShare`): a sum of money has no whole to
 * show and stays a headline number.
 */
function shareMeter(value: string | undefined): SecurityStoryMeterValue | null {
  const share = value ? figureShare(value) : null;
  return share && { cells: share.cells, filled: share.filled, label: share.words, caption: share.words };
}

/**
 * THE impact figure, wherever a story states one, one anatomy everywhere: its label (`text-h5`), the figure
 * (`SecurityStoryFigureValue`: its numbers at one size, the words around them smaller; primary text, since the brand's
 * yellow is the call to action's), what it counts and where it is from. The story page's cost grid and its money figure
 * draw it.
 */
export function SecurityStoryFigureTile({
  figure,
  caption,
  loading: loadingProp,
  size = 'tile',
  className,
}: SecurityStoryFigureTileProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const meter = shareMeter(figure?.value);
  if (size === 'tile') {
    return (
      <SecurityStoryImpactTile
        caption={caption ?? ''}
        headline={loading || !figure ? undefined : compactMoneyValue(figure.value)}
        label={figure?.label}
        meter={meter}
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
          <SecurityStoryFigureValue value={compactMoneyValue(figure.value)} />
          {/* What the figure counts, at reading size: the sentence that makes the number mean something. */}
          <Span size="h4" tone="secondary">
            {figure.label}
          </Span>
          {meter && <SecurityStoryMeter meter={meter} />}
          <SecurityStoryStudyLink figure={figure} />
        </>
      )}
    </div>
  );
}
