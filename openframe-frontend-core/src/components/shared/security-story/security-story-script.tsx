'use client';

/** A story's Mingo prompt as the page and the Fix dialog show it: its name, what it asks for, and its steps. */

import type { SecurityStoryScript } from '../../../types/security-story';
import { Tag } from '../../ui/tag';

export function SecurityStoryScriptSteps({ script }: { script: SecurityStoryScript }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
      <p className="text-ods-text-muted text-h6">
        Mingo prompt <b className="text-ods-text-primary">/{script.name}</b> · {script.asksFor}
      </p>
      <ol className="flex list-decimal flex-col gap-[var(--spacing-system-xxs)] pl-[var(--spacing-system-l)] text-ods-text-primary text-h4">
        {script.steps.map((step, i) => (
          <li key={`${i}-${step.text}`}>
            <span className="inline-flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
              {step.text}
              {step.waitsForOk && <Tag size="compact" variant="outline" label="Waits for your OK" />}
            </span>
          </li>
        ))}
      </ol>
    </div>
  );
}
