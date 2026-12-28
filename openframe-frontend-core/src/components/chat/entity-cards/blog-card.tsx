'use client';

/**
 * BlogCard (pure presentation).
 *
 * Two densities:
 *   - `default`: full vertical card with cover, title, summary, author/date
 *     footer.
 *   - `sm`: compact horizontal card (~80px tall) for chat-inline rendering.
 *
 * The card writes NO click logic — callers wrap with their own anchor
 * (e.g. hub's `<NavLinkAnchor>` or lib's `<NavLinkAnchorViaRuntime>`)
 * and pass the resolved detail URL via `href`.
 *
 * Image-fallback chain:
 *   `post.featured_image` → `placeholderUrl` (caller passes
 *   `useOgPlaceholderUrl(...)` from the hub OR any pre-resolved URL) →
 *   `bg-ods-bg` (via the slot's background).
 */

import { Eye } from 'lucide-react';
import Image from '../../../embed-shims/next-image';
import Link from '../../../embed-shims/next-link';
import { AVATAR_SIZE, AVATAR_SIZE_PX, MEDIA_ASPECT, TEXT_LINES_MIN } from '../../../styles/component-sizes';
import { IMAGE_SLOT, fixedImageSlot } from '../../../styles/image-sizes';
import type { BlogPostSummary } from '../../../types/blog';
import { cn } from '../../../utils/cn';
import { formatDateWithTimezone } from '../../../utils/format';
import { MediaSkeleton, TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StatusBadge } from '../../ui/status-badge';
import {
  COMPACT_CARD_IMAGE_SLOT,
  COMPACT_CARD_META_ROW_BOX,
  COMPACT_CARD_OUTER,
  COMPACT_CARD_ROW_FILLER,
  COMPACT_CARD_SUBTITLE,
  COMPACT_CARD_SUMMARY,
  COMPACT_CARD_TEXT_COL,
  COMPACT_CARD_TITLE,
  COMPACT_CARD_TITLE_ROW,
} from '../utils/compact-card-classes';
import { CompactCardSkeleton } from '../utils/compact-card-skeleton';
import { CONTENT_CARD_FRAME_CLASS, CONTENT_CARD_SKELETON_FRAME_CLASS } from './content-card-frame';
import { EntityPortraitCard } from './entity-portrait-card';
import { useCoverImageFallback } from './use-cover-image-fallback';
import { useEntityCardLink } from './use-entity-card-link';
import { useEntityCardPlaceholder } from './use-entity-card-placeholder';

interface LoadedBlogCardProps {
  post: BlogPostSummary;
  /** Detail URL resolved by the caller (e.g. `buildContentURL`). */
  href: string;
  /** When `_blank`, opens in a new tab. Set by chat dispatch via
   *  `computeIsNewTab`. Defaults to same-tab. */
  target?: '_blank';
  rel?: 'noopener' | 'noopener noreferrer';
  /** Platform that owns `href`. Used by parent wrappers; the card
   *  itself doesn't read it but exposes the prop for the standard
   *  pure-presentation contract. */
  targetPlatform?: string | null;
  /** Placeholder URL when `post.featured_image` is missing. Caller
   *  resolves via `useOgPlaceholderUrl` (hub) or a static asset. */
  placeholderUrl?: string | null;
  size?: 'default' | 'sm' | 'portrait';
  /** Portrait density: render the content-type chip. Mixed rails only; single-type rails pass false. Default true. */
  showTypeBadge?: boolean;
  className?: string;
  /** Surfaces a "Video" badge in compact mode. */
  hasEmbeddedVideo?: boolean;
  /** Optional render-prop for the title-area anchor in `default` mode.
   *  When omitted the title renders as plain text (caller wraps the
   *  whole card if it wants a link). */
  priority?: boolean;
}

/**
 * The record and its link, or `loading` while the host reads it: the card then draws its own loading form, as it
 * does in a loading scope.
 */
export type BlogCardProps =
  (LoadedBlogCardProps & { loading?: boolean }) | (Partial<LoadedBlogCardProps> & { loading: true });

