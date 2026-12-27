'use client';

import { useId, useRef, useState } from 'react';
import type { AuthoredContentGroup, AuthoredContentItem } from '../../types/entity-author';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { formatAbsoluteDate } from '../../utils/date-utils';
import { SECTION_HEADING_CLASS } from '../layout/page-heading';
import { Pagination } from '../pagination';
import { LoadError } from '../ui/error-state';
import { AUTHORED_GROUP_CLASS, AUTHORED_LIST_CLASS, AUTHORED_TITLE_CLASS } from './authored-content-layout';
import { AuthoredCover } from './authored-cover';
import { AuthoredRow } from './authored-row';
import { AuthoredRowSkeletons } from './authored-row-skeletons';
import { AuthoredTitleLink } from './authored-title-link';

export interface AuthoredGroupProps {
  /** One kind of what the person published, with its first page. */
  group: AuthoredContentGroup;
  /** Reads another page of a kind (the first page is `group`'s own). */
  loadPage: (type: string, page: number) => Promise<AuthoredContentItem[]>;
}

/** One kind of what a person published: a heading with its count, a page of rows, and the pager past one page. */
export function AuthoredGroup({ group, loadPage }: AuthoredGroupProps) {
  const headingId = useId();
  const totalPages = Math.ceil(group.total / GROUP_PAGE_SIZE);
  const [page, setPage] = useState(1);
  /** The rows of `page`: `null` while they are read, `'failed'` when they could not be. */
  const [rows, setRows] = useState<AuthoredContentItem[] | null | 'failed'>(group.items);

  const shown = useRef(1);

  const show = async (next: number) => {
    shown.current = next;
    setPage(next);
    setRows(next === 1 ? group.items : null);
    if (next === 1) return;
    const read = await loadPage(group.type, next).catch(() => 'failed' as const);
    // Only the page still being looked at: an earlier answer that arrives late is dropped.
    if (shown.current === next) setRows(read);
  };

  // Pages after the first are as tall as it: a short last page keeps the pager where it was.
  const blank = totalPages > 1 && Array.isArray(rows) ? GROUP_PAGE_SIZE - rows.length : 0;
  return (
    <section aria-labelledby={headingId} className={AUTHORED_GROUP_CLASS}>
      <h2 id={headingId} className={SECTION_HEADING_CLASS}>
        {group.label} ({group.total})
      </h2>
      {rows === 'failed' ? (
        <LoadError message="This page could not be loaded." onRetry={() => show(page)} />
      ) : (
        <ul className={AUTHORED_LIST_CLASS} aria-busy={rows === null || undefined}>
          {rows === null ? (
            <AuthoredRowSkeletons count={GROUP_PAGE_SIZE} />
          ) : (
            rows.map(item => (
              <AuthoredRow
                key={`${item.type}:${item.id}`}
                data-loading-item
                cover={<AuthoredCover src={item.image_url} />}
                title={<AuthoredTitleLink item={item} />}
                date={
                  item.publishedAt && <time dateTime={item.publishedAt}>{formatAbsoluteDate(item.publishedAt)}</time>
                }
              />
            ))
          )}
          {Array.from({ length: Math.max(0, blank) }, (_, index) => (
            <AuthoredRow
              // biome-ignore lint/suspicious/noArrayIndexKey: blank rows never reorder
              key={`blank-${index}`}
              aria-hidden
              className="invisible"
              cover={<AuthoredCover />}
              title={<span className={AUTHORED_TITLE_CLASS} />}
            />
          ))}
        </ul>
      )}
      {totalPages > 1 && <Pagination currentPage={page} totalPages={totalPages} onPageChange={show} />}
    </section>
  );
}
