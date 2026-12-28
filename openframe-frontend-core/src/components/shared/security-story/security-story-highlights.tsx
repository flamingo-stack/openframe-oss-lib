'use client';

import { Fragment } from 'react';

import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';

/** Where a highlight's `[n]` refs lead: the story's sources strip. */
export const SECURITY_STORY_SOURCES_ID = 'story-sources';
/** The highlights the page's loading state draws: every story carries three. */
const STORY_HIGHLIGHTS_SKELETON_COUNT = 3;
/** The list's box, read and while it is read. A block list (never flex): Safari draws no bullet on a flex item. */
const LIST_CLASS = 'space-y-[var(--spacing-system-sf)] pl-[var(--spacing-system-mf)]';

/** The highlights, each with numbered refs that lead to the sources strip. */
export function StoryHighlights({ story }: { story: Pick<SecurityStory, 'highlights'> }) {
  if (useLoadingScope()) {
    return (
      <ul className={LIST_CLASS}>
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
    <ul className={cn(LIST_CLASS, 'list-disc text-ods-text-primary text-h4 marker:text-ods-accent')}>
      {story.highlights.map(h => (
        <li key={h.text} data-loading-item>
          {h.text}
          {/* Part of the sentence: the text's own look, and a space before each, so one that wraps starts its line. */}
          {h.refs.map(n => (
            <Fragment key={n}>
              {' '}
              <Link
                href={`#${SECURITY_STORY_SOURCES_ID}`}
                className="underline-offset-4 hover:underline"
                aria-label={`Source ${n}`}
              >
                [{n}]
              </Link>
            </Fragment>
          ))}
        </li>
      ))}
    </ul>
  );
}
