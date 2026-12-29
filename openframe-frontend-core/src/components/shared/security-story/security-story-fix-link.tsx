'use client';

import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStory } from '../../../types/security-story';
import { seeHowAgentFixesLabel } from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH, securityStoryAgentFixHref } from '../../../utils/security-story-url';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { MingoLink } from '../../mingo-link';
import { useLoadingScope } from '../../ui/loading-scope';

/**
 * "See how Mingo fixes it", wherever a story offers it: it works out its own address (`securityStoryAgentFixHref`, from
 * where the host serves the story). A story with nothing to fix offers none.
 */
export function SecurityStoryFixLink({
  story,
  loading: loadingProp,
  basePath = SECURITY_STORY_BASE_PATH,
  fixPage,
  className,
}: {
  /** Not needed while `loading`. */
  story?: SecurityStory;
  loading?: boolean;
  basePath?: string;
  /** The host serves a "How Mingo fixes it" page under each story, which the link then opens. */
  fixPage?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  const link = useContentCardLink({
    type: SECURITY_STORY_DOCUMENT_TYPE,
    slug: story?.slug ?? '',
    basePath,
    url: story?.url,
  });
  const href = story ? securityStoryAgentFixHref(story, link.href, { fixPage }) : null;
  if (!loading && !href) return null;
  return (
    <MingoLink loading={loading} href={href ?? undefined} className={className}>
      {seeHowAgentFixesLabel}
    </MingoLink>
  );
}
