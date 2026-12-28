'use client';

import { type SyntheticEvent, useState } from 'react';

/**
 * The shape of a picture (its own width over its height), known once it has loaded: `null` until then. The measurement
 * is kept with the picture it was taken from, so another `src` (or a fallback standing in) starts unmeasured, and no
 * frame draws the new picture by the shape of the one before.
 */
export function useImageRatio(src: string | null | undefined) {
  const [measured, setMeasured] = useState<{ src: string | null | undefined; ratio: number } | null>(null);
  const onLoad = ({ currentTarget: { naturalWidth, naturalHeight } }: SyntheticEvent<HTMLImageElement>) => {
    if (naturalWidth > 0 && naturalHeight > 0) setMeasured({ src, ratio: naturalWidth / naturalHeight });
  };
  return { ratio: measured && measured.src === src ? measured.ratio : null, onLoad };
}
