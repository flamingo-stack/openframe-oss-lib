'use client';

/**
 * `<SecurityStoryEvidenceCard>`: one post or official entry behind an OpenSec story, the content card every list of
 * them draws (the story page's "What people are saying", a homepage's posts). The author's picture (`avatarUrl`: the X
 * author's avatar, else the publisher's site icon), name, role, handle and date, the X mark for a post; the text with
 * its links clickable and shortened to their host and path; and, given `story`, the story it is behind as a link.
 * The head opens the post where it was published. `loading` (or a loading scope) draws the same box.
 */

import { type CSSProperties, Fragment } from 'react';

import Link from '../../../embed-shims/next-link';
import { SECURITY_STORY_POST_ROLE_LABELS, type SecurityStoryEvidence } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { XLogoIcon } from '../../icons-v2-generated/brand-logos/x-logo-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SquareAvatar } from '../../ui/square-avatar';
import { Tag } from '../../ui/tag';
import { storyDate } from './security-story-display';

const FRAME_CLASS = 'flex h-full flex-col gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]';
const HEAD_CLASS = 'flex items-center gap-[var(--spacing-system-sf)]';
const TEXT_CLASS = 'min-w-0 whitespace-pre-line break-words text-ods-text-primary text-h6';
const MUTED_CLASS = 'truncate text-ods-text-secondary text-h6';
const TEXT_LINK_CLASS = 'text-ods-accent underline underline-offset-2 hover:text-ods-accent-hover';
const STORY_CLASS =
  'mt-auto flex flex-col gap-[var(--spacing-system-xxs)] border-t border-ods-border pt-[var(--spacing-system-sf)]';
/** A link in a post's text shows at most this many characters of its host and path. */
const LINK_TEXT_MAX = 32;
/** The text lines the card's skeleton draws (a typical post). */
const SKELETON_TEXT_LINES = 3;

/** A web address without its scheme and `www.`: how a reader names a site. */
export function evidenceHost(url: string): string {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return url;
  }
}

/** A link as a post's text shows it: its host and path, cut to `LINK_TEXT_MAX` characters. */
function shortLink(url: string): string {
  try {
    const u = new URL(url);
    const shown = `${u.hostname.replace(/^www\./, '')}${u.pathname === '/' ? '' : u.pathname}`;
    return shown.length > LINK_TEXT_MAX ? `${shown.slice(0, LINK_TEXT_MAX - 1)}…` : shown;
  } catch {
    return url;
  }
}

const URL_PATTERN = /(https?:\/\/[^\s]+)/g;

/** A post's text with every web address a short, clickable link. */
function PostText({ text }: { text: string }) {
  const parts = text.split(URL_PATTERN);
  return (
    <>
      {parts.map((part, i) =>
        i % 2 === 1 ? (
          <Link key={i} href={part} target="_blank" rel="noopener noreferrer" className={TEXT_LINK_CLASS}>
            {shortLink(part)}
          </Link>
        ) : (
          <Fragment key={i}>{part}</Fragment>
        ),
      )}
    </>
  );
}

export interface SecurityStoryEvidenceCardProps {
  /** The post or entry. Not needed while `loading`. */
  item?: SecurityStoryEvidence;
  /** The story it is behind, drawn as a link under the text (a list outside the story's own page). */
  story?: { title: string; url: string };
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
          {story && (
            <div className={STORY_CLASS}>
              <TextLineSkeleton type="h6" className="w-16" />
              <TextLineSkeleton type="h6" className="w-4/5" />
            </div>
          )}
        </div>
      </div>
    );
  }
  const who = item.authorName ?? item.publisher ?? evidenceHost(item.url);
  const meta = [item.authorHandle ? `@${item.authorHandle}` : null, storyDate(item.publishedAt)]
    .filter(Boolean)
    .join(' · ');
  const clamp: CSSProperties | undefined = textLines ? { WebkitLineClamp: textLines } : undefined;
  return (
    <div id={id} tabIndex={id ? -1 : undefined} data-loading-item className={cn(CONTENT_CARD_FRAME_CLASS, className)}>
      <div className={FRAME_CLASS}>
        <Link href={item.url} target="_blank" rel="noopener noreferrer" className={cn(HEAD_CLASS, 'hover:underline')}>
          <SquareAvatar variant="round" size="md" src={item.avatarUrl ?? undefined} fallback={who} alt="" />
          <span className="flex min-w-0 flex-1 flex-col">
            <span className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
              <b className="truncate text-ods-text-primary text-h6">{who}</b>
              {item.role && <Tag size="compact" variant="outline" label={SECURITY_STORY_POST_ROLE_LABELS[item.role]} />}
            </span>
            {meta && <span className={MUTED_CLASS}>{meta}</span>}
          </span>
          <span className="flex shrink-0 items-center gap-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6">
            {!story && (
              <span className="rounded bg-ods-bg px-[var(--spacing-system-xs)] text-ods-text-primary">
                {item.position}
              </span>
            )}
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
        {story && (
          <Link href={story.url} className={cn(STORY_CLASS, 'group/story')}>
            <span className="text-ods-text-secondary text-h6">From the story</span>
            <span className="line-clamp-2 text-ods-text-primary text-h6 group-hover/story:underline">
              {story.title}
            </span>
          </Link>
        )}
      </div>
    </div>
  );
}
