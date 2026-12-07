'use client';

import { ChevronLeft, ChevronRight } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import Image from '../../embed-shims/next-image';
import { useAuthedImage } from '../../hooks/use-authed-image-src';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { IMAGE_SLOT } from '../../styles/image-sizes';
import { Download01Icon } from '../icons-v2-generated/interface/download-01-icon';
import { XmarkIcon } from '../icons-v2-generated/signs-and-symbols/xmark-icon';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';
import { useLoadingScope } from './loading-scope';
import { Modal } from './modal';

/**
 * One image of the gallery: its address, or what to draw in its place while it has none: a box while the caller asks
 * for one (`pending`), or that it cannot be shown (`unavailable`).
 */
export type ImageGallerySlot = string | { readonly status: 'pending' | 'unavailable' };

interface ImageGalleryModalProps {
  images: readonly ImageGallerySlot[];
  isOpen: boolean;
  onClose: () => void;
  initialIndex?: number;
  /** Opt-in: a visible × ("Close") in the top corner. Off by default: Escape and the backdrop close the gallery. */
  showCloseButton?: boolean;
  /** Opt-in: a Download button in the top corner, called with the index of the image shown. Absent → no button. */
  onDownload?: (index: number) => void;
  /**
   * The viewer stepped to another image (an arrow or an arrow key), with its index; not called on opening. Called in
   * the same event, before that image renders: a caller whose address may have lapsed swaps it for `pending` there.
   */
  onNavigate?: (index: number) => void;
}

/** The image shown: drawn at its address, a box while the caller asks for one, or why it cannot be shown. */
function GallerySlot({
  slot,
  alt,
  offerDownloadLink,
}: {
  slot: ImageGallerySlot;
  alt: string;
  offerDownloadLink: boolean;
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
      {/* One region for both states, mounted throughout: a status inserted with its text already in it is not read by
          every screen reader, so the box turning into a failure is announced only as a change of this one. */}
      <span role="status" aria-live="polite" className="sr-only">
        {waiting ? 'Loading image' : (failure ?? '')}
      </span>
    </>
  );
}

/**
 * Full-screen image gallery modal
 * Reusable component extracted from TMCG event detail page
 * Features: Keyboard navigation, prev/next buttons, image counter
 */
