'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { UrgencyBadge } from '../urgency/urgency-badge';
import { SecurityStoryCheckers } from './security-story-checkers';
import { securityStoryFacts } from './security-story-figures';
import { SecurityStorySoftwareLogo } from './security-story-software-logo';

/** The row keeps a logo's height whether or not the story has one, so a row (and its skeleton) is one height. */
export const META_ROW_CLASS = 'flex min-h-8 flex-wrap items-center gap-[var(--spacing-system-sf)]';
/** The checkers close the row, at its end. */
const CHECKERS_CLASS = 'ml-auto';

/**
 * THE first line of a story, above its title on a card and on its page: the software's directory logo (when the
 * directory lists it), the urgency, the facts line and, on a card (`compact`), at its end the mark of who fact checked it
 * (`SecurityStoryCheckers`; a story's page says it in its byline). Its loading form (`loading`, or a loading scope) is
 * the badge's box, the facts' bar and, on a card, the checkers' stack.
 */
export function SecurityStoryMetaRow({
  story,
  loading: loadingProp,
  compact = false,
}: {
  story: Pick<
    SecurityStorySummary,
    | 'softwareLogo'
    | 'kind'
    | 'softwareNames'
    | 'title'
    | 'urgency'
    | 'firstReportedAt'
    | 'publishedAt'
    | 'checkedAt'
    | 'postCount'
    | 'linkCount'
    | 'checkers'
  >;
  loading?: boolean;
  /** A card's row: the date and the sources only. */
  compact?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <div className={META_ROW_CLASS}>
        <UrgencyBadge urgency="watch" loading />
        <TextLineSkeleton type="h6" as="span" className={compact ? 'w-36' : 'w-56'} />
        {compact && <SecurityStoryCheckers loading className={CHECKERS_CLASS} />}
      </div>
    );
  }
  const facts = securityStoryFacts(story, compact);
  return (
    <div className={META_ROW_CLASS}>
      <SecurityStorySoftwareLogo
        name={story.softwareLogo?.name ?? story.softwareNames[0] ?? story.title}
        url={story.softwareLogo?.url}
        kind={story.kind}
      />
      <UrgencyBadge urgency={story.urgency} />
      {facts.length > 0 && (
        // Each fact keeps its words together, so a wrap never leaves "sources" alone on a line.
        <Span tone="secondary" className={'flex flex-wrap gap-x-[var(--spacing-system-xxs)]'}>
          {facts.map((fact, i) => (
            <span key={i} className="whitespace-nowrap">
              {i > 0 && '· '}
              {fact}
            </span>
          ))}
        </Span>
      )}
      {compact && <SecurityStoryCheckers checkers={story.checkers} className={CHECKERS_CLASS} />}
    </div>
  );
}
