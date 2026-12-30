'use client';

import { useId, useRef, useState } from 'react';
import type { EntityListGroupData, EntityListItem } from '../../types/entity-list';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { SECTION_HEADING_CLASS } from '../layout/page-heading';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { Pagination } from '../pagination';
import { LoadError } from '../ui/error-state';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';
import { EntityListRow } from './entity-list-row';

/** A group's heading: a section of the page, or a part of a section that has a title of its own. */
const HEADING = {
  section: { tag: 'h2', className: SECTION_HEADING_CLASS },
  nested: { tag: 'h3', className: 'text-h5 text-ods-text-secondary' },
} as const;

export interface EntityListGroupProps {
  /** The records of one kind, with their first page. While `loading`: how many rows to hold (`total`), and the `label` when the kind is known. */
  group: EntityListGroupData;
  /** Reads another page of a kind (the first page is `group`'s own). */
  loadPage: (type: string, page: number) => Promise<EntityListItem[]>;
  /** `section`: a heading of the page, with how many there are. `nested`: under a title of its own, the kind alone. */
  heading: keyof typeof HEADING;
  /** The group is still being read: it draws its loading form. A loading scope does the same. */
  loading?: boolean;
}

/** The records of one kind: a heading, a page of rows, and the pager past one page. */
export function EntityListGroup({ group, loadPage, heading, loading: loadingProp }: EntityListGroupProps) {
  const { type, label, total, items } = group;
  const loading = useLoadingScope() || !!loadingProp;
  const headingId = useId();
  const { tag: Heading, className: headingClass } = HEADING[heading];
  const title = heading === 'section' ? `${label} (${total})` : label;
  const totalPages = Math.ceil(total / GROUP_PAGE_SIZE);
  const [page, setPage] = useState(1);
  /** The rows of a page past the first: `null` while they are read, `'failed'` when they could not be. */
  const [answer, setAnswer] = useState<EntityListItem[] | null | 'failed'>(null);
  const shown = useRef(1);

  const show = async (next: number) => {
    shown.current = next;
    setPage(next);
    setAnswer(null);
    if (next === 1) return;
    const read = await loadPage(type, next).catch(() => 'failed' as const);
    // Only the page still being looked at: an earlier answer that arrives late is dropped.
    if (shown.current === next) setAnswer(read);
  };

  const rows = page === 1 ? items : answer;
  const reading = loading || rows === null;
  const read = !reading && Array.isArray(rows) ? rows : [];
  // Every page is as tall as the first: a short last page, and one that could not be read, keep the pager where it was.
  const blank = totalPages > 1 && !reading ? GROUP_PAGE_SIZE - read.length : 0;
  return (
    <section
      aria-labelledby={headingId}
      aria-hidden={loading || undefined}
      inert={loading || undefined}
      className="flex flex-col gap-[var(--spacing-system-m)]"
      data-loading-item
    >
      <Heading id={headingId} className={headingClass}>
        {/* A kind that is not known yet has no name: a bar of its line. */}
        {loading ? label || <TextLineSkeleton type="inherit" as="span" className="w-72 max-w-full" /> : title}
      </Heading>
      <div className="relative">
        {rows === 'failed' && (
          <div className="absolute inset-0">
            <LoadError message="This page could not be loaded." onRetry={() => show(page)} />
          </div>
        )}
        <ul className="flex flex-col" aria-busy={reading || undefined}>
          {reading && (
            <LoadingItems count={loading ? Math.min(GROUP_PAGE_SIZE, total) : GROUP_PAGE_SIZE}>
              {() => <EntityListRow loading />}
            </LoadingItems>
          )}
          {read.map(item => (
            <EntityListRow key={`${item.type}:${item.id}`} item={item} />
          ))}
          {Array.from({ length: Math.max(0, blank) }, (_, index) => (
            // biome-ignore lint/suspicious/noArrayIndexKey: blank rows never reorder
            <EntityListRow key={`blank-${index}`} />
          ))}
        </ul>
      </div>
      {totalPages > 1 && (
        <Pagination loading={reading} currentPage={page} totalPages={totalPages} onPageChange={show} />
      )}
    </section>
  );
}
