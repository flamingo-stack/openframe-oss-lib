'use client';

import {
  SECURITY_STORY_URGENCIES,
  SECURITY_STORY_URGENCY_MEANINGS,
  type SecurityStoryUrgency,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { NAV_FOCUS_CLASS } from '../../navigation/site-nav-link';
import { SecurityStoryUrgencyTag } from './security-story-urgency-tag';

export interface SecurityStoryUrgencyCardsProps {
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
export function SecurityStoryUrgencyCards({
  counts,
  selected = null,
  onSelect,
  className,
}: SecurityStoryUrgencyCardsProps) {
  return (
    <div className={cn('grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3', className)}>
      {SECURITY_STORY_URGENCIES.map(urgency => {
        const chosen = selected === urgency;
        const count = counts ? (counts[urgency] ?? 0) : undefined;
        const body = (
          <>
            <span className="flex w-full items-center justify-between gap-[var(--spacing-system-sf)]">
              <SecurityStoryUrgencyTag urgency={urgency} staticText />
              {count !== undefined && (
                <span className="text-ods-text-secondary text-h6">
                  {count} {count === 1 ? 'story' : 'stories'}
                </span>
              )}
            </span>
            <span className="text-left text-ods-text-primary text-h3">{SECURITY_STORY_URGENCY_MEANINGS[urgency]}</span>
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
          <button
            key={urgency}
            type="button"
            aria-pressed={chosen}
            // An urgency that holds no story has nothing to show (unless it is the one chosen).
            disabled={count === 0 && !chosen}
            onClick={() => onSelect(chosen ? null : urgency)}
            className={cn(
              frame,
              'cursor-pointer hover:border-ods-accent',
              NAV_FOCUS_CLASS,
              'disabled:cursor-default disabled:opacity-60 disabled:hover:border-ods-border',
            )}
          >
            {body}
          </button>
        );
      })}
    </div>
  );
}
