'use client';

import { type HTMLAttributes, memo, forwardRef, useEffect, useState } from 'react';
import Image from '../../embed-shims/next-image';
import { useAuthedImageSrc } from '../../hooks/use-authed-image-src';
import { useImageFallback } from '../../hooks/use-image-fallback';
import { AVATAR_SIZE, AVATAR_SIZE_PX, type AvatarSize } from '../../styles/component-sizes';
import { cn } from '../../utils/cn';
import { nameInitials, personInitials } from '../../utils/format';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { loadingItemProps, useLoadingScope } from './loading-scope';

interface SquareAvatarProps extends HTMLAttributes<HTMLDivElement> {
  src?: string;
  alt?: string;
  /** A step of the shared avatar scale (`AVATAR_SIZE`). */
  size?: AvatarSize;
  /** Exact pixel size (width & height). Overrides the `size` bucket dimensions —
   *  for callers with a numeric-px API (e.g. UserDisplay/MSPDisplay). */
  sizePx?: number;
  /**
   * How the image fills the frame. `cover` (default) crops to fill — right for
   * a portrait. `contain` fits the whole image — required for a LOGO or club
   * crest, whose round border cover slices off.
   */
  fit?: 'cover' | 'contain';
  /** A `contain` picture kept off the frame's edges (a logo on its tile). */
  padded?: boolean;
  /**
   * A logo that turns out to be a wide wordmark (much wider than tall) is unreadable on a small square tile: the
   * avatar draws its letter tile instead. Layout only: the picture is still the stored one.
   */
  wordmarkFallback?: boolean;
  fallback?: string;
  variant?: 'square' | 'round';
  /** Override the initials-fallback styling (font size/color). Merged over the
   *  defaults (`text-xs font-medium text-ods-text-primary`) via tailwind-merge,
   *  so callers can shrink/recolor the initials for compact avatars. */
  initialsClassName?: string;
  /** The person is still being read: the avatar draws its skeleton (its own size and corner) and fetches no image.
   *  A loading scope does the same. */
  loading?: boolean;
}

/** A logo whose drawn content is this much wider than tall is a wordmark, unreadable on a small square tile. */
const WORDMARK_RATIO = 2;
/** The probe's grid, and how far a pixel must differ from the corners' colour to count as drawn. */
const PROBE_PX = 32;
const INK_DISTANCE = 60;

/**
 * Whether a loaded picture is a wordmark: its own shape is wide, or (a wordmark padded onto a square picture) its
 * drawn content, the pixels that differ from the corners' colour, is. A picture that cannot be read (no CORS) is
 * judged by its shape alone.
 */
function isWordmark(img: HTMLImageElement): boolean {
  if (img.naturalHeight > 0 && img.naturalWidth / img.naturalHeight > WORDMARK_RATIO) return true;
  try {
    const canvas = document.createElement('canvas');
    canvas.width = PROBE_PX;
    canvas.height = PROBE_PX;
    const ctx = canvas.getContext('2d');
    if (!ctx) return false;
    ctx.drawImage(img, 0, 0, PROBE_PX, PROBE_PX);
    const { data } = ctx.getImageData(0, 0, PROBE_PX, PROBE_PX);
    const at = (x: number, y: number) => (y * PROBE_PX + x) * 4;
    const corners = [at(0, 0), at(PROBE_PX - 1, 0), at(0, PROBE_PX - 1), at(PROBE_PX - 1, PROBE_PX - 1)];
    const bg = [0, 1, 2, 3].map(c => corners.reduce((sum, i) => sum + (data[i + c] ?? 0), 0) / 4);
    let minX = PROBE_PX;
    let maxX = -1;
    let minY = PROBE_PX;
    let maxY = -1;
    for (let y = 0; y < PROBE_PX; y++) {
      for (let x = 0; x < PROBE_PX; x++) {
        const i = at(x, y);
        const distance =
          Math.abs((data[i] ?? 0) - (bg[0] ?? 0)) +
          Math.abs((data[i + 1] ?? 0) - (bg[1] ?? 0)) +
          Math.abs((data[i + 2] ?? 0) - (bg[2] ?? 0)) +
          Math.abs((data[i + 3] ?? 0) - (bg[3] ?? 0));
        if (distance <= INK_DISTANCE) continue;
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
      }
    }
    if (maxX < 0) return false;
    return (maxX - minX + 1) / (maxY - minY + 1) >= WORDMARK_RATIO;
  } catch {
    return false;
  }
}

/** The avatar's corner at each variant, read by the avatar and by its skeleton. */
const SQUARE_AVATAR_VARIANT_CLASS = {
  square: 'rounded-md',
  round: 'rounded-full',
} as const;

