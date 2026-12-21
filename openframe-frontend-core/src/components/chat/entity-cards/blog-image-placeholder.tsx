'use client';

import Image from '../../../embed-shims/next-image';
import { useOgPlaceholderUrl } from '../../../hooks/use-og-placeholder-url';
import { IMAGE_SLOT } from '../../../styles/image-sizes';
import { cn } from '../../../utils/cn';

interface BlogImagePlaceholderProps {
  /** Cover-image URL. The hub passes a `useOgPlaceholderUrl({ title, siteName })`
   *  result; embedders pass their own pre-resolved URL. When null, the
   *  component renders nothing. */
  imageUrl: string | null;
  /** Used for the `alt` attribute. */
  title: string;
  className?: string;
}

/**
 * Pure presentation wrapper for a cover-image / OG-placeholder fallback.
 *
 * Outer must be inline-content-model so this placeholder is HTML-valid
 * when rendered inside a markdown `<p>` (e.g. via the chat shell's
 * compact `BlogCard` fallback). `<span className="block">` keeps the
 * same visual behavior as the prior `<div>` while satisfying the
 * phrasing-content constraint of its parent.
 *
 * If the `imageUrl` itself 404s (cold cache, transient failure), the
 * `onError` handler hides the broken-image icon so the parent's
 * `bg-ods-bg` shows through cleanly. Same recovery pattern every
 * cover-image render path uses.
 */
export function BlogImagePlaceholder({ imageUrl, title, className = '' }: BlogImagePlaceholderProps) {
  if (!imageUrl) return null;

  return (
    <span className={`relative block h-full w-full overflow-hidden bg-ods-bg ${className}`}>
      <Image
        src={imageUrl}
        alt={`Cover image for ${title}`}
        className="object-contain"
        fill
        sizes={IMAGE_SLOT.card}
        unoptimized
        loading="lazy"
        onError={e => {
          const img = e.currentTarget;
          img.style.display = 'none';
        }}
      />
    </span>
  );
}

interface OgPlaceholderTileProps {
  /** The text drawn on the tile, and the image's alt. */
  title: string;
  /** Site or category name drawn under the title. */
  siteName?: string;
  /** Replaces the default `rounded-lg` (e.g. `rounded-none` for a full-bleed cover). */
  className?: string;
}

/**
 * THE branded title tile for a record with no cover of its own: the og-placeholder image (the same render a shared
 * link of the page gets) drawn through `BlogImagePlaceholder`. Every admin card and picker draws this one.
 */
export function OgPlaceholderTile({ title, siteName = '', className }: OgPlaceholderTileProps) {
  const imageUrl = useOgPlaceholderUrl({ title, siteName });
  return (
    <BlogImagePlaceholder imageUrl={imageUrl} title={title} className={cn('h-full w-full rounded-lg', className)} />
  );
}