// The default card's boxes, read by the card AND its skeleton, so the two are one size at every width.
const BLOG_CARD_FRAME = 'flex h-full flex-col';
const BLOG_CARD_COVER = `relative ${MEDIA_ASPECT.og} w-full overflow-hidden`;
const BLOG_CARD_BODY = 'flex flex-grow flex-col p-4';
/** The title row keeps two lines of `text-h3` whatever the title's length. */
const BLOG_CARD_TITLE_ROW = `mb-3 flex items-center text-h3 ${TEXT_LINES_MIN[2]}`;
/** The summary row keeps two lines of `text-h6`. */
const BLOG_CARD_SUMMARY_ROW = `mb-3 flex items-center text-h6 ${TEXT_LINES_MIN[2]}`;
const BLOG_CARD_BYLINE = 'mt-auto flex items-center justify-between gap-2 text-ods-text-secondary text-h6';
const BLOG_CARD_BYLINE_PERSON = 'flex min-w-0 items-center gap-2';
const BLOG_CARD_VIEWS = 'flex shrink-0 items-center gap-1';
/** The byline avatar's box (32px, the photo cropped to it): an author photo of any shape takes exactly this box, and
 *  the skeleton draws the same box. */
const BLOG_CARD_AVATAR = `${AVATAR_SIZE.sm} shrink-0 rounded-full object-cover`;
/** The content-type chip a portrait blog card shows (a static label). */
const BLOG_POST_TYPE_LABEL = 'Blog Post';

/**
 * A blog card while it is read, one per density. `default`: the card's own rows (cover; the title as two `text-h3`
 * lines; the summary as two `text-h6` lines; the byline's 32px avatar and `text-h6` line; the view count's icon is
 * drawn for real beside its bar). `portrait`: the shared portrait skeleton with the static chip.
 */
function BlogCardSkeleton({
  size = 'default',
  showTypeBadge = true,
  className,
}: {
  size?: 'default' | 'sm' | 'portrait';
  /** `portrait`: the card shows the "Blog Post" chip. */
  showTypeBadge?: boolean;
  className?: string;
}) {
  if (size === 'portrait') {
    return (
      <EntityPortraitCard
        loading
        href=""
        imageAlt=""
        title=""
        typeLabel={showTypeBadge ? BLOG_POST_TYPE_LABEL : undefined}
        className={className}
      />
    );
  }
  if (size === 'sm') {
    return <CompactCardSkeleton className={className} />;
  }
  return (
    <article className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, BLOG_CARD_FRAME, className)} aria-hidden>
      <UnifiedSkeleton className={cn(BLOG_CARD_COVER, 'rounded-none')} />
      <div className={BLOG_CARD_BODY}>
        <div className={BLOG_CARD_TITLE_ROW}>
          <TextLineSkeleton type="h3" lines={2} className="w-full" />
        </div>
        <div className={BLOG_CARD_SUMMARY_ROW}>
          <TextLineSkeleton type="h6" lines={2} className="w-full" />
        </div>
        <div className={BLOG_CARD_BYLINE}>
          <div className={BLOG_CARD_BYLINE_PERSON}>
            <MediaSkeleton.Avatar size="sm" className={BLOG_CARD_AVATAR} />
            <TextLineSkeleton type="h6" className="w-40" />
          </div>
          <div className={BLOG_CARD_VIEWS}>
            <Eye className="h-4 w-4 shrink-0" />
            <TextLineSkeleton type="h6" className="w-8" />
          </div>
        </div>
      </div>
    </article>
  );
}

/** ONE switch: in a loading scope (or `loading`) the card is its own loading form. */
export function BlogCard(props: BlogCardProps) {
  if (useLoadingScope() || props.loading) {
    return <BlogCardSkeleton size={props.size} showTypeBadge={props.showTypeBadge} className={props.className} />;
  }
  return <LoadedBlogCard {...props} />;
}

