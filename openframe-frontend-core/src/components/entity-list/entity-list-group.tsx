'use client';

import { useId, useRef, useState } from 'react';
import type { EntityListGroupData, EntityListItem } from '../../types/entity-list';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { formatAbsoluteDate } from '../../utils/date-utils';
import { Pagination } from '../pagination';
import { LoadError } from '../ui/error-state';
import { EntityListCover } from './entity-list-cover';
import {
  ENTITY_LIST_GROUP_CLASS,
  ENTITY_LIST_HEADING,
  ENTITY_LIST_ROWS_CLASS,
  ENTITY_LIST_TITLE_CLASS,
  type EntityListHeading,
} from './entity-list-layout';
import { EntityListRow } from './entity-list-row';
import { EntityListRowSkeletons } from './entity-list-row-skeletons';
import { EntityListTitleLink } from './entity-list-title-link';

export interface EntityListGroupProps {
  /** The records of one kind, with their first page. */
  group: EntityListGroupData;
  /** Reads another page of a kind (the first page is `group`'s own). */
  loadPage: (type: string, page: number) => Promise<EntityListItem[]>;
  /** `section`: a heading of the page, with how many there are. `nested`: under a title of its own, the kind alone. */
  heading: EntityListHeading;
}

/** The records of one kind: a heading, a page of rows, and the pager past one page. */
export function EntityListGroup({ group, loadPage, heading }: EntityListGroupProps) {
  const headingId = useId();
  const { tag: Heading, className: headingClass } = ENTITY_LIST_HEADING[heading];
  const totalPages = Math.ceil(group.total / GROUP_PAGE_SIZE);
  const [page, setPage] = useState(1);
  /** The rows of `page`: `null` while they are read, `'failed'` when they could not be. */
  const [rows, setRows] = useState<EntityListItem[] | null | 'failed'>(group.items);

  const shown = useRef(1);

  const show = async (next: number) => {
    shown.current = next;
    setPage(next);
    setRows(next === 1 ? group.items : null);
    if (next === 1) return;
    const answer = await loadPage(group.type, next).catch(() => 'failed' as const);
    // Only the page still being looked at: an earlier answer that arrives late is dropped.
    if (shown.current === next) setRows(answer);
  };

  const read = Array.isArray(rows) ? rows : [];
  // Every page is as tall as the first: a short last page, and one that could not be read, keep the pager where it was.
  const blank = totalPages > 1 && rows !== null ? GROUP_PAGE_SIZE - read.length : 0;
  return (
    <section aria-labelledby={headingId} className={ENTITY_LIST_GROUP_CLASS} data-loading-item>
      <Heading id={headingId} className={headingClass}>
        {heading === 'section' ? `${group.label} (${group.total})` : group.label}
      </Heading>
      <div className="relative">
        {rows === 'failed' && (
          <div className="absolute inset-0">
            <LoadError message="This page could not be loaded." onRetry={() => show(page)} />
          </div>
        )}
        <ul className={ENTITY_LIST_ROWS_CLASS} aria-busy={rows === null || undefined}>
          {rows === null && <EntityListRowSkeletons count={GROUP_PAGE_SIZE} />}
          {read.map(item => (
            <EntityListRow
              key={`${item.type}:${item.id}`}
              data-loading-item
              cover={<EntityListCover src={item.image_url} />}
              title={<EntityListTitleLink item={item} />}
              date={item.publishedAt && <time dateTime={item.publishedAt}>{formatAbsoluteDate(item.publishedAt)}</time>}
            />
          ))}
          {Array.from({ length: Math.max(0, blank) }, (_, index) => (
            <EntityListRow
              // biome-ignore lint/suspicious/noArrayIndexKey: blank rows never reorder
              key={`blank-${index}`}
              aria-hidden
              className="invisible"
              cover={<EntityListCover />}
              title={<span className={ENTITY_LIST_TITLE_CLASS} />}
            />
          ))}
        </ul>
      </div>
      {totalPages > 1 && <Pagination currentPage={page} totalPages={totalPages} onPageChange={show} />}
    </section>
  );
}
