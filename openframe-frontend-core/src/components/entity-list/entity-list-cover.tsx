'use client';

import Image from '../../embed-shims/next-image';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { MEDIA_ASPECT } from '../../styles/component-sizes';
import { fixedImageSlot } from '../../styles/image-sizes';
import { cn } from '../../utils/cn';
import { skipsImageOptimizer } from '../../utils/image-proxy';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';

/** One wide box for every kind: most covers are drawn at this shape, and any other is shown whole inside it. */
const COVER_CLASS = cn('relative block w-20 shrink-0 overflow-hidden rounded-md content-md:w-24', MEDIA_ASPECT.og);

export interface EntityListCoverProps {
  src?: string | null;
  loading?: boolean;
}

/** The small cover of one row. A record without one, or one that fails to load, keeps the empty box. */
export function EntityListCover({ src, loading: loadingProp }: EntityListCoverProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const cover = useImageFallback(src);
  if (loading) return <UnifiedSkeleton as="span" variant="rectangular" className={COVER_CLASS} />;
  return (
    <span aria-hidden className={cn(COVER_CLASS, 'border border-ods-border bg-ods-card')}>
      {cover.src && (
        // Decorative: the title beside it says what the record is.
        <Image
          src={cover.src}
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
