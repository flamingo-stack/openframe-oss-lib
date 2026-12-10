'use client';

import Image from '../../../embed-shims/next-image';
import { useImageFallback } from '../../../hooks/use-image-fallback';
import { fixedImageSlot, IMAGE_SLOT } from '../../../styles/image-sizes';
import { securityStoryIconPaths, type SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryIconDrawing } from './security-story-icon-drawing';

/**
 * Where a cover is drawn:
 * - `page`: the story page's 21:9 band (a block in the flow, its largest paint);
 * - `column`: a large card's art column, beside the title (never behind it), as tall as a 4:3 box of the column;
 * - `thumb`: a small square at the end of a card's meta row, the row's own height (a narrow large card).
 * - `corner`: a list card's picture at its bottom right, beside the sources row, in the room the card's text leaves.
 * None of them ever sits under text, and on a card none adds height (the column sits beside the title's reserved lines,
 * the square inside the meta row's height).
 */
export type SecurityStoryCoverVariant = 'page' | 'column' | 'thumb' | 'corner';

/**
 * How a cover meets the page: its illustration sits on the PAGE's own ground, never on a box of its own. The covers are
 * drawn on a dark charcoal ground (#333 to #3c3c3f, textured by the model and by lossy resizing), so any flat fill
 * behind a contained cover, however exactly sampled, shows the picture's edge as a rectangle of grain, and any side
 * fade shows as a glow. Instead the picture's ground is taken OUT: `contrast` pushes every dark ground (up to about
 * #464646) below the page ground, and `mix-blend-mode: lighten` against the page colour (`bg-ods-bg`, painted under
 * it) keeps only what is lighter than the page, the drawing. Nothing is sampled, so the first paint is already right.
 */
const DISSOLVE_CLASS = 'mix-blend-lighten [&_img]:[filter:contrast(1.75)]';

/**
 * On a card the drawing is ZOOMED past the cover's empty margins: the picture is laid 140% as wide as its box, centred,
 * so its plain ground (invisible after the dissolve) runs off the box and the drawing itself (the covers keep it inside
 * the middle 60% or so) fills the box, whole. Only ground is ever clipped.
 */
const ZOOM_CLASS = 'absolute left-1/2 top-1/2 aspect-video w-[140%] -translate-x-1/2 -translate-y-1/2';

const CARD_BOX: Record<'column' | 'thumb' | 'corner', { box: string; sizes: string }> = {
  column: { box: 'aspect-[4/3] w-full', sizes: IMAGE_SLOT.aside },
  thumb: { box: 'size-8 shrink-0', sizes: fixedImageSlot('logo') },
  corner: { box: 'h-16 w-24 shrink-0', sizes: fixedImageSlot('mark') },
};

/** The story page's band: 21:9, the whole illustration on the page's ground (its largest paint). */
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
 * THE story cover: its AI illustration, whole, dissolved into the page's ground (`DISSOLVE_CLASS`), or (until one is
 * drawn) the story's own line icon in its place. Its box is fixed before a byte arrives (`CARD_BOX`, the page band's
 * ratio), and its loading form is that box, so nothing moves when the picture arrives.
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
    <div aria-hidden={onCard || undefined} className={cn(frame, 'bg-ods-bg')}>
      {cover.src ? (
        <div className={cn(onCard ? ZOOM_CLASS : 'absolute inset-0', DISSOLVE_CLASS)}>
          {/* Decorative: the headline says what the story is, so a reader hears it once. */}
          <Image
            src={cover.src}
            onError={cover.onError}
            alt=""
            fill
            priority={priority ?? variant === 'page'}
            sizes={onCard ? CARD_BOX[variant].sizes : IMAGE_SLOT.hero}
            className="object-contain"
          />
        </div>
      ) : paths ? (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <SecurityStoryIconDrawing paths={paths} className={variant === 'thumb' ? 'h-2/3 w-2/3' : 'h-1/3 w-1/3'} />
        </div>
      ) : null}
    </div>
  );
}
