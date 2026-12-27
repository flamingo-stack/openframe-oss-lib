'use client';

import type { AuthoredContentGroup } from '../../types/entity-author';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { SECTION_HEADING_CLASS } from '../layout/page-heading';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';
import { AUTHORED_GROUP_CLASS, AUTHORED_LIST_CLASS } from './authored-content-layout';
import { AuthoredGroup, type AuthoredGroupProps } from './authored-group';
import { AuthoredRowSkeletons } from './authored-row-skeletons';

export interface AuthoredContentListProps extends Pick<AuthoredGroupProps, 'loadPage'> {
  /** What the person published, a group per kind, each with its first page. */
  groups: readonly AuthoredContentGroup[];
  /** The groups are still being read: the list draws its loading form. A loading scope does the same. */
  loading?: boolean;
}

/** The list's layout, read by the list and by its loading form. */
const GROUPS_CLASS = 'flex flex-col gap-[var(--spacing-system-xl)]';

/** What a person published, kind by kind: one plain list of covers, titles and dates for every kind, in pages. */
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

/** One group while its items are read: a heading bar and a full page of rows. */
function AuthoredGroupSkeleton() {
  return (
    <section className={AUTHORED_GROUP_CLASS} aria-hidden>
      <h2 className={SECTION_HEADING_CLASS}>
        <TextLineSkeleton type="inherit" as="span" className="w-72 max-w-full" />
      </h2>
      <ul className={AUTHORED_LIST_CLASS}>
        <AuthoredRowSkeletons count={GROUP_PAGE_SIZE} />
      </ul>
    </section>
  );
}
