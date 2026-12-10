'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SECURITY_STORY_SECONDARY_CLASS, securityStoryFacts } from './security-story-figures';
import { SecurityStorySoftwareLogo } from './security-story-software-logo';
import { SecurityStoryUrgencyTag } from './security-story-urgency-tag';

/** The row keeps a logo's height whether or not the story has one, so a row (and its skeleton) is one height. */
const META_ROW_CLASS = 'flex min-h-8 flex-wrap items-center gap-[var(--spacing-system-sf)]';

/**
 * THE first line of a story, above its title on a card and on its page: the software's directory logo (when the
 * directory lists it), the urgency and the facts line. Its loading form (`loading`, or a loading scope) is the badge's
 * box and the facts' bar.
 */
export function SecurityStoryMetaRow({
  story,
  loading: loadingProp,
  compact = false,
}: {
  story: Pick<
    SecurityStorySummary,
    | 'softwareLogo'
    | 'icon'
    | 'softwareNames'
    | 'title'
    | 'urgency'
    | 'firstReportedAt'
    | 'checkedAt'
    | 'postCount'
    | 'linkCount'
  >;
  loading?: boolean;
  /** A card's row: the date and the sources only. */
  compact?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <div className={META_ROW_CLASS}>
        <SecurityStoryUrgencyTag urgency="watch" loading />
        <TextLineSkeleton type="h6" as="span" className={compact ? 'w-36' : 'w-56'} />
      </div>
    );
  }
  const facts = securityStoryFacts(story, compact);
  return (
    <div className={META_ROW_CLASS}>
      {(story.softwareLogo || story.icon) && (
        <SecurityStorySoftwareLogo
          name={story.softwareLogo?.name ?? story.softwareNames[0] ?? story.title}
          url={story.softwareLogo?.url}
          icon={story.icon}
        />
      )}
      <SecurityStoryUrgencyTag urgency={story.urgency} />
      {facts.length > 0 && (
        // Each fact keeps its words together, so a wrap never leaves "sources" alone on a line.
        <span className={cn(SECURITY_STORY_SECONDARY_CLASS, 'flex flex-wrap gap-x-[var(--spacing-system-xxs)]')}>
          {facts.map((fact, i) => (
            <span key={i} className="whitespace-nowrap">
              {i > 0 && '· '}
              {fact}
            </span>
          ))}
        </span>
      )}
    </div>
  );
}
