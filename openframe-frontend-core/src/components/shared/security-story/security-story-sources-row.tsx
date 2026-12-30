'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { SourcesRow } from '../../ui/sources-row';

/** Where the story was reported (`SourcesRow`). Every published story has a source, so the row is always drawn. */
export function SecurityStorySourcesRow({
  story,
  loading,
}: {
  story?: Pick<SecurityStorySummary, 'sources' | 'sourceCount' | 'postCount' | 'linkCount'>;
  loading?: boolean;
}) {
  return (
    <SourcesRow
      sources={story?.sources ?? []}
      total={story ? (story.sourceCount ?? story.postCount + story.linkCount) : 0}
      loading={loading}
    />
  );
}
