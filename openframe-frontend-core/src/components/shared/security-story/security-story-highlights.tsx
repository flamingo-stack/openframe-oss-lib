'use client';

import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { QUIET_LINK_CLASS } from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';

/** Where a highlight's `[n]` refs lead: the story's sources strip. */
export const SECURITY_STORY_SOURCES_ID = 'story-sources';
/** The highlights the page's loading state draws: every story carries three. */
const STORY_HIGHLIGHTS_SKELETON_COUNT = 3;

/** The highlights, each with numbered refs that lead to the sources strip. */
export function StoryHighlights({ story }: { story: Pick<SecurityStory, 'highlights'> }) {
  if (useLoadingScope()) {
    return (
      <ul className="space-y-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)]">
        {Array.from({ length: STORY_HIGHLIGHTS_SKELETON_COUNT }, (_, i) => (
          <li key={i} data-loading-item>
            <TextLineSkeleton type="h4" className="w-full" />
          </li>
        ))}
      </ul>
    );
  }
  if (story.highlights.length === 0) return null;
  return (
    // A block list (never flex): Safari draws no bullet on a flex item.
    <ul className="list-disc space-y-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)] text-ods-text-primary text-h4 marker:text-ods-text-muted">
      {story.highlights.map(h => (
        <li key={h.text} data-loading-item>
          {h.text}
          {h.refs.map(n => (
            <Link
              key={n}
              href={`#${SECURITY_STORY_SOURCES_ID}`}
              className={cn('ml-[var(--spacing-system-xxs)]', QUIET_LINK_CLASS)}
              aria-label={`Source ${n}`}
            >
              [{n}]
            </Link>
          ))}
        </li>
      ))}
    </ul>
  );
}
