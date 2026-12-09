'use client';

/**
 * `<SecurityStoryCard>`: one OpenSec story in a list (the Latest list, a home section, a search answer). Urgency
 * (always with its word), trend and first-reported date, the title, its highlights, who it is for, and who is talking
 * about it. The whole card is a link to the story, resolved through the lib's ONE content-link seam
 * (`resolveContentHref` → `runtime.composeContentUrl`), as the product release card is.
 *
 * `loading` (or a page's loading scope) draws the card's own skeleton: the same frame, rows and line boxes.
 */

import type { MouseEvent } from 'react';

import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import Link from '../../../embed-shims/next-link';
import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { resolveContentHref } from '../../../utils/content-href';
import { useEntityCardLink } from '../../chat/entity-cards/use-entity-card-link';
import { isModifierClick } from '../../chat/utils/chat-nav-resolution';
import { executeNavigationImperative } from '../../chat/utils/execute-navigation';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';
import {
  SecurityStoryTrendTag,
  SecurityStoryUrgencyTag,
  SecurityStoryVoices,
  storyDate,
} from './security-story-display';

/** The document type a story is, in every registry (cards, routes, chat). */
export const SECURITY_STORY_DOCUMENT_TYPE = 'security_advisory';

/** The card's layout: ONE copy read by the card and its skeleton, so both are one size at every width. */
const CARD_FRAME_CLASS =
  'grid grid-cols-1 gap-[var(--spacing-system-sf)] p-[var(--spacing-system-lf)] content-md:grid-cols-[210px_minmax(0,1fr)] content-md:gap-[var(--spacing-system-lf)]';
const CARD_LINK_CLASS =
  'block transition-colors hover:bg-ods-bg-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ods-accent';
const META_CLASS = 'flex flex-wrap content-start items-center gap-[var(--spacing-system-xsf)]';
const DATE_CLASS = 'whitespace-nowrap text-ods-text-muted text-h6';
const BODY_CLASS = 'flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]';
/** The title's box keeps two lines of its own type, so a one-line title does not move the rows under it. */
const TITLE_CLASS = 'line-clamp-2 min-h-[2lh] text-ods-text-primary text-h3';
const HIGHLIGHTS_CLASS =
  'flex list-disc flex-col gap-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)] text-ods-text-primary text-h4 marker:text-ods-accent';
const HIGHLIGHT_CLASS = 'line-clamp-2 align-top';
const FOR_YOU_CLASS =
  'border-l-2 border-ods-accent bg-ods-bg py-[var(--spacing-system-xxs)] pl-[var(--spacing-system-s)] text-ods-text-secondary text-h6';
/** The highlights a card draws (every story carries three). */
const CARD_HIGHLIGHTS = 3;
/** The highlights the card's skeleton draws: every story carries three. */
const CARD_HIGHLIGHTS_SKELETON_COUNT = CARD_HIGHLIGHTS;

export interface SecurityStoryCardProps {
  /** The story. Not needed while `loading`. */
  story?: SecurityStorySummary;
  /** The story is still read: the card draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  className?: string;
}

export function SecurityStoryCard({ story, loading, basePath = '/stories', className }: SecurityStoryCardProps) {
  if (useLoadingScope() || loading || !story) return <SecurityStoryCardSkeleton className={className} />;
  return <LoadedSecurityStoryCard story={story} basePath={basePath} className={className} />;
}

function LoadedSecurityStoryCard({
  story,
  basePath,
  className,
}: {
  story: SecurityStorySummary;
  basePath: string;
  className?: string;
}) {
  const runtime = useChatRuntime();
  const cta = resolveContentHref(runtime?.composeContentUrl, {
    type: SECURITY_STORY_DOCUMENT_TYPE,
    slug: story.slug,
    basePath,
    url: story.url,
  });
  const { target, rel } = useEntityCardLink({ href: cta.href, targetPlatform: cta.targetPlatform });
  const onClick = (e: MouseEvent<HTMLAnchorElement>) => {
    if (e.defaultPrevented || isModifierClick(e) || target === '_blank') return;
    e.preventDefault();
    executeNavigationImperative({ runtime, href: cta.href, targetPlatform: cta.targetPlatform });
  };
  const reported = storyDate(story.firstReportedAt);
  return (
    <Link href={cta.href} target={target} rel={rel} onClick={onClick} className={cn(CARD_LINK_CLASS, className)}>
      <article className={CARD_FRAME_CLASS}>
        <div className={META_CLASS}>
          <SecurityStoryUrgencyTag urgency={story.urgency} />
          {story.trend && <SecurityStoryTrendTag trend={story.trend} />}
          {reported && <span className={DATE_CLASS}>First reported {reported}</span>}
        </div>
        <div className={BODY_CLASS}>
          <h3 className={TITLE_CLASS}>{story.title}</h3>
          {story.highlights.length > 0 && (
            <ul className={HIGHLIGHTS_CLASS}>
              {story.highlights.slice(0, CARD_HIGHLIGHTS).map(h => (
                <li key={h.text} data-loading-item>
                  {/* The clamp sits on the text, not the item: a clamped item is no list item and loses its bullet. */}
                  <span className={HIGHLIGHT_CLASS}>{h.text}</span>
                </li>
              ))}
            </ul>
          )}
          {story.forYou && (
            <p className={FOR_YOU_CLASS}>
              <b className="text-ods-text-primary">For you:</b> {story.forYou}
            </p>
          )}
          <SecurityStoryVoices story={story} />
        </div>
      </article>
    </Link>
  );
}

/** The card while its story is read: the frame, the chips, two title lines, three highlights, the lines under them. */
function SecurityStoryCardSkeleton({ className }: { className?: string }) {
  return (
    <div className={cn(CARD_LINK_CLASS, className)} aria-hidden="true">
      <div className={CARD_FRAME_CLASS}>
        <div className={META_CLASS}>
          <UnifiedSkeleton className="h-7 w-24 rounded" />
          <UnifiedSkeleton className="h-7 w-16 rounded" />
          <TextLineSkeleton type="h6" as="span" className={cn(DATE_CLASS, 'w-40')} />
        </div>
        <div className={BODY_CLASS}>
          <TextLineSkeleton type="h3" lines={2} className="w-full" />
          <ul className={HIGHLIGHTS_CLASS}>
            {Array.from({ length: CARD_HIGHLIGHTS_SKELETON_COUNT }, (_, i) => (
              <li key={i} data-loading-item>
                <TextLineSkeleton type="inherit" as="span" className="w-full" />
              </li>
            ))}
          </ul>
          <p className={FOR_YOU_CLASS}>
            <TextLineSkeleton type="inherit" as="span" className="w-4/5" />
          </p>
          <div className="flex items-center gap-[var(--spacing-system-xsf)] text-h6">
            <AvatarStack size="xs" max={3} people={[]} loading />
            <TextLineSkeleton type="h6" as="span" className="w-48" />
          </div>
        </div>
      </div>
    </div>
  );
}
