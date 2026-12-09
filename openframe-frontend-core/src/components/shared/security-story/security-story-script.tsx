'use client';

/**
 * A story's Mingo prompt as the page, a home and the Fix dialog show it: what it asks for (its name with `showName`, for
 * the technical details only), and its steps, each led by the lib's step number (`StepNumber`, the marker of every
 * numbered step). A step that waits for the reader's OK says so in a plain note with a lock, never a box that reads
 * as a button.
 */

import { Lock } from 'lucide-react';

import type { SecurityStoryScript } from '../../../types/security-story';
import { StepNumber } from '../../ui/numbered-step';

export function SecurityStoryScriptSteps({
  script,
  showName = false,
}: {
  script: SecurityStoryScript;
  showName?: boolean;
}) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <p className="text-ods-text-secondary text-h6">
        {showName && (
          <>
            Mingo prompt <b className="text-ods-text-primary">/{script.name}</b> ·{' '}
          </>
        )}
        {script.asksFor}
      </p>
      <ol className="flex flex-col gap-[var(--spacing-system-sf)]">
        {script.steps.map((step, i) => (
          <li key={`${i}-${step.text}`} className="flex items-start gap-[var(--spacing-system-xsf)]">
            <StepNumber number={i + 1} />
            <span className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
              <span className="text-ods-text-primary text-h6">{step.text}</span>
              {step.waitsForOk && (
                <span className="flex items-center gap-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6">
                  <Lock className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  Waits for your OK
                </span>
              )}
            </span>
          </li>
        ))}
      </ol>
    </div>
  );
}
