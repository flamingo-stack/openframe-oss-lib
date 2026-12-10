'use client';

import type { SecurityStory } from '../../../types/security-story';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StepNumber } from '../../ui/numbered-step';
import { SECURITY_STORY_BODY_CLASS, SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** A story's typical steps, drawn while it is read. */
const STORY_STEPS_SKELETON_COUNT = 4;

/** "What to do": numbered steps, each with who does it. Loading and loaded are the same rows. */
export function StorySteps({ steps }: { steps: SecurityStory['steps'] }) {
  const loading = useLoadingScope();
  const rows: (SecurityStory['steps'][number] | undefined)[] = loading
    ? Array.from({ length: STORY_STEPS_SKELETON_COUNT }, () => undefined)
    : steps;
  return (
    <ol className="flex flex-col">
      {rows.map((step, i) => (
        <li
          key={step ? `${i}-${step.action}` : i}
          data-loading-item
          className="flex items-start gap-[var(--spacing-system-sf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0"
        >
          <StepNumber number={i + 1} />
          <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
            {step ? (
              <>
                <span className={SECURITY_STORY_BODY_CLASS}>{step.action}</span>
                <span className={SECURITY_STORY_SECONDARY_CLASS}>{step.who}</span>
              </>
            ) : (
              <>
                <TextLinesByBreakpointSkeleton type="h4" lines={{ phone: 2, md: 1, lg: 1 }} />
                <TextLineSkeleton type="h6" className="w-1/2" />
              </>
            )}
          </div>
        </li>
      ))}
    </ol>
  );
}
