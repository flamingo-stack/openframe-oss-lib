import { forwardRef, type ReactNode, useId } from 'react';
import { cn } from '../../utils/cn';
import { NAV_FOCUS_CLASS } from './site-nav-link';

export interface MobileNavGroupProps {
  title: string;
  children: ReactNode;
}

/** A named group of the mobile sheet: its caption over its rows. A `ref` lets the sheet open on it. */
export const MobileNavGroup = forwardRef<HTMLDivElement, MobileNavGroupProps>(function MobileNavGroupImpl(
  { title, children },
  ref,
) {
  const titleId = useId();
  return (
    <div
      ref={ref}
      role="group"
      aria-labelledby={titleId}
      tabIndex={-1}
      className={cn(
        'grid scroll-mt-[var(--spacing-system-lf)] grid-cols-1 gap-[var(--spacing-system-mf)] rounded-md',
        NAV_FOCUS_CLASS,
      )}
    >
      <h2 id={titleId} className="text-ods-text-secondary text-h5">
        {title}
      </h2>
      {children}
    </div>
  );
});
