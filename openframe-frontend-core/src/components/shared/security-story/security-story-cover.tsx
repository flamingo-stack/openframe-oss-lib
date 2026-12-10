'use client';

import Image from '../../../embed-shims/next-image';
import { useImageFallback } from '../../../hooks/use-image-fallback';
import { IMAGE_SLOT } from '../../../styles/image-sizes';
import { securityStoryIconPaths, type SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryIconDrawing } from './security-story-icon-drawing';

type SecurityStoryCoverVariant = 'page' | 'card' | 'lead';
/**
 * Each place's box (its ratio fixed up front) and the widths the browser picks a file for. On a card the cover
 * SUPPORTS the headline and never leads it: a list's card gets a short 4:1 strip, the lead card a 21:9 band (the
 * story page's own ratio), so the title is still the first thing read and most of the card is text.
 */
const COVER_VARIANTS: Record<SecurityStoryCoverVariant, { frame: string; sizes: string }> = {
  page: { frame: 'aspect-[21/9] rounded-2xl border border-ods-border', sizes: IMAGE_SLOT.hero },
  card: { frame: 'aspect-[4/1] border-b border-ods-border', sizes: IMAGE_SLOT.card },
  lead: { frame: 'aspect-[21/9] border-b border-ods-border', sizes: IMAGE_SLOT.half },
};

/**
 * THE story cover: its AI illustration in a 21:9 band (wide and low, so the story starts on the first screen), or
 * (until one is drawn) the story's own line icon large on the same box, so the box is always there and the page never
 * moves when the picture arrives. Its loading form is the box.
 */
export function SecurityStoryCover({
  story,
  loading: loadingProp,
  variant = 'page',
  priority,
  className,
}: {
  story?: Pick<SecurityStorySummary, 'coverUrl' | 'icon' | 'title'> | null;
  loading?: boolean;
  /** `page`: the story page's band. `card` and `lead`: the top of a story card (a list's strip, and its lead card's band). */
  variant?: SecurityStoryCoverVariant;
  /**
   * Fetch it first (`fetchpriority=high`, never lazy): only the one cover that is the page's largest paint (the story
   * page's band, a list's lead card). Every other cover loads lazily as the reader scrolls near it.
   */
  priority?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  // A cover that fails to load gives way to the story's icon on the same box (the shared fallback chain).
  const cover = useImageFallback(story?.coverUrl);
  const look = COVER_VARIANTS[variant];
  // The box has its ratio before a byte arrives, so the picture never moves the text under it.
  const frame = cn('relative w-full overflow-hidden bg-ods-card', look.frame, className);
  if (loading) return <UnifiedSkeleton variant="rectangular" className={frame} />;
  const paths = securityStoryIconPaths(story.icon);
  return (
    <div className={frame}>
      {cover.src ? (
        // Decorative: the headline beside it says what the story is, so a reader hears it once.
        <Image
          src={cover.src}
          onError={cover.onError}
          alt=""
          fill
          priority={priority ?? variant === 'page'}
          sizes={look.sizes}
          className="object-cover"
        />
      ) : paths ? (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <SecurityStoryIconDrawing paths={paths} className="h-1/3 w-1/3" />
        </div>
      ) : null}
    </div>
  );
}
