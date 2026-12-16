'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';

/** How many sources a card pictures before its "+N" circle. */
const SOURCES_FACES = 4;

/**
 * Where the story was reported: the sources' pictures (the shared avatar stack: an author's X avatar, a publisher's
 * site icon) and the first two names. Every published story has a source, so the row is always drawn.
 */
export function SecurityStorySourcesRow({
  story,
  loading: loadingProp,
}: {
  story?: Pick<SecurityStorySummary, 'sources' | 'postCount' | 'linkCount'>;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  const sources = story?.sources ?? [];
  const total = story ? story.postCount + story.linkCount : 0;
  const named = sources.slice(0, 2).map(s => s.name);
  const more = Math.max(total - named.length, 0);
  return (
    <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
      <AvatarStack people={sources} total={total} max={SOURCES_FACES} size="xs" label="Sources" loading={loading} />
      {loading ? (
        <TextLineSkeleton type="h6" className="w-40" />
      ) : (
        <Span tone="secondary" className="min-w-0 truncate">
          {named.join(', ')}
          {more > 0 ? ` and ${more} more` : ''}
        </Span>
      )}
    </div>
  );
}
