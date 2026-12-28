'use client';

import type { EntityListGroupData } from '../../types/entity-list';
import { GROUP_PAGE_SIZE } from '../../utils/content-ref-groups';
import { useLoadingScope } from '../ui/loading-scope';
import { EntityListGroup, type EntityListGroupProps } from './entity-list-group';

export interface EntityListProps
  extends Pick<EntityListGroupProps, 'loadPage' | 'loading'>, Partial<Pick<EntityListGroupProps, 'heading'>> {
  /** The records, a group per kind, each with its first page. While `loading`: the kinds expected, when they are known. */
  groups: readonly EntityListGroupData[];
}

/** What is held while nothing is known of the list: one full page of a kind with no name yet. */
const UNKNOWN_GROUP: EntityListGroupData = { type: '', label: '', total: GROUP_PAGE_SIZE, items: [] };

/** Records of any kind, kind by kind: one plain list of covers, titles and dates, in pages. */
export function EntityList({ groups, loadPage, heading = 'section', loading: loadingProp }: EntityListProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const shown = loading && groups.length === 0 ? [UNKNOWN_GROUP] : groups;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-xl)]">
      {shown.map(group => (
        <EntityListGroup key={group.type} group={group} loadPage={loadPage} heading={heading} loading={loading} />
      ))}
    </div>
  );
}
