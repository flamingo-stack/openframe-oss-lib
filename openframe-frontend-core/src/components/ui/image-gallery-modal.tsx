'use client';

import { ChevronLeft, ChevronRight } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import Image from '../../embed-shims/next-image';
import { IMAGE_SLOT } from '../../styles/image-sizes';
import { Download01Icon } from '../icons-v2-generated/interface/download-01-icon';
import { XmarkIcon } from '../icons-v2-generated/signs-and-symbols/xmark-icon';
import { Button } from './button';
import { Modal } from './modal';

interface ImageGalleryModalProps {
  images: string[];
  isOpen: boolean;
  onClose: () => void;
  initialIndex?: number;
  /** Opt-in: a visible × ("Close") in the top corner. Off by default: Escape and the backdrop close the gallery. */
  showCloseButton?: boolean;
  /** Opt-in: a Download button in the top corner, called with the index of the image shown. Absent → no button. */
  onDownload?: (index: number) => void;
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

  // Functional updaters, so neither callback closes over the current index and
  // both stay stable — the keydown listener below then re-subscribes only when
  // the modal opens/closes or the gallery length changes, instead of on every
  // arrow press.
  const imageCount = images.length;
  // The arrows (and the arrow keys) loop: back from the first image is the last, next from the last is the first.
  const goToPreviousImage = useCallback(() => {
    setSelectedImageIndex(i => (i > 0 ? i - 1 : imageCount - 1));
  }, [imageCount]);

  const goToNextImage = useCallback(() => {
    setSelectedImageIndex(i => (i < imageCount - 1 ? i + 1 : 0));
  }, [imageCount]);

  // `onClose` is a prop and is almost always written inline; through a ref the
  // listener does not re-subscribe on every parent render.
  const onCloseRef = useRef(onClose);
  useEffect(() => {
    onCloseRef.current = onClose;
  });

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
            <Image
              src={images[selectedImageIndex]}
              alt={`Screenshot ${selectedImageIndex + 1}`}
              fill
              className="object-contain"
              sizes={IMAGE_SLOT.full}
              priority={true}
              unoptimized
              onError={e => {
                // Handle HEIC and other unsupported formats
                const target = e.target as HTMLImageElement;
                const imageUrl = images[selectedImageIndex];
                const isHeic = imageUrl.toLowerCase().match(/\.heic$/);

                target.style.display = 'none';
                const parent = target.parentElement;
                if (parent && !parent.querySelector('.image-error')) {
                  const errorDiv = document.createElement('div');
                  errorDiv.className =
                    'image-error flex flex-col items-center justify-center text-white text-center px-8';
                  errorDiv.innerHTML = `
                    <p class="text-xl mb-4">${isHeic ? 'HEIC format not supported in browser' : 'Failed to load image'}</p>
                    <a href="${imageUrl}" download class="px-4 py-2 bg-white/10 hover:bg-white/20 rounded border border-white/20 transition-colors">
                      Download original file
                    </a>
                  `;
                  parent.appendChild(errorDiv);
                }
              }}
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
