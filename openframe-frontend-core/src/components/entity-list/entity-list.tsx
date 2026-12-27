'use client';

import type { EntityListGroupData } from '../../types/entity-list';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';
import { EntityListGroup, type EntityListGroupProps } from './entity-list-group';
import {
  ENTITY_LIST_GROUP_CLASS,
  ENTITY_LIST_HEADING,
  ENTITY_LIST_ROWS_CLASS,
  type EntityListHeading,
} from './entity-list-layout';
import { EntityListRowSkeletons } from './entity-list-row-skeletons';

/** One group of the loading form: its heading, when its kind is known, and its rows. */
interface LoadingGroup {
  label?: string;
  rows: number;
}

export interface EntityListProps
  extends Pick<EntityListGroupProps, 'loadPage'>, Partial<Pick<EntityListGroupProps, 'heading'>> {
  /** The records, a group per kind, each with its first page. */
  groups: readonly EntityListGroupData[];
  /** The groups are still being read: the list draws its loading form. A loading scope does the same. */
  loading?: boolean;
  /** The groups the loading form draws, when they are known. Default: one full page whose kind is not known. */
  loadingGroups?: readonly LoadingGroup[];
}

/** The list's layout, read by the list and by its loading form. */
const GROUPS_CLASS = 'flex flex-col gap-[var(--spacing-system-xl)]';
const ONE_UNKNOWN_GROUP: readonly LoadingGroup[] = [{ rows: GROUP_PAGE_SIZE }];

/** Records of any kind, kind by kind: one plain list of covers, titles and dates, in pages. */
export function EntityList({
  groups,
  loadPage,
  heading = 'section',
  loading: loadingProp,
  loadingGroups = ONE_UNKNOWN_GROUP,
}: EntityListProps) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <div className={GROUPS_CLASS}>
      {loading
        ? loadingGroups.map((group, index) => (
            <GroupSkeleton key={group.label ?? `group-${index}`} {...group} heading={heading} />
          ))
        : groups.map(group => <EntityListGroup key={group.type} group={group} loadPage={loadPage} heading={heading} />)}
    </div>
  );
}

/** One group while its records are read: its heading (a bar when the kind is not known) and its rows. */
function GroupSkeleton({ label, rows, heading }: LoadingGroup & { heading: EntityListHeading }) {
  const { tag: Heading, className } = ENTITY_LIST_HEADING[heading];
  return (
    <section className={ENTITY_LIST_GROUP_CLASS} aria-hidden data-loading-item>
      <Heading className={className}>
        {label ?? <TextLineSkeleton type="inherit" as="span" className="w-72 max-w-full" />}
      </Heading>
      <ul className={ENTITY_LIST_ROWS_CLASS}>
        <EntityListRowSkeletons count={rows} />
      </ul>
    </section>
  );
}
