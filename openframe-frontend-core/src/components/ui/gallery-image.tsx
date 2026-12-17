'use client';

import { createPortal } from 'react-dom';
import Image from '../../embed-shims/next-image';
import { useAuthedImage } from '../../hooks/use-authed-image-src';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { IMAGE_SLOT } from '../../styles/image-sizes';
import { Download01Icon } from '../icons-v2-generated/interface/download-01-icon';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';
import { useLoadingScope } from './loading-scope';

/**
 * One image of the gallery: its address, or what to draw in its place while it has none: a box while the caller asks
 * for one (`pending`), or that it cannot be shown (`unavailable`).
 */
export type ImageGallerySlot = string | { readonly status: 'pending' | 'unavailable' };

/** The image the gallery shows: drawn at its address, a box while the caller asks for one, or why it cannot be shown. */
export function GalleryImage({
  slot,
  alt,
  offerDownloadLink,
  statusRegion,
}: {
  slot: ImageGallerySlot;
  alt: string;
  offerDownloadLink: boolean;
  /** The gallery's live region, which outlives each image: what this one is doing is written into it. */
  statusRegion: HTMLElement | null;
}) {
  // In a loading scope the slot is its box, and its picture is not fetched.
  const inScope = useLoadingScope();
  const address = typeof slot === 'string' ? slot : undefined;
  // The picture is held here and its fallback follows the store's answer: one refused by an old credential is fetched
  // again when the credential changes, and drawn.
  const asset = useAuthedImage(inScope ? undefined : address);
  const picture = useImageFallback(asset.src);
  const waiting = inScope || (typeof slot === 'string' ? asset.status === 'pending' : slot.status === 'pending');
  const failure =
    waiting || picture.src
      ? undefined
      : address?.toLowerCase().endsWith('.heic')
        ? 'HEIC format not supported in browser'
        : 'Failed to load image';

  return (
    <>
      {waiting ? (
        <UnifiedSkeleton className="h-full w-full rounded-lg" />
      ) : picture.src ? (
        <Image
          src={picture.src}
          alt={alt}
          fill
          className="object-contain"
          sizes={IMAGE_SLOT.full}
          priority={true}
          unoptimized
          onError={picture.onError}
        />
      ) : (
        <div className="flex flex-col items-center gap-[var(--spacing-system-m)] rounded-[6px] bg-ods-overlay px-[var(--spacing-system-l)] py-[var(--spacing-system-m)] text-center text-ods-text-primary">
          <p aria-hidden="true" className="text-h4">
            {failure}
          </p>
          {offerDownloadLink && address && (
            <Button
              variant="overlay"
              size="small"
              href={address}
              download
              leftIcon={<Download01Icon aria-hidden="true" />}
            >
              Download original file
            </Button>
          )}
        </div>
      )}
      {statusRegion && createPortal(waiting ? 'Loading image' : (failure ?? ''), statusRegion)}
    </>
  );
}
