import { forwardRef, type ReactNode, useId } from 'react';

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
      className="flex scroll-mt-[var(--spacing-system-lf)] flex-col gap-[var(--spacing-system-mf)] outline-none"
    >
      <h2 id={titleId} className="text-ods-text-secondary text-h5">
        {title}
      </h2>
      {children}
    </div>
  );
});
