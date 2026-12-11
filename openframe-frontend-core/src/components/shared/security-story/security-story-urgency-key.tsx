import { SECURITY_STORY_URGENCIES } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_URGENCY_MEANINGS } from '../../../utils/security-story-copy';
import { SecurityStoryUrgencyTag } from './security-story-urgency-tag';

export interface SecurityStoryUrgencyKeyProps {
  className?: string;
}

/** THE urgency key: each badge above what it means, wherever a page explains the labels (the list filter's hint). */
export function SecurityStoryUrgencyKey({ className }: SecurityStoryUrgencyKeyProps) {
  return (
    <dl className={cn('flex flex-col gap-[var(--spacing-system-sf)]', className)}>
      {SECURITY_STORY_URGENCIES.map(u => (
        <div key={u} className="flex flex-col gap-[var(--spacing-system-xxs)]">
          <dt className="flex items-center">
            <SecurityStoryUrgencyTag urgency={u} staticText />
          </dt>
          <dd className="text-ods-text-secondary text-h6">{SECURITY_STORY_URGENCY_MEANINGS[u]}</dd>
        </div>
      ))}
    </dl>
  );
}
