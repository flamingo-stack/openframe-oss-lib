'use client';

import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_AFFECTS_LABELS } from '../../../utils/security-story-copy';
import { P } from '../../ui/typography';
import { SecurityStoryFactCard } from './security-story-fact-card';

/** Who it affects, beside who it does not: two cells from the content's md step, each as tall as its text. A CVE's page draws its cells too. */
export const AFFECTS_GRID_CLASS = 'grid grid-cols-1 items-start gap-[var(--spacing-system-mf)] content-md:grid-cols-2';

/**
 * Who this affects and who it does not, in plain words and always shown, with how to find out. A self-check was tried
 * and removed (decided 2026-12-09): readers scan, an answer that appears only after a click misses most of them, and
 * the fix steps are never folded behind one.
 */
export function StoryAffects({
  story,
}: {
  story: Pick<SecurityStory, 'whoAffected' | 'notAffected' | 'forYou' | 'howToFind'>;
}) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      <div className={AFFECTS_GRID_CLASS}>
        <SecurityStoryFactCard label={SECURITY_STORY_AFFECTS_LABELS.affected}>
          {story.whoAffected ?? story.forYou}
        </SecurityStoryFactCard>
        <SecurityStoryFactCard label={SECURITY_STORY_AFFECTS_LABELS.notAffected}>
          {story.notAffected || 'The sources do not say.'}
        </SecurityStoryFactCard>
      </div>
      {story.howToFind && <P tone="secondary">How to find out: {story.howToFind}</P>}
    </div>
  );
}
