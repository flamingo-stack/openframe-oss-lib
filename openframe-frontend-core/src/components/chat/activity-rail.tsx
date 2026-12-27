import type { ReactNode } from 'react';

/** What a row or a step holds: under its mark, on a hairline. */
export function ActivityRail({ children }: { children: ReactNode }) {
  return (
    <div className="ml-[var(--spacing-system-xsf)] grid min-w-0 grid-cols-1 gap-[var(--spacing-system-xxs)] border-l border-ods-border pb-[var(--spacing-system-xxs)] pl-[var(--spacing-system-sf)]">
      {children}
    </div>
  );
}
