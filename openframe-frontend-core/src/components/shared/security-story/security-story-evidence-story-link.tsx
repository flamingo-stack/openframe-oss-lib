'use client';

import Link from '../../../embed-shims/next-link';
import { SECURITY_STORY_DOCUMENT_TYPE } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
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
 * The link to the story under a post: the same rule as the story card (`useContentCardLink`), so it stays on this site.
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
      <Span tone="secondary" className="truncate group-hover/story:underline">
        {story.title}
      </Span>
    </Link>
  );
}
