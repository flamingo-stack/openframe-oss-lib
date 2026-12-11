'use client';

import Image from '../../../embed-shims/next-image';
import { useImageFallback } from '../../../hooks/use-image-fallback';
import { IMAGE_SLOT } from '../../../styles/image-sizes';
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { securityStoryIconPaths } from '../../../utils/security-story-copy';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryIconDrawing } from './security-story-icon-drawing';

/**
 * Where a cover is drawn:
 * - `page`: the story page's 21:9 band (a block in the flow, its largest paint);
 * - `column`: a large card's art column, beside the title (never behind it), as tall as a 4:3 box of the column.
 * Neither ever sits under text, and on a card the column adds no height (it sits beside the title's reserved lines).
 */
export type SecurityStoryCoverVariant = 'page' | 'column';

const CARD_BOX: Record<'column', { box: string; sizes: string }> = {
  column: { box: 'aspect-[4/3] w-full', sizes: IMAGE_SLOT.aside },
};

/** The story page's band: 21:9, the whole illustration (its largest paint). */
const PAGE_FRAME_CLASS = 'aspect-[21/9]';

interface SecurityStoryCoverProps {
  story?: Pick<SecurityStorySummary, 'coverUrl' | 'icon' | 'title'> | null;
  loading?: boolean;
  /** See `SecurityStoryCoverVariant`. Default `page`. */
  variant?: SecurityStoryCoverVariant;
  /**
   * Fetch it first (`fetchpriority=high`, never lazy): only the one cover that is the page's largest paint (the story
   * page's band, a list's lead card). Every other cover loads lazily as the reader scrolls near it.
   */
  priority?: boolean;
  className?: string;
}

/**
 * THE story cover: its AI illustration, whole (`object-contain`), or (until one is drawn) the story's own line icon in
 * its place. A cover is a transparent PNG (the drafts run takes the drawing's background out before storing it), so it
 * is drawn plainly, with no box or fill of its own, and sits on whatever the page's ground is, on any theme. Its box is
 * fixed before a byte arrives (`CARD_BOX`, the page band's ratio), and its loading form is that box, so nothing moves
 * when the picture arrives.
 */
export function SecurityStoryCover({
  story,
  loading: loadingProp,
  variant = 'page',
  priority,
  className,
}: SecurityStoryCoverProps) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  // A cover that fails to load gives way to the story's icon in the same place (the shared fallback chain).
  const cover = useImageFallback(story?.coverUrl);
  const onCard = variant !== 'page';
  const frame = cn(
    'relative overflow-hidden',
    onCard ? CARD_BOX[variant].box : cn('w-full', PAGE_FRAME_CLASS),
    className,
  );
  if (loading)
    return <UnifiedSkeleton variant="rectangular" className={cn(frame, onCard ? 'rounded-md' : 'rounded-2xl')} />;
  const paths = securityStoryIconPaths(story.icon);
  return (
    <div aria-hidden={onCard || undefined} className={frame}>
      {cover.src ? (
        // Decorative: the headline says what the story is, so a reader hears it once.
        <Image
          src={cover.src}
          onError={cover.onError}
          alt=""
          fill
          priority={priority ?? variant === 'page'}
          sizes={onCard ? CARD_BOX[variant].sizes : IMAGE_SLOT.hero}
          className="object-contain"
        />
      ) : paths ? (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <SecurityStoryIconDrawing paths={paths} className="h-1/3 w-1/3" />
        </div>
      ) : null}
    </div>
  );
}
