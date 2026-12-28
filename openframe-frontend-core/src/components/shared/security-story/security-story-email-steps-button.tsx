import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { EMAIL_STEPS_LABEL } from '../../../utils/security-story-copy';
import { Button } from '../../ui/button';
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
  return (
    <Button variant="outline" href={stepsMailto(story)} className={cn(PHONE_FULL_WIDTH_CLASS, className)}>
      {label}
    </Button>
  );
}
