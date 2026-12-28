'use client';

import Link from '../../../embed-shims/next-link';
import { SECURITY_STORY_DOCUMENT_TYPE } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { Arrow01RightIcon } from '../../icons-v2-generated/arrows/arrow-01-right-icon';
import { Span } from '../../ui/typography';

/** The story a card sits behind: linked through the host's content link rule, like every story card. */
export interface SecurityStoryEvidenceStory {
  title: string;
  slug: string;
  url: string;
}

/** The evidence card's foot: a rule above one line of small text (the story it is behind, or its source number). */
export const EVIDENCE_CARD_FOOT_CLASS =
  'mt-auto flex flex-col gap-[var(--spacing-system-xxs)] border-t border-ods-border pt-[var(--spacing-system-sf)]';

/**
 * The link to the story under a post, its title on one line and an arrow after it: the same rule as the story card
 * (`useContentCardLink`), so it stays on this site.
 */
export function SecurityStoryEvidenceStoryLink({ story }: { story: SecurityStoryEvidenceStory }) {
  const link = useContentCardLink({
    type: SECURITY_STORY_DOCUMENT_TYPE,
    slug: story.slug,
    basePath: SECURITY_STORY_BASE_PATH,
    url: story.url,
  });
  return (
    <Link {...link} className={cn(EVIDENCE_CARD_FOOT_CLASS, 'group/story')}>
      {/* The arrow keeps its place at the end of the words; a long title is cut before it, whole in the tooltip. */}
      <Span tone="accent" className="flex min-w-0 items-center gap-[var(--spacing-system-xxs)]">
        <span className="truncate group-hover/story:underline" title={story.title}>
          {story.title}
        </span>
        <Arrow01RightIcon size={16} aria-hidden="true" className="shrink-0" />
      </Span>
    </Link>
  );
}
