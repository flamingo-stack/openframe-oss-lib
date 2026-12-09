'use client';

/**
 * A story's Mingo prompt as the page, the homepage and the Fix dialog show it: its name, what it asks for, and its
 * steps, each led by the lib's step number (`StepNumber`, the marker of every numbered step) at body size.
 */

import type { SecurityStoryScript } from '../../../types/security-story';
import { StepNumber } from '../../ui/numbered-step';
import { Tag } from '../../ui/tag';

export function SecurityStoryScriptSteps({ script }: { script: SecurityStoryScript }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <p className="text-ods-text-secondary text-h6">
        Mingo prompt <b className="text-ods-text-primary">/{script.name}</b> · {script.asksFor}
      </p>
      <ol className="flex flex-col gap-[var(--spacing-system-sf)]">
        {script.steps.map((step, i) => (
          <li key={`${i}-${step.text}`} className="flex items-start gap-[var(--spacing-system-xsf)]">
            <StepNumber number={i + 1} />
            <span className="flex min-w-0 flex-wrap items-center gap-[var(--spacing-system-xsf)] text-ods-text-primary text-h6">
              {step.text}
              {step.waitsForOk && <Tag size="compact" variant="outline" label="Waits for your OK" />}
            </span>
          </li>
        ))}
      </ol>
    </div>
  );
}
