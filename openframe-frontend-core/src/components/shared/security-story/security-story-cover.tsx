'use client';

import Image from '../../../embed-shims/next-image';
import { useImageFallback } from '../../../hooks/use-image-fallback';
import { fixedImageSlot, IMAGE_SLOT } from '../../../styles/image-sizes';
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SECURITY_STORY_KIND_ICON } from './security-story-icon';

/**
 * Where a cover is drawn:
 * - `page`: the story page's 21:9 band (a block in the flow, its largest paint);
 * - `column`: a large card's art column, beside the title (never behind it), as tall as a 4:3 box of the column;
 * - `card`, `stage`, `story`: a SQUARE place (a cover is drawn square) at the top of a list's card (72px), on the home
 *   stage's card (150px) and beside a story page's title (up to 320px, narrower where its column is).
 * None ever sits under text, and on a card the column adds no height (it sits beside the title's reserved lines).
 */
export type SecurityStoryCoverVariant = 'page' | 'column' | 'card' | 'stage' | 'story';

/** Each place: its box, the width its picture is fetched at, and its loading form's corners. */
const COVER_PLACE: Record<SecurityStoryCoverVariant, { box: string; sizes: string; corners: string; lead: boolean }> = {
  // `lead`: the page's main picture and its largest paint, fetched first unless the caller says otherwise.
  page: { box: 'aspect-[21/9] w-full', sizes: IMAGE_SLOT.hero, corners: 'rounded-2xl', lead: true },
  story: { box: 'aspect-square w-full max-w-[320px]', sizes: IMAGE_SLOT.panel, corners: 'rounded-2xl', lead: true },
  column: { box: 'aspect-[4/3] w-full', sizes: IMAGE_SLOT.aside, corners: 'rounded-md', lead: false },
  stage: { box: 'h-[150px] w-[150px] shrink-0', sizes: fixedImageSlot('preview'), corners: 'rounded-md', lead: false },
  card: { box: 'h-[72px] w-[72px] shrink-0', sizes: fixedImageSlot('mark'), corners: 'rounded-md', lead: false },
};

interface SecurityStoryCoverProps {
  story?: Pick<SecurityStorySummary, 'coverUrl' | 'kind' | 'title'> | null;
  loading?: boolean;
  /** See `SecurityStoryCoverVariant`. Default `page`. */
  variant?: SecurityStoryCoverVariant;
  /**
   * Fetch it first (`fetchpriority=high`, never lazy): only the one cover that is the page's largest paint (the story
   * page's, which is the default there, or a list's lead card). Every other cover loads lazily as the reader scrolls near it.
   */
  priority?: boolean;
  className?: string;
}

/**
 * THE story cover: its AI illustration, whole (`object-contain`), or (until one is drawn) its kind's library icon in
 * its place. A cover is a transparent PNG (the drafts run takes the drawing's background out before storing it), so it
 * is drawn plainly, with no box or fill of its own, and sits on whatever the page's ground is, on any theme. Its box is
 * fixed before a byte arrives (`COVER_PLACE`), and its loading form is that box, so nothing moves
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
  // A cover that fails to load gives way to the kind's icon in the same place (the shared fallback chain).
  const cover = useImageFallback(story?.coverUrl);
  const place = COVER_PLACE[variant];
  const frame = cn('relative overflow-hidden', place.box, className);
  if (loading) return <UnifiedSkeleton variant="rectangular" className={cn(frame, place.corners)} />;
  const KindIcon = SECURITY_STORY_KIND_ICON[story.kind];
  return (
    <div aria-hidden={!place.lead || undefined} className={frame}>
      {cover.src ? (
        // Decorative: the headline says what the story is, so a reader hears it once.
        <Image
          src={cover.src}
          onError={cover.onError}
          alt=""
          fill
          priority={priority ?? place.lead}
          sizes={place.sizes}
          className="object-contain"
        />
      ) : (
        <div className="flex h-full w-full items-center justify-center text-ods-text-secondary">
          <KindIcon className="h-1/3 w-1/3" />
        </div>
      )}
    </div>
  );
}