function LoadedBlogCard({
  post,
  href: givenHref,
  target: targetProp,
  rel: relProp,
  targetPlatform,
  placeholderUrl: placeholderUrlProp,
  size = 'default',
  showTypeBadge = true,
  className,
  hasEmbeddedVideo = false,
  priority = false,
}: LoadedBlogCardProps) {
  const { href, target, rel } = useEntityCardLink({
    href: givenHref,
    targetPlatform,
    target: targetProp,
    rel: relProp,
  });
  const placeholderUrl = useEntityCardPlaceholder({
    title: post.title,
    placeholderUrl: placeholderUrlProp,
    aspect: size === 'sm' ? 'square' : 'wide',
  });
  // Shared cover → placeholder → hide chain (ONE fallback logic for all cards).
  const { src: displayImage, onError: onImageError } = useCoverImageFallback(post.featured_image, placeholderUrl);

  if (size === 'sm') {
    const dateStr = post.published_at ? formatDateWithTimezone(post.published_at, null, 'medium') : '';
    const firstCategory = post.categories?.find(c => c && c.name)?.name;
    return (
      <Link href={href} target={target} rel={rel} className={cn(COMPACT_CARD_OUTER, className)}>
        <span className={COMPACT_CARD_IMAGE_SLOT}>
          {displayImage ? (
            <Image
              src={displayImage}
              alt={post.title}
              fill
              sizes={fixedImageSlot('tile')}
              className="object-contain"
              unoptimized
              onError={onImageError}
            />
          ) : null}
        </span>
        <span className={COMPACT_CARD_TEXT_COL}>
          <span className={cn(COMPACT_CARD_TITLE_ROW, 'gap-1.5')}>
            <span className={cn(COMPACT_CARD_TITLE, 'font-body')}>{post.title}</span>
            {hasEmbeddedVideo ? (
              <StatusBadge text="Video" variant="button" colorScheme="cyan" className="shrink-0" />
            ) : null}
          </span>
          <span className={COMPACT_CARD_META_ROW_BOX}>
            <span className={COMPACT_CARD_SUBTITLE}>
              {dateStr}
              {dateStr && firstCategory ? ' · ' : ''}
              {firstCategory ?? 'Blog Post'}
            </span>
          </span>
          <span className={COMPACT_CARD_META_ROW_BOX}>
            <span className={COMPACT_CARD_SUMMARY}>{post.summary || COMPACT_CARD_ROW_FILLER}</span>
          </span>
        </span>
      </Link>
    );
  }

  if (size === 'portrait') {
    // Rail/strip density — shared <EntityPortraitCard> shell. Raw cover +
    // placeholder go in separately; the shell runs the SAME shared
    // useCoverImageFallback chain internally (so its error recovery works).
    const dateStr = post.published_at ? formatDateWithTimezone(post.published_at, null, 'medium') : '';
    return (
      <EntityPortraitCard
        href={href}
        target={target}
        rel={rel}
        typeLabel={showTypeBadge ? BLOG_POST_TYPE_LABEL : undefined}
        imageUrl={post.featured_image}
        placeholderUrl={placeholderUrl}
        imageAlt={post.title}
        title={post.title}
        person={{
          name: post.author_name || 'Anonymous',
          avatarUrl: post.author_avatar,
          subtitle: dateStr || null,
        }}
        className={className}
      />
    );
  }

  // Default: full vertical card.
  const dateStr = post.published_at ? formatDateWithTimezone(post.published_at, null, 'medium') : '';
  return (
    <article className={cn(CONTENT_CARD_FRAME_CLASS, BLOG_CARD_FRAME, className)} role="article">
      <Link href={href} target={target} rel={rel} className="flex h-full flex-col focus:outline-none">
        <div className={cn(BLOG_CARD_COVER, 'bg-ods-bg')}>
          {displayImage ? (
            <Image
              src={displayImage}
              alt={post.title}
              fill
              priority={priority}
              className={cn('object-cover object-center', 'transition-all ease-out', 'hover:scale-[1.02]')}
              sizes={IMAGE_SLOT.card}
              unoptimized
              onError={onImageError}
            />
          ) : null}
        </div>

        <div className={BLOG_CARD_BODY}>
          <div className={BLOG_CARD_TITLE_ROW}>
            <h3
              className={cn(
                'text-ods-text-primary text-h3',
                'line-clamp-2',
                'transition-colors duration-300 ease-out',
                'group-hover:text-ods-accent',
              )}
            >
              {post.title}
            </h3>
          </div>

          <div className={BLOG_CARD_SUMMARY_ROW}>
            <p className={cn('text-ods-text-primary text-h6', 'line-clamp-2')}>{post.summary || ''}</p>
          </div>

          <div className={BLOG_CARD_BYLINE}>
            <div className={BLOG_CARD_BYLINE_PERSON}>
              {post.author_avatar ? (
                <Image
                  src={post.author_avatar}
                  alt={post.author_name || ''}
                  width={AVATAR_SIZE_PX.sm}
                  height={AVATAR_SIZE_PX.sm}
                  className={BLOG_CARD_AVATAR}
                  unoptimized
                />
              ) : null}
              <span className="truncate">
                {post.author_name || 'Anonymous'}
                {dateStr ? <> · {dateStr}</> : null}
              </span>
            </div>
            <div
              className={BLOG_CARD_VIEWS}
              aria-label={`View count: ${(post.view_count ?? 0).toLocaleString('en-US')} views`}
            >
              <Eye className="h-4 w-4 shrink-0" />
              <span>{(post.view_count ?? 0).toLocaleString('en-US')}</span>
            </div>
          </div>
        </div>
      </Link>
    </article>
  );
}
