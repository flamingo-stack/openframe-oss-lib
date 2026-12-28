'use client';

import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { EMAIL_STEPS_LABEL } from '../../../utils/security-story-copy';
import { InteractiveSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { stepsMailto } from './security-story-links';

/** The email of a story's steps: a secondary, equal to the Fix button beside it (most readers hand the steps on). */
export function SecurityStoryEmailStepsButton({
  story,
  label = EMAIL_STEPS_LABEL,
  className,
}: {
  story: SecurityStory;
  /** The host's words for it (`securityStoryReaderCopy`). */
  label?: string;
  className?: string;
}) {
  const box = cn(PHONE_FULL_WIDTH_CLASS, className);
  if (useLoadingScope()) return <InteractiveSkeleton.Button className={box} />;
  return (
    <Button variant="outline" href={stepsMailto(story)} className={box}>
      {label}
    </Button>
  );
}
