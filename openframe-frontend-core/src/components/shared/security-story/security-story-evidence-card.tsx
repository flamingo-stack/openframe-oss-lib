'use client';

/**
 * `<SecurityStoryEvidenceCard>`: one post or official entry behind a security story, the content card every list of
 * them draws (the story page's "What people are saying", a homepage's posts). Calm by design: the author's picture
 * (`avatarUrl`: the X author's avatar, else the publisher's site icon), name, and one quiet line (its role and date),
 * the X mark for a post; the text with its links clickable and shortened; and, given `story`, the story it is behind
 * on one line; on the story's own page, its source number there instead.
 * The head opens the post where it was published; only its date underlines on hover (the post's permalink, as on
 * Facebook). `loading` (or a loading scope) draws the same box.
 */

import { type CSSProperties, Fragment } from 'react';

import Link from '../../../embed-shims/next-link';
import {
  INLINE_LINK_CLASS,
  SECURITY_STORY_BASE_PATH,
  SECURITY_STORY_DOCUMENT_TYPE,
  SECURITY_STORY_POST_ROLE_LABELS,
  type SecurityStoryEvidence,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { normalizeDomain } from '../../../utils/generic-domain-utils';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { XLogoIcon } from '../../icons-v2-generated/brand-logos/x-logo-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SquareAvatar } from '../../ui/square-avatar';
import { SECURITY_STORY_SECONDARY_CLASS, storyDate } from './security-story-display';

const FRAME_CLASS = 'flex h-full flex-col gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]';
const HEAD_CLASS = 'flex items-center gap-[var(--spacing-system-sf)]';
const TEXT_CLASS = 'min-w-0 whitespace-pre-line break-words text-ods-text-primary text-h6';
const MUTED_CLASS = cn(SECURITY_STORY_SECONDARY_CLASS, 'truncate');
const STORY_CLASS =
  'mt-auto flex flex-col gap-[var(--spacing-system-xxs)] border-t border-ods-border pt-[var(--spacing-system-sf)]';
/** A link in a post's text shows at most this many characters of its host and path. */
const LINK_TEXT_MAX = 32;
/** The text lines the card's skeleton draws (a typical post). */
const SKELETON_TEXT_LINES = 3;

/** A web address as a reader names its site: the lib's one domain rule (`normalizeDomain`). */
export function evidenceHost(url: string): string {
  return normalizeDomain(url) || url;
}

/** A web address's path and query ("/a/b?c"), empty when it has none or cannot be read. */
function pathOf(url: string): string {
  try {
    const parsed = new URL(url);
    return `${parsed.pathname === '/' ? '' : parsed.pathname}${parsed.search}`;
  } catch {
    return '';
  }
}

/** A link as a post's text shows it: its host and path, cut to `LINK_TEXT_MAX` characters. */
function shortLink(url: string): string {
  const host = normalizeDomain(url);
  const shown = host ? `${host}${pathOf(url)}` : url;
  return shown.length > LINK_TEXT_MAX ? `${shown.slice(0, LINK_TEXT_MAX - 1)}…` : shown;
}

const URL_PATTERN = /(https?:\/\/[^\s]+)/g;

/** A post's text with every web address a short, clickable link. */
function PostText({ text }: { text: string }) {
  const parts = text.split(URL_PATTERN);
  return (
    <>
      {parts.map((part, i) =>
        i % 2 === 1 ? (
          <Link key={i} href={part} target="_blank" rel="noopener noreferrer" className={INLINE_LINK_CLASS}>
            {shortLink(part)}
          </Link>
        ) : (
          <Fragment key={i}>{part}</Fragment>
        ),
      )}
    </>
  );
}

/** The story a card sits behind: linked through the host's content link rule, like every story card. */
export interface SecurityStoryEvidenceStory {
  title: string;
  slug: string;
  url: string;
}

/** The link to the story under a post: the same rule as the story card (`useContentCardLink`), so it stays on this site. */
function StoryLink({ story }: { story: SecurityStoryEvidenceStory }) {
  const link = useContentCardLink({
    type: SECURITY_STORY_DOCUMENT_TYPE,
    slug: story.slug,
    basePath: SECURITY_STORY_BASE_PATH,
    url: story.url,
  });
  return (
    <Link {...link} className={cn(STORY_CLASS, 'group/story')}>
      <span className="truncate text-ods-text-secondary text-h6 group-hover/story:underline">{story.title}</span>
    </Link>
  );
}

export interface SecurityStoryEvidenceCardProps {
  /** The post or entry. Not needed while `loading`. */
  item?: SecurityStoryEvidence;
  /** The story it is behind, drawn as a link under the text (a list outside the story's own page). */
  story?: SecurityStoryEvidenceStory;
  /** The element id (a story page scrolls a highlight's `[n]` to it). */
  id?: string;
  /** Still read: the card draws its own skeleton. */
  loading?: boolean;
  /** The text's line clamp (a grid of cards keeps them one height). Omitted: the whole text. */
  textLines?: number;
  className?: string;
}

export function SecurityStoryEvidenceCard({
  item,
  story,
  id,
  loading,
  textLines,
  className,
}: SecurityStoryEvidenceCardProps) {
  if (useLoadingScope() || loading || !item) {
    return (
      <div data-loading-item className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, className)} aria-hidden="true">
        <div className={FRAME_CLASS}>
          <div className={HEAD_CLASS}>
            <SquareAvatar variant="round" size="md" loading />
            <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
              <TextLineSkeleton type="h6" className="w-1/2" />
              <TextLineSkeleton type="h6" className="w-1/3" />
            </div>
          </div>
          <TextLineSkeleton type="h6" lines={textLines ?? SKELETON_TEXT_LINES} className="w-full" />
          <div className={STORY_CLASS}>
            <TextLineSkeleton type="h6" className={story ? 'w-4/5' : 'w-1/4'} />
          </div>
        </div>
      </div>
    );
  }
  const who = item.authorName ?? item.publisher ?? evidenceHost(item.url);
  // One quiet line under the name: what kind of voice it is and when (the handle is on X, a tap away).
  const role = item.role ? SECURITY_STORY_POST_ROLE_LABELS[item.role] : null;
  const date = storyDate(item.publishedAt);
  const clamp: CSSProperties | undefined = textLines ? { WebkitLineClamp: textLines } : undefined;
  return (
    <div id={id} tabIndex={id ? -1 : undefined} data-loading-item className={cn(CONTENT_CARD_FRAME_CLASS, className)}>
      <div className={FRAME_CLASS}>
        <Link href={item.url} target="_blank" rel="noopener noreferrer" className={cn(HEAD_CLASS, 'group/head')}>
          <SquareAvatar
            variant="round"
            size="md"
            src={item.avatarUrl ?? undefined}
            fallback={who}
            alt=""
            // A publisher's site icon is a logo: it fits whole on the avatar's ground, never sliced to a blank ring.
            fit={item.kind === 'post' ? undefined : 'contain'}
            padded={item.kind !== 'post'}
          />
          <span className="flex min-w-0 flex-1 flex-col">
            <b className="truncate text-ods-text-primary text-h6">{who}</b>
            {(role || date) && (
              <span className={MUTED_CLASS}>
                {role}
                {role && date && ' · '}
                {date && <span className="group-hover/head:underline">{date}</span>}
              </span>
            )}
          </span>
          <span
            className={cn(SECURITY_STORY_SECONDARY_CLASS, 'flex shrink-0 items-center gap-[var(--spacing-system-xxs)]')}
          >
            {item.kind === 'post' && <XLogoIcon size={16} color="var(--color-text-primary)" aria-label="On X" />}
          </span>
        </Link>
        {item.text && (
          <p
            className={cn(
              TEXT_CLASS,
              textLines && 'overflow-hidden [-webkit-box-orient:vertical] [display:-webkit-box]',
            )}
            style={clamp}
          >
            {item.isSummary && <span className="text-ods-text-secondary">Summary of the post: </span>}
            <PostText text={item.text} />
          </p>
        )}
        {/* The card's foot: the story it is behind, or (on that story's page) its number among the sources. */}
        {story ? (
          <StoryLink story={story} />
        ) : (
          <div className={STORY_CLASS}>
            <span className="text-ods-text-secondary text-h6">Source {item.position}</span>
          </div>
        )}
      </div>
    </div>
  );
}
