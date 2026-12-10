import type { ReactNode } from 'react';

import { SectionHeading } from '../../layout/page-heading';

/** One section of the story's reading column: the lib's section heading over its body. */
export function StoryPart({
  id,
  title,
  children,
  optional,
}: {
  id?: string;
  title: string;
  children: ReactNode;
  optional?: boolean;
}) {
  return (
    <section
      id={id}
      data-loading-optional={optional || undefined}
      className="flex flex-col gap-[var(--spacing-system-mf)]"
    >
      {/* The heading's own rule: a title that ends in its own mark keeps it, every other ends in the accent full stop. */}
      <SectionHeading title={title} />
      {children}
    </section>
  );
}
