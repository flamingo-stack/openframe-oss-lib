'use client';

import Image from '../../../embed-shims/next-image';
import { useImageEdgeColor } from '../../../hooks/ui/use-image-edge-color';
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
 * SUPPORTS the headline and never leads it: every card of a grid, the lead card included, gets the same short 4:1
 * strip, so the title is the first thing read, most of the card is text, and the lead card stays about the height of
 * the two cards beside it (a 21:9 band made it the grid's tallest item, and the small cards beside it stretched
 * empty to match).
 */
const COVER_VARIANTS: Record<SecurityStoryCoverVariant, { frame: string; sizes: string }> = {
  page: { frame: 'aspect-[21/9] rounded-2xl border border-ods-border', sizes: IMAGE_SLOT.hero },
  card: { frame: 'aspect-[4/1] border-b border-ods-border', sizes: IMAGE_SLOT.card },
  lead: { frame: 'aspect-[4/1] border-b border-ods-border', sizes: IMAGE_SLOT.half },
};

/**
 * The box's ground is the illustration's OWN edge colour, sampled from the picture in the browser by the lib's
 * `useImageEdgeColor` (the hook every contain-fitted card cover uses: a 128-wide copy read on a canvas, the commonest
 * colour of its border band), so it matches each cover exactly with nothing stored. Tried and dropped: one ODS grey
 * (the covers' edges run from #333436 to #3c3c3f, so any one token showed as a different band beside half of them) and
 * a blurred copy of the picture behind it (its side bands show the illustration's content, not its ground). Until the
 * sample is read the ground is the ODS surface grey, the closest token to the covers' median edge. The picture's left
 * and right rims fade into it, so the last few pixels of grain never draw a seam.
 */
const COVER_GROUND_FALLBACK = 'var(--color-bg-surface)';
const COVER_PICTURE_CLASS =
  'object-contain [mask-image:linear-gradient(to_right,transparent,black_4%,black_96%,transparent)]';

/**
 * THE story cover: its AI illustration, whole, in a fixed band (21:9 on the story page, 4:1 on a card) (wide and low, so the story starts on the first screen), or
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
  const ground = useImageEdgeColor(loading ? null : cover.src, COVER_GROUND_FALLBACK);
  const look = COVER_VARIANTS[variant];
  // The box has its ratio before a byte arrives, so the picture never moves the text under it.
  const frame = cn('relative w-full overflow-hidden', look.frame, className);
  if (loading) return <UnifiedSkeleton variant="rectangular" className={frame} />;
  const paths = securityStoryIconPaths(story.icon);
  // The whole illustration is shown (`object-contain`), never cropped to the box, on its own edge colour
  // (`COVER_GROUND_FALLBACK` until sampled), so it reads as placed on its band, not letterboxed.
  return (
    <div className={cn(frame, !cover.src && 'bg-ods-card')} style={cover.src ? { backgroundColor: ground } : undefined}>
      {cover.src ? (
        // Decorative: the headline beside it says what the story is, so a reader hears it once.
        <Image
          src={cover.src}
          onError={cover.onError}
          alt=""
          fill
          priority={priority ?? variant === 'page'}
          sizes={look.sizes}
          className={COVER_PICTURE_CLASS}
        />
      ) : paths ? (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <SecurityStoryIconDrawing paths={paths} className="h-1/3 w-1/3" />
        </div>
      ) : null}
    </div>
  );
}
