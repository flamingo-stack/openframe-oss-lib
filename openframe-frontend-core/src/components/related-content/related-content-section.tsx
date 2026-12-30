'use client';

import type { ReactNode } from 'react';
import { EntityList } from '../entity-list/entity-list';
import { accentSentenceMarks, SECTION_HEADING_CLASS } from '../layout/page-heading';
import { LoadingRegion } from '../loading/loading-region';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';
import { expectedGroups, groupRefs, pageOf } from './group-refs';
import { type RelatedRefsSource, useRelatedContentEndpoint, useRelatedRefs } from './use-related-refs';

export interface RelatedContentSectionProps extends RelatedRefsSource {
  title?: string;
  /** The host is still reading `contentRefs`: the section draws its loading form. A loading scope does the same. */
  loading?: boolean;
  /** Keep the section, with its title and `emptyState`, when there is nothing to list. Default: no section. */
  showWhenEmpty?: boolean;
  emptyState?: ReactNode;
}

/** The section's layout, read by the loaded section and by its loading form. */
const SECTION_CLASS = 'flex flex-col gap-[var(--spacing-system-lf)]';

/**
 * Records that belong with a page: the ones it is given (`contentRefs`), or the ones suggested for its record
 * (`entityType` and `entityId`). The same list as an author's page (`EntityList`), kind by kind, drawn from the
 * references alone: no record is read again.
 */
export function RelatedContentSection({
  title = 'Related Content',
  loading: loadingProp,
  showWhenEmpty = false,
  emptyState = <p className="text-ods-text-secondary text-h4">No related content yet.</p>,
  ...source
}: RelatedContentSectionProps) {
  const { entityType, includeTypes, excludeTypes } = source;
  const { base } = useRelatedContentEndpoint(source.apiBaseUrl);
  const { refs, isLoading } = useRelatedRefs(source);
  const loading = useLoadingScope() || !!loadingProp || (isLoading && refs.length === 0);
  if (!loading && refs.length === 0 && !showWhenEmpty) return null;

  const groups = groupRefs(refs, { entityType, apiBaseUrl: base });
  // While it is read: the kinds the section was handed, else the ones it may hold.
  const kinds = groups.length > 0 ? groups.map(group => group.type) : (includeTypes ?? []);
  const shown = loading
    ? expectedGroups(
        kinds.filter(type => !excludeTypes?.includes(type)),
        entityType,
        source,
      )
    : groups.map(group => ({ ...group, items: pageOf(groups, group.type, 1) }));
  return (
    <LoadingRegion as="section" label="Loading related content" announce={loading} className={SECTION_CLASS}>
      <h2 className={SECTION_HEADING_CLASS}>
        {/* A title read with the record is empty while it is read: a bar of its line. */}
        {title ? accentSentenceMarks(title) : <TextLineSkeleton type="inherit" as="span" className="w-1/2" />}
      </h2>
      {loading || groups.length > 0 ? (
        <EntityList
          // Another set of records starts every group on its first page.
          key={refs.map(ref => `${ref.type}:${ref.id}`).join()}
          heading="nested"
          groups={shown}
          loadPage={(type, page) => Promise.resolve(pageOf(groups, type, page))}
          loading={loading}
        />
      ) : (
        emptyState
      )}
    </LoadingRegion>
  );
}
