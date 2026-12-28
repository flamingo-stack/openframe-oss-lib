'use client';

import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import type { EntityListItem } from '../../types/entity-list';
import { cn } from '../../utils/cn';
import { formatAbsoluteDate } from '../../utils/date-utils';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';
import { EntityListCover } from './entity-list-cover';
import { EntityListTitle } from './entity-list-title';

/** The cover, the title, its date on the right, a line under them; on a phone the date goes under the title. */
const ROW_CLASS =
  'relative flex items-center gap-[var(--spacing-system-m)] border-b border-ods-border py-[var(--spacing-system-mf)]';
const TEXT_CLASS =
  'flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)] content-md:flex-row content-md:items-baseline content-md:justify-between content-md:gap-[var(--spacing-system-lf)]';
const DATE_CLASS = cn(TEXT_LINES_MIN[1], 'shrink-0 text-ods-text-secondary text-h6');

export interface EntityListRowProps {
  /** The record. Omitted: a blank row, which only keeps its room on a short page. */
  item?: EntityListItem;
  /** The record is still being read: the row draws its loading form. A loading scope does the same. */
  loading?: boolean;
}

/** One record of the list. Loading, loaded or blank, it is the same box. */
export function EntityListRow({ item, loading: loadingProp }: EntityListRowProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const blank = !item && !loading;
  const publishedAt = item?.publishedAt;
  return (
    <li
      className={cn(ROW_CLASS, blank && 'invisible')}
      aria-hidden={blank || undefined}
      data-loading-item={blank ? undefined : true}
    >
      <EntityListCover src={item?.image_url} loading={loading} />
      <span className={TEXT_CLASS}>
        <EntityListTitle item={item} loading={loading} />
        <span className={DATE_CLASS}>
          {loading ? (
            <TextLineSkeleton type="inherit" as="span" className="w-24" />
          ) : (
            publishedAt && <time dateTime={publishedAt}>{formatAbsoluteDate(publishedAt)}</time>
          )}
        </span>
      </span>
    </li>
  );
}