const SquareAvatar = memo(
  forwardRef<HTMLDivElement, SquareAvatarProps>(
    (
      {
        className,
        src,
        alt,
        size = 'md',
        sizePx,
        fit = 'cover',
        padded = false,
        wordmarkFallback = false,
        fallback,
        variant = 'square',
        initialsClassName,
        loading,
        style,
        ...props
      },
      ref,
    ) => {
      // ONE switch: while the host reads the person, or in a loading scope, the avatar is its skeleton, and its image
      // is not fetched.
      const inScope = useLoadingScope();
      const held = inScope || !!loading;
      // The initials fallback used to be written into the DOM from `onError`, and the hidden picture stayed hidden
      // for the avatar's lifetime, even once a src that loads arrived.
      const { src: loadedSrc, onError } = useImageFallback(useAuthedImageSrc(held ? undefined : src));
      // A wordmark is measured once its picture loads (a probe of its own: a cached picture that loaded before
      // hydration fires no `onLoad`), keyed by its src, so a new src is measured again.
      const [wideSrc, setWideSrc] = useState<string | null>(null);
      useEffect(() => {
        if (!wordmarkFallback || !loadedSrc || typeof window === 'undefined') return undefined;
        let live = true;
        const probe = new window.Image();
        probe.crossOrigin = 'anonymous';
        probe.onload = () => {
          if (live && isWordmark(probe)) setWideSrc(loadedSrc);
        };
        probe.src = loadedSrc;
        return () => {
          live = false;
        };
      }, [wordmarkFallback, loadedSrc]);
      const wordmark = !!loadedSrc && loadedSrc === wideSrc;
      const resolvedSrc = wordmark ? undefined : loadedSrc;
      if (held) {
        return (
          <SquareAvatarSkeleton
            size={size}
            sizePx={sizePx}
            variant={variant}
            className={className}
            {...loadingItemProps(props)}
          />
        );
      }
      const sizeClasses = AVATAR_SIZE;
      const sizePxBySize = AVATAR_SIZE_PX;

      const variantClasses = SQUARE_AVATAR_VARIANT_CLASS;

      return (
        <div
          className={cn(
            'relative flex shrink-0 items-center justify-center overflow-hidden border border-ods-border bg-ods-bg',
            sizePx === undefined && sizeClasses[size],
            variantClasses[variant],
            className,
          )}
          style={sizePx === undefined ? style : { width: sizePx, height: sizePx, ...style }}
          ref={ref}
          {...props}
        >
          <div
            className={cn(
              // Initials default to `--color-text-primary` (the old
              // `text-ods-text-primary` value) so they stay readable on the default
              // `bg-ods-bg` AND on the brand accent fills (`bg-ods-flamingo-pink`
              // for the current user, `bg-ods-flamingo-cyan` for Mingo). The color
              // resolves through `--ods-avatar-initials` with that fallback, so a
              // host themed with a custom avatar fill can override the var with a
              // contrast-correct value (e.g. `getReadableTextColor(accent)`) WITHOUT
              // regressing any avatar that leaves the var unset. A caller passing
              // its own `initialsClassName` text color still wins (tailwind-merge
              // keeps the later class).
              'flex items-center justify-center font-medium text-[color:var(--ods-avatar-initials,var(--color-text-primary))]',
              // A wordmark's tile is its one letter, at the size of the name beside it.
              wordmark ? 'text-h4' : 'text-xs',
              initialsClassName,
              resolvedSrc && 'hidden',
            )}
          >
            {(wordmark ? nameInitials(fallback || alt, '', { maxLetters: 1 }) : personInitials(fallback || alt)) || '?'}
          </div>
          {resolvedSrc && (
            <Image
              className={cn(
                'absolute max-w-none',
                // Important: the picture's size and fit are the avatar's, whatever slot it is drawn in. A field's
                // start adornment sizes every image under it as an icon (`[&_img]:size-4 object-contain`), a
                // descendant rule that outranks a plain class and shrank a photo to a corner of its frame.
                fit === 'contain'
                  ? // A LOGO or crest must fit whole; cover would slice its edges.
                    cn('inset-0 !h-full !w-full !object-contain', padded && 'p-1')
                  : // A portrait fills the frame; the 1px overscan hides edge seams.
                    '-inset-px !h-[calc(100%+2px)] !w-[calc(100%+2px)] !object-cover',
              )}
              // Images are draggable by default, and a draggable child WINS over a
              // draggable ancestor: an avatar inside a drag-and-drop card lets the
              // browser start its own "drag this picture" instead of the card's
              // drag, so grabbing a card by its assignee did nothing.
              draggable={false}
              src={resolvedSrc}
              alt={alt || ''}
              width={sizePx ?? sizePxBySize[size]}
              height={sizePx ?? sizePxBySize[size]}
              onError={onError}
            />
          )}
        </div>
      );
    },
  ),
);
SquareAvatar.displayName = 'SquareAvatar';

export { SquareAvatar };

/** A SquareAvatar while its person is read: a box of the avatar's own size and corner. */
function SquareAvatarSkeleton({
  size = 'md',
  sizePx,
  variant = 'square',
  className,
  ...props
}: Pick<SquareAvatarProps, 'size' | 'sizePx' | 'variant' | 'className'> & {
  /** The avatar's markers (`data-loading-item`), forwarded like the loaded avatar's. */
  [marker: `data-${string}`]: unknown;
}) {
  return (
    <UnifiedSkeleton
      {...loadingItemProps(props)}
      className={cn(
        'shrink-0',
        sizePx === undefined && AVATAR_SIZE[size],
        SQUARE_AVATAR_VARIANT_CLASS[variant],
        className,
      )}
      width={sizePx}
      height={sizePx}
    />
  );
}