export function ImageGalleryModal({
  images,
  isOpen,
  onClose,
  initialIndex = 0,
  showCloseButton = false,
  onDownload,
  onNavigate,
}: ImageGalleryModalProps) {
  const [selectedImageIndex, setSelectedImageIndex] = useState(initialIndex);

  // Reset to initial index when the modal opens. Adjusted while rendering
  // rather than from an effect: opening otherwise paints one frame of whatever
  // image the user was last on before jumping to the requested one.
  const [openedWith, setOpenedWith] = useState({ isOpen, initialIndex });
  if (openedWith.isOpen !== isOpen || openedWith.initialIndex !== initialIndex) {
    setOpenedWith({ isOpen, initialIndex });
    if (isOpen) setSelectedImageIndex(initialIndex);
  }

  // `onClose` and `onNavigate` are props and almost always written inline; through
  // refs the listener does not re-subscribe on every parent render.
  const onCloseRef = useRef(onClose);
  const onNavigateRef = useRef(onNavigate);
  useEffect(() => {
    onCloseRef.current = onClose;
    onNavigateRef.current = onNavigate;
  });

  // The next index is worked out here, not in a state updater: the caller hears of
  // it in the same event, and an updater must stay pure. The keydown listener below
  // re-subscribes on every arrow press as a result.
  const imageCount = images.length;
  const showImage = useCallback((index: number) => {
    setSelectedImageIndex(index);
    onNavigateRef.current?.(index);
  }, []);
  // The arrows (and the arrow keys) loop: back from the first image is the last, next from the last is the first.
  // A single image has nowhere to go: the arrow keys do nothing, as there are no arrows.
  const goToPreviousImage = useCallback(() => {
    if (imageCount < 2) return;
    showImage(selectedImageIndex > 0 ? selectedImageIndex - 1 : imageCount - 1);
  }, [showImage, selectedImageIndex, imageCount]);

  const goToNextImage = useCallback(() => {
    if (imageCount < 2) return;
    showImage(selectedImageIndex < imageCount - 1 ? selectedImageIndex + 1 : 0);
  }, [showImage, selectedImageIndex, imageCount]);

  // Keyboard navigation
  useEffect(() => {
    const handleKeyPress = (event: KeyboardEvent) => {
      if (!isOpen) return;

      switch (event.key) {
        case 'ArrowLeft':
          event.preventDefault();
          goToPreviousImage();
          break;
        case 'ArrowRight':
          event.preventDefault();
          goToNextImage();
          break;
        case 'Escape':
          event.preventDefault();
          onCloseRef.current();
          break;
      }
    };

    if (!isOpen) return undefined;
    document.addEventListener('keydown', handleKeyPress);
    return () => {
      document.removeEventListener('keydown', handleKeyPress);
    };
  }, [isOpen, goToPreviousImage, goToNextImage]);

  if (!isOpen || images.length === 0) return null;

  return (
    <Modal isOpen={isOpen} onClose={onClose} className="max-w-[95vw]">
      <div className="relative flex items-center justify-center rounded-lg bg-black">
        {(showCloseButton || onDownload) && (
          <div className="absolute right-[var(--spacing-system-mf)] top-[var(--spacing-system-mf)] z-[10000] flex items-center gap-[var(--spacing-system-xs)]">
            {onDownload && (
              <Button
                variant="overlay"
                size="small"
                onClick={() => onDownload(selectedImageIndex)}
                leftIcon={<Download01Icon aria-hidden="true" />}
              >
                Download
              </Button>
            )}
            {showCloseButton && (
              <Button
                variant="overlay"
                size="icon-sm"
                aria-label="Close"
                onClick={onClose}
                leftIcon={<XmarkIcon aria-hidden="true" />}
              />
            )}
          </div>
        )}
        {/* Navigation Buttons */}
        {images.length > 1 && (
          <>
            {
              <div className="absolute left-4 top-1/2 z-[10000] -translate-y-1/2">
                <Button
                  variant="transparent"
                  size="small-legacy"
                  aria-label="Previous image"
                  onClick={goToPreviousImage}
                  className="rounded-full bg-black/50 p-2 text-white hover:bg-black/70"
                  leftIcon={<ChevronLeft className="h-6 w-6" />}
                />
              </div>
            }
            {
              <div className="absolute right-4 top-1/2 z-[10000] -translate-y-1/2">
                <Button
                  variant="transparent"
                  size="small-legacy"
                  aria-label="Next image"
                  onClick={goToNextImage}
                  className="rounded-full bg-black/50 p-2 text-white hover:bg-black/70"
                  leftIcon={<ChevronRight className="h-6 w-6" />}
                />
              </div>
            }
          </>
        )}

        {/* Current Image */}
        {images[selectedImageIndex] && (
          <div className="relative flex h-[90vh] w-[90vw] max-w-none items-center justify-center">
            <GallerySlot
              key={selectedImageIndex}
              slot={images[selectedImageIndex]}
              alt={`Screenshot ${selectedImageIndex + 1}`}
              // The caller's Download asks for a link of its own: the address that failed is not offered.
              offerDownloadLink={!onDownload}
            />
          </div>
        )}

        {/* Image Counter */}
        {images.length > 1 && (
          <div className="absolute bottom-4 left-1/2 z-[10000] -translate-x-1/2 rounded-full bg-black/50 px-4 py-2 text-white text-h6">
            {selectedImageIndex + 1} / {images.length}
          </div>
        )}
      </div>
    </Modal>
  );
}
