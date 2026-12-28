/** The groups of a related-content list: which kinds, in what order, under what heading, and how many rows each. */

import type { ContentRef } from '../../types/content-ref';
import type { EntityListGroupData, EntityListItem } from '../../types/entity-list';
import { GROUP_PAGE_SIZE, getContentRefLabelOrTitleCase, orderContentRefTypes } from '../../utils/content-ref-groups';
import { canonicalContentRefType } from '../../utils/list-url';

const isHostType = (type: string, entityType?: string): boolean =>
  !!entityType && canonicalContentRefType(type) === canonicalContentRefType(entityType);

/** The kinds in their usual order, the host record's own kind first. */
function orderTypes(types: Iterable<string>, entityType?: string): string[] {
  const ordered = orderContentRefTypes(types);
  return [
    ...ordered.filter(type => isHostType(type, entityType)),
    ...ordered.filter(type => !isHostType(type, entityType)),
  ];
}

/** A picture the hub serves itself has a path alone: it is read through the same base as the hub's answers. */
const throughBase = (url: string | undefined, apiBaseUrl: string) =>
  url?.startsWith('/') ? `${apiBaseUrl}${url}` : url;

/** A group per kind, each with every record it holds, in the order the references came. */
export function groupRefs(
  refs: readonly ContentRef[],
  { entityType, apiBaseUrl }: { entityType?: string; apiBaseUrl: string },
): EntityListGroupData[] {
  return orderTypes(
    refs.map(ref => ref.type),
    entityType,
  ).map(type => {
    const items = refs
      .filter(ref => ref.type === type)
      .map(ref => ({ ...ref, image_url: throughBase(ref.image_url, apiBaseUrl) }));
    return { type, label: getContentRefLabelOrTitleCase(type), total: items.length, items };
  });
}

/** Page `page` (from 1) of a kind. Every record of the section is in hand, so a next page needs no request. */
export function pageOf(groups: readonly EntityListGroupData[], type: string, page: number): EntityListItem[] {
  const items = groups.find(group => group.type === type)?.items ?? [];
  return items.slice((page - 1) * GROUP_PAGE_SIZE, page * GROUP_PAGE_SIZE);
}

export interface ExpectedRows {
  /** Rows of every kind but the host's own. */
  minResults?: number;
  /** Rows of the host record's own kind. */
  sameTypeMinResults?: number;
}

/** The groups held while the list is read: one per kind it may hold, with the rows asked for and no record yet. */
export function expectedGroups(
  types: readonly string[],
  entityType: string | undefined,
  { minResults = GROUP_PAGE_SIZE, sameTypeMinResults = minResults }: ExpectedRows,
): EntityListGroupData[] {
  return orderTypes(types, entityType).map(type => ({
    type,
    label: getContentRefLabelOrTitleCase(type),
    total: isHostType(type, entityType) ? sameTypeMinResults : minResults,
    items: [],
  }));
}
