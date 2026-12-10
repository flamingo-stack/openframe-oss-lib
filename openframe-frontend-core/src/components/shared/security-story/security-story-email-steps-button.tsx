import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import { EMAIL_STEPS_LABEL, type SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { Button } from '../../ui/button';
import { stepsMailto } from './security-story-links';

/** The email of a story's steps: a secondary, equal to the Fix button beside it (most readers hand the steps on). */
export function SecurityStoryEmailStepsButton({ story, className }: { story: SecurityStory; className?: string }) {
  return (
    <Button variant="outline" href={stepsMailto(story)} className={cn(PHONE_FULL_WIDTH_CLASS, className)}>
      {EMAIL_STEPS_LABEL}
    </Button>
  );
}
