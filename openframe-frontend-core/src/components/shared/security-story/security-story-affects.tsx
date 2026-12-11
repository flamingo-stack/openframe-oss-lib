'use client';

import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_AFFECTS_LABELS } from '../../../utils/security-story-copy';
import { CONTENT_CARD_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** Who it affects, beside who it does not: two cells from the content's md step. */
const AFFECTS_GRID_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-sf)] content-md:grid-cols-2';
const AFFECTS_CELL_CLASS = cn(
  CONTENT_CARD_FRAME_CLASS,
  'flex flex-col gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-mf)]',
);

/**
 * Who this affects and who it does not, in plain words and always shown, with how to find out. A self-check was tried
 * and removed (decided 2026-12-09): readers scan, an answer that appears only after a click misses most of them, and
 * the fix steps are never folded behind one.
 */
/** The loading form's cells: who is affected and who is not, the two every story states. */
const AFFECTS_SKELETON_CELLS = 2;

export function StoryAffects({
  story,
}: {
  story: Pick<SecurityStory, 'whoAffected' | 'notAffected' | 'forYou' | 'questions'>;
}) {
  if (useLoadingScope()) {
    return (
      <div className={AFFECTS_GRID_CLASS}>
        {Array.from({ length: AFFECTS_SKELETON_CELLS }, (_, i) => (
          <div key={i} className={AFFECTS_CELL_CLASS}>
            <TextLineSkeleton type="h5" className="w-24" />
            <TextLineSkeleton type="h4" lines={2} className="w-full" />
          </div>
        ))}
      </div>
    );
  }
  const howToFind = story.questions.find(q => q.howToFind)?.howToFind ?? null;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <div className={AFFECTS_GRID_CLASS}>
        <div className={AFFECTS_CELL_CLASS}>
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AFFECTS_LABELS.affected}</span>
          <p className="text-ods-text-primary text-h4">{story.whoAffected ?? story.forYou}</p>
        </div>
        <div className={AFFECTS_CELL_CLASS}>
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AFFECTS_LABELS.notAffected}</span>
          <p className="text-ods-text-primary text-h4">{story.notAffected || 'The sources do not say.'}</p>
        </div>
      </div>
      {howToFind && <p className={SECURITY_STORY_SECONDARY_CLASS}>How to find out: {howToFind}</p>}
    </div>
  );
}
