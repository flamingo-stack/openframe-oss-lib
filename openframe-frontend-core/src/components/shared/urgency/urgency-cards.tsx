'use client';

import { SECURITY_STORY_URGENCIES, type SecurityStoryUrgency } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { countOf } from '../../../utils/count-of';
import { SECURITY_STORY_URGENCY_MEANINGS } from '../../../utils/security-story-copy';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { Button } from '../../ui/button';
import { Span } from '../../ui/typography';
import { UrgencyBadge } from './urgency-badge';

export interface UrgencyCardsProps {
  /** How many stories each urgency holds (a list's filter). Omitted: the cards only explain the labels (an About page). */
  counts?: Partial<Record<SecurityStoryUrgency, number>>;
  /** The urgency chosen, when the cards filter a list. */
  selected?: SecurityStoryUrgency | null;
  /** Choose an urgency (the chosen one again clears it). Given, each card is a toggle button. */
  onSelect?: (urgency: SecurityStoryUrgency | null) => void;
  className?: string;
}

/**
 * THE urgency cards: each label's badge above what it means, three across. The same cards explain the labels (About)
 * and filter a story list (Latest stories), there with each one's count and the chosen card in the accent.
 */
export function UrgencyCards({ counts, selected = null, onSelect, className }: UrgencyCardsProps) {
  return (
    <div className={cn('grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3', className)}>
      {SECURITY_STORY_URGENCIES.map(urgency => {
        const chosen = selected === urgency;
        const count = counts ? (counts[urgency] ?? 0) : undefined;
        const body = (
          <>
            <span className="flex w-full items-center justify-between gap-[var(--spacing-system-sf)]">
              <UrgencyBadge urgency={urgency} staticText />
              {count !== undefined && <Span tone="secondary">{countOf(count, 'story', 'stories')}</Span>}
            </span>
            <Span size="h3" className="text-left">
              {SECURITY_STORY_URGENCY_MEANINGS[urgency]}
            </Span>
          </>
        );
        const frame = cn(
          CONTENT_CARD_FRAME_CLASS,
          'flex flex-col items-start gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]',
          chosen && 'border-ods-accent',
        );
        if (!onSelect) {
          return (
            <div key={urgency} className={frame}>
              {body}
            </div>
          );
        }
        return (
          <Button
            key={urgency}
            variant="card"
            aria-pressed={chosen}
            // An urgency that holds no story has nothing to show (unless it is the one chosen).
            disabled={count === 0 && !chosen}
            onClick={() => onSelect(chosen ? null : urgency)}
            className={cn(frame, 'hover:border-ods-accent', 'disabled:opacity-60 disabled:hover:border-ods-border')}
          >
            {body}
          </Button>
        );
      })}
    </div>
  );
}
