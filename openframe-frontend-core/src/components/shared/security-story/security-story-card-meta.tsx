'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { typographyClass } from '../../ui/typography';
import { UrgencyBadge } from '../urgency/urgency-badge';
import { storyCardDate, storyDate } from './security-story-figures';
import { SecurityStoryKindTile } from './security-story-kind-tile';

/**
 * ONE line, always: a part that does not fit beside the others wraps under the row's edge and is not shown (the date
 * goes first), so a long urgency on a narrow card never makes the card taller.
 */
const ROW_CLASS = 'flex h-8 flex-wrap content-start items-center gap-x-[var(--spacing-system-xsf)] overflow-hidden';
/** Each part as tall as the row, so a wrapped one is wholly under its edge. */
const PART_CLASS = 'flex h-8 items-center';

/**
 * The first line of a story card (a list's and the home stage's): the kind's icon in its tile, the urgency and the day
 * it was first reported. The year is said only when it is not this one.
 */
export function SecurityStoryCardMeta({
  story,
  loading = false,
}: {
  story?: Pick<SecurityStorySummary, 'kind' | 'urgency' | 'firstReportedAt'> | null;
  loading?: boolean;
}) {
  if (loading || !story)
    return (
      <div className={ROW_CLASS}>
        <span className={PART_CLASS}>
          <SecurityStoryKindTile kind="weakness" loading />
        </span>
        <span className={PART_CLASS}>
          <UrgencyBadge urgency="act_today" loading />
        </span>
        <TextLineSkeleton type="h6" as="span" className="h-8 w-12 justify-center" />
      </div>
    );
  return (
    <div className={ROW_CLASS}>
      <span className={PART_CLASS}>
        <SecurityStoryKindTile kind={story.kind} />
      </span>
      <span className={PART_CLASS}>
        <UrgencyBadge urgency={story.urgency} />
      </span>
      {story.firstReportedAt && (
        // The server and the reader may stand in different years for a moment on New Year's Eve: the server's words stay.
        <time
          dateTime={story.firstReportedAt}
          title={storyDate(story.firstReportedAt) ?? undefined}
          suppressHydrationWarning
          className={cn(PART_CLASS, 'whitespace-nowrap', typographyClass('h6', 'secondary'))}
        >
          {storyCardDate(story.firstReportedAt)}
        </time>
      )}
    </div>
  );
}
