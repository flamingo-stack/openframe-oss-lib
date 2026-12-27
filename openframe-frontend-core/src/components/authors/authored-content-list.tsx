'use client';

import { useId, useRef, useState } from 'react';
import Link from '../../embed-shims/next-link';
import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import type { AuthoredContentGroup, AuthoredContentItem } from '../../types/entity-author';
import { cn } from '../../utils/cn';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { formatAbsoluteDate } from '../../utils/date-utils';
import { useContentCardLink } from '../chat/entity-cards/use-content-card-link';
import { SECTION_HEADING_CLASS } from '../layout/page-heading';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { Pagination } from '../pagination';
import { LoadError } from '../ui/error-state';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';

export interface AuthoredContentListProps {
  /** What the person published, a group per kind, each with its first page. */
  groups: readonly AuthoredContentGroup[];
  /** Reads another page of a kind (the first page is `groups`' own). */
  loadPage: (type: string, page: number) => Promise<AuthoredContentItem[]>;
  /** The groups are still being read: the list draws its loading form. A loading scope does the same. */
  loading?: boolean;
}

/** The list's layout, read by the list and by its loading form. */
const GROUPS_CLASS = 'flex flex-col gap-[var(--spacing-system-xl)]';
const GROUP_CLASS = 'flex flex-col gap-[var(--spacing-system-m)]';
const LIST_CLASS = 'flex flex-col gap-2 content-md:gap-6';
/** A title on the left, its date on the right, a line under both; on a phone the date goes under the title. */
const ROW_CLASS =
  'flex flex-col gap-1 border-b border-ods-border py-4 content-md:flex-row content-md:items-baseline content-md:justify-between content-md:gap-6';
/** A title keeps its room (two lines on a phone, one from `content-md`), so every page of the list is one height. */
const TITLE_CLASS = cn(
  TEXT_LINES_MIN[2],
  'line-clamp-2 min-w-0 text-ods-text-primary transition-colors text-h4 content-md:line-clamp-1 content-md:min-h-[1lh]',
);
const DATE_CLASS = cn(TEXT_LINES_MIN[1], 'shrink-0 text-ods-text-secondary text-h6');

/** What a person published, kind by kind: a plain list of titles and dates, in pages. */
export function AuthoredContentList({ groups, loadPage, loading: loadingProp }: AuthoredContentListProps) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <div className={GROUPS_CLASS}>
      {loading ? (
        <AuthoredGroupSkeleton />
      ) : (
        groups.map(group => <AuthoredGroup key={group.type} group={group} loadPage={loadPage} />)
      )}
    </div>
  );
}

function AuthoredGroup({
  group,
  loadPage,
}: {
  group: AuthoredContentGroup;
  loadPage: AuthoredContentListProps['loadPage'];
}) {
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
    <section aria-labelledby={headingId} className={GROUP_CLASS}>
      <h2 id={headingId} className={SECTION_HEADING_CLASS}>
        {group.label} ({group.total})
      </h2>
      {rows === 'failed' ? (
        <LoadError message="This page could not be loaded." onRetry={() => show(page)} />
      ) : (
        <ul className={LIST_CLASS} aria-busy={rows === null || undefined}>
          {rows === null ? (
            <AuthoredRowSkeletons count={GROUP_PAGE_SIZE} />
          ) : (
            rows.map(item => <AuthoredRow key={`${item.type}:${item.id}`} item={item} />)
          )}
          {Array.from({ length: Math.max(0, blank) }, (_, index) => (
            // biome-ignore lint/suspicious/noArrayIndexKey: blank rows never reorder
            <li key={`blank-${index}`} aria-hidden className={cn(ROW_CLASS, 'invisible')}>
              <span className={TITLE_CLASS} />
              <span className={DATE_CLASS} />
            </li>
          ))}
        </ul>
      )}
      {totalPages > 1 && <Pagination currentPage={page} totalPages={totalPages} onPageChange={show} />}
    </section>
  );
}

function AuthoredRow({ item }: { item: AuthoredContentItem }) {
  const { type, slug, url, title, publishedAt } = item;
  // The record's own address, unless the host has a page for it.
  const link = useContentCardLink({ type, slug, url, basePath: url.slice(0, url.lastIndexOf('/')) });
  return (
    <li className={ROW_CLASS} data-loading-item>
      <Link {...link} className={cn(TITLE_CLASS, 'hover:text-ods-accent')}>
        {title}
      </Link>
      <span className={DATE_CLASS}>
        {publishedAt && <time dateTime={publishedAt}>{formatAbsoluteDate(publishedAt)}</time>}
      </span>
    </li>
  );
}

/** One group while its items are read: a heading bar and a full page of rows. */
function AuthoredGroupSkeleton() {
  return (
    <section className={GROUP_CLASS} aria-hidden>
      <h2 className={SECTION_HEADING_CLASS}>
        <TextLineSkeleton type="inherit" as="span" className="w-72 max-w-full" />
      </h2>
      <ul className={LIST_CLASS}>
        <AuthoredRowSkeletons count={GROUP_PAGE_SIZE} />
      </ul>
    </section>
  );
}

function AuthoredRowSkeletons({ count }: { count: number }) {
  return (
    <LoadingItems count={count}>
      {() => (
        <li className={ROW_CLASS} data-loading-item>
          <span className={cn(TITLE_CLASS, 'w-full content-md:w-1/2')}>
            <TextLineSkeleton type="inherit" as="span" className="w-full" />
          </span>
          <span className={DATE_CLASS}>
            <TextLineSkeleton type="inherit" as="span" className="w-24" />
          </span>
        </li>
      )}
    </LoadingItems>
  );
}
