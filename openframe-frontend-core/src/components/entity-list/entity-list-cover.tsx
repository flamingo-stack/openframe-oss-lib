'use client';

import { type SyntheticEvent, useState } from 'react';
import Image from '../../embed-shims/next-image';
import { useImageEdgeColor } from '../../hooks/ui/use-image-edge-color';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { MEDIA_ASPECT } from '../../styles/component-sizes';
import { fixedImageSlot } from '../../styles/image-sizes';
import { cn } from '../../utils/cn';
import { skipsImageOptimizer } from '../../utils/image-proxy';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';

/** One wide box for every kind: most covers are drawn at this shape, and any other is shown whole inside it. */
const COVER_CLASS = cn('relative block w-20 shrink-0 overflow-hidden rounded-md content-md:w-24', MEDIA_ASPECT.og);
/** `MEDIA_ASPECT.og` as a number. */
const COVER_RATIO = 1200 / 630;
/** A picture this close to the box's shape leaves no room beside it. */
const RATIO_TOLERANCE = 0.02;

export interface EntityListCoverProps {
  src?: string | null;
  loading?: boolean;
}

/**
 * The small cover of one row. The room beside a picture of another shape (a square podcast cover) takes the colour of
 * the picture's own edge, as on the cards. A record without a cover, or one that fails to load, keeps the empty box.
 */
export function EntityListCover({ src, loading: loadingProp }: EntityListCoverProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const cover = useImageFallback(src);
  // Named with the picture it was measured on, so another picture starts unmeasured.
  const [leavesRoom, setLeavesRoom] = useState<string | null>(null);
  const hasRoom = !!cover.src && leavesRoom === cover.src;
  // Only a picture that leaves room is read for its colour: that is a second request.
  const edgeColor = useImageEdgeColor(hasRoom ? cover.src : null, 'var(--color-bg-card)');
  const measure = ({ currentTarget: { naturalWidth, naturalHeight } }: SyntheticEvent<HTMLImageElement>) => {
    const fills = Math.abs(naturalWidth / naturalHeight / COVER_RATIO - 1) <= RATIO_TOLERANCE;
    setLeavesRoom(naturalHeight > 0 && !fills ? cover.src : null);
  };
  if (loading) return <UnifiedSkeleton as="span" variant="rectangular" className={COVER_CLASS} />;
  return (
    <span
      aria-hidden
      className={cn(COVER_CLASS, 'border border-ods-border bg-ods-card')}
      style={hasRoom ? { backgroundColor: edgeColor } : undefined}
    >
      {cover.src && (
        // Decorative: the title beside it says what the record is.
        <Image
          src={cover.src}
          onLoad={measure}
          onError={cover.onError}
          unoptimized={skipsImageOptimizer(cover.src)}
          alt=""
          fill
          sizes={fixedImageSlot('mark')}
          className="object-contain"
        />
      )}
    </span>
  );
}
