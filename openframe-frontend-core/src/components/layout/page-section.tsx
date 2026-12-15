import type { ReactNode } from 'react';

import { SectionHeading } from './page-heading';

/**
 * THE section of a reading page (a story, an article, a record's detail): the lib's `SectionHeading` over its content, an
 * anchor `id` to link to, and `optional` for a section only some records have (the loading gate measures without it).
 */
export function PageSection({
  id,
  title,
  children,
  optional,
}: {
  id?: string;
  title: ReactNode;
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
